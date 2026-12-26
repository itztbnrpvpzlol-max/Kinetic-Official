package com.kinetic.app.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.Uri
import android.os.Process
import android.util.Log
import com.kinetic.app.export.ExportAudio
import com.kinetic.app.export.PcmStream
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.audioMuted
import com.kinetic.app.model.sourceElapsedAt
import com.kinetic.app.model.speedAt
import com.kinetic.app.model.volumeAt
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Timeline audio: every clip is decoded and mixed, the same way as export, into ONE output stream.
 *
 * The stream is never seeked or flushed while it plays, so it stays continuous. [positionSeconds]
 * reports the time actually being heard (including output latency such as Bluetooth), and the
 * picture follows it instead of the audio chasing the picture.
 */
class AudioEngine(context: Context) {
    private val appContext = context.applicationContext
    private val prepared = ConcurrentHashMap<String, PcmStream>()
    private val lock = Object()

    private class Session(val start: Float, val duration: Float, val loop: Boolean)
    private class Output(val track: AudioTrack, val session: Session)

    @Volatile private var layers: List<Layer> = emptyList()
    @Volatile private var requested: Session? = null
    @Volatile private var output: Output? = null
    @Volatile private var released = false
    private val timestamp = AudioTimestamp()

    private val mixer = Thread(::mixLoop, "KineticAudioMixer").apply { start() }

    /** Forgets prepared decoders for sources that are no longer on the timeline. */
    fun prepare(layers: List<Layer>) {
        this.layers = layers
        val used = layers.mapNotNullTo(HashSet()) { it.uri }
        prepared.keys.toList().forEach { if (it !in used) prepared.remove(it)?.close() }
    }

    /** Opens a decoder ahead of the first play, right after import. */
    suspend fun prepareSource(uri: String): Boolean = withContext(Dispatchers.IO) {
        if (released) return@withContext false
        val stream = PcmStream(appContext, Uri.parse(uri))
        if (!stream.hasAudio || prepared.putIfAbsent(uri, stream) != null) stream.close()
        prepared.containsKey(uri)
    }

    /** Starts playing at [time]. Returns false when nothing on the timeline can make sound. */
    fun start(layers: List<Layer>, time: Float, duration: Float, loop: Boolean): Boolean {
        stop()
        this.layers = layers
        if (released || layers.none(::audible)) return false
        synchronized(lock) {
            requested = Session(time, duration, loop)
            lock.notifyAll()
        }
        return true
    }

    /** Picks up edits (volume, trims, new clips) without interrupting the stream. */
    fun update(layers: List<Layer>) { this.layers = layers }

    fun stop() {
        synchronized(lock) { requested = null; lock.notifyAll() }
        // Silence immediately; the mixer thread owns flushing and releasing the track.
        output?.let { runCatching { it.track.pause() } }
    }

    fun release() {
        released = true
        stop()
    }

    /** Timeline time currently coming out of the speaker, or null until sound is actually out. */
    fun positionSeconds(): Float? {
        val out = output ?: return null
        if (out.session !== requested) return null
        val frames = runCatching {
            synchronized(timestamp) {
                if (out.track.getTimestamp(timestamp) && timestamp.framePosition > 0) {
                    val since = (System.nanoTime() - timestamp.nanoTime).coerceAtLeast(0L)
                    timestamp.framePosition + since * RATE / 1_000_000_000L
                } else {
                    // The raw head ignores output latency, so it reads ahead of the real timestamp.
                    // Only fall back to it on devices that never provide one.
                    val head = out.track.playbackHeadPosition.toLong() and 0xffffffffL
                    if (head >= RATE / 2) head else 0L
                }
            }
        }.getOrDefault(0L)
        if (frames <= 0L) return null
        val session = out.session
        val time = session.start + (frames.toDouble() / RATE).toFloat()
        return when {
            session.duration <= 0f -> time
            session.loop -> time % session.duration
            else -> min(time, session.duration)
        }
    }

    private fun audible(layer: Layer) = layer.visible && layer.uri != null && !layer.audioMuted &&
        (layer.type == LayerType.AUDIO || layer.type == LayerType.VIDEO)

    private fun mixLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val streams = HashMap<String, Pair<String, PcmStream>>() // layer id -> uri, decoder
        val history = HashMap<String, FloatArray>()
        val gains = HashMap<String, Float>()
        val mix = FloatArray(BLOCK * 2)
        val scratch = FloatArray(BLOCK * 2)
        val pcm = ShortArray(BLOCK * 2)
        while (!released) {
            val session = synchronized(lock) {
                while (requested == null && !released) lock.wait()
                requested
            } ?: continue
            var track: AudioTrack? = null
            try {
                // Open every decoder before sound starts so none is opened mid-playback.
                layers.filter(::audible).forEach { streamFor(it, streams) }
                history.clear()
                gains.clear()
                val created = createTrack()
                track = created
                output = Output(created, session)
                var time = session.start.toDouble()
                var blocks = 0
                var playing = false
                while (requested === session && !released) {
                    if (session.loop && session.duration > 0f && time >= session.duration) {
                        time -= session.duration
                        history.clear()
                    }
                    // Split the block exactly at the loop point.
                    var frames = BLOCK
                    if (session.loop && session.duration > 0f) {
                        frames = ceil((session.duration - time) * RATE).toInt().coerceIn(1, BLOCK)
                    }
                    render(time.toFloat(), frames, session, streams, history, gains, mix, scratch)
                    for (i in 0 until frames * 2) pcm[i] = (mix[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    var written = 0
                    while (written < frames * 2 && requested === session) {
                        val mode = if (playing) AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING
                        val count = created.write(pcm, written, frames * 2 - written, mode)
                        if (count < 0) error("AudioTrack write failed: $count")
                        written += count
                        if (!playing && (count == 0 || written >= frames * 2)) {
                            if (count == 0 || ++blocks >= PREROLL_BLOCKS) {
                                playing = true
                                if (requested === session) created.play()
                            }
                        } else if (playing && count == 0) Thread.sleep(2)
                    }
                    time += frames.toDouble() / RATE
                }
            } catch (error: Throwable) {
                Log.w("KineticAudio", "Audio playback stopped", error)
                synchronized(lock) { if (requested === session) requested = null }
            } finally {
                output = null
                runCatching { track?.pause(); track?.flush(); track?.release() }
            }
            val used = layers.mapTo(HashSet()) { it.id }
            streams.keys.toList().forEach { if (it !in used) streams.remove(it)?.second?.close() }
        }
        streams.values.forEach { it.second.close() }
        prepared.values.forEach { it.close() }
        prepared.clear()
    }

    private fun streamFor(layer: Layer, streams: HashMap<String, Pair<String, PcmStream>>): PcmStream? {
        val uri = layer.uri ?: return null
        streams[layer.id]?.let { (openUri, stream) ->
            if (openUri == uri) return stream
            stream.close()
        }
        // A source without audio is kept too, so it is only probed once.
        val stream = prepared.remove(uri) ?: PcmStream(appContext, Uri.parse(uri))
        streams[layer.id] = uri to stream
        return stream
    }

    private fun render(
        time: Float, frames: Int, session: Session, streams: HashMap<String, Pair<String, PcmStream>>,
        history: HashMap<String, FloatArray>, gains: HashMap<String, Float>, mix: FloatArray, scratch: FloatArray
    ) {
        mix.fill(0f)
        if (!session.loop && session.duration > 0f && time >= session.duration) return
        for (layer in layers) {
            if (!audible(layer)) continue
            // Sample-accurate clip edges inside the block.
            val from = ceil((layer.start - time) * RATE).toInt().coerceAtLeast(0)
            val to = ceil((layer.end - time) * RATE).toInt().coerceAtMost(frames)
            if (to <= from) continue
            val stream = streamFor(layer, streams)?.takeIf { it.hasAudio } ?: continue
            val length = to - from
            val start = time + from.toFloat() / RATE
            val middle = start + length / (2f * RATE)
            val gain = max(0f, layer.volume * layer.volumeAt(middle))
            val previous = gains.put(layer.id, gain) ?: gain
            stream.read(
                (layer.sourceElapsedAt(start) + layer.srcOffset).coerceAtLeast(0f).toDouble(),
                layer.speedAt(middle).toDouble(), length, RATE, scratch
            )
            ExportAudio.applyEffects(layer, scratch, length, start, history)
            // Ramp volume changes across the block to avoid clicks.
            for (i in 0 until length) {
                val g = previous + (gain - previous) * (i + 1) / length
                mix[(from + i) * 2] += scratch[i * 2] * g
                mix[(from + i) * 2 + 1] += scratch[i * 2 + 1] * g
            }
        }
    }

    private fun createTrack(): AudioTrack {
        val minimum = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            // About 170 ms of headroom so a busy preview cannot starve the output.
            .setBufferSizeInBytes(max(minimum * 2, BLOCK * 4 * 8))
            .build()
    }

    private companion object {
        const val RATE = ExportAudio.SAMPLE_RATE
        const val BLOCK = 1024
        const val PREROLL_BLOCKS = 8
    }
}

package com.kinetic.app.data

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlin.math.ceil
import kotlin.math.max

/**
 * Persistent sequential preview decoders, isolated by source identity.
 *
 * Keeping a small LRU of source sessions is essential when two different
 * videos are visible at once: a single global extractor would be torn down and
 * reopened on every alternating frame request, pinning both clips to opening
 * frames. Each source keeps its own extractor/codec and advances independently.
 */
internal class SequentialVideoFrameDecoder {
    private data class Session(
        val identity: String,
        val extractor: MediaExtractor,
        val codec: MediaCodec,
        val rotation: Int,
        val info: MediaCodec.BufferInfo = MediaCodec.BufferInfo(),
        var inputEnded: Boolean = false,
        var outputEnded: Boolean = false,
        var lastRequestedUs: Long = -1L,
        var lastOutputUs: Long = -1L
    )

    // Keep only the currently useful source sessions. Two are enough for
    // overlapping video layers on constrained phones without retaining an
    // unbounded number of MediaCodec instances for the whole project.
    private val sessions = LinkedHashMap<String, Session>(4, 0.75f, true)
    private val maxSourceSessions = if (MediaWorkers.isConstrainedDevice) 2 else 3

    companion object {
        private const val TAG = "KineticSequentialDecoder"
    }
    private val fallbackIdentities = HashSet<String>()

    fun shouldUseRetrieverFallback(identity: String): Boolean = synchronized(this) {
        identity in fallbackIdentities
    }

    private var sharedFrame: Bitmap? = null
    private var sharedIdentity: String? = null
    private var sharedEdge = 0
    private var sharedRequestedUs = 0L
    private var sharedPresentationUs = 0L

    /**
     * Like [decodeFrame], but requests that land on a frame already returned (several motion blur
     * samples inside one source frame) get that same bitmap back instead of consuming the next
     * frame of the stream. The returned bitmap is shared: callers must not recycle or modify it.
     */
    @Synchronized
    fun decodeFrameShared(context: Context, uri: Uri, identity: String, targetUs: Long, maxEdge: Int): Bitmap? {
        val target = targetUs.coerceAtLeast(0L)
        // Never retain a decoded frame from a previous source or preview size.
        // The bitmap may still be in use by a caller, so drop our reference only.
        if (sharedIdentity != identity || sharedEdge != maxEdge) clearSharedFrame()
        val cached = sharedFrame
        if (cached != null && !cached.isRecycled && target >= sharedRequestedUs && target <= sharedPresentationUs) {
            return cached
        }
        val frame = decodeFrame(context, uri, identity, targetUs, maxEdge) ?: return null
        sharedFrame = frame
        sharedIdentity = identity
        sharedEdge = maxEdge
        sharedRequestedUs = target
        sharedPresentationUs = (sessions[identity]?.lastOutputUs ?: target).coerceAtLeast(target)
        return frame
    }

    @Synchronized
    fun decodeFrame(context: Context, uri: Uri, identity: String, targetUs: Long, maxEdge: Int): Bitmap? {
        val target = targetUs.coerceAtLeast(0L)
        if (identity in fallbackIdentities) return null
        try {
            var decoder = sessions[identity]
            if (decoder == null) {
                if (sharedIdentity != identity) clearSharedFrame()
                while (sessions.size >= maxSourceSessions) {
                    val oldestIdentity = sessions.keys.firstOrNull() ?: break
                    closeSession(oldestIdentity)
                }
                decoder = openSession(context, uri, identity, target)
                if (decoder != null) sessions[identity] = decoder
            } else {
                val needsSeek = (decoder.lastRequestedUs >= 0L && target + 20_000L < decoder.lastRequestedUs) ||
                    (decoder.lastOutputUs >= 0L && target - decoder.lastOutputUs > 5_000_000L) ||
                    decoder.outputEnded
                if (needsSeek) {
                    // Reuse the configured codec. In synchronous mode flush()
                    // returns it to the executing state; recreating the codec
                    // for every backward scrub adds avoidable startup latency.
                    decoder = try {
                        decoder.extractor.seekTo(target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        decoder.codec.flush()
                        decoder.inputEnded = false
                        decoder.outputEnded = false
                        decoder.lastOutputUs = -1L
                        decoder.lastRequestedUs = -1L
                        decoder
                    } catch (error: Exception) {
                        Log.w(TAG, "Codec flush failed; rebuilding decoder session for $identity", error)
                        closeSession(identity)
                        openSession(context, uri, identity, target)?.also { sessions[identity] = it }
                    }
                }
            }
            val active = decoder ?: return null
            active.lastRequestedUs = target
            val decoded = decodeUntil(active, target, maxEdge)
            if (decoded == null) {
                // Mark only this source as failed; other active clips keep their
                // own decoder sessions and do not inherit its fallback state.
                fallbackIdentities.add(identity)
                closeSession(identity)
                if (sharedIdentity == identity) clearSharedFrame()
            }
            return decoded
        } catch (error: Exception) {
            Log.w(TAG, "Sequential MediaCodec decode failed for $identity; enabling retriever fallback", error)
            fallbackIdentities.add(identity)
            closeSession(identity)
            if (sharedIdentity == identity) clearSharedFrame()
            return null
        }
    }

    @Synchronized
    fun release() {
        closeAllSessions()
        fallbackIdentities.clear()
        clearSharedFrame()
    }

    private fun clearSharedFrame() {
        // Frames are shared with preview callers; releasing the cache reference is
        // safe, recycling here could invalidate a bitmap currently being drawn.
        sharedFrame = null
        sharedIdentity = null
        sharedEdge = 0
        sharedRequestedUs = 0L
        sharedPresentationUs = 0L
    }

    private fun openSession(context: Context, uri: Uri, identity: String, targetUs: Long): Session? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IllegalArgumentException("No video track")
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("Video track has no MIME type")
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } else 0
            extractor.selectTrack(trackIndex)
            // Always begin at a sync sample. Inter-frame codecs require decoding
            // dependent frames forward from that keyframe to reach targetUs.
            extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            codec = createConfiguredDecoder(mime, format)
            return Session(identity, extractor, codec, rotation)
        } catch (error: Throwable) {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            throw error
        }
    }

    private fun createConfiguredDecoder(mime: String, format: MediaFormat): MediaCodec {
        val candidates = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { info ->
                    !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                }
        }.getOrDefault(emptyList())

        val width = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
        val height = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
        val frameRate = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }
            .getOrDefault(0).coerceAtLeast(0)

        // MediaCodecList is already ordered by the device preferred codec order.
        // Try every suitable hardware decoder rather than abandoning hardware
        // after the first codec rejects this clip profile or dimensions.
        for (info in candidates) {
            val hardware = if (Build.VERSION.SDK_INT >= 29) {
                runCatching { info.isHardwareAccelerated && !info.isSoftwareOnly }.getOrDefault(false)
            } else {
                val name = info.name.lowercase()
                !name.contains("google") && !name.contains("android") && !name.contains("software")
            }
            if (!hardware) continue

            val capabilities = runCatching { info.getCapabilitiesForType(mime) }.getOrNull()
            if (capabilities != null) {
                val formatSupported = runCatching { capabilities.isFormatSupported(format) }.getOrDefault(true)
                if (!formatSupported) continue
                val video = capabilities.videoCapabilities
                if (video != null && width > 0 && height > 0) {
                    val sizeSupported = runCatching { video.isSizeSupported(width, height) }.getOrDefault(true)
                    if (!sizeSupported) continue
                    if (frameRate > 0) {
                        val rateSupported = runCatching {
                            video.areSizeAndRateSupported(width, height, frameRate.toDouble())
                        }.getOrDefault(true)
                        if (!rateSupported) continue
                    }
                }
            }

            // Some vendor codecs reject the optional low-latency hint. Retry
            // the same hardware decoder without the hint before moving on.
            val latencyAttempts = if (Build.VERSION.SDK_INT >= 30) listOf(true, false) else listOf(false)
            for (lowLatency in latencyAttempts) {
                var candidate: MediaCodec? = null
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        format.setInteger("low-latency", if (lowLatency) 1 else 0)
                    }
                    candidate = MediaCodec.createByCodecName(info.name)
                    candidate.configure(format, null, null, 0)
                    candidate.start()
                    Log.i(TAG, "Selected hardware decoder ${info.name}; lowLatency=$lowLatency")
                    return candidate
                } catch (error: Exception) {
                    Log.w(TAG, "Hardware decoder ${info.name} rejected; lowLatency=$lowLatency", error)
                    runCatching { candidate?.stop() }
                    runCatching { candidate?.release() }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { format.setInteger("low-latency", 0) }
        }
        val fallback = MediaCodec.createDecoderByType(mime)
        try {
            fallback.configure(format, null, null, 0)
            fallback.start()
            Log.i(TAG, "Selected platform fallback decoder ${fallback.name}")
            return fallback
        } catch (error: Exception) {
            runCatching { fallback.stop() }
            runCatching { fallback.release() }
            throw error
        }
    }

    private fun decodeUntil(session: Session, targetUs: Long, maxEdge: Int): Bitmap? {
        val codec = session.codec
        val extractor = session.extractor
        val deadline = SystemClock.elapsedRealtime() + 1_800L
        var inputIdle = 0
        var outputIdle = 0

        while (SystemClock.elapsedRealtime() < deadline && !session.outputEnded) {
            if (!session.inputEnded) {
                val inputIndex = codec.dequeueInputBuffer(4_000L)
                if (inputIndex >= 0) {
                    val input = codec.getInputBuffer(inputIndex)
                    if (input == null) {
                        codec.queueInputBuffer(
                            inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        session.inputEnded = true
                    } else {
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        val pts = extractor.sampleTime
                        if (size < 0 || pts < 0L) {
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            session.inputEnded = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, pts, 0)
                            extractor.advance()
                        }
                    }
                    inputIdle = 0
                } else {
                    inputIdle++
                }
            }

            when (val outputIndex = codec.dequeueOutputBuffer(session.info, 4_000L)) {
                MediaCodec.INFO_TRY_AGAIN_LATER,
                MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED,
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputIdle++
                else -> if (outputIndex >= 0) {
                    outputIdle = 0
                    val info = session.info
                    val presentationUs = info.presentationTimeUs
                    val hasFrame = info.size > 0 &&
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    var bitmap: Bitmap? = null
                    if (hasFrame && presentationUs >= targetUs) {
                        val image = runCatching { codec.getOutputImage(outputIndex) }.getOrNull()
                        if (image != null) {
                            bitmap = try {
                                imageToBitmap(image, session.rotation, maxEdge)
                            } finally {
                                image.close()
                            }
                            if (bitmap == null) fallbackIdentities.add(session.identity)
                        } else {
                            fallbackIdentities.add(session.identity)
                        }
                    }
                    if (hasFrame) session.lastOutputUs = presentationUs
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        session.outputEnded = true
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (bitmap != null) return bitmap
                    if (hasFrame && presentationUs >= targetUs) {
                        // Some vendor codecs expose an opaque output instead
                        // of an Image. Let the caller use its compatibility path.
                        return null
                    }
                }
            }

            if (inputIdle > 80 && outputIdle > 80) break
        }
        return null
    }

    /**
     * Convert the decoder's YUV image directly into a downscaled ARGB bitmap.
     * Avoids the old YUV -> NV21 -> JPEG -> Bitmap roundtrip, which allocated
     * multiple full-frame buffers and spent CPU time compressing a preview.
     */
    private fun imageToBitmap(image: Image, rotation: Int, maxEdge: Int): Bitmap? {
        val crop = image.cropRect
        val sourceWidth = crop.width()
        val sourceHeight = crop.height()
        if (sourceWidth < 2 || sourceHeight < 2) return null

        val scale = ceil(
            max(sourceWidth, sourceHeight).toFloat() /
                maxEdge.coerceAtLeast(160).toFloat()
        ).toInt().coerceAtLeast(1)
        val width = (sourceWidth / scale).coerceAtLeast(1)
        val height = (sourceHeight / scale).coerceAtLeast(1)
        val planes = image.planes
        if (planes.size < 3) return null

        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        val yBytes = ByteArray(yBuffer.remaining())
        val uBytes = ByteArray(uBuffer.remaining())
        val vBytes = ByteArray(vBuffer.remaining())
        yBuffer.get(yBytes)
        uBuffer.get(uBytes)
        vBuffer.get(vBytes)
        val yStride = yPlane.rowStride
        val yPixel = yPlane.pixelStride
        val uStride = uPlane.rowStride
        val uPixel = uPlane.pixelStride
        val vStride = vPlane.rowStride
        val vPixel = vPlane.pixelStride
        val cropLeft = crop.left
        val cropTop = crop.top
        val cropRight = crop.right
        val cropBottom = crop.bottom
        val pixels = IntArray(width * height)

        fun convertRows(from: Int, to: Int) {
            for (row in from until to) {
                val sourceY = (cropTop + row * scale).coerceAtMost(cropBottom - 1)
                val yRow = sourceY * yStride
                val chromaY = sourceY shr 1
                val uRow = chromaY * uStride
                val vRow = chromaY * vStride
                val out = row * width
                for (column in 0 until width) {
                    val sourceX = (cropLeft + column * scale).coerceAtMost(cropRight - 1)
                    val chromaX = sourceX shr 1
                    val y = ((yBytes[yRow + sourceX * yPixel].toInt() and 0xff) - 16).coerceAtLeast(0) * 298
                    val u = (uBytes[uRow + chromaX * uPixel].toInt() and 0xff) - 128
                    val v = (vBytes[vRow + chromaX * vPixel].toInt() and 0xff) - 128
                    var red = (y + 409 * v + 128) shr 8
                    var green = (y - 100 * u - 208 * v + 128) shr 8
                    var blue = (y + 516 * u + 128) shr 8
                    if (red < 0) red = 0 else if (red > 255) red = 255
                    if (green < 0) green = 0 else if (green > 255) green = 255
                    if (blue < 0) blue = 0 else if (blue > 255) blue = 255
                    pixels[out + column] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
        }

        val workers = if (width * height >= 400_000) Runtime.getRuntime().availableProcessors().coerceIn(1, 4) else 1
        if (workers <= 1) {
            convertRows(0, height)
        } else {
            val chunk = (height + workers - 1) / workers
            val threads = (1 until workers).map { index ->
                Thread { convertRows(index * chunk, minOf(height, (index + 1) * chunk)) }.also { it.start() }
            }
            convertRows(0, minOf(height, chunk))
            threads.forEach { it.join() }
        }

        var bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        if (rotation % 360 != 0) {
            val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            bitmap = rotated
        }
        return bitmap
    }

    private fun closeSession(identity: String) {
        val old = sessions.remove(identity) ?: return
        runCatching { old.codec.stop() }
        runCatching { old.codec.release() }
        runCatching { old.extractor.release() }
    }

    private fun closeAllSessions() {
        sessions.keys.toList().forEach(::closeSession)
    }
}

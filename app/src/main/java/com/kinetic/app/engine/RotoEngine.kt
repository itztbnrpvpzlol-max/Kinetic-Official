package com.kinetic.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerMask
import com.kinetic.app.model.LayerType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt

object RotoEngine {
    const val FPS = 30f
    private const val EDGE = 480

    @Volatile private var root: File? = null
    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 8
    }

    fun attach(context: Context) {
        root = File(context.filesDir, "roto").apply { mkdirs() }
    }

    fun frameOf(sourceTime: Float): Int = (sourceTime * FPS).roundToInt()

    private fun file(mask: String, frame: Int, ext: String): File? = root?.let { File(File(it, mask), "$frame.$ext") }

    fun hasMatte(mask: String, frame: Int): Boolean = file(mask, frame, "png")?.exists() == true

    fun frames(mask: String): Set<Int> = root?.let { r ->
        File(r, mask).list()?.filter { it.endsWith(".png") }?.mapNotNull { it.removeSuffix(".png").toIntOrNull() }?.toSet()
    } ?: emptySet()

    @Synchronized
    fun drop(mask: String, frame: Int) {
        file(mask, frame, "png")?.delete()
        file(mask, frame, "seg")?.delete()
        cache.remove("$mask/$frame")
    }

    @Synchronized
    fun matte(mask: String, frame: Int): Bitmap? {
        val key = "$mask/$frame"
        cache[key]?.let { return it }
        val f = file(mask, frame, "png")?.takeIf { it.exists() } ?: return null
        return BitmapFactory.decodeFile(f.path)?.also { cache[key] = it }
    }

    @Synchronized
    fun clear(mask: String) {
        root?.let { File(it, mask).deleteRecursively() }
        cache.keys.removeAll { it.startsWith("$mask/") }
    }

    @Synchronized
    private fun forget(mask: String, frame: Int) {
        cache.remove("$mask/$frame")
    }

    class Source(private val context: Context, private val layer: Layer) {
        private val retriever = if (layer.type == LayerType.VIDEO) MediaMetadataRetriever().apply {
            setDataSource(context, Uri.parse(layer.uri))
        } else null

        fun frame(index: Int): Bitmap? {
            val raw = if (retriever != null) {
                retriever.getFrameAtTime((index / FPS * 1_000_000f).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
            } else {
                context.contentResolver.openInputStream(Uri.parse(layer.uri))?.use { input ->
                    BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = 2 })
                }
            } ?: return null
            val fit = minOf(1f, EDGE.toFloat() / maxOf(raw.width, raw.height))
            val w = maxOf(1, (raw.width * fit).roundToInt())
            val h = maxOf(1, (raw.height * fit).roundToInt())
            val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
            return if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, false)
        }

        fun close() {
            runCatching { retriever?.release() }
        }
    }

    private fun bytes(b: Bitmap): ByteArray = ByteArray(b.width * b.height * 4).also { b.copyPixelsToBuffer(ByteBuffer.wrap(it)) }

    private fun options(mask: LayerMask, frame: Int, w: Int, h: Int): String {
        val strokes = JSONArray()
        mask.strokes.filter { it.frame == frame }.forEach { s ->
            val points = JSONArray()
            s.points.forEach { points.put(JSONArray().put((it.x * w).toDouble()).put((it.y * h).toDouble())) }
            val kind = if (s.refine) (if (s.foreground) "refine" else "erase") else if (s.foreground) "fg" else "bg"
            strokes.put(JSONObject().put("kind", kind).put("radius", (s.width * minOf(w, h) / 2f).toDouble()).put("points", points))
        }
        val refine = mask.strokes.filter { it.refine && it.foreground }.maxOfOrNull { it.width * minOf(w, h) / 2f } ?: 0f
        return JSONObject().put("strokes", strokes).put("searchRadius", mask.searchRadius.toDouble())
            .put("motionThreshold", mask.motionThreshold.toDouble()).put("motionDamping", mask.motionDamping.toDouble())
            .put("shiftEdge", mask.shiftEdge.toDouble()).put("contrast", mask.contrast.toDouble())
            .put("refineRadius", maxOf(refine, mask.refineRadius).toDouble()).put("best", mask.best).toString()
    }

    fun segment(source: Source, mask: LayerMask, frame: Int, from: Int?): Boolean {
        if (!EffectCraftNative.available) return false
        val current = source.frame(frame) ?: return false
        var previous: ByteArray? = null
        var seg: ByteArray? = null
        if (from != null) {
            val stored = file(mask.id, from, "seg")?.takeIf { it.exists() }
            val other = if (stored != null) source.frame(from) else null
            if (stored != null && other != null && other.width == current.width && other.height == current.height) {
                previous = bytes(other)
                seg = stored.readBytes()
            }
        }
        val w = current.width
        val h = current.height
        val out = EffectCraftNative.nativeRotoFrame(bytes(current), w, h, options(mask, frame, w, h), previous, seg) ?: return false
        if (out.size < 4) return false
        val length = ByteBuffer.wrap(out, 0, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        if (length < 0 || 4 + length + w * h > out.size) return false
        val segFile = file(mask.id, frame, "seg") ?: return false
        segFile.parentFile?.mkdirs()
        segFile.writeBytes(out.copyOfRange(4, 4 + length))
        val pixels = IntArray(w * h) { ((out[4 + length + it].toInt() and 255) shl 24) or 0xFFFFFF }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        file(mask.id, frame, "png")?.outputStream()?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        forget(mask.id, frame)
        return true
    }
}

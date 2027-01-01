package com.kinetic.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.kinetic.app.model.EffectInstance
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.sourceTimeAt
import com.kinetic.app.ui.LayerRaster
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

internal object TextureLayers {
    const val PARAM = "textureLayer"
    private const val EDGE = 960

    class Picked(val id: String, val bitmap: Bitmap, val width: Float, val height: Float)
    private class Held(val key: String, val picked: Picked)

    private var context: Context? = null
    private var fps = 30
    private val layers = ConcurrentHashMap<String, Layer>()
    private val held = ConcurrentHashMap<String, Held>()
    private val pending = ConcurrentHashMap<String, Boolean>()
    private val retrievers = HashMap<String, MediaMetadataRetriever>()
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile var onReady: (() -> Unit)? = null

    val choices = setOf(LayerType.VIDEO, LayerType.IMAGE, LayerType.TEXT, LayerType.SHAPE, LayerType.PARTICULAR)

    fun publish(app: Context, all: List<Layer>, frameRate: Int) {
        context = app.applicationContext
        fps = frameRate.coerceAtLeast(1)
        all.forEach { layers[it.id] = it }
    }

    fun used(effects: List<EffectInstance>) = effects.any { it.enabled && !it.texts[PARAM].isNullOrEmpty() }

    fun stamp(effects: List<EffectInstance>, time: Float): Long {
        var out = 0L
        for (effect in effects) {
            val layer = effect.texts[PARAM]?.let { layers[it] } ?: continue
            out = out * 31L + layer.hashCode()
            if (layer.type != LayerType.IMAGE) out = out * 31L + (time * 10f).toInt()
            out = out * 31L + generation
        }
        return out
    }

    fun frame(id: String, time: Float, wait: Boolean): Picked? {
        val layer = layers[id] ?: return null
        val step = if (wait) fps else 4
        val key = when (layer.type) {
            LayerType.IMAGE -> "${layer.uri}"
            LayerType.VIDEO -> "${layer.uri}@${(layer.sourceTimeAt(time, 1f / fps) * step).toInt()}"
            else -> "${layer.hashCode()}@${(time * step).toInt()}"
        }
        val old = held[id]
        if (old?.key == key) return old.picked
        if (wait || layer.type != LayerType.VIDEO) return load(layer, key, time)
        if (pending.putIfAbsent(id, true) == null) worker.execute {
            if (load(layer, key, time) != null) {
                generation++
                onReady?.invoke()
            }
            pending.remove(id)
        }
        return old?.picked
    }

    private fun load(layer: Layer, key: String, time: Float): Picked? = runCatching {
        val bitmap = when (layer.type) {
            LayerType.IMAGE -> image(Uri.parse(layer.uri!!))
            LayerType.VIDEO -> video(Uri.parse(layer.uri!!), layer.sourceTimeAt(time, 1f / fps))
            else -> LayerRaster.render(layer, time, EDGE, allowUpscale = false)
        } ?: return null
        val ready = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val fit = if (layer.type == LayerType.IMAGE || layer.type == LayerType.VIDEO)
            min(layer.width / ready.width, layer.height / ready.height) else 0f
        val picked = Picked(layer.id, ready, if (fit > 0f) ready.width * fit else layer.width, if (fit > 0f) ready.height * fit else layer.height)
        held[layer.id] = Held(key, picked)
        picked
    }.getOrNull()

    private fun image(uri: Uri): Bitmap? {
        val resolver = context?.contentResolver ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun video(uri: Uri, seconds: Float): Bitmap? = synchronized(retrievers) {
        val app = context ?: return null
        val retriever = retrievers.getOrPut(uri.toString()) { MediaMetadataRetriever().apply { setDataSource(app, uri) } }
        val full = retriever.getFrameAtTime((seconds * 1_000_000f).toLong(), MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        val k = EDGE.toFloat() / max(full.width, full.height)
        if (k >= 1f) full else Bitmap.createScaledBitmap(full, (full.width * k).toInt().coerceAtLeast(1), (full.height * k).toInt().coerceAtLeast(1), true)
    }
}

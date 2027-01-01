package com.kinetic.app.engine

import android.graphics.Bitmap
import com.kinetic.app.model.EffectInstance
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.LinkedHashMap

/**
 * Runs a layer's EffectCraft effect stack. Keyframes are evaluated here (Kinetic owns animation)
 * and handed to the stateless native library as plain values.
 */
object EffectStackRunner {
    private const val GLOW = "kinetic.glow"

    /** Effects that act on pictures (everything except the audio effects). */
    fun pictureEffects(stack: List<EffectInstance>): List<EffectInstance> =
        stack.filter {
            it.enabled &&
                !it.effectId.startsWith("kinetic.motion.") &&
                !it.effectId.startsWith("kinetic.raster.") &&
                !it.effectId.startsWith("kinetic.temporal.") &&
                EffectCatalog.find(it.effectId)?.audio == false
        }

    fun rasterEffects(stack: List<EffectInstance>): List<EffectInstance> =
        stack.filter { it.enabled && it.effectId.startsWith("kinetic.raster.") && EffectCatalog.find(it.effectId) != null }

    fun temporalEffects(stack: List<EffectInstance>): List<EffectInstance> =
        stack.filter { it.enabled && it.effectId.startsWith("kinetic.temporal.") }

    /** Every enabled visual effect except transform-only effects handled by the layer matrix. */
    fun visualEffects(stack: List<EffectInstance>): List<EffectInstance> =
        stack.filter { it.enabled && !it.effectId.startsWith("kinetic.motion.") &&
            EffectCatalog.find(it.effectId)?.audio == false }

    fun audioEffects(stack: List<EffectInstance>): List<EffectInstance> =
        stack.filter { it.enabled && EffectCatalog.find(it.effectId)?.audio == true }

    fun hasPictureEffects(stack: List<EffectInstance>): Boolean = visualEffects(stack).isNotEmpty()

    /** True when the picture output can change from one frame to the next on its own. */
    fun isTimeDependent(stack: List<EffectInstance>): Boolean =
        visualEffects(stack).any { effect ->
            effect.parameterKeys.values.any { it.isNotEmpty() } ||
                effect.effectId.startsWith("kinetic.temporal.") ||
                effect.effectId.startsWith("kinetic.raster.") ||
                effect.effectId == "ec.distort.wavewarp" || effect.effectId == "ec.distort.ripple" ||
                (EffectCatalog.find(effect.effectId)?.renderId ?: effect.effectId) in ANIMATED ||
                (EffectCatalog.find(effect.effectId)?.let { spec -> spec.sourceCategory in TIME_DEPENDENT_SOURCES || EffectCatalog.find(spec.renderId ?: "")?.sourceCategory?.let { it in TIME_DEPENDENT_SOURCES } == true } == true)
        }

    private val ANIMATED = setOf("ec.stylize.strobe", "ec.stylize.scatter", "ec.vr.digitalglitch", "ec.time.pixelmotionblur", "ec.blur.camerashakedeblur",
        "ec.noise.matchgrain")

    private val TIME_DEPENDENT_SOURCES = setOf("Simulation", "Time", "Transition", "Noise & Grain", "Generate")

    /**
     * JSON handed to the native engine for [effects] at timeline time [time]:
     * `[{ "id": "ec.blur.gaussian", "enabled": true, "seed": 7, "params": { "blurriness": 12.0 } }]`.
     */
    fun stackJson(effects: List<EffectInstance>, time: Float): String {
        val array = JSONArray()
        for (effect in effects) {
            val spec = EffectCatalog.find(effect.effectId) ?: continue
            val params = JSONObject()
            for (param in spec.params) {
                fun v(component: EcComponent): Double = effect.parameterAt(component.key, time, component.default).toDouble()
                val parts = param.components
                if (parts.isEmpty()) {
                    val text = effect.texts[param.id]
                    if (text != null) params.put(param.id, text)
                    continue
                }
                when (param.kind) {
                    EcKind.POINT, EcKind.POINT3, EcKind.COLOR ->
                        params.put(param.id, JSONArray().also { a -> parts.forEach { a.put(v(it)) } })
                    EcKind.CHECKBOX -> params.put(param.id, v(parts[0]) >= 0.5)
                    EcKind.POPUP, EcKind.MASK -> params.put(param.id, Math.round(v(parts[0])).toInt())
                    else -> params.put(param.id, v(parts[0]))
                }
            }
            array.put(JSONObject().put("id", spec.renderId ?: effect.effectId).put("enabled", effect.enabled)
                .put("seed", effect.seed).put("params", params))
        }
        return array.toString()
    }

    private data class CachedEffectBitmap(
        val bitmap: Bitmap,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    // Bounded layer-effect cache. Cached bitmaps are immutable; callers receive
    // their own copy because existing render paths recycle their results.
    private val effectCacheLock = Any()
    private val effectBitmapCache = LinkedHashMap<String, CachedEffectBitmap>(24, 0.75f, true)
    private var effectBitmapCacheBytes = 0L
    private val effectBitmapCacheLimit = 24L * 1024L * 1024L

    private fun effectCacheKey(
        source: Bitmap, effects: List<EffectInstance>, time: Float, layerTime: Float,
        frameRate: Float, layerWidth: Float, layerHeight: Float, mode: String
    ): String {
        val active = if (mode.startsWith("audio")) audioEffects(effects) else pictureEffects(effects)
        val timeDependent = active.any { effect ->
            effect.parameterKeys.values.any { it.isNotEmpty() } ||
                (EffectCatalog.find(effect.effectId)?.renderId ?: effect.effectId) in ANIMATED ||
                (EffectCatalog.find(effect.effectId)?.let { spec -> spec.sourceCategory in TIME_DEPENDENT_SOURCES || EffectCatalog.find(spec.renderId ?: "")?.sourceCategory in TIME_DEPENDENT_SOURCES } == true)
        }
        val evaluatedTime = if (timeDependent) time else 0f
        return buildString {
            append(mode).append('|')
            append(System.identityHashCode(source)).append(':').append(source.generationId).append(':')
            append(source.width).append('x').append(source.height).append('|')
            append(stackJson(active, evaluatedTime)).append('|')
            append(layerTime.takeIf { timeDependent } ?: 0f).append('|')
            append(frameRate).append('|').append(layerWidth).append('x').append(layerHeight)
        }
    }

    private fun cachedEffect(key: String): CachedEffectBitmap? = synchronized(effectCacheLock) {
        val cached = effectBitmapCache[key] ?: return@synchronized null
        if (cached.bitmap.isRecycled) {
            effectBitmapCache.remove(key)
            effectBitmapCacheBytes -= cached.bitmap.allocationByteCount.toLong()
            return@synchronized null
        }
        cached
    }

    private fun rememberEffect(key: String, bitmap: Bitmap, left: Float = 0f, top: Float = 0f, right: Float = 0f, bottom: Float = 0f) {
        val copy = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
        synchronized(effectCacheLock) {
            effectBitmapCache.remove(key)?.let { old ->
                effectBitmapCacheBytes -= old.bitmap.allocationByteCount.toLong()
                // Cache entries may be read concurrently; drop ownership and let GC reclaim.
            }
            effectBitmapCache[key] = CachedEffectBitmap(copy, left, top, right, bottom)
            effectBitmapCacheBytes += copy.allocationByteCount.toLong()
            val iterator = effectBitmapCache.entries.iterator()
            while (effectBitmapCacheBytes > effectBitmapCacheLimit && iterator.hasNext()) {
                val old = iterator.next().value
                iterator.remove()
                effectBitmapCacheBytes -= old.bitmap.allocationByteCount.toLong()
                // Do not recycle a bitmap another render thread may currently be copying.
            }
        }
    }

    /** Explicitly drops retained effect results, for memory-pressure handling. */
    fun clearEffectCache() = synchronized(effectCacheLock) {
        // Effect results are immutable and may be read concurrently. Drop references
        // instead of recycling bitmaps that another render thread may be copying.
        effectBitmapCache.clear()
        effectBitmapCacheBytes = 0L
        KineticCustomEffects.clearHistory()
    }

    private val directBuffers = object : ThreadLocal<ByteBuffer?>() {}
    // Keep reusable native memory modest on low-RAM devices. Large export frames
    // get a temporary buffer instead of pinning their full size to a worker thread.
    private const val MAX_RETAINED_SCRATCH_BYTES = 16 * 1024 * 1024

    private fun pixelBufferBytes(width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0) return null
        val bytes = width.toLong() * height.toLong() * 4L
        return bytes.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()
    }

    private fun scratch(bytes: Int): ByteBuffer {
        require(bytes > 0) { "Invalid effect buffer size: $bytes" }
        val cached = directBuffers.get()
        if (bytes > MAX_RETAINED_SCRATCH_BYTES) {
            // Do not retain unusually large export buffers for the lifetime of this thread.
            return ByteBuffer.allocateDirect(bytes)
        }
        if (cached != null && cached.capacity() >= bytes) return cached.also { it.clear() }
        return ByteBuffer.allocateDirect(bytes).also { directBuffers.set(it) }
    }

    /**
     * Execute mixed raster/native/temporal effects in the exact order shown in the Effects panel.
     * The previous grouped pipeline ran every native effect first and PsykoBlobs/raster effects
     * afterwards, which could overwrite effects that were ordered after PsykoBlobs.
     */
    private fun processOrderedMixed(
        source: Bitmap, effects: List<EffectInstance>, time: Float, layerTime: Float,
        frameRate: Float, layerWidth: Float, layerHeight: Float, historyScope: String
    ): Bitmap? {
        var current = source
        var ownsCurrent = false
        for (effect in effects) {
            if (!effect.enabled) continue
            val spec = EffectCatalog.find(effect.effectId) ?: continue
            if (spec.audio || effect.effectId.startsWith("kinetic.motion.")) continue
            val next = when {
                effect.effectId.startsWith("kinetic.raster.") ->
                    KineticCustomEffects.raster(current, listOf(effect), time, frameRate)
                effect.effectId.startsWith("kinetic.temporal.") ->
                    KineticCustomEffects.temporal(current, listOf(effect), time, frameRate, historyScope)
                effect.effectId == GLOW || !effect.texts[TextureLayers.PARAM].isNullOrEmpty() -> {
                    val input = if (current.config == Bitmap.Config.ARGB_8888 && current.isPremultiplied) current
                        else current.copy(Bitmap.Config.ARGB_8888, true)
                    val result = GpuEffects.process(input, listOf(effect), time, layerWidth, layerHeight, 0, false)?.bitmap
                    if (input !== current) input.recycle()
                    result
                }
                EffectCraftNative.available -> {
                    val bytes = pixelBufferBytes(current.width, current.height)
                    if (bytes == null) null else {
                        val input = if (current.config == Bitmap.Config.ARGB_8888 && current.isPremultiplied) current
                            else runCatching { current.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
                        if (input == null) null else {
                            val buffer = scratch(bytes)
                            val applied = runCatching {
                                input.copyPixelsToBuffer(buffer)
                                EffectCraftNative.nativeProcessImage(
                                    buffer, current.width, current.height, layerWidth.toDouble(), layerHeight.toDouble(),
                                    stackJson(listOf(effect), time), layerTime.toDouble(), frameRate.toDouble(), false
                                )
                            }.getOrDefault(-1)
                            if (input !== current && !input.isRecycled) input.recycle()
                            if (applied > 0) {
                                buffer.rewind()
                                runCatching {
                                    Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888).also {
                                        it.copyPixelsFromBuffer(buffer)
                                    }
                                }.getOrNull()
                            } else null
                        }
                    }
                }
                else -> null
            }
            if (next != null) {
                if (ownsCurrent && !current.isRecycled) current.recycle()
                current = next
                ownsCurrent = true
            }
        }
        return if (ownsCurrent) current else null
    }

    /**
     * Returns a processed copy of [source], or null when nothing was applied or the engine is
     * unavailable. The shared decoded bitmap is never modified. [time] is timeline time (keyframes);
     * [layerTime] is time since the layer started (what time-based effects animate against).
     * [adjustment] runs the stack the way an adjustment layer would on the composite below it.
     */
    fun processBitmap(
        source: Bitmap, effects: List<EffectInstance>, time: Float, layerTime: Float,
        frameRate: Float, layerWidth: Float, layerHeight: Float, adjustment: Boolean = false,
        cacheResult: Boolean = true, historyScope: String = ""
    ): Bitmap? {
        val nativeEffects = pictureEffects(effects)
        val raster = rasterEffects(effects)
        val temporal = temporalEffects(effects)
        if (nativeEffects.isEmpty() && raster.isEmpty() && temporal.isEmpty()) return null
        if (source.isRecycled) return null
        if (raster.isEmpty() && temporal.isEmpty()) {
            // maxPixels 0 keeps the source size: these callers can't take grown margins.
            GpuEffects.process(source, nativeEffects, time, layerWidth, layerHeight, 0, adjustment, layerTime)?.let { return it.bitmap }
        }
        val mixedGlow = nativeEffects.size > 1 && nativeEffects.any { it.effectId == GLOW || !it.texts[TextureLayers.PARAM].isNullOrEmpty() }
        if (mixedGlow || (nativeEffects.isNotEmpty() && (raster.isNotEmpty() || temporal.isNotEmpty())) ||
            (raster.isNotEmpty() && temporal.isNotEmpty())) {
            return processOrderedMixed(source, effects, time, layerTime, frameRate, layerWidth, layerHeight, historyScope)
        }
        val canCache = cacheResult && raster.isEmpty() && temporal.isEmpty()
        val key = if (canCache && nativeEffects.isNotEmpty() && EffectCraftNative.available)
            effectCacheKey(source, nativeEffects, time, layerTime, frameRate, layerWidth, layerHeight, "bitmap:$adjustment")
        else null
        if (key != null) cachedEffect(key)?.let { cached ->
            return runCatching { cached.bitmap.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
        }

        var current: Bitmap = source
        var ownsCurrent = false
        if (nativeEffects.isNotEmpty() && EffectCraftNative.available) {
            val bufferBytes = pixelBufferBytes(source.width, source.height) ?: return null
            val input = if (source.config == Bitmap.Config.ARGB_8888 && source.isPremultiplied) {
                source
            } else {
                runCatching { source.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull() ?: return null
            }
            val buffer = scratch(bufferBytes)
            val applied = runCatching {
                input.copyPixelsToBuffer(buffer)
                EffectCraftNative.nativeProcessImage(
                    buffer, source.width, source.height, layerWidth.toDouble(), layerHeight.toDouble(), stackJson(nativeEffects, time),
                    layerTime.toDouble(), frameRate.toDouble(), adjustment
                )
            }.getOrDefault(-1)
            if (input !== source && !input.isRecycled) input.recycle()
            if (applied > 0) {
                buffer.rewind()
                val nativeOutput = runCatching { Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888) }.getOrNull()
                    ?: return null
                runCatching { nativeOutput.copyPixelsFromBuffer(buffer) }.onFailure {
                    nativeOutput.recycle()
                    return null
                }
                current = nativeOutput
                ownsCurrent = true
            } else if (raster.isEmpty() && temporal.isEmpty()) {
                return null
            }
        } else if (nativeEffects.isNotEmpty() && raster.isEmpty() && temporal.isEmpty()) {
            return null
        }

        val rasterOutput = KineticCustomEffects.raster(current, raster, time, frameRate)
        if (rasterOutput != null) {
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = rasterOutput
            ownsCurrent = true
        }
        val temporalOutput = KineticCustomEffects.temporal(current, temporal, time, frameRate, historyScope)
        if (temporalOutput != null) {
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = temporalOutput
            ownsCurrent = true
        }
        if (!ownsCurrent) return null
        if (key != null) rememberEffect(key, current)
        return current
    }

    /** An effected frame plus the room its effects took outside the layer, in layer units. */
    class Effected(val bitmap: Bitmap, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val grown: Boolean get() = left > 0f || top > 0f || right > 0f || bottom > 0f
    }

    /**
     * Like [processBitmap] but keeps everything the effects painted beyond the clip, shape or text
     * bounds. [layerWidth]/[layerHeight] are the layer's logical size, used to express the margins
     * in layer units so callers can enlarge the drawn quad.
     */
    fun processBitmapGrown(
        source: Bitmap, effects: List<EffectInstance>, time: Float, layerTime: Float, frameRate: Float,
        layerWidth: Float, layerHeight: Float, maxPixels: Int, adjustment: Boolean = false,
        cacheResult: Boolean = true, historyScope: String = ""
    ): Effected? {
        val nativeEffects = pictureEffects(effects)
        val raster = rasterEffects(effects)
        val temporal = temporalEffects(effects)
        if (nativeEffects.isEmpty() && raster.isEmpty() && temporal.isEmpty()) return null
        if (source.isRecycled) return null
        if (raster.isEmpty() && temporal.isEmpty()) {
            GpuEffects.process(source, nativeEffects, time, layerWidth, layerHeight, maxPixels, adjustment, layerTime)?.let { return it }
        }
        // Glow is ours and the rest may be native: run them in order, carrying the margins along.
        if (raster.isEmpty() && temporal.isEmpty() && nativeEffects.size > 1 &&
            nativeEffects.any { it.effectId == GLOW || !it.texts[TextureLayers.PARAM].isNullOrEmpty() } && !nativeEffects.all { it.effectId == GLOW }) {
            var image = source
            var width = layerWidth
            var height = layerHeight
            val margin = FloatArray(4)
            for (effect in nativeEffects) {
                val step = processBitmapGrown(image, listOf(effect), time, layerTime, frameRate, width, height,
                    maxPixels, adjustment, false, historyScope) ?: continue
                if (image !== source) image.recycle()
                image = step.bitmap
                margin[0] += step.left; margin[1] += step.top; margin[2] += step.right; margin[3] += step.bottom
                width += step.left + step.right
                height += step.top + step.bottom
            }
            return if (image === source) null else Effected(image, margin[0], margin[1], margin[2], margin[3])
        }
        if ((nativeEffects.isNotEmpty() && (raster.isNotEmpty() || temporal.isNotEmpty())) ||
            (raster.isNotEmpty() && temporal.isNotEmpty())) {
            val ordered = processOrderedMixed(source, effects, time, layerTime, frameRate, layerWidth, layerHeight, historyScope)
                ?: return null
            return Effected(ordered, 0f, 0f, 0f, 0f)
        }
        val canCache = cacheResult && raster.isEmpty() && temporal.isEmpty()
        val key = if (canCache && nativeEffects.isNotEmpty() && EffectCraftNative.available)
            effectCacheKey(source, nativeEffects, time, layerTime, frameRate, layerWidth, layerHeight, "grown:$adjustment:$maxPixels")
        else null
        if (key != null) cachedEffect(key)?.let { cached ->
            val copy = runCatching { cached.bitmap.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
            if (copy != null) return Effected(copy, cached.left, cached.top, cached.right, cached.bottom)
        }

        var current: Bitmap = source
        var ownsCurrent = false
        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        if (nativeEffects.isNotEmpty() && EffectCraftNative.available) {
            val nativeResult = runCatching {
                val w = source.width
                val h = source.height
                val inputBytes = pixelBufferBytes(w, h) ?: return@runCatching null
                val input = scratch(inputBytes)
                val copy = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
                copy.copyPixelsToBuffer(input)
                if (copy !== source) copy.recycle()
                val info = IntArray(6)
                val count = EffectCraftNative.nativeProcessImageGrow(
                    input, w, h, layerWidth.toDouble(), layerHeight.toDouble(), stackJson(nativeEffects, time),
                    layerTime.toDouble(), frameRate.toDouble(), adjustment, maxPixels, info
                )
                if (count <= 0) return@runCatching null
                val ow = info[0]
                val oh = info[1]
                val outputBytes = pixelBufferBytes(ow, oh) ?: return@runCatching null
                val out = scratch(outputBytes)
                if (EffectCraftNative.nativeTakeGrown(out) != outputBytes) return@runCatching null
                out.rewind()
                val bitmap = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(out)
                val sx = layerWidth / w
                val sy = layerHeight / h
                Effected(bitmap, info[2] * sx, info[3] * sy, info[4] * sx, info[5] * sy)
            }.getOrNull()
            if (nativeResult != null) {
                current = nativeResult.bitmap
                ownsCurrent = true
                left = nativeResult.left; top = nativeResult.top
                right = nativeResult.right; bottom = nativeResult.bottom
            } else if (raster.isEmpty() && temporal.isEmpty()) {
                return null
            }
        } else if (nativeEffects.isNotEmpty() && raster.isEmpty() && temporal.isEmpty()) {
            return null
        }

        val rasterOutput = KineticCustomEffects.raster(current, raster, time, frameRate)
        if (rasterOutput != null) {
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = rasterOutput
            ownsCurrent = true
        }
        val temporalOutput = KineticCustomEffects.temporal(current, temporal, time, frameRate, historyScope)
        if (temporalOutput != null) {
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = temporalOutput
            ownsCurrent = true
        }
        if (!ownsCurrent) return null
        if (key != null) rememberEffect(key, current, left, top, right, bottom)
        return Effected(current, left, top, right, bottom)
    }

    /**
     * Applies the audio effects of [stack] to interleaved stereo [samples] that start at
     * [startSeconds] on the layer. Returns true when the block was changed.
     */
    fun processAudio(samples: FloatArray, rate: Int, startSeconds: Double, stack: List<EffectInstance>, time: Float): Boolean {
        val active = audioEffects(stack)
        if (active.isEmpty() || !EffectCraftNative.available) return false
        return runCatching {
            EffectCraftNative.nativeProcessAudio(samples, rate, startSeconds, stackJson(active, time)) > 0
        }.getOrDefault(false)
    }

    fun audioPreroll(stack: List<EffectInstance>, time: Float): Double {
        val active = audioEffects(stack)
        if (active.isEmpty() || !EffectCraftNative.available) return 0.0
        return runCatching { EffectCraftNative.nativeAudioPreroll(stackJson(active, time)) }.getOrDefault(0.0)
    }
}

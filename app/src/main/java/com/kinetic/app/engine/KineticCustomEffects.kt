package com.kinetic.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.kinetic.app.model.EffectInstance
import java.util.LinkedHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Kinetic-owned raster and temporal effects. Temporal state is keyed per layer/effect and is
 * deliberately reset on a seek or a non-consecutive frame, matching feedback effect semantics.
 */
internal object KineticCustomEffects {
    private data class FeedbackState(val bitmap: Bitmap, val frame: Int, val steps: Int)
    private val historyLock = Any()
    private val history = LinkedHashMap<String, FeedbackState>(16, 0.75f, true)
    private const val MAX_HISTORY_LAYERS = 12
    private const val MAX_HISTORY_BYTES = 64L * 1024L * 1024L
    private var historyBytes = 0L

    fun clearHistory() = synchronized(historyLock) {
        history.values.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        history.clear()
        historyBytes = 0L
    }

    fun raster(
        source: Bitmap,
        effects: List<EffectInstance>,
        time: Float,
        frameRate: Float
    ): Bitmap? {
        var current: Bitmap? = null
        for (effect in effects) {
            val base = current ?: source
            val next = when (effect.effectId) {
                "kinetic.raster.psykoblobs" -> psykoBlobs(base, effect, time)
                "kinetic.raster.blur_mocurves" -> blurMoCurves(base, effect, time, frameRate)
                else -> null
            } ?: continue
            if (current != null && current !== source && !current.isRecycled) current.recycle()
            current = next
        }
        return current
    }

    fun temporal(
        source: Bitmap,
        effects: List<EffectInstance>,
        time: Float,
        frameRate: Float,
        historyScope: String
    ): Bitmap? {
        var current: Bitmap? = null
        for (effect in effects) {
            val base = current ?: source
            val next = feedback(base, effect, time, frameRate, historyScope) ?: continue
            if (current != null && current !== source && !current.isRecycled) current.recycle()
            current = next
        }
        return current
    }

    private fun value(effect: EffectInstance, key: String, time: Float, default: Float) =
        effect.parameterAt(key, time, default)

    private fun psykoBlobs(source: Bitmap, effect: EffectInstance, time: Float): Bitmap? {
        if (source.isRecycled) return null
        val w = source.width
        val h = source.height
        val count = w.toLong() * h.toLong()
        if (count <= 0 || count > 4_000_000) return null
        val input = IntArray(count.toInt())
        val output = IntArray(count.toInt())
        source.getPixels(input, 0, w, 0, 0, w, h)
        val frequency = value(effect, "noise_freq", time, 4f).coerceAtLeast(0.01f)
        val relativeX = value(effect, "noise_freq_rel_x", time, 1f).coerceAtLeast(0.01f)
        val octaves = value(effect, "noise_octaves", time, 1f).toInt().coerceIn(1, 10)
        val seed = value(effect, "noise_seed", time, 0.23f) + effect.seed * 0.001f
        val freqColors = value(effect, "freq_colors", time, 4f).coerceAtLeast(0f)
        val phase = value(effect, "phase_speed", time, 1f) * time
        val brightness = value(effect, "brightness", time, 1f).coerceAtLeast(0f)
        val offset = value(effect, "offset", time, 0f)
        val saturation = value(effect, "saturation", time, 1f).coerceAtLeast(0f)
        val scaleBySource = value(effect, "scale_by_source", time, 0f).coerceIn(0f, 1f)
        val sourceAmp = value(effect, "scale_by_src_amp", time, 1f).coerceAtLeast(0f)
        val mix = value(effect, "mix_with_source", time, 0f).coerceIn(0f, 1f)
        val cr = value(effect, "color.r", time, 1f).coerceIn(0f, 1f)
        val cg = value(effect, "color.g", time, 1f).coerceIn(0f, 1f)
        val cb = value(effect, "color.b", time, 1f).coerceIn(0f, 1f)
        val ca = value(effect, "color.a", time, 1f).coerceIn(0f, 1f)
        val twoPi = (2.0 * PI).toFloat()
        val totalAmplitude = (0 until octaves).sumOf { 1.0 / (1 shl it) }.toFloat()
        for (y in 0 until h) {
            val ny = y.toFloat() / h
            for (x in 0 until w) {
                val nx = x.toFloat() / w
                var noise = 0f
                for (octave in 0 until octaves) {
                    val f = frequency * (1 shl octave)
                    val a = 1f / (1 shl octave)
                    noise += sin((nx * f + seed) * twoPi + phase) *
                        cos((ny * f * relativeX - seed * 0.73f) * twoPi - phase * 0.61f) * a
                }
                noise /= totalAmplitude.coerceAtLeast(0.0001f)
                val edgeWidth = (value(effect, "source_blur", time, 0.088f) * 2f).coerceAtLeast(0.02f)
                val blob = ((noise + edgeWidth) / (2f * edgeWidth)).coerceIn(0f, 1f)
                val sourcePixel = input[y * w + x]
                val alpha = (Color.alpha(sourcePixel) * ca).toInt().coerceIn(0, 255)
                val sr = Color.red(sourcePixel) / 255f
                val sg = Color.green(sourcePixel) / 255f
                val sb = Color.blue(sourcePixel) / 255f
                val luma = (sr * 0.2126f + sg * 0.7152f + sb * 0.0722f) * value(effect, "source_scale", time, 1f)
                val colorPhase = blob * freqColors * twoPi + phase
                var rr = (0.5f + 0.5f * sin(colorPhase)) * cr
                var gg = (0.5f + 0.5f * sin(colorPhase * 1.07f + 2.1f)) * cg
                var bb = (0.5f + 0.5f * sin(colorPhase * 1.13f + 4.2f)) * cb
                val gray = (rr * 0.2126f + gg * 0.7152f + bb * 0.0722f)
                rr = gray + (rr - gray) * saturation
                gg = gray + (gg - gray) * saturation
                bb = gray + (bb - gray) * saturation
                val sourceFactor = (1f - scaleBySource) + min(1f, luma * sourceAmp) * scaleBySource
                val factor = ((blob + offset) * brightness * sourceFactor).coerceAtLeast(0f)
                rr = (rr * factor).coerceIn(0f, 1f)
                gg = (gg * factor).coerceIn(0f, 1f)
                bb = (bb * factor).coerceIn(0f, 1f)
                rr = rr * (1f - mix) + sr * mix
                gg = gg * (1f - mix) + sg * mix
                bb = bb * (1f - mix) + sb * mix
                output[y * w + x] = Color.argb(alpha, (rr * 255f).toInt(), (gg * 255f).toInt(), (bb * 255f).toInt())
            }
        }
        return runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(output, 0, w, 0, 0, w, h) } }.getOrNull()
    }

    private fun blurMoCurves(source: Bitmap, effect: EffectInstance, time: Float, frameRate: Float): Bitmap? {
        if (source.isRecycled) return null
        val w = source.width
        val h = source.height
        val samples = value(effect, "samples", time, 8f).toInt().coerceIn(2, 24)
        val shutter = value(effect, "shutter", time, 180f).coerceIn(0f, 360f)
        val currentZ = value(effect, "z_dist", time, 1f).coerceAtLeast(0.001f)
        val currentRotate = value(effect, "rotate", time, 0f)
        val currentX = value(effect, "shift_x", time, 0f)
        val currentY = value(effect, "shift_y", time, 0f)
        val centerX = w / 2f + value(effect, "center_x", time, 0f) * w / 1920f
        val centerY = h / 2f + value(effect, "center_y", time, 0f) * h / 1080f
        val blurOnly = value(effect, "mode", time, 0f) >= 0.5f
        val frameSpan = shutter / 360f / frameRate.coerceAtLeast(1f)
        val output = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(output)
        val matrix = Matrix()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
            alpha = (255f / samples).toInt().coerceAtLeast(1)
        }
        for (i in 0 until samples) {
            val offset = (i.toFloat() / (samples - 1) - 0.5f) * frameSpan
            val sampleTime = time + offset
            var z = value(effect, "z_dist", sampleTime, 1f).coerceAtLeast(0.001f)
            var rotate = value(effect, "rotate", sampleTime, 0f)
            var shiftX = value(effect, "shift_x", sampleTime, 0f)
            var shiftY = value(effect, "shift_y", sampleTime, 0f)
            if (blurOnly) {
                z = (z / currentZ).coerceAtLeast(0.001f)
                rotate -= currentRotate
                shiftX -= currentX
                shiftY -= currentY
            }
            val scale = 1f / z
            matrix.reset()
            matrix.postTranslate(-centerX, -centerY)
            matrix.postScale(scale, scale)
            matrix.postRotate(rotate)
            matrix.postTranslate(centerX + shiftX * w / 1920f, centerY + shiftY * h / 1080f)
            canvas.drawBitmap(source, matrix, paint)
        }
        paint.xfermode = null
        return output
    }

    private fun feedback(
        source: Bitmap,
        effect: EffectInstance,
        time: Float,
        frameRate: Float,
        historyScope: String
    ): Bitmap? {
        if (source.isRecycled) return null
        val w = source.width
        val h = source.height
        val frame = (time * frameRate.coerceAtLeast(1f)).roundToInt()
        val key = "$historyScope:${effect.id}:${w}x$h"
        val previous = synchronized(historyLock) {
            val state = history[key]
            when {
                state == null || state.bitmap.isRecycled -> null
                frame == state.frame -> return runCatching { state.bitmap.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
                frame == state.frame + 1 && state.steps < value(effect, "max_steps", time, 15f).toInt() ->
                    runCatching { state.bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                else -> null
            }
        }
        val currentPixels = IntArray(w * h)
        source.getPixels(currentPixels, 0, w, 0, 0, w, h)
        val previousPixels = previous?.let { IntArray(w * h).also { p -> it.getPixels(p, 0, w, 0, 0, w, h) } }
        val outputPixels = IntArray(w * h)
        val bubble = effect.effectId == "kinetic.temporal.feedback_bubble"
        val brightness = value(effect, "prev_brightness", time, 0.8f).coerceAtLeast(0f)
        val combine = value(effect, "combine_new", time, 0f).toInt().coerceIn(0, 4)
        val amount = value(effect, "bubble_amount", time, 0.05f) * min(w, h)
        val frequency = value(effect, "bubble_freq", time, 16f).coerceAtLeast(0.01f)
        val relX = value(effect, "bubble_freq_rel_x", time, 1f).coerceAtLeast(0.01f)
        val shiftX = value(effect, "bubble_shift_x", time, 0f) + value(effect, "bubble_speed_x", time, 0f) * time
        val shiftY = value(effect, "bubble_shift_y", time, 0f) + value(effect, "bubble_speed_y", time, 0.07f) * time
        val phase = effect.seed * 0.173f
        val bubbleOctaves = value(effect, "bubble_octaves", time, 1f).toInt().coerceIn(1, 10)
        val bubbleSeed = value(effect, "bubble_seed", time, 0.123f)
        val centerX = w / 2f
        val centerY = h / 2f
        val zDist = value(effect, "z_dist", time, 0.95f).coerceAtLeast(0.001f)
        val rotateDefault = if (bubble) 0f else 3f
        val rotate = Math.toRadians(value(effect, "rotate", time, rotateDefault).toDouble()).toFloat()
        val rotateCos = cos(-rotate)
        val rotateSin = sin(-rotate)
        val feedbackShiftX = value(effect, "shift_x", time, 0f)
        val feedbackShiftY = value(effect, "shift_y", time, 0f)
        val hueShift = value(effect, "prev_hue_shift", time, 0f)
        val prevColorR = value(effect, "prev_color.r", time, 1f).coerceAtLeast(0f)
        val prevColorG = value(effect, "prev_color.g", time, 1f).coerceAtLeast(0f)
        val prevColorB = value(effect, "prev_color.b", time, 1f).coerceAtLeast(0f)
        val prevColorA = value(effect, "prev_color.a", time, 1f).coerceAtLeast(0f)
        val newColorR = value(effect, "new_color.r", time, 1f).coerceAtLeast(0f)
        val newColorG = value(effect, "new_color.g", time, 1f).coerceAtLeast(0f)
        val newColorB = value(effect, "new_color.b", time, 1f).coerceAtLeast(0f)
        val newColorA = value(effect, "new_color.a", time, 1f).coerceAtLeast(0f)
        val newOpacity = value(effect, "new_opacity", time, 1f).coerceAtLeast(0f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val index = y * w + x
                val now = currentPixels[index]
                if (previousPixels == null) {
                    outputPixels[index] = now
                    continue
                }
                val dx = x - centerX - feedbackShiftX
                val dy = y - centerY - feedbackShiftY
                var px = (centerX + (rotateCos * dx - rotateSin * dy) / zDist).toInt()
                var py = (centerY + (rotateSin * dx + rotateCos * dy) / zDist).toInt()
                if (bubble) {
                    val nx = x.toFloat() / w
                    val ny = y.toFloat() / h
                    var warpX = 0f
                    var warpY = 0f
                    for (octave in 0 until bubbleOctaves) {
                        val octaveScale = (1 shl octave).toFloat()
                        val octaveAmp = 1f / octaveScale
                        warpX += sin((ny * frequency * octaveScale * 2f * PI.toFloat() * relX) + shiftX + phase + bubbleSeed * octave) * octaveAmp
                        warpY += cos((nx * frequency * octaveScale * 2f * PI.toFloat()) + shiftY - phase - bubbleSeed * octave) * octaveAmp
                    }
                    px += (warpX * amount).toInt()
                    py += (warpY * amount).toInt()
                }
                px = px.coerceIn(0, w - 1)
                py = py.coerceIn(0, h - 1)
                val old = previousPixels[py * w + px]
                val oldAlpha = (Color.alpha(old) * brightness * prevColorA).toInt().coerceIn(0, 255)
                var pr = (Color.red(old) * brightness * prevColorR).toInt().coerceIn(0, 255)
                var pg = (Color.green(old) * brightness * prevColorG).toInt().coerceIn(0, 255)
                var pb = (Color.blue(old) * brightness * prevColorB).toInt().coerceIn(0, 255)
                if (hueShift != 0f) {
                    val hsv = FloatArray(3)
                    Color.colorToHSV(Color.rgb(pr, pg, pb), hsv)
                    hsv[0] = (hsv[0] + hueShift) % 360f
                    val shifted = Color.HSVToColor(hsv)
                    pr = Color.red(shifted); pg = Color.green(shifted); pb = Color.blue(shifted)
                }
                val newAlpha = (Color.alpha(now) * newOpacity * newColorA).toInt().coerceIn(0, 255)
                val nr = (Color.red(now) * newColorR * newOpacity).toInt().coerceIn(0, 255)
                val ng = (Color.green(now) * newColorG * newOpacity).toInt().coerceIn(0, 255)
                val nb = (Color.blue(now) * newColorB * newOpacity).toInt().coerceIn(0, 255)
                fun blend(a: Int, b: Int): Int = when (combine) {
                    1 -> max(a, b)
                    2 -> 255 - ((255 - a) * (255 - b) / 255)
                    3 -> (a + b).coerceAtMost(255)
                    4 -> (a + b * (255 - newAlpha) / 255).coerceIn(0, 255)
                    5 -> (b + a * (255 - oldAlpha) / 255).coerceIn(0, 255)
                    6 -> min(a, b)
                    else -> (a * (1f - brightness.coerceIn(0f, 1f)) + b * brightness.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
                }
                outputPixels[index] = Color.argb(max(newAlpha, oldAlpha),
                    blend(nr, pr), blend(ng, pg), blend(nb, pb))
            }
        }
        previous?.takeIf { !it.isRecycled }?.recycle()
        val output = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(outputPixels, 0, w, 0, 0, w, h) } }.getOrNull()
            ?: return null
        val snapshot = runCatching { output.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (snapshot != null) synchronized(historyLock) {
            val old = history.remove(key)
            if (old != null) {
                historyBytes -= old.bitmap.allocationByteCount.toLong()
                if (!old.bitmap.isRecycled) old.bitmap.recycle()
            }
            history[key] = FeedbackState(snapshot, frame, if (old != null && frame == old.frame + 1) old.steps + 1 else 1)
            historyBytes += snapshot.allocationByteCount.toLong()
            while (history.size > MAX_HISTORY_LAYERS || historyBytes > MAX_HISTORY_BYTES) {
                val iterator = history.entries.iterator()
                if (!iterator.hasNext()) break
                val evicted = iterator.next().value
                iterator.remove()
                historyBytes -= evicted.bitmap.allocationByteCount.toLong()
                if (!evicted.bitmap.isRecycled) evicted.bitmap.recycle()
            }
        }
        return output
    }
}

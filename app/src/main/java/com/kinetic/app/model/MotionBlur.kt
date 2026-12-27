package com.kinetic.app.model

import com.kinetic.app.engine.EffectStackRunner
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

object MotionBlur {
    const val PREVIEW_MAX_SAMPLES = 24
    const val EXPORT_MAX_SAMPLES = 24
    /** Export takes one sample per this many pixels of travel. */
    const val EXPORT_PX_PER_STEP = 2f
    private const val STILL_TRAVEL_PX = 0.2f
    private const val EFFECT_MIN_SAMPLES = 4

    fun exposure(shutterAngle: Float, fps: Int): Float =
        shutterAngle.coerceIn(0f, 360f) / 360f / fps.coerceAtLeast(1)

    fun effectsAnimated(layer: Layer): Boolean =
        EffectStackRunner.pictureEffects(layer.effectStack).any { effect ->
            effect.parameterKeys.values.any { it.size > 1 }
        }

    private fun cornersAt(layer: Layer, t: Float, byId: Map<String, Layer>, out: FloatArray) {
        out[0] = 0f; out[1] = 0f
        out[2] = layer.width; out[3] = 0f
        out[4] = layer.width; out[5] = layer.height
        out[6] = 0f; out[7] = layer.height
        layerMatrix(layer, t, byId).mapPoints(out)
    }

    const val EFFECT_STEPS = 4
    private const val SUBDIVISIONS = 6

    fun effectBucket(index: Int, count: Int, steps: Int = EFFECT_STEPS): Int =
        (index * steps / count.coerceAtLeast(1)).coerceIn(0, steps - 1)

    fun effectSampleIndex(bucket: Int, count: Int, steps: Int = EFFECT_STEPS): Int =
        (((bucket * 2 + 1) * count) / (2 * steps)).coerceIn(0, (count - 1).coerceAtLeast(0))

    /**
     * How many times animated effects must be re-run across one exposure. A parameter that holds
     * still needs one run; one that sweeps its range inside a single frame needs all of them.
     */
    fun effectSteps(layer: Layer, from: Float, to: Float): Int {
        var change = 0f
        for (effect in EffectStackRunner.pictureEffects(layer.effectStack)) {
            for ((key, keys) in effect.parameterKeys) {
                if (keys.size < 2) continue
                val range = keys.maxOf { it.v } - keys.minOf { it.v }
                if (range <= 0f) continue
                val values = floatArrayOf(
                    effect.parameterAt(key, from), effect.parameterAt(key, (from + to) / 2f), effect.parameterAt(key, to)
                )
                change = max(change, (values.max() - values.min()) / range)
            }
        }
        return if (change <= 0.001f) 1 else ceil(change * 16f).toInt().coerceIn(2, EFFECT_STEPS)
    }

    private fun peakStep(layer: Layer, t0: Float, t1: Float, byId: Map<String, Layer>): Float {
        var prev = FloatArray(8)
        var cur = FloatArray(8)
        cornersAt(layer, t0, byId, prev)
        var best = 0f
        for (k in 1..SUBDIVISIONS) {
            cornersAt(layer, t0 + (t1 - t0) * k / SUBDIVISIONS, byId, cur)
            for (i in 0 until 4) {
                val dx = cur[i * 2] - prev[i * 2]
                val dy = cur[i * 2 + 1] - prev[i * 2 + 1]
                val d = sqrt(dx * dx + dy * dy)
                if (d.isFinite()) best = max(best, d)
            }
            val swap = prev
            prev = cur
            cur = swap
        }
        return best * SUBDIVISIONS
    }

    fun sampleTimes(
        layer: Layer,
        time: Float,
        shutterAngle: Float,
        fps: Int,
        byId: Map<String, Layer>,
        maxSamples: Int,
        pxPerStep: Float = 1.0f
    ): FloatArray {
        val exposure = exposure(shutterAngle, fps)
        if (!layer.motionBlur || exposure <= 0f) return floatArrayOf(time)
        val lo = layer.start
        val hi = (layer.end - 0.0001f).coerceAtLeast(lo)
        val half = exposure * 0.5f
        val t0 = (time - half).coerceIn(lo, hi)
        val t1 = (time + half).coerceIn(lo, hi)
        val moved = peakStep(layer, t0, t1, byId)
        var count = if (moved < STILL_TRAVEL_PX) 1 else ceil(moved / pxPerStep).toInt() + 1
        if (effectsAnimated(layer)) count = max(count, EFFECT_MIN_SAMPLES)
        count = count.coerceIn(1, maxSamples.coerceAtLeast(1))
        if (count == 1) return floatArrayOf(time)
        return FloatArray(count) { index ->
            (time + ((index + 0.5f) / count - 0.5f) * exposure).coerceIn(lo, hi)
        }
    }

    fun sampleAlpha(opacity: Float, index: Int, count: Int): Float {
        val target = opacity.coerceIn(0f, 1f)
        if (count <= 1) return target
        val remaining = (count - 1 - index).coerceAtLeast(0)
        val denominator = (count - remaining * target).coerceAtLeast(0.0001f)
        return (target / denominator).coerceIn(0f, 1f)
    }
}

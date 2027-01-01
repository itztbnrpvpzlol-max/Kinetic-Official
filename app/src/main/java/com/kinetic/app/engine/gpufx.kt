package com.kinetic.app.engine

import kotlin.math.*

internal class FxIn(
    val v: (String) -> Float, val col: (String) -> FloatArray, val pt: (String) -> Pair<Float, Float>,
    val scale: Float, val lw: Float, val lh: Float, val time: Float, val seed: Int, val texture: TextureLayers.Picked?
)

internal interface FxHost {
    fun shade(body: String, w: Int, h: Int, u: FloatArray, s: IntArray, vararg t: GpuEffects.Tex): GpuEffects.Tex
    fun blur(input: GpuEffects.Tex, sx: Float, sy: Float, repeat: Boolean): GpuEffects.Tex
    fun boxed(input: GpuEffects.Tex, radius: Float, x: Boolean, y: Boolean, repeat: Boolean): GpuEffects.Tex
    fun fit(input: GpuEffects.Tex, w: Int, h: Int): GpuEffects.Tex
    fun image(picked: TextureLayers.Picked): GpuEffects.Tex
    fun previous(key: Int, input: GpuEffects.Tex, time: Float): Pair<GpuEffects.Tex, Float>?
}

internal class FxOp(val pad: Float, val run: FxHost.(GpuEffects.Tex, Int) -> GpuEffects.Tex)

internal object GpuFx {
    val IDS = setOf("ec.blur.bilateral", "ec.blur.smart", "ec.blur.compound", "ec.blur.cameralens", "ec.blur.ccvector",
        "ec.blur.reduceflicker", "ec.blur.cccross", "ec.blur.camerashakedeblur", "ec.noise.median", "ec.noise.medianlegacy",
        "ec.noise.dustscratches", "ec.noise.removegrain", "ec.noise.noise", "ec.noise.addgrain", "ec.noise.matchgrain",
        "ec.noise.noisealpha", "ec.noise.noisehls", "ec.noise.noisehlsauto", "ec.stylize.cartoon", "ec.stylize.roughenedges",
        "ec.stylize.scatter", "ec.stylize.strobe", "ec.stylize.texturize", "ec.stylize.brushstrokes", "ec.stylize.cckaleida",
        "ec.stylize.ccrepetile", "ec.stylize.motiontile", "ec.stylize.ccblockload", "ec.stylize.ccburnfilm",
        "ec.stylize.ccglass", "ec.stylize.cchextile", "ec.stylize.ccmrsmoothie", "ec.stylize.ccplastic")

    private const val TAU = 6.2831855f
    private val same = FxOp(0f) { t, _ -> t }
    private val none = IntArray(4)
    private fun f(vararg x: Float) = x
    private fun i(a: Int, b: Int = 0, c: Int = 0, d: Int = 0) = intArrayOf(a, b, c, d)
    private fun flag(x: Float) = x >= 0.5f
    private fun num(b: Boolean) = if (b) 1f else 0f

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = (x * 0x8da6b343.toInt()) xor (y * 0xd8163841.toInt()) xor (seed * 0xcb1ab31f.toInt())
        h = h xor (h ushr 13)
        h *= 0x5bd1e995
        h = h xor (h ushr 15)
        return (h and 0x00ffffff) / 16777216f
    }

    private fun op(pad: Float = 0f, run: FxHost.(GpuEffects.Tex, Int) -> GpuEffects.Tex) = FxOp(pad, run)

    private fun simple(body: String, u: FloatArray, s: IntArray = none) = op { t, _ -> shade(body, t.w, t.h, u, s, t) }

    fun parse(id: String, p: FxIn): FxOp? {
        if (id !in IDS) return GpuFx2.parse(id, p)
        val v = p.v
        val scale = p.scale
        return when (id) {
            "ec.blur.camerashakedeblur" -> GpuFx3.deblur(p)
            "ec.stylize.texturize" -> GpuFx3.texturize(p)
            "ec.noise.matchgrain" -> grainAdd(p, if (v("viewingMode").roundToInt() == 0) 0 else 2)
            "ec.blur.bilateral" -> {
                val r = v("radius") * scale
                if (r < 0.5f) same else simple(EDGE, f(r, v("threshold") / 100f, 0f, num(!flag(v("colorize")))))
            }
            "ec.blur.smart" -> {
                val r = v("radius") * scale
                val thr = v("threshold") / 100f
                val mode = v("mode").roundToInt()
                op { t, _ ->
                    val soft = if (r >= 0.5f) shade(EDGE, t.w, t.h, f(r, thr, 1f, 0f), none, t) else t
                    if (mode == 0) soft else shade(SMARTEDGE, t.w, t.h, f(max(thr, 0.01f) * 0.5f, mode.toFloat(), 0f, 0f), none, soft)
                }
            }
            "ec.blur.compound" -> {
                val most = max(v("maximumBlur"), 0f) * 0.5f * scale
                val invert = num(flag(v("invertBlur")))
                if (most < 0.05f) same else op(ceil(most * 3f) + 1f) { t, _ ->
                    var out = t
                    for (k in 1..4) {
                        val sigma = most * k / 4f
                        val level = fit(blur(t, sigma, sigma, false), t.w, t.h)
                        out = shade(COMPOUND, t.w, t.h, f((k - 1).toFloat(), invert, 0f, 0f), none, out, level, t)
                    }
                    out
                }
            }
            "ec.blur.cccross" -> {
                val rx = (max(v("radiusX"), 0f) * scale).roundToInt()
                val ry = (max(v("radiusY"), 0f) * scale).roundToInt()
                val mode = v("transferMode").roundToInt().toFloat()
                if (rx == 0 && ry == 0) same else op(max(rx, ry) * 3f + 1f) { t, _ ->
                    val across = fit(boxed(t, rx.toFloat(), true, false, false), t.w, t.h)
                    val down = fit(boxed(t, ry.toFloat(), false, true, false), t.w, t.h)
                    shade(CROSS, t.w, t.h, f(mode, 0f, 0f, 0f), none, across, down)
                }
            }
            "ec.blur.reduceflicker" -> {
                val s = max(v("softness"), 0f) * scale
                if (s < 0.05f) same else op { t, _ -> fit(blur(t, 0f, s, true), t.w, t.h) }
            }
            "ec.blur.ccvector" -> {
                val amount = max(v("amount"), 0f) * scale
                val kind = v("type").roundToInt().toFloat()
                val off = v("angleOffset") * TAU / 360f
                val soft = max(v("mapSoftness"), 0f) * 0.5f * scale
                if (amount < 0.5f) same else op { t, _ ->
                    var map = shade(LUMAMAP, t.w, t.h, f(0f, 0f, 0f, 0f), none, t)
                    if (soft > 0.05f) map = fit(blur(map, soft, soft, true), t.w, t.h)
                    shade(VECTOR, t.w, t.h, f(amount, kind, off, 0f), none, t, map)
                }
            }
            "ec.blur.cameralens" -> lens(p)
            "ec.noise.median", "ec.noise.medianlegacy", "ec.noise.dustscratches" -> {
                val r = (v("radius") * scale).roundToInt()
                val legacy = id == "ec.noise.medianlegacy"
                val dust = id == "ec.noise.dustscratches"
                val alpha = flag(v(if (legacy) "operateOnAlphaChannel" else "operateOnAlpha"))
                val thr = if (dust) v("threshold") / 255f else -1f
                if (r <= 0) same else op { t, _ ->
                    var factor = 1
                    while (r / factor > 5) factor *= 2
                    var src = if (legacy && !alpha) shade(STRAIGHT, t.w, t.h, f(0f, 0f, 0f, 0f), none, t) else t
                    if (factor > 1) src = fit(src, max(t.w / factor, 1), max(t.h / factor, 1))
                    var mid = shade(MEDIAN, src.w, src.h, f(max(r / factor, 1).toFloat(), 0f, 0f, 0f), none, src)
                    mid = fit(mid, t.w, t.h)
                    val mode = if (legacy) { if (alpha) 2f else 1f } else { if (alpha) 2f else 0f }
                    shade(MEDIANOUT, t.w, t.h, f(mode, thr, 0f, 0f), none, t, mid)
                }
            }
            "ec.noise.removegrain" -> grainRemove(p)
            "ec.noise.addgrain" -> grainAdd(p, v("viewingMode").roundToInt())
            "ec.noise.noise" -> {
                val amount = v("amount") / 100f
                if (amount == 0f) same else simple(NOISE, f(amount, num(flag(v("color"))), num(flag(v("clip"))), 0f),
                    i((p.time * 1000f).toLong().coerceAtLeast(0L).toInt() xor p.seed))
            }
            "ec.noise.noisealpha" -> {
                val k = v("amount") / 100f
                val kind = v("noise").roundToInt()
                val phase = v("noisePhase") / 360f + if (kind >= 2) p.time else 0f
                val cycle = if (flag(v("noiseOptions/cycleNoise"))) max(v("noiseOptions/cycle").roundToInt(), 1) else 0
                if (k <= 0f) same else simple(NOISEALPHA,
                    f(k, kind.toFloat(), v("originalAlpha").roundToInt().toFloat(), v("overflow").roundToInt().toFloat(),
                        if (kind >= 2) phase else floor(phase), cycle.toFloat(), 0f, 0f),
                    i(v("randomSeed").toInt() xor (p.seed * 0x2f1)))
            }
            "ec.noise.noisehls", "ec.noise.noisehlsauto" -> {
                val hue = v("hue") / 100f
                val light = v("lightness") / 100f
                val sat = v("saturation") / 100f
                val phase = if (id == "ec.noise.noisehls") v("noisePhase") / 360f else p.time * v("noiseAnimationSpeed")
                if (hue == 0f && light == 0f && sat == 0f) same else simple(NOISEHLS,
                    f(hue, light, sat, v("noise").roundToInt().toFloat(), max(v("grainSize") * scale, 0.1f), phase, 0f, 0f),
                    i(p.seed * 0x51f3))
            }
            "ec.stylize.cartoon" -> cartoon(p)
            "ec.stylize.roughenedges" -> rough(p)
            "ec.stylize.scatter" -> {
                val amount = v("amount") * scale
                val every = flag(v("randomizeEveryFrame"))
                val seed = if (every) p.seed xor ((p.time * 1000f).toLong().coerceAtLeast(0L).toInt() * 0x9e3779b9.toInt()) else p.seed
                if (amount <= 0f) same else simple(SCATTER, f(amount, v("grain").roundToInt().toFloat(), 0f, 0f), i(seed))
            }
            "ec.stylize.strobe" -> {
                val period = v("strobePeriod")
                if (period <= 0f) return same
                val k = floor(p.time / period)
                val chance = v("randomStrobeProbability") / 100f
                val on = p.time - k * period < v("strobeDuration") || (chance > 0f && hash(k.toInt().coerceAtLeast(0), 17, p.seed) < chance)
                if (!on) return same
                val c = p.col("strobeColor")
                simple(STROBE, f(c[0], c[1], c[2], (v("blendWithOriginal") / 100f).coerceIn(0f, 1f),
                    v("strobe").roundToInt().toFloat(), v("strobeOperator").roundToInt().toFloat(), 0f, 0f))
            }
            "ec.stylize.brushstrokes" -> simple(BRUSH, f(
                v("strokeAngle"), max(v("brushSize") * scale, 0.5f), v("strokeLength") * scale, v("strokeDensity"),
                v("strokeRandomness"), v("paintSurface").roundToInt().toFloat(), v("blendWithOriginal") / 100f, 0f),
                i(p.seed xor 0xb705))
            "ec.stylize.cckaleida" -> {
                val (cx, cy) = p.pt("center")
                val mode = v("mirroring").roundToInt().coerceIn(0, 4)
                op { t, m ->
                    shade(KALEIDA, t.w, t.h, f(cx + m, cy + m, max(v("size"), 1f) / 100f, v("rotation") * TAU / 360f,
                        TAU / floatArrayOf(6f, 8f, 4f, 12f, 3f)[mode], num(mode != 3), 0f, 0f), none, t)
                }
            }
            "ec.stylize.ccrepetile" -> {
                val r = max(v("expandRight"), 0f) * scale
                val l = max(v("expandLeft"), 0f) * scale
                val d = max(v("expandDown"), 0f) * scale
                val u = max(v("expandUp"), 0f) * scale
                val mode = v("tiling").roundToInt().toFloat()
                if (r + l + d + u < 0.5f) same else op(ceil(maxOf(r, l, d, u))) { t, m ->
                    shade(REPETILE, t.w, t.h, f(m.toFloat(), m.toFloat(), p.lw * scale, p.lh * scale, r, l, d, u, mode, 0f, 0f, 0f), none, t)
                }
            }
            "ec.stylize.motiontile" -> {
                val (cx, cy) = p.pt("tileCenter")
                val w = p.lw * scale
                val h = p.lh * scale
                val tw = max(w * v("tileWidth") / 100f, 0.01f)
                val th = max(h * v("tileHeight") / 100f, 0.01f)
                val ow = max(w * v("outputWidth") / 100f, 1f)
                val oh = max(h * v("outputHeight") / 100f, 1f)
                op(ceil(maxOf((ow - w) / 2f, (oh - h) / 2f, 0f))) { t, m ->
                    shade(MOTIONTILE, t.w, t.h, f(m.toFloat(), m.toFloat(), w, h, cx, cy, tw, th, ow, oh,
                        num(flag(v("mirrorEdges"))), v("phase") / 360f, num(flag(v("horizontalPhaseShift"))), 0f, 0f, 0f), none, t)
                }
            }
            "ec.stylize.ccblockload" -> blocks(p)
            "ec.stylize.ccburnfilm" -> {
                val burn = (v("burn") / 100f).coerceIn(0f, 1f)
                val (cx, cy) = p.pt("center")
                if (burn <= 0f) same else op { t, m ->
                    shade(BURN, t.w, t.h, f(cx + m, cy + m, max(hypot(p.lw, p.lh) * scale, 1f), max(60f * scale, 0.001f),
                        1f - burn * 1.25f, 0.12f * min(burn * 10f, 1f), 0f, 0f), i(max(v("randomSeed"), 0f).toInt() + 17), t)
                }
            }
            "ec.stylize.ccglass", "ec.stylize.ccplastic" -> bump(p, id == "ec.stylize.ccglass")
            "ec.stylize.cchextile" -> {
                val (cx, cy) = p.pt("center")
                val a = v("rotate") * TAU / 360f
                op { t, m ->
                    shade(HEX, t.w, t.h, f(max(v("radius") * scale, 0.5f), cx + m, cy + m, (v("smearing") / 100f).coerceIn(0f, 1f),
                        sin(a), cos(a), v("render").roundToInt().toFloat(), 0f), none, t)
                }
            }
            "ec.stylize.ccmrsmoothie" -> {
                val (ax, ay) = p.pt("sampleA")
                val (bx, by) = p.pt("sampleB")
                val soft = v("smoothness") * scale * 0.5f
                op { t, m ->
                    var map = shade(PROPMAP, t.w, t.h, f(v("property").roundToInt().toFloat(), 0f, 0f, 0f), none, t)
                    if (soft > 0.05f) map = fit(blur(map, soft, soft, true), t.w, t.h)
                    shade(SMOOTHIE, t.w, t.h, f(ax + m, ay + m, bx + m, by + m, v("phase") / 360f, v("colorLoop").roundToInt() + 1f, 0f, 0f), none, t, map)
                }
            }
            else -> null
        }
    }

    private fun lens(p: FxIn): FxOp {
        val v = p.v
        val r = (max(v("blurRadius"), 0f) * p.scale).coerceAtMost(2000f)
        if (r < 0.5f) return same
        val shape = v("irisProperties/irisShape").roundToInt()
        val sides = if (shape >= 8) 0 else shape + 3
        val round = (v("irisProperties/irisRoundness") / 100f).coerceIn(0f, 1f)
        val aspect = v("irisProperties/irisAspectRatio")
        val turn = v("irisProperties/irisRotation") * TAU / 360f
        val fringe = (v("irisProperties/diffractionFringe") / 500f).coerceIn(0f, 1f)
        val repeat = flag(v("repeatEdge"))
        val linear = num(flag(v("useLinear")))
        val thr = v("highlight/specularThreshold") / 255f
        val boost = 1f + max(v("highlight/specularBrightness"), 0f) / 100f * 4f
        val sat = (v("highlight/highlightSaturation") / 100f).coerceIn(0f, 1f)
        val wide = if (aspect > 0f) aspect else 1f
        val reach = r * max(wide, 1f)
        return FxOp(if (repeat) 0f else ceil(reach) + 1f) { t, _ ->
            var factor = 1
            while (max(r, reach) / factor > 12f && min(t.w, t.h) / factor > 16) factor *= 2
            var src = if (linear > 0f || boost > 1f) shade(LENSIN, t.w, t.h, f(linear, boost, thr, sat), none, t) else t
            var k = 2
            while (k <= factor) {
                src = fit(src, max(t.w / k, 1), max(t.h / k, 1))
                k *= 2
            }
            val small = r / factor
            val rows = min(ceil(small).toInt(), 19)
            val outer = iris(small, sides, turn, round, wide, rows)
            val inner = if (fringe > 0f && small * 0.8f >= 1f) iris(small * 0.8f, sides, turn, round, wide, rows) else null
            val u = FloatArray(160)
            u[0] = rows.toFloat()
            u[1] = if (inner == null) 1f else 1f - fringe
            u[2] = if (inner == null) 1f else 1f + 4f * fringe
            u[3] = num(repeat)
            for (n in 0 until rows * 2 + 1) {
                u[4 + n * 4] = outer[n * 2]
                u[5 + n * 4] = outer[n * 2 + 1]
                u[6 + n * 4] = inner?.get(n * 2) ?: 1f
                u[7 + n * 4] = inner?.get(n * 2 + 1) ?: 0f
            }
            val out = shade(LENS, src.w, src.h, u, none, src)
            val full = fit(out, t.w, t.h)
            if (linear > 0f) shade(LENSOUT, t.w, t.h, f(0f, 0f, 0f, 0f), none, full) else full
        }
    }

    private fun iris(r: Float, sides: Int, turn: Float, round: Float, aspect: Float, rows: Int): FloatArray {
        val xs = FloatArray(sides) { r * cos(turn - TAU / 4f + it * TAU / sides) }
        val ys = FloatArray(sides) { r * sin(turn - TAU / 4f + it * TAU / sides) }
        val out = FloatArray((rows * 2 + 1) * 2) { if (it % 2 == 0) 1f else 0f }
        for (dy in -rows..rows) {
            val y = dy.toFloat()
            val c = if (abs(y) <= r) sqrt(max(r * r - y * y, 0f)) else null
            var lo = Float.POSITIVE_INFINITY
            var hi = Float.NEGATIVE_INFINITY
            if (sides >= 3) for (k in 0 until sides) {
                val y0 = ys[k]
                val y1 = ys[(k + 1) % sides]
                if ((y0 - y) * (y1 - y) <= 0f && abs(y1 - y0) > 1e-6f) {
                    val x = xs[k] + (y - y0) / (y1 - y0) * (xs[(k + 1) % sides] - xs[k])
                    lo = min(lo, x)
                    hi = max(hi, x)
                }
            } else if (c != null) {
                lo = -c
                hi = c
            }
            if (lo <= hi) {
                if (c != null) {
                    lo += (-c - lo) * round
                    hi += (c - hi) * round
                }
            } else if (c != null && round > 0.5f) {
                lo = -c
                hi = c
            } else continue
            val n = (dy + rows) * 2
            out[n] = (lo.roundToInt() * aspect).roundToInt().toFloat()
            out[n + 1] = (hi.roundToInt() * aspect).roundToInt().toFloat()
        }
        return out
    }

    private fun FxHost.guided(src: GpuEffects.Tex, radius: Int, eps: Float, multi: Boolean): GpuEffects.Tex {
        var factor = 1
        while (radius / factor > 5) factor *= 2
        val small = if (factor > 1) fit(src, max(src.w / factor, 1), max(src.h / factor, 1)) else src
        val r = max(radius / factor, 1).toFloat()
        val m = num(multi)
        val a = shade(GUIDEAB, small.w, small.h, f(r, eps, m, 0f), none, small)
        val b = shade(GUIDEAB, small.w, small.h, f(r, eps, m, 1f), none, small)
        val ma = shade(MEAN, small.w, small.h, f(r, 0f, 0f, 0f), none, a)
        val mb = shade(MEAN, small.w, small.h, f(r, 0f, 0f, 0f), none, b)
        return shade(GUIDEOUT, src.w, src.h, f(m, 0f, 0f, 0f), none, src, fit(ma, src.w, src.h), fit(mb, src.w, src.h))
    }

    private fun FxHost.compose(p: FxIn, out: GpuEffects.Tex, orig: GpuEffects.Tex, margin: Int): GpuEffects.Tex {
        val (cx, cy) = p.pt("previewRegion/center")
        val hw = p.v("previewRegion/width") * p.scale * 0.5f
        val hh = p.v("previewRegion/height") * p.scale * 0.5f
        val c = p.col("previewRegion/boxColor")
        return shade(COMPOSE, out.w, out.h, f(cx + margin - hw, cx + margin + hw, cy + margin - hh, cy + margin + hh,
            num(flag(p.v("previewRegion/showBox"))), 0f, 0f, 0f, c[0], c[1], c[2], 1f), none, out, orig)
    }

    private fun grainRemove(p: FxIn): FxOp {
        val v = p.v
        val view = v("viewingMode").roundToInt()
        if (view == 1) return same
        if (view == 2) return simple(WHITE, f(0f, 0f, 0f, 0f))
        val amount = v("noiseReductionSettings/noiseReduction")
        val sharp = v("unsharpMask/amount") / 100f
        if (amount <= 0f && sharp <= 0f) return same
        val passes = v("noiseReductionSettings/passes").roundToInt().coerceIn(1, 8)
        val multi = v("noiseReductionSettings/mode").roundToInt() == 0
        val texture = v("fineTuning/texture").coerceIn(0f, 1f)
        val r = (2f * p.scale).roundToInt().coerceAtLeast(1)
        val eps = (0.02f * amount).pow(2)
        return op { t, m ->
            var cur = t
            if (amount > 0f) {
                repeat(passes) { cur = guided(cur, r, eps, multi) }
                if (texture > 0f) cur = shade(MIXRGB, t.w, t.h, f(texture, 0f, 0f, 0f), none, cur, t)
            }
            if (sharp > 0f) {
                val radius = max(v("unsharpMask/radius") * p.scale, 0.1f)
                val low = fit(blur(cur, radius, radius, true), t.w, t.h)
                cur = shade(SHARPEN, t.w, t.h, f(sharp, v("unsharpMask/threshold") / 255f, 0f, 0f), none, cur, low)
            }
            val out = shade(KEEPALPHA, t.w, t.h, f(0f, 0f, 0f, 0f), none, cur, t)
            if (view == 0) compose(p, out, t, m) else out
        }
    }

    private fun grainAdd(p: FxIn, view: Int): FxOp {
        val v = p.v
        val preset = v("preset").roundToInt()
        val k = when (preset) {
            1 -> floatArrayOf(0.6f, 0.7f, 0.2f, 0.6f)
            2 -> floatArrayOf(1.3f, 1.8f, 0.4f, 0.8f)
            3 -> floatArrayOf(1.8f, 2.5f, 0.8f, 0.5f)
            4 -> floatArrayOf(1f, 0.6f, 0f, 1f)
            5 -> floatArrayOf(1.6f, 1.4f, 0.3f, 1f)
            else -> floatArrayOf(1f, 1f, 0f, 1f)
        }
        val intensity = v("tweaking/intensity") * k[0]
        if (intensity <= 0f && view != 1) return same
        val mono = flag(v("color/monochromatic")) || preset == 5
        val size = max(v("tweaking/size"), 0.05f) * k[1] * p.scale
        val soft = (v("tweaking/softness") + k[2]) * p.scale
        val aspect = max(v("tweaking/aspectRatio"), 0.05f)
        val ft = p.time * 24f * v("animation/animationSpeed")
        val frame = if (flag(v("animation/animateSmoothly"))) ft else floor(ft)
        val sizes = listOf("redSize", "greenSize", "blueSize").map {
            max(size * if (mono) 1f else max(v("tweaking/channelSize/$it"), 0.05f), 0.05f)
        }
        val tint = p.col("color/tintColor")
        val seed = v("animation/randomSeed").toInt() xor (p.seed * 0x9e37)
        return op { t, m ->
            var noise = shade(PLANES, t.w, t.h, f(sizes[0], sizes[1], sizes[2], aspect, frame, num(mono), 0f, 0f), i(seed), t)
            if (soft > 0.05f) noise = fit(blur(noise, soft * aspect, soft, true), t.w, t.h)
            val out = shade(GRAIN, t.w, t.h, f(
                intensity * 0.25f, num(mono), v("color/saturation") * k[3], v("color/tintAmount").coerceIn(0f, 1f),
                tint[0], tint[1], tint[2], v("application/blendingMode").roundToInt().toFloat(),
                v("color/redBalance"), v("color/greenBalance"), v("color/blueBalance"), v("application/midpoint").coerceIn(0.01f, 0.99f),
                v("application/shadows"), v("application/midtones"), v("application/highlights"), num(view == 1),
                v("tweaking/channelIntensities/redIntensity"), v("tweaking/channelIntensities/greenIntensity"),
                v("tweaking/channelIntensities/blueIntensity"), 0f), none, t, noise)
            if (view == 0) compose(p, out, t, m) else out
        }
    }

    private fun cartoon(p: FxIn): FxOp {
        val v = p.v
        val render = v("render").roundToInt()
        val r = (v("detailRadius") * p.scale).roundToInt().coerceAtLeast(0)
        val thr = v("detailThreshold") / 100f
        val et = v("edge/edgeThreshold")
        val width = v("edge/edgeWidth") * p.scale
        val softness = v("edge/edgeSoftness") / 100f
        val black = (v("advanced/edgeBlackLevel") / 100f).coerceIn(0f, 1f)
        val contrast = min(tan(v("advanced/edgeContrast").coerceIn(0f, 0.999f) * TAU / 4f), 100f)
        val enh = v("advanced/edgeEnhancement") / 100f
        return op { t, _ ->
            var smooth = if (r > 0) guided(t, r, thr * thr * 0.25f + 1e-5f, true) else t
            if (enh < 0f) {
                val soft = fit(blur(smooth, 1.5f * p.scale, 1.5f * p.scale, true), t.w, t.h)
                smooth = shade(MIXALL, t.w, t.h, f(-enh, 0f, 0f, 0f), none, smooth, soft)
            } else if (enh > 0f) {
                smooth = shade(SHOCK, t.w, t.h, f(enh * 2f * p.scale, 0f, 0f, 0f), none, smooth)
            }
            var edges = smooth
            if (render >= 1) {
                val t1 = et * 0.2f
                val t0 = t1 * (1f - softness * 0.9f)
                edges = shade(TOONEDGE, t.w, t.h, f(t0, max(t1, t0 + 1e-4f), if (width > 1f) 1f else max(width, 0f), 0f), none, smooth)
                if (width > 1f) edges = shade(GROW, t.w, t.h, f(min((width - 1f) * 0.5f, 6f), 0f, 0f, 0f), none, edges)
            }
            shade(TOON, t.w, t.h, f(max(v("fill/shadingSteps"), 1f), v("fill/shadingSmoothness") / 100f, v("edge/edgeOpacity") / 100f,
                render.toFloat(), black, contrast, 0f, 0f), none, t, smooth, edges)
        }
    }

    private fun rough(p: FxIn): FxOp {
        val v = p.v
        val kind = v("edgeType").roundToInt()
        val look = when (kind) {
            1 -> floatArrayOf(1f, 1f, 1f, 1f)
            2 -> floatArrayOf(1f, 1f, 3f, 0f)
            3 -> floatArrayOf(3f, 1f, 1.5f, 0f)
            4 -> floatArrayOf(1.5f, 1.5f, 1f, 0f)
            5 -> floatArrayOf(1.5f, 1.5f, 1f, 1f)
            6 -> floatArrayOf(0.6f, 1.2f, 2.5f, 0f)
            7 -> floatArrayOf(0.6f, 1.2f, 2.5f, 1f)
            else -> floatArrayOf(1f, 1f, 1f, 0f)
        }
        val border = v("border") * p.scale
        val scale = max(v("scale") * p.scale * 0.1f, 0.5f)
        val (ox, oy) = p.pt("offset")
        val octaves = v("complexity") + if (kind == 4 || kind == 5) 1f else 0f
        var evo = v("evolution") / 360f
        val stretch = v("stretch")
        var cycle = 0f
        var weight = 0f
        if (flag(v("evolutionOptions/cycleEvolution"))) {
            cycle = max(v("evolutionOptions/cycle").roundToInt(), 1).toFloat()
            evo = evo.mod(cycle)
            weight = evo / cycle
        }
        val color = p.col("edgeColor")
        val seed = p.seed xor 0x40f1 xor (v("evolutionOptions/randomSeed").roundToInt() * 0x9e3779b9.toInt())
        return op { t, m ->
            val d = if (border > 0.05f) fit(blur(t, border * 0.5f, border * 0.5f, true), t.w, t.h) else t
            shade(ROUGH, t.w, t.h, f(
                scale * (1f + max(stretch, 0f)), scale * (1f + max(-stretch, 0f)), ox + m, oy + m,
                look[0], look[1], look[2], look[3], color[0], color[1], color[2], v("edgeSharpness").coerceAtLeast(0.01f),
                v("fractalInfluence"), octaves, evo, cycle, weight, 0f, 0f, 0f), i(seed), t, d)
        }
    }

    private fun blocks(p: FxIn): FxOp {
        val v = p.v
        val c = (v("completion") / 100f).coerceIn(0f, 1f)
        if (c >= 1f) return same
        val scan = flag(v("scanlines"))
        val smooth = flag(v("smoothing"))
        val cleared = flag(v("startCleared"))
        val linear = flag(v("bilinear"))
        return op { t, _ ->
            val levels = ceil(ln(max(max(t.w, t.h), 2).toFloat()) / ln(2f)).toInt()
            val at = c * (levels + 1)
            val done = floor(at).toInt()
            val made = arrayListOf(t)
            fun size(k: Int) = 1 shl (levels - min(k, levels))
            fun level(s: Int): GpuEffects.Tex {
                var n = Integer.numberOfTrailingZeros(s)
                while (made.size <= n) {
                    val src = made.last()
                    val half = 1 shl (made.size - 1)
                    made.add(shade(REDUCE, (src.w + 1) / 2, (src.h + 1) / 2, f(half.toFloat(), t.w.toFloat(), t.h.toFloat(), 0f), none, src))
                }
                return made[n]
            }
            val now = size(done)
            val before = if (done > 0) size(done - 1) else now
            val rows = ((t.h + now - 1) / now).toFloat()
            shade(BLOCKS, t.w, t.h, f(now.toFloat(), before.toFloat(), at - done, rows, num(scan), num(smooth),
                num(done == 0 && cleared), num(linear)), none, level(now), level(before))
        }
    }

    private fun bump(p: FxIn, glass: Boolean): FxOp {
        val v = p.v
        val soft = v("softness") * p.scale * 0.5f
        val lo = if (glass) 0f else v("cutMin") / 100f
        val hi = if (glass) 1f else v("cutMax") / 100f
        val elevation = (v("lightHeight").coerceIn(-100f, 100f) / 100f * 90f) * TAU / 360f
        val azimuth = v("lightDirection") * TAU / 360f
        val color = p.col("lightColor")
        val (lx, ly) = p.pt("lightPosition")
        val height = v("height") / 100f
        val disp = if (glass && height != 0f) v("displacement") * p.scale * 0.25f else 0f
        return op { t, m ->
            var map = shade(PROPMAP, t.w, t.h, f(v("property").roundToInt().toFloat(), 1f, 0f, 0f), none, t)
            if (soft > 0.05f) map = fit(blur(map, soft, soft, true), t.w, t.h)
            shade(BUMP, t.w, t.h, f(
                height * 25f, disp, if (lo > 0f || hi < 1f) min(lo, hi) else -10f, if (lo > 0f || hi < 1f) max(lo, hi) else 10f,
                color[0], color[1], color[2], v("lightIntensity") / 100f,
                sin(azimuth) * cos(elevation), -cos(azimuth) * cos(elevation), sin(elevation), num(v("lightType").roundToInt() == 1),
                lx + m, ly + m, v("lightHeight") / 100f * max(p.lw, p.lh) * p.scale * 0.5f, v("metal") / 100f,
                v("ambient") / 100f, v("diffuse") / 100f, v("specular") / 100f, 1f / v("roughness").coerceIn(0.001f, 1f),
                num(glass), 0f, 0f, 0f), none, t, map)
        }
    }

    const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D t0, t1, t2;
uniform vec2 size;
uniform vec4 u[40];
uniform uvec4 s;
out vec4 color;
vec4 F(sampler2D m, ivec2 p) { return texelFetch(m, clamp(p, ivec2(0), textureSize(m, 0) - 1), 0); }
vec4 Z(sampler2D m, ivec2 p) { ivec2 d = textureSize(m, 0); if (p.x < 0 || p.y < 0 || p.x >= d.x || p.y >= d.y) return vec4(0.0); return texelFetch(m, p, 0); }
vec4 BZ(sampler2D m, vec2 q) { vec2 p = q - 0.5; ivec2 i = ivec2(floor(p)); vec2 k = p - floor(p); return mix(mix(Z(m, i), Z(m, i + ivec2(1, 0)), k.x), mix(Z(m, i + ivec2(0, 1)), Z(m, i + ivec2(1, 1)), k.x), k.y); }
vec4 BC(sampler2D m, vec2 q) { vec2 p = q - 0.5; ivec2 i = ivec2(floor(p)); vec2 k = p - floor(p); return mix(mix(F(m, i), F(m, i + ivec2(1, 0)), k.x), mix(F(m, i + ivec2(0, 1)), F(m, i + ivec2(1, 1)), k.x), k.y); }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec3 un(vec4 p) { return p.a > 0.000001 ? p.rgb / p.a : vec3(0.0); }
vec4 pre(vec3 c, float a) { return vec4(c * a, a); }
float smooth01(float e0, float e1, float x) { if (abs(e1 - e0) < 1e-9) return x < e0 ? 0.0 : 1.0; float t = clamp((x - e0) / (e1 - e0), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }
float hash1(uint x, uint y, uint seed) { uint h = x * 0x8da6b343u ^ y * 0xd8163841u ^ seed * 0xcb1ab31fu; h ^= h >> 13u; h *= 0x5bd1e995u; h ^= h >> 15u; return float(h & 0x00ffffffu) / 16777216.0; }
float lattice(ivec3 p, uint seed) { uint h = uint(p.x) * 0x27d4eb2du ^ uint(p.y) * 0x165667b1u ^ uint(p.z) * 0x9e3779b9u ^ seed * 0x85ebca6bu; h ^= h >> 15u; h *= 0x2c1b3c6du; h ^= h >> 12u; h *= 0x297a2d39u; h ^= h >> 15u; return float(h & 0xffffu) / 65535.0; }
float vnoise(vec3 p, uint seed) {
    vec3 b = floor(p); vec3 t = p - b; vec3 k = t * t * t * (t * (t * 6.0 - 15.0) + 10.0); ivec3 i = ivec3(b);
    float x = mix(mix(lattice(i, seed), lattice(i + ivec3(1,0,0), seed), k.x), mix(lattice(i + ivec3(0,1,0), seed), lattice(i + ivec3(1,1,0), seed), k.x), k.y);
    float y = mix(mix(lattice(i + ivec3(0,0,1), seed), lattice(i + ivec3(1,0,1), seed), k.x), mix(lattice(i + ivec3(0,1,1), seed), lattice(i + ivec3(1,1,1), seed), k.x), k.y);
    return mix(x, y, k.z);
}
float fbm(vec2 p, float z, uint seed, float octaves) {
    float o = clamp(octaves, 1.0, 20.0); int n = int(ceil(o)); float part = o - floor(o);
    float sum = 0.0, norm = 0.0, amp = 1.0, f = 1.0;
    for (int i = 0; i < n; i++) {
        float w = (i + 1 == n && part > 0.0) ? part : 1.0;
        sum += vnoise(vec3(p * f, z + float(i) * 7.31), seed + uint(i)) * amp * w;
        norm += amp * w; amp *= 0.5; f *= 2.0;
    }
    return sum / max(norm, 1e-6);
}
vec3 tohsl(vec3 c) {
    float hi = max(c.r, max(c.g, c.b)), lo = min(c.r, min(c.g, c.b)), l = (hi + lo) * 0.5, d = hi - lo;
    if (d <= 0.000001) return vec3(0.0, 0.0, l);
    float sat = d / (l > 0.5 ? 2.0 - hi - lo : hi + lo);
    float h = hi == c.r ? (c.g - c.b) / d + (c.g < c.b ? 6.0 : 0.0) : (hi == c.g ? (c.b - c.r) / d + 2.0 : (c.r - c.g) / d + 4.0);
    return vec3(h / 6.0, sat, l);
}
vec3 fromhsl(vec3 h) { vec3 k = clamp(abs(mod(h.x * 6.0 + vec3(0.0, 4.0, 2.0), 6.0) - 3.0) - 1.0, 0.0, 1.0); return h.z + h.y * (k - 0.5) * (1.0 - abs(2.0 * h.z - 1.0)); }
"""

    fun fx(body: String) = HEAD + "void main() {\nvec2 q = gl_FragCoord.xy;\nivec2 at = ivec2(q);\nvec4 p = F(t0, at);\n" + body + "\n}"

    private val EDGE = fx("""float r = u[0].x, range = u[0].y; bool hard = u[0].z > 0.5;
int ri = int(ceil(r)); int step_ = max(int(ceil(r / 6.0)), 1);
float ss = 2.0 * pow(max(r / 2.0, 0.5), 2.0), sr = 2.0 * pow(max(range, 0.001), 2.0);
float cl = luma(p.rgb); vec4 sum = vec4(0.0); float total = 0.0;
for (int y = -ri; y <= ri; y += step_) for (int x = -ri; x <= ri; x += step_) {
    float d2 = float(x * x + y * y);
    if (d2 > r * r + 0.5) continue;
    vec4 c = F(t0, at + ivec2(x, y));
    vec4 d = c - p;
    float w = hard ? float(abs(luma(c.rgb) - cl) <= range) : exp(-d2 / ss - dot(d, d) / sr);
    sum += c * w; total += w;
}
color = total > 0.0 ? sum / total : p;
if (u[0].w > 0.5) color = pre(vec3(luma(un(color))), color.a);""")

    private val SMARTEDGE = fx("""float l[9];
for (int i = 0; i < 9; i++) l[i] = luma(F(t0, at + ivec2(i % 3 - 1, i / 3 - 1)).rgb);
float gx = l[2] + 2.0 * l[5] + l[8] - l[0] - 2.0 * l[3] - l[6];
float gy = l[6] + 2.0 * l[7] + l[8] - l[0] - 2.0 * l[1] - l[2];
bool on = length(vec2(gx, gy)) * 0.25 > u[0].x;
color = u[0].y < 1.5 ? pre(vec3(float(on)), p.a) : (on ? pre(vec3(1.0), p.a) : p);""")

    private val COMPOUND = fx("""float m = luma(F(t2, at).rgb);
if (u[0].y > 0.5) m = 1.0 - m;
color = mix(p, F(t1, at), clamp(clamp(m, 0.0, 1.0) * 4.0 - u[0].x, 0.0, 1.0));""")

    private val CROSS = fx("""vec4 v = F(t1, at); int m = int(u[0].x);
vec4 o = m == 1 ? p + v : (m == 2 ? p + v - p * v : (m == 3 ? max(p, v) : (p + v) * 0.5));
o.a = clamp(o.a, 0.0, 1.0);
color = o;""")

    private val LUMAMAP = fx("color = vec4(vec3(luma(p.rgb)), 1.0);")

    private val VECTOR = fx("""float gx = (F(t1, at + ivec2(1, 0)).r - F(t1, at - ivec2(1, 0)).r) * 0.5;
float gy = (F(t1, at + ivec2(0, 1)).r - F(t1, at - ivec2(0, 1)).r) * 0.5;
float mag = length(vec2(gx, gy)), m = F(t1, at).r, amount = u[0].x, ang, len; int kind = int(u[0].y);
color = p;
if (kind <= 2) {
    if (mag < 0.000001) return;
    float g = atan(gy, gx);
    ang = (kind == 2 ? g : g + 1.5707963) + u[0].z;
    len = kind == 1 ? amount : amount * min(mag * 10.0, 1.0);
} else {
    ang = m * 6.2831853 + u[0].z;
    len = kind == 3 ? amount : amount * m;
}
if (len < 0.5) return;
vec2 d = vec2(cos(ang), sin(ang)) * len;
int n = int(clamp(ceil(len * 2.0), 2.0, 48.0));
vec4 sum = vec4(0.0);
for (int i = 0; i < n; i++) sum += BC(t0, q + d * (float(i) / float(n - 1) - 0.5));
color = sum / float(n);""")

    private val LENSIN = fx("""vec3 c = un(p);
if (u[0].x > 0.5) { c = mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c)); p = pre(c, p.a); }
if (u[0].y > 1.0 && p.a > 0.0 && luma(c) >= u[0].z) {
    float m = max(c.r, max(c.g, c.b));
    vec3 tint = c + (m - c) * (1.0 - u[0].w);
    p.rgb = (c + tint * (u[0].y - 1.0)) * p.a;
}
color = p;""")

    private val LENS = fx("""int rows = int(u[0].x); float wi = u[0].y, wr = u[0].z; bool rep = u[0].w > 0.5;
vec4 sum = vec4(0.0); float total = 0.0;
for (int i = 0; i <= rows * 2; i++) {
    vec4 span = u[1 + i];
    for (int x = int(span.x); x <= int(span.y); x++) {
        float w = (float(x) >= span.z && float(x) <= span.w) ? wi : wr;
        ivec2 o = at + ivec2(x, i - rows);
        sum += (rep ? F(t0, o) : Z(t0, o)) * w;
        total += w;
    }
}
color = total > 0.0 ? sum / total : p;
color.a = clamp(color.a, 0.0, 1.0);""")

    private val LENSOUT = fx("""vec3 c = max(un(p), 0.0);
c = mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
color = pre(c, p.a);""")

    private val STRAIGHT = fx("color = vec4(un(p), 1.0);")

    private val MEDIAN = fx("""int r = int(u[0].x);
float half_ = float(((2 * r + 1) * (2 * r + 1)) / 2);
vec4 lo = vec4(0.0), hi = vec4(1.0);
for (int k = 0; k < 9; k++) {
    vec4 mid = (lo + hi) * 0.5, count = vec4(0.0);
    for (int y = -r; y <= r; y++) for (int x = -r; x <= r; x++) count += vec4(lessThan(F(t0, at + ivec2(x, y)), mid));
    bvec4 low = greaterThan(count, vec4(half_));
    hi = mix(hi, mid, vec4(low));
    lo = mix(mid, lo, vec4(low));
}
color = (lo + hi) * 0.5;""")

    private val MEDIANOUT = fx("""vec4 m = F(t1, at); int mode = int(u[0].x);
vec4 c;
if (mode == 2) { float a = clamp(m.a, 0.0, 1.0); c = vec4(min(m.rgb, vec3(a)), a); }
else if (mode == 1) c = pre(m.rgb, p.a);
else c = m.a <= 0.0001 ? p : pre(min(m.rgb / m.a, vec3(1.0)), p.a);
vec4 d = abs(c - p);
color = (u[0].y < 0.0 || max(max(d.r, d.g), max(d.b, d.a)) > u[0].y) ? c : p;""")

    private val MEAN = fx("""int r = int(u[0].x); vec4 sum = vec4(0.0);
for (int y = -r; y <= r; y++) for (int x = -r; x <= r; x++) sum += F(t0, at + ivec2(x, y));
color = sum / float((2 * r + 1) * (2 * r + 1));""")

    private val GUIDEAB = fx("""int r = int(u[0].x); bool multi = u[0].z > 0.5;
vec3 g1 = vec3(0.0), g2 = vec3(0.0), p1 = vec3(0.0), gp = vec3(0.0);
for (int y = -r; y <= r; y++) for (int x = -r; x <= r; x++) {
    vec3 c = F(t0, at + ivec2(x, y)).rgb;
    vec3 g = multi ? vec3(luma(c)) : c;
    g1 += g; g2 += g * g; p1 += c; gp += g * c;
}
float n = float((2 * r + 1) * (2 * r + 1));
g1 /= n; g2 /= n; p1 /= n; gp /= n;
vec3 a = (gp - g1 * p1) / (g2 - g1 * g1 + u[0].y);
color = vec4(u[0].w < 0.5 ? a : p1 - a * g1, 1.0);""")

    private val GUIDEOUT = fx("""vec3 g = u[0].x > 0.5 ? vec3(luma(p.rgb)) : p.rgb;
color = vec4(F(t1, at).rgb * g + F(t2, at).rgb, p.a);""")

    private val MIXRGB = fx("color = vec4(p.rgb + (F(t1, at).rgb - p.rgb) * u[0].x, p.a);")
    private val MIXALL = fx("color = mix(p, F(t1, at), u[0].x);")
    private val WHITE = fx("color = vec4(1.0);")

    private val SHARPEN = fx("""vec3 low = F(t1, at).rgb; vec3 d = p.rgb - low;
color = vec4(p.rgb + d * u[0].x * vec3(greaterThan(abs(d), vec3(u[0].y))), p.a);""")

    private val KEEPALPHA = fx("""float a = F(t1, at).a;
color = vec4(clamp(p.rgb, 0.0, max(a, 0.0)), a);""")

    private val COMPOSE = fx("""float x0 = u[0].x, x1 = u[0].y, y0 = u[0].z, y1 = u[0].w;
color = (q.x >= x0 && q.x < x1 && q.y >= y0 && q.y < y1) ? p : F(t1, at);
if (u[1].x > 0.5) {
    bool side = (abs(q.x - x0) < 0.75 || abs(q.x - x1) < 0.75) && q.y >= y0 - 0.75 && q.y < y1 + 0.75;
    bool cap = (abs(q.y - y0) < 0.75 || abs(q.y - y1) < 0.75) && q.x >= x0 - 0.75 && q.x < x1 + 0.75;
    if (side || cap) color = vec4(u[2].rgb, 1.0);
}""")

    private val NOISE = fx("""color = p;
if (p.a <= 0.0) return;
uint w = uint(size.x), x = uint(at.x), y = uint(at.y);
float n0 = (hash1(x, y, s.x) - 0.5) * u[0].x;
vec3 n = vec3(n0);
if (u[0].y > 0.5) n = vec3(n0, (hash1(x + w, y, s.x) - 0.5) * u[0].x, (hash1(x + 2u * w, y, s.x) - 0.5) * u[0].x);
color.rgb = u[0].z > 0.5 ? clamp(p.rgb + n * p.a, vec3(0.0), vec3(p.a)) : mod(p.rgb / p.a + n, 1.0) * p.a;""")

    private val NOISEALPHA = fx("""float k = u[0].x; int kind = int(u[0].y), orig = int(u[0].z), over = int(u[0].w);
float phase = u[1].x; int cycle = int(u[1].y);
int step_ = int(floor(phase)); float t = phase - floor(phase);
int k0 = step_, k1 = step_ + 1;
if (cycle > 0) { k0 = ((k0 % cycle) + cycle) % cycle; k1 = ((k1 % cycle) + cycle) % cycle; }
float n = mix(hash1(uint(at.x), uint(at.y), s.x + uint(k0) * 0x632bu), hash1(uint(at.x), uint(at.y), s.x + uint(k1) * 0x632bu), t * t * (3.0 - 2.0 * t));
if (kind % 2 == 1) n *= n;
float a = p.a, na;
if (orig == 0) na = a + n * k;
else if (orig == 1) na = a > 0.0 ? a + n * k : 0.0;
else if (orig == 2) na = a * (1.0 + (2.0 * n - 1.0) * k);
else na = a + (2.0 * n - 1.0) * k * 4.0 * a * (1.0 - a);
if (over == 1) { float m = mod(na, 2.0); na = m > 1.0 ? 2.0 - m : m; }
else if (over == 2 && (na < 0.0 || na > 1.0)) na = mod(na, 1.0);
color = pre(un(p), clamp(na, 0.0, 1.0));""")

    private val NOISEHLS = fx("""color = p;
if (p.a <= 0.0) return;
int kind = int(u[0].w); float gs = u[1].x, phase = u[1].y;
float n[3];
for (int k = 0; k < 3; k++) {
    uint seed = s.x + uint(k) * 7919u;
    if (kind == 2) n[k] = clamp((vnoise(vec3(vec2(at) / gs, phase), seed) - 0.5) * 3.0, -1.0, 1.0);
    else {
        int i = int(floor(phase)); float t = phase - floor(phase);
        float v = mix(hash1(uint(at.x), uint(at.y), seed + uint(i) * 0x632bu), hash1(uint(at.x), uint(at.y), seed + uint(i + 1) * 0x632bu), t * t * (3.0 - 2.0 * t)) * 2.0 - 1.0;
        n[k] = kind == 1 ? v * abs(v) : v;
    }
}
vec3 h = tohsl(un(p));
if (u[0].x != 0.0) h.x = mod(h.x + n[0] * u[0].x * 0.5, 1.0);
if (u[0].y != 0.0) h.z = clamp(h.z + n[1] * u[0].y, 0.0, 1.0);
if (u[0].z != 0.0) h.y = clamp(h.y + n[2] * u[0].z, 0.0, 1.0);
color = pre(fromhsl(h), p.a);""")

    private val PLANES = fx("""vec3 n = vec3(0.0); int count = u[1].y > 0.5 ? 1 : 3;
for (int k = 0; k < count; k++) {
    float z = u[0][k];
    n[k] = vnoise(vec3(float(at.x) / (z * u[0].w), float(at.y) / z, u[1].x), s.x + uint(k) * 101u) - 0.5;
}
if (count == 1) n = n.xxx;
color = vec4(n, 1.0);""")

    private val GRAIN = fx("""vec3 c = un(p);
float l = clamp(luma(c), 0.0, 1.0), mid = u[2].w;
float sh = 1.0 - smooth01(0.0, mid, l), hi = smooth01(mid, 1.0, l);
float weight = u[3].x * sh + u[3].y * (1.0 - sh - hi) + u[3].z * hi;
if (u[3].w > 0.5) { color = vec4(vec3(clamp(weight, 0.0, 1.0)), 1.0); return; }
color = p;
if (p.a <= 0.0) return;
vec3 g = F(t1, at).rgb;
if (u[0].y < 0.5) { float gm = (g.r + g.g + g.b) / 3.0; g = gm + (g - gm) * u[0].z; }
if (u[0].w > 0.0) g *= (1.0 - u[0].w) + u[0].w * u[1].rgb / max(luma(u[1].rgb), 0.001);
vec3 n = g * u[2].rgb * u[0].x * u[4].rgb * weight;
int mode = int(u[1].w);
vec3 o = mode == 1 ? c * (1.0 + n) : (mode == 2 ? c + n : (mode == 3 ? 1.0 - (1.0 - c) * (1.0 - abs(n)) : (mode == 4 ? c + n * 4.0 * c * (1.0 - c) : c + n * (1.0 - 0.5 * c))));
color = pre(max(o, 0.0), p.a);""")

    private val SHOCK = fx("""float c = luma(p.rgb);
float r = luma(F(t0, at + ivec2(1, 0)).rgb), l = luma(F(t0, at - ivec2(1, 0)).rgb), d = luma(F(t0, at + ivec2(0, 1)).rgb), up = luma(F(t0, at - ivec2(0, 1)).rgb);
vec2 g = vec2(r - l, d - up) * 0.5; float lap = r + l + d + up - 4.0 * c, m = length(g);
color = p;
if (m < 0.0001 || abs(lap) < 0.00001) return;
color = BC(t0, q + g * (-sign(lap) * u[0].x / m));""")

    private val TOONEDGE = fx("""float l[9];
for (int i = 0; i < 9; i++) l[i] = luma(F(t0, at + ivec2(i % 3 - 1, i / 3 - 1)).rgb);
float gx = l[2] + 2.0 * l[5] + l[8] - l[0] - 2.0 * l[3] - l[6];
float gy = l[6] + 2.0 * l[7] + l[8] - l[0] - 2.0 * l[1] - l[2];
color = vec4(vec3(smooth01(u[0].x, u[0].y, length(vec2(gx, gy))) * u[0].z), 1.0);""")

    private val GROW = fx("""int r0 = int(floor(u[0].x)); float part = u[0].x - float(r0);
float a = 0.0, b = 0.0;
for (int y = -r0 - 1; y <= r0 + 1; y++) for (int x = -r0 - 1; x <= r0 + 1; x++) {
    float v = F(t0, at + ivec2(x, y)).r;
    b = max(b, v);
    if (abs(x) <= r0 && abs(y) <= r0) a = max(a, v);
}
color = vec4(vec3(mix(a, b, part)), 1.0);""")

    private val TOON = fx("""color = p;
if (p.a <= 0.0) return;
vec3 c = un(F(t1, at));
float steps = u[0].x, sm = u[0].y;
float l = luma(c), t = max(l, 0.0) * steps, f = t - floor(t);
float f2 = sm <= 0.0 ? float(f >= 0.5) : smooth01(0.5 - sm * 0.5, 0.5 + sm * 0.5, f);
float lq = (floor(t) + f2) / steps;
vec3 fill = l > 0.0001 ? c * lq / l : vec3(lq);
int render = int(u[0].w);
float e = render >= 1 ? F(t2, at).r * u[0].z : 0.0;
float g = clamp((abs((1.0 - e) - u[1].x) - 0.5) * u[1].y + 0.5, 0.0, 1.0);
color = pre(render == 0 ? fill : (render == 1 ? vec3(g) : fill * g), p.a);""")

    private val ROUGH = fx("""color = p;
if (p.a <= 0.0) return;
float dv = F(t1, at).a, infl = u[3].x, oct = u[3].y, evo = u[3].z, cycle = u[3].w;
vec2 n2 = (q - u[0].zw) / u[0].xy * u[1].x;
float n = fbm(n2, evo, s.x, oct);
if (cycle > 0.0) n += (fbm(n2, evo - cycle, s.x, oct) - n) * u[4].x;
float m = clamp((dv - 0.5 + (n - 0.5) * infl * u[1].y * 0.5) * u[2].w * u[1].z * 4.0 + 0.5, 0.0, 1.0);
vec3 c = un(p);
if (u[1].w > 0.5) c = mix(c, u[2].rgb, 1.0 - smooth01(0.5, 0.9, dv + (n - 0.5) * infl * 0.5));
color = pre(c, p.a * m);""")

    private val SCATTER = fx("""int grain = int(u[0].y); float amt = u[0].x;
float dx = grain == 2 ? 0.0 : (hash1(uint(at.x), uint(at.y), s.x) - 0.5) * 2.0 * amt;
float dy = grain == 1 ? 0.0 : (hash1(uint(at.x), uint(at.y), s.x ^ 0x5bd1u) - 0.5) * 2.0 * amt;
color = Z(t0, ivec2(floor(vec2(at) + vec2(dx, dy) + 0.5)));""")

    private val STROBE = fx("""float blend = u[0].w;
if (u[1].x > 0.5) { color = p * blend; return; }
vec3 v = un(p), k = u[0].rgb, o; int op_ = int(u[1].y);
if (op_ == 1) o = v + k; else if (op_ == 2) o = max(v - k, 0.0); else if (op_ == 3) o = v * k; else if (op_ == 4) o = abs(v - k);
else if (op_ == 5) o = 1.0 - (1.0 - v) * (1.0 - k); else if (op_ == 6) o = max(v, k); else if (op_ == 7) o = min(v, k); else o = k;
color = pre(mix(o, v, blend), p.a);""")

    private val BRUSH = fx("""float ang = u[0].x, sz = u[0].y, len = u[0].z, density = u[0].w, rnd = u[1].x, blend = u[1].z; int surface = int(u[1].y);
float cell = max(sz * 2.0, 1.0);
uint cx = uint(int(floor(float(at.x) / cell))), cy = uint(int(floor(float(at.y) / cell)));
float h0 = hash1(cx, cy, s.x), h1 = hash1(cx + 7919u, cy, s.x), h2 = hash1(cx + 15838u, cy, s.x), h3 = hash1(cx + 23757u, cy, s.x);
float a = radians(ang + (h0 - 0.5) * rnd * 60.0), l = len * (0.5 + h1);
vec2 d = vec2(sin(a), -cos(a));
float jit = (h2 - 0.5) * sz;
vec2 b = vec2(q.x - d.y * jit, q.y + d.x * jit);
int n = int(clamp(ceil(l), 1.0, 32.0));
vec4 acc = vec4(0.0);
for (int i = 0; i < n; i++) acc += BC(t0, b + d * (n == 1 ? 0.0 : (float(i) / float(n - 1) - 0.5) * l));
vec4 stroke = acc / float(n);
float m = float(h3 < min(density, 1.0));
vec4 base = surface == 1 ? vec4(0.0) : (surface == 2 ? vec4(1.0) : (surface == 3 ? vec4(0.0, 0.0, 0.0, 1.0) : p));
vec4 painted = surface >= 2 ? stroke * m + base * (1.0 - stroke.a * m) : mix(base, stroke, m);
color = mix(painted, p, blend);""")

    private val KALEIDA = fx("""vec2 c = u[0].xy, d = q - c; float zoom = u[0].z, rot = u[0].w, seg = u[1].x;
float r = length(d) / zoom;
float a = mod(atan(d.y, d.x) - rot, seg);
if (u[1].y > 0.5 && a > seg * 0.5) a = seg - a;
color = BC(t0, c + r * vec2(cos(a + rot), sin(a + rot)));""")

    private val REPETILE = fx("""vec2 o = u[0].xy, d = u[0].zw, k = q - o; float r = u[1].x, l = u[1].y, dn = u[1].z, up = u[1].w; int mode = int(u[2].x);
if (k.x < -l || k.y < -up || k.x > d.x + r || k.y > d.y + dn) { color = vec4(0.0); return; }
ivec2 i = ivec2(floor(k / d)); vec2 f = k - vec2(i) * d;
bool odd = ((i.x + i.y) & 1) == 1; bvec2 flip = bvec2(false);
if (mode == 1) flip = bvec2((i.x & 1) == 1, (i.y & 1) == 1);
else if (mode == 2) flip.x = odd; else if (mode == 3) flip.y = odd; else if (mode == 4) flip = bvec2(odd);
if (flip.x) f.x = d.x - f.x;
if (flip.y) f.y = d.y - f.y;
color = BZ(t0, o + f);""")

    private val MOTIONTILE = fx("""vec2 o = u[0].xy, d = u[0].zw, center = u[1].xy, tile = u[1].zw, outer = u[2].xy;
vec2 k = q - o;
vec2 from = (d - outer) * 0.5;
if (k.x < from.x || k.y < from.y || k.x > from.x + outer.x || k.y > from.y + outer.y) { color = vec4(0.0); return; }
vec2 t = (k - center) / tile + 0.5;
if (u[3].x > 0.5) t.x += u[2].w * floor(t.y); else t.y += u[2].w * floor(t.x);
ivec2 i = ivec2(floor(t)); vec2 f = t - floor(t);
if (u[2].z > 0.5) { if ((i.x & 1) == 1) f.x = 1.0 - f.x; if ((i.y & 1) == 1) f.y = 1.0 - f.y; }
color = BC(t0, o + clamp(f * d, vec2(0.5), d - 0.5));""")

    private val REDUCE = fx("""int half_ = int(u[0].x); ivec2 whole = ivec2(u[0].yz);
vec4 sum = vec4(0.0); float total = 0.0;
for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) {
    ivec2 c = at * 2 + ivec2(x, y);
    ivec2 n = min(ivec2(half_), whole - c * half_);
    if (n.x <= 0 || n.y <= 0) continue;
    float w = float(n.x * n.y);
    sum += texelFetch(t0, c, 0) * w; total += w;
}
color = total > 0.0 ? sum / total : vec4(0.0);""")

    private val BLOCKS = HEAD + """vec4 block(sampler2D m, float sz, ivec2 at) {
    if (u[1].w < 0.5 || sz < 1.5) return F(m, at / int(sz));
    return BC(m, (vec2(at) + 0.5) / sz);
}
void main() {
ivec2 at = ivec2(gl_FragCoord.xy);
float now = u[0].x, before = u[0].y, frac = u[0].z, rows = u[0].w;
bool scan = u[1].x > 0.5, smoothed = u[1].y > 0.5;
float t = smoothed ? frac : 0.0;
if (scan) {
    float soft = smoothed ? 1.5 : 0.0, front = frac * (rows + soft) - soft * 0.5, r = float(at.y / int(now)) + 0.5;
    t = soft > 0.0 ? smooth01(r - soft * 0.5, r + soft * 0.5, front) : float(r < front);
}
vec4 n = block(t0, now, at);
vec4 prev = u[1].z > 0.5 ? vec4(0.0) : block(t1, before, at);
color = mix(prev, n, clamp(t, 0.0, 1.0));
}"""

    private val BURN = fx("""vec2 c = u[0].xy; float diag = u[0].z, feat = u[0].w, th = u[1].x, band = u[1].y;
float d = length(q - c) / diag;
float f = fbm(q / feat, 0.0, s.x, 4.0) * 0.65 + (1.0 - min(d, 1.0)) * 0.35;
if (f > th + band) { color = vec4(0.0); return; }
color = p;
if (f > th - band * 2.0) {
    float k = smooth01(th - band * 2.0, th, f), hot = smooth01(th, th + band, f);
    vec3 o = un(p) * (1.0 - k * 0.85);
    o = vec3(o.r + (1.0 - o.r) * hot * 0.9, o.g + (0.45 - o.g) * hot * 0.9, o.b * (1.0 - hot));
    color = pre(o, p.a * (1.0 - hot * 0.6));
}""")

    private val PROPMAP = fx("""int prop = int(u[0].x); vec3 c = un(p); float v;
if (prop == 0) v = c.r; else if (prop == 1) v = c.g; else if (prop == 2) v = c.b; else if (prop == 3) v = p.a;
else if (prop == 4) v = luma(c); else if (prop == 5) v = tohsl(c).z; else if (prop == 6) v = tohsl(c).x; else v = tohsl(c).y;
if (u[0].y > 0.5 && prop != 3) v *= p.a;
color = vec4(vec3(v), 1.0);""")

    private val BUMP = fx("""color = vec4(0.0);
if (p.a <= 0.0) return;
float lo = u[0].z, hi = u[0].w;
float gx = (clamp(F(t1, at + ivec2(1, 0)).r, lo, hi) - clamp(F(t1, at - ivec2(1, 0)).r, lo, hi)) * 0.5 * u[0].x;
float gy = (clamp(F(t1, at + ivec2(0, 1)).r, lo, hi) - clamp(F(t1, at - ivec2(0, 1)).r, lo, hi)) * 0.5 * u[0].x;
vec3 n = vec3(-gx, -gy, 1.0) / sqrt(gx * gx + gy * gy + 1.0);
vec3 c = un(p);
if (u[5].x > 0.5 && u[0].y != 0.0) { vec4 m = BC(t0, q + n.xy * u[0].y); if (m.a > 0.0) c = un(m); }
vec3 lc = u[1].rgb; float inten = u[1].w;
vec3 l = u[2].xyz;
if (u[2].w > 0.5) l = normalize(vec3(u[3].xy - q, max(u[3].z, 1.0)));
float metal = u[3].w, ambient = u[4].x, diffuse = u[4].y;
float base = ambient + diffuse * max(l.z, 0.0);
float lit = base > 0.0001 ? (ambient + diffuse * max(dot(n, l), 0.0)) / base : 1.0;
lit = 1.0 + (lit - 1.0) * inten;
vec3 h = l + vec3(0.0, 0.0, 1.0);
float spec = u[4].z * inten * pow(max(dot(n, h) / max(length(h), 0.000001), 0.0), u[4].w);
vec3 hc = lc * (1.0 - metal) + c * lc * metal;
color = pre(c * lit * (1.0 + (lc - 1.0) * min(inten, 1.0)) + spec * hc, p.a);""")

    private val HEX = fx("""float r = u[0].x, smear = u[0].w, sn = u[1].x, cs = u[1].y; vec2 c = u[0].yz; int mode = int(u[1].z);
vec2 d = q - c;
vec2 w = vec2(d.x * cs + d.y * sn, -d.x * sn + d.y * cs);
float root = sqrt(3.0);
float ax = (root / 3.0 * w.x - w.y / 3.0) / r, az = (2.0 / 3.0 * w.y) / r, ay = (-root / 3.0 * w.x - w.y / 3.0) / r;
float rx = floor(ax + 0.5), ry = floor(ay + 0.5), rz = floor(az + 0.5);
float dx = abs(rx - ax), dy = abs(ry - ay), dz = abs(rz - az);
if (dx > dy && dx > dz) rx = -ry - rz; else if (dy <= dz) rz = -rx - ry;
vec2 l = w - vec2(r * root * (rx + rz / 2.0), r * 1.5 * rz);
bool odd = ((int(rx) + int(rz)) & 1) == 1;
if (odd && mode >= 1) l.x = -l.x;
if (odd && mode == 2) l.y = -l.y;
vec2 t = c + vec2(l.x * cs - l.y * sn, l.x * sn + l.y * cs);
color = BC(t0, t + (q - t) * smear);""")

    private val SMOOTHIE = HEAD + """vec3 pal(int i) { return un(BC(t0, mix(u[0].xy, u[0].zw, float(i) / 255.0))); }
void main() {
ivec2 at = ivec2(gl_FragCoord.xy);
vec4 p = F(t0, at);
color = p;
if (p.a <= 0.0) return;
float t = mod(F(t1, at).r * u[1].y + u[1].x, 1.0);
t = t < 0.5 ? t * 2.0 : 2.0 - t * 2.0;
float f = t * 255.0; int i = min(int(f), 254);
color = pre(mix(pal(i), pal(i + 1), f - float(i)), p.a);
}"""
}

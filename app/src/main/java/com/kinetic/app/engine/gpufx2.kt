package com.kinetic.app.engine

import kotlin.math.*

internal object GpuFx2 {
    val IDS = setOf("ec.obsolete.gaussianlegacy", "ec.time.pixelmotionblur", "ec.color.cctoner", "ec.color.cckernel",
        "ec.vr.digitalglitch", "ec.color.colorama", "ec.noise.fractal")

    private const val TAU = 6.2831855f
    private val same = FxOp(0f) { t, _ -> t }
    private val none = IntArray(4)
    private fun f(vararg x: Float) = x
    private fun num(b: Boolean) = if (b) 1f else 0f
    private fun simple(body: String, u: FloatArray, s: IntArray = none) = FxOp(0f) { t, _ -> shade(body, t.w, t.h, u, s, t) }

    fun parse(id: String, p: FxIn): FxOp? {
        val v = p.v
        val scale = p.scale
        return when (id) {
            "ec.time.pixelmotionblur" -> GpuFx3.motion(p)
            "ec.obsolete.gaussianlegacy" -> {
                val s = max(v("blurriness"), 0f) * 0.5f * scale
                val dims = v("blurDimensions").roundToInt()
                if (s <= 0f) same else FxOp(ceil(s * 3f)) { t, _ ->
                    fit(blur(t, if (dims == 2) 0f else s, if (dims == 1) 0f else s, false), t.w, t.h)
                }
            }
            "ec.color.cctoner" -> {
                val names = when (v("tones").roundToInt()) {
                    0 -> listOf("shadows", "highlights")
                    2 -> listOf("shadows", "darktones", "midtones", "brights", "highlights")
                    else -> listOf("shadows", "midtones", "highlights")
                }
                val u = FloatArray(24)
                u[0] = (names.size - 1).toFloat()
                u[1] = (v("blend") / 100f).coerceIn(0f, 1f)
                names.forEachIndexed { n, name -> p.col(name).copyOf(3).copyInto(u, 4 + n * 4) }
                simple(TONER, u)
            }
            "ec.color.cckernel" -> {
                val k = FloatArray(9) { v("k${it + 1}") }
                val gain = v("scale")
                val offset = v("offset")
                val identity = k.indices.all { k[it] == if (it == 4) 1f else 0f }
                if (identity && gain == 1f && offset == 0f) same else {
                    val u = FloatArray(12)
                    k.copyInto(u)
                    u[9] = gain
                    u[10] = offset
                    u[11] = num(v("absolute") >= 0.5f)
                    simple(KERNEL, u)
                }
            }
            "ec.vr.digitalglitch" -> glitch(p)
            "ec.color.colorama" -> colorama(p)
            "ec.noise.fractal" -> fractal(p)
            else -> null
        }
    }

    private fun glitch(p: FxIn): FxOp {
        val v = p.v
        val amp = max(v("masterAmplitude") / 100f, 0f)
        if (amp <= 0f) return same
        val rate = max(v("distortionRate"), 0f)
        var evo = v("distortionEvolution") / 360f
        if (v("evolutionOptions/cycleEvolution") >= 0.5f) evo = evo.mod(max(v("evolutionOptions/cycle").roundToInt(), 1).toFloat())
        val base = (if (rate > 0f) p.time * rate else 0f) + evo
        val slot = floor(base).toInt()
        val tilt = v("target/tilt") * TAU / 360f
        val pan = v("target/pan") * TAU / 360f
        return simple(GLITCH, f(
            v("geometricDistortion") / 100f * amp, v("geometric/horizontalDisplacement") / 100f, v("geometric/verticalDisplacement") / 100f,
            v("distortionComplexity").coerceIn(1f, 100f).roundToInt().toFloat(),
            v("colorDistortion") / 100f * amp, v("color/redOffset"), v("color/greenOffset"), v("color/blueOffset"),
            v("scanlines") / 100f * amp, max(v("scanlineSpacing").roundToInt(), 2).toFloat(), base - floor(base), v("frameLayout").roundToInt().toFloat(),
            v("target/radius") * TAU / 360f, v("target/feather") * TAU / 360f, 0f, 0f,
            sin(pan) * cos(tilt), -sin(tilt), cos(pan) * cos(tilt), 0f),
            intArrayOf(v("randomSeed").toInt() xor p.seed, slot, 0, 0))
    }

    private fun colorama(p: FxIn): FxOp {
        val v = p.v
        val preset = v("outputCycle/usePresetPalette").roundToInt()
        val stops = when (preset) {
            1 -> listOf(f(0f, 0f, 0f, 0f), f(0.999f, 1f, 1f, 1f))
            2 -> listOf(f(0f, 0f, 0f, 0f), f(0.3f, 0.7f, 0.05f, 0f), f(0.6f, 1f, 0.55f, 0f), f(0.85f, 1f, 0.95f, 0.4f), f(0.999f, 1f, 1f, 1f))
            3 -> listOf(f(0f, 0f, 0f, 0.1f), f(0.4f, 0.1f, 0.3f, 0.8f), f(0.75f, 0.5f, 0.85f, 1f), f(0.999f, 1f, 1f, 1f))
            4 -> listOf(f(0f, 0f, 0f, 0f), f(0.999f, 1f, 0f, 0f))
            5 -> listOf(f(0f, 0f, 0f, 0f), f(0.999f, 0f, 1f, 0f))
            6 -> listOf(f(0f, 0f, 0f, 0f), f(0.999f, 0f, 0f, 1f))
            7 -> listOf(f(0f, 1f, 0.7f, 0.7f), f(1f / 3f, 0.7f, 1f, 0.7f), f(2f / 3f, 0.7f, 0.7f, 1f))
            else -> listOf(f(0f, 1f, 0f, 0f), f(1f / 6f, 1f, 1f, 0f), f(2f / 6f, 0f, 1f, 0f), f(3f / 6f, 0f, 1f, 1f),
                f(4f / 6f, 0f, 0f, 1f), f(5f / 6f, 1f, 0f, 1f))
        }
        val u = FloatArray(48)
        val key = p.col("pixelSelection/matchingColor")
        f(v("inputPhase/phaseShift") / 360f, v("inputPhase/mode").roundToInt().toFloat(), max(v("outputCycle/cycles"), 0f),
            num(v("outputCycle/interpolatePalette") >= 0.5f),
            1f - v("blend") / 100f, v("modify/modify").roundToInt().toFloat(), num(v("modify/modifyAlpha") >= 0.5f),
            num(v("modify/changeEmptyPixels") >= 0.5f),
            v("pixelSelection/matchingMode").roundToInt().toFloat(), v("pixelSelection/matchingTolerance") / 100f,
            v("pixelSelection/matchingSoftness") / 100f, num(v("masking/compositeOverLayer") >= 0.5f),
            key[0], key[1], key[2], stops.size.toFloat()).copyInto(u)
        stops.forEachIndexed { n, stop -> stop.copyInto(u, 16 + n * 4) }
        return simple(COLORAMA, u)
    }

    private fun fractal(p: FxIn): FxOp {
        val v = p.v
        val kind = v("fractalType").roundToInt()
        val complexity = v("complexity").coerceIn(1f, 20f)
        val count = ceil(complexity).toInt()
        val part = complexity - floor(complexity)
        val uniform = v("transform/uniformScaling") >= 0.5f
        val wide = v(if (uniform) "transform/scale" else "transform/scaleWidth")
        val tall = v(if (uniform) "transform/scale" else "transform/scaleHeight")
        val turn = v("transform/rotation") * TAU / 360f
        val perspective = v("transform/perspectiveOffset") >= 0.5f
        val influence = (v("subSettings/subInfluence") / 100f).coerceIn(0f, 1f)
        val step = (v("subSettings/subScaling") / 100f).coerceIn(0.1f, 100f)
        val subTurn = v("subSettings/subRotation") * TAU / 360f
        val (subX, subY) = p.pt("subSettings/subOffset")
        val centerSub = v("subSettings/centerSubscale") >= 0.5f
        val evolution = v("evolution") / 360f
        val cycle = if (v("evolutionOptions/cycleEvolution") >= 0.5f) max(v("evolutionOptions/cycle").roundToInt(), 1).toFloat() else 0f
        val (px, py) = p.pt("transform/offset")
        val seed = v("evolutionOptions/seed").toInt() xor 0x51ed
        return FxOp(0f) { t, m ->
            val u = FloatArray(16 + count * 12)
            val ox = px + m
            val oy = py + m
            val cx = p.lw / 2f * p.scale + m
            val cy = p.lh / 2f * p.scale + m
            var norm = 0f
            var amp = 1f
            var freq = 1f
            var depth = 1f
            for (o in 0 until count) {
                val w = if (o + 1 == count && part > 0f) part else 1f
                val k = if (perspective) depth else 1f
                var x = if (k != 1f) cx + ((ox - cx) * k).coerceIn(-1e36f, 1e36f) else ox
                var y = if (k != 1f) cy + ((oy - cy) * k).coerceIn(-1e36f, 1e36f) else oy
                if (!centerSub) {
                    x += subX * o
                    y += subY * o
                }
                floatArrayOf(x, y, sin(subTurn * o), cos(subTurn * o), freq, amp, w, o * 7.31f,
                    if (kind == 6) 0.5f + o * 0.35f else 1f, 0f, 0f, 0f).copyInto(u, 16 + o * 12)
                norm += amp * w
                amp *= influence
                freq = (freq / step).coerceIn(1e-20f, 1e20f)
                depth = (depth * step).coerceIn(1e-20f, 1e20f)
            }
            var phase = evolution
            var blendCycle = 0f
            if (cycle > 0f) {
                phase = evolution.mod(cycle)
                blendCycle = phase / cycle
            }
            f(kind.toFloat(), v("noiseType").roundToInt().toFloat(), count.toFloat(), norm,
                v("contrast") / 100f, v("brightness") / 100f, v("overflow").roundToInt().toFloat(), num(v("invert") >= 0.5f),
                sin(turn), cos(turn), max(wide * 2f / 3f * p.scale, 1f), max(tall * 2f / 3f * p.scale, 1f),
                phase, cycle, blendCycle, 0f).copyInto(u)
            val mode = v("blendingMode").roundToInt()
            val noise = shade(FRACTAL, t.w, t.h, u, intArrayOf(seed, 0, 0, 0), t)
            shade(BLEND, t.w, t.h, f((v("opacity") / 100f).coerceIn(0f, 1f), mode.toFloat(), v("blend") / 100f, 0f), none, t, noise)
        }
    }

    private val TONER = GpuFx.fx("""vec3 c = un(p);
int n = int(u[0].x);
float t = clamp(luma(c), 0.0, 1.0) * float(n);
int k = min(int(floor(t)), n - 1);
vec3 tone = mix(u[1 + k].rgb, u[2 + k].rgb, t - float(k));
color = vec4(mix(tone, c, u[0].y) * p.a, p.a);""")

    private val KERNEL = GpuFx.fx("""color = p;
if (p.a <= 0.0) return;
float k[9];
for (int i = 0; i < 9; i++) k[i] = u[i / 4][i % 4];
vec3 sum = vec3(0.0);
for (int i = 0; i < 9; i++) sum += un(F(t0, at + ivec2(i % 3 - 1, i / 3 - 1))) * k[i];
sum = sum * u[2].y + u[2].z;
if (u[2].w > 0.5) sum = abs(sum);
color = pre(max(sum, 0.0), p.a);""")

    private val GLITCH = GpuFx.fx("""float geo = u[0].x, rgb = u[1].x, scan = u[2].x, spacing = u[2].y, frac = u[2].z, radius = u[3].x, feather = u[3].y;
int layout_ = int(u[2].w), bands = int(u[0].w);
ivec2 full = textureSize(t0, 0), start = ivec2(0), dim = full;
int eye = 0;
if (layout_ == 1 && full.y >= 2) { eye = at.y >= full.y / 2 ? 1 : 0; start.y = eye * (full.y / 2); dim.y = eye == 0 ? full.y / 2 : full.y - full.y / 2; }
if (layout_ == 2 && full.x >= 2) { eye = at.x >= full.x / 2 ? 1 : 0; start.x = eye * (full.x / 2); dim.x = eye == 0 ? full.x / 2 : full.x - full.x / 2; }
ivec2 local = at - start;
vec2 e = vec2(dim), here = vec2(local) + 0.5;
uint band = uint(int(float(local.y) / e.y * float(bands)));
vec2 r[2];
for (int i = 0; i < 2; i++) {
    uint slot = s.y + uint(i);
    bool on = hash1(band, slot, s.x ^ uint(eye * 977)) < 0.35;
    r[i] = on ? vec2((hash1(band, slot + 1u, s.x) * 2.0 - 1.0) * geo, rgb * e.x * 0.01 * (1.0 + hash1(band, slot + 2u, s.x))) : vec2(0.0);
}
vec2 now = mix(r[0], r[1], frac);
float amount = 1.0;
if (radius > 0.0) {
    float lon = (here.x / e.x - 0.5) * 6.2831853, lat = (0.5 - here.y / e.y) * 3.1415927;
    vec3 dir = vec3(cos(lat) * sin(lon), sin(lat), cos(lat) * cos(lon));
    float a = acos(clamp(dot(dir, u[4].xyz), -1.0, 1.0));
    amount = a <= radius ? 1.0 : (feather > 0.0 ? clamp(1.0 - (a - radius) / feather, 0.0, 1.0) : 0.0);
}
color = p;
if (amount <= 0.0) return;
vec2 d = vec2(now.x * e.x * 0.15 * u[0].y, now.x * e.y * 0.15 * u[0].z);
float sx = here.x - d.x * amount, sy = clamp(here.y - d.y * amount, 0.5, e.y - 0.5);
vec4 c[3];
for (int i = 0; i < 3; i++) {
    vec2 q2 = vec2(sx + u[1][i + 1] * now.y * amount, sy) - 0.5;
    ivec2 b = ivec2(floor(q2)); vec2 k = q2 - floor(q2);
    vec4 v4[4];
    for (int n = 0; n < 4; n++) {
        ivec2 j = b + ivec2(n % 2, n / 2);
        if (j.y < 0) { j.y = -1 - j.y; j.x += dim.x / 2; } else if (j.y >= dim.y) { j.y = 2 * dim.y - 1 - j.y; j.x += dim.x / 2; }
        j.y = clamp(j.y, 0, dim.y - 1);
        j.x = ((j.x % dim.x) + dim.x) % dim.x;
        v4[n] = texelFetch(t0, start + j, 0);
    }
    c[i] = mix(mix(v4[0], v4[1], k.x), mix(v4[2], v4[3], k.x), k.y);
}
float dark = local.y % int(spacing) == 0 ? 1.0 - scan * 0.5 : 1.0;
float shade_ = 1.0 - (1.0 - dark) * amount;
color = vec4(c[0].r * shade_, c[1].g * shade_, c[2].b * shade_, max(c[0].a, max(c[1].a, c[2].a)));""")

    private val COLORAMA = GpuFx.HEAD + """float phaseOf(vec3 c, float a, int mode) {
    float v = mode == 1 ? c.r : mode == 2 ? c.g : mode == 3 ? c.b : mode == 4 ? tohsl(c).x : mode == 5 ? tohsl(c).z : mode == 6 ? tohsl(c).y
        : mode == 7 ? max(c.r, max(c.g, c.b)) : mode == 8 ? a : mode == 9 ? 0.0 : luma(c);
    return clamp(v, 0.0, 1.0);
}
float matched(vec3 c, vec3 key, int mode, float tol, float soft) {
    float d;
    if (mode == 2) { vec3 h1 = tohsl(c), h2 = tohsl(key); float dh = abs(h1.x - h2.x); d = min(dh, 1.0 - dh) * 2.0 + (1.0 - min(h1.y, 1.0)) * 0.5; }
    else if (mode == 3) {
        float s1 = c.r + c.g + c.b, s2 = key.r + key.g + key.b;
        vec3 a = s1 > 0.00001 ? c / s1 : vec3(1.0 / 3.0), b = s2 > 0.00001 ? key / s2 : vec3(1.0 / 3.0);
        d = length(a - b) * 1.5;
    } else d = length(c - key) / sqrt(3.0);
    if (d <= tol) return 1.0;
    return soft > 0.0 ? clamp(1.0 - (d - tol) / soft, 0.0, 1.0) : 0.0;
}
void main() {
    ivec2 at = ivec2(gl_FragCoord.xy);
    vec4 p = F(t0, at);
    float a = p.a;
    color = p;
    if (a <= 0.0 && u[1].w < 0.5) return;
    vec3 c = a > 0.0 ? p.rgb / a : vec3(0.0);
    float ph = mod(phaseOf(c, a, int(u[0].y)) * u[0].z + u[0].x, 1.0);
    int count = int(u[3].w), k = count - 1;
    for (int i = 0; i < count; i++) if (u[4 + i].x <= ph) k = i;
    vec3 pc = u[4 + k].yzw;
    if (u[0].w > 0.5) {
        vec4 next = u[4 + (k + 1) % count];
        float span = max(mod(next.x - u[4 + k].x, 1.0), 0.000001);
        pc = mix(pc, next.yzw, clamp(mod(ph - u[4 + k].x, 1.0) / span, 0.0, 1.0));
    }
    vec3 h = tohsl(c), t = tohsl(pc), o = pc;
    int modify = int(u[1].y);
    if (modify == 1) o = vec3(pc.r, c.g, c.b);
    else if (modify == 2) o = vec3(c.r, pc.g, c.b);
    else if (modify == 3) o = vec3(c.r, c.g, pc.b);
    else if (modify == 4) o = fromhsl(vec3(t.x, h.y, h.z));
    else if (modify == 5) o = fromhsl(vec3(h.x, h.y, t.z));
    else if (modify == 6) o = fromhsl(vec3(h.x, t.y, h.z));
    else if (modify == 7) { float m = max(c.r, max(c.g, c.b)), pm = max(pc.r, max(pc.g, pc.b)); o = m > 0.000001 ? c * pm / m : vec3(pm); }
    else if (modify == 8) o = vec3(pc.r, pc.g, c.b);
    else if (modify == 9) o = vec3(c.r, pc.g, pc.b);
    else if (modify == 10) o = vec3(pc.r, c.g, pc.b);
    else if (modify == 11) o = c;
    float newA = u[1].z > 0.5 ? 1.0 : (a > 0.0 ? a : 1.0);
    int mode = int(u[2].x);
    float w = mode == 0 ? 1.0 : matched(c, u[3].rgb, mode, u[2].y, u[2].z);
    float amount = w * u[1].x;
    float oa = a + (newA - a) * amount;
    if (u[2].w < 0.5) oa *= w;
    color = vec4(mix(c, o, amount) * oa, clamp(oa, 0.0, 1.0));
}"""

    private val FRACTAL = GpuFx.HEAD.replace("uniform vec4 u[40];", "uniform vec4 u[76];") + """float cat(float a, float b, float c, float d, float t) { return 0.5 * (2.0 * b + (c - a) * t + (2.0 * a - 5.0 * b + 4.0 * c - d) * t * t + (3.0 * b - a - 3.0 * c + d) * t * t * t); }
vec3 spline(float t) { float r = 1.0 - t; return vec3(0.5 * r * r, 0.5 + t * r, 0.5 * t * t); }
float typed(vec3 q, uint seed, int type) {
    float h = type == 2 ? 0.5 : 0.0;
    vec3 b = floor(vec3(q.xy + h, q.z));
    vec2 t = q.xy + h - b.xy;
    ivec3 i = ivec3(b);
    float n[2];
    for (int z = 0; z < 2; z++) {
        ivec3 o = i + ivec3(0, 0, z);
        if (type == 0) n[z] = lattice(o, seed);
        else if (type == 1) n[z] = mix(mix(lattice(o, seed), lattice(o + ivec3(1,0,0), seed), t.x), mix(lattice(o + ivec3(0,1,0), seed), lattice(o + ivec3(1,1,0), seed), t.x), t.y);
        else if (type == 2) {
            vec3 wx = spline(t.x), wy = spline(t.y), row;
            for (int y = 0; y < 3; y++) row[y] = wx.x * lattice(o + ivec3(-1, y - 1, 0), seed) + wx.y * lattice(o + ivec3(0, y - 1, 0), seed) + wx.z * lattice(o + ivec3(1, y - 1, 0), seed);
            n[z] = dot(wy, row);
        } else {
            float row[4];
            for (int y = 0; y < 4; y++) row[y] = cat(lattice(o + ivec3(-1, y - 1, 0), seed), lattice(o + ivec3(0, y - 1, 0), seed), lattice(o + ivec3(1, y - 1, 0), seed), lattice(o + ivec3(2, y - 1, 0), seed), t.x);
            n[z] = cat(row[0], row[1], row[2], row[3], t.y);
        }
    }
    float v = mix(n[0], n[1], q.z - b.z);
    return type == 2 ? 0.5 + (v - 0.5) * ((181.0 / 231.0) / 0.55) : v;
}
float layer(vec2 q, float z, uint seed) {
    int type = int(u[0].y);
    float t = u[3].x, c = u[3].y;
    if (c <= 0.0) return typed(vec3(q, t + z), seed, type);
    return mix(typed(vec3(q, t + z), seed, type), typed(vec3(q, t - c + z), seed, type), u[3].z);
}
void main() {
    vec2 q = gl_FragCoord.xy;
    int kind = int(u[0].x), count = int(u[0].z);
    float sum = 0.0, best = 0.0;
    for (int o = 0; o < count; o++) {
        vec4 a = u[4 + o * 3], b = u[5 + o * 3], c = u[6 + o * 3];
        vec2 d = q - a.xy;
        vec2 w = vec2((d.x * u[2].y + d.y * u[2].x) / u[2].z, (-d.x * u[2].x + d.y * u[2].y) / u[2].w);
        w = vec2(w.x * a.w + w.y * a.z, -w.x * a.z + w.y * a.w) * b.x;
        float z = b.w;
        uint seed = s.x + uint(o);
        if (kind >= 4 && kind <= 6) {
            float na = layer(w * 0.5, z + 3.1, seed ^ 0x55u) - 0.5;
            float nb = layer(w * 0.5, z + 5.7, seed ^ 0xaau) - 0.5;
            if (kind == 5) { float an = na * 3.0; w = vec2(w.x * cos(an) - w.y * sin(an), w.x * sin(an) + w.y * cos(an)); }
            else w += vec2(na, nb) * 1.5 * c.x;
        }
        float n = layer(w, z, seed);
        float sn = n * 2.0 - 1.0;
        if (kind == 1) n = 1.0 - sn * sn;
        else if (kind == 2) n = 1.0 - abs(sn);
        else if (kind == 3) n = pow(1.0 - abs(sn), 2.0);
        else if (kind == 8) n = 1.0 - pow(clamp(abs(sn) / 0.12, 0.0, 1.0), 2.0);
        if (kind == 7) best = max(best, n * b.y);
        sum += n * b.y * b.z;
    }
    float v = kind == 7 ? best : sum / max(u[0].w, 0.000001);
    v = (v - 0.5) * u[1].x + 0.5 + u[1].y;
    int over = int(u[1].z);
    if (over == 1) v = clamp(0.5 + 0.5 * tanh(2.0 * (v - 0.5)) / tanh(1.0), 0.0, 1.0);
    else if (over == 2) { float t = mod(v, 2.0); v = t > 1.0 ? 2.0 - t : t; }
    else if (over != 3) v = clamp(v, 0.0, 1.0);
    if (u[1].w > 0.5) v = 1.0 - v;
    color = vec4(vec3(v), 1.0);
}"""

    private val BLEND = GpuFx.HEAD + """float lum(vec3 c) { return dot(c, vec3(0.3, 0.59, 0.11)); }
vec3 setlum(vec3 c, float l) {
    c += l - lum(c);
    float m = lum(c), lo = min(c.r, min(c.g, c.b)), hi = max(c.r, max(c.g, c.b));
    if (lo < 0.0) c = m + (c - m) * m / (m - lo);
    if (hi > 1.0) c = m + (c - m) * (1.0 - m) / (hi - m);
    return c;
}
float sat(vec3 c) { return max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)); }
vec3 setsat(vec3 c, float v) { float lo = min(c.r, min(c.g, c.b)), d = sat(c); return d > 0.0 ? (c - lo) * v / d : vec3(0.0); }
float soft(float b, float f) {
    if (f <= 0.5) return b - (1.0 - 2.0 * f) * b * (1.0 - b);
    float d = b <= 0.25 ? ((16.0 * b - 12.0) * b + 4.0) * b : sqrt(b);
    return b + (2.0 * f - 1.0) * (d - b);
}
vec3 hard(vec3 b, vec3 f) { return mix(2.0 * b * f, 1.0 - 2.0 * (1.0 - b) * (1.0 - f), step(vec3(0.5), f)); }
vec3 mixed(vec3 b, vec3 f, int m) {
    if (m == 2) return min(b + f, 1.0);
    if (m == 3) return b * f;
    if (m == 4) return b + f - b * f;
    if (m == 5) return hard(f, b);
    if (m == 6) return vec3(soft(b.r, f.r), soft(b.g, f.g), soft(b.b, f.b));
    if (m == 7) return hard(b, f);
    if (m == 8) return min(b / max(1.0 - f, 0.000001), 1.0) * step(vec3(0.000001), b);
    if (m == 9) return 1.0 - min((1.0 - b) / max(f, 0.000001), 1.0) * step(vec3(0.000001), 1.0 - b);
    if (m == 10) return min(b, f);
    if (m == 11) return max(b, f);
    if (m == 12) return abs(b - f);
    if (m == 13) return b + f - 2.0 * b * f;
    if (m == 14) return setlum(setsat(f, sat(b)), lum(b));
    if (m == 15) return setlum(setsat(b, sat(f)), lum(b));
    if (m == 16) return setlum(f, lum(b));
    if (m == 17) return setlum(b, lum(f));
    return f;
}
void main() {
    ivec2 at = ivec2(gl_FragCoord.xy);
    vec4 p = F(t0, at);
    float v = F(t1, at).r, op_ = u[0].x, keep = u[0].z;
    int m = int(u[0].y);
    vec4 src = vec4(vec3(v * op_), op_), o = src;
    if (m > 0) {
        float a = op_ + p.a * (1.0 - op_);
        o = vec4(src.rgb * (1.0 - p.a) + p.rgb * (1.0 - op_) + mixed(un(p), vec3(v), m) * op_ * p.a, a);
        if (m == 18) o = p * op_;
        else if (m == 19) o = p * (v * op_);
        else if (m == 20) o = p * (1.0 - op_);
        else if (m == 21) o = p * (1.0 - v * op_);
        else if (m == 22) o.a = min(p.a + op_, 1.0);
        else if (m == 23) o = vec4(min(p.rgb * (1.0 - op_) + src.rgb, 1.0), a);
    }
    color = p * keep + o * p.a * (1.0 - keep);
}"""
}

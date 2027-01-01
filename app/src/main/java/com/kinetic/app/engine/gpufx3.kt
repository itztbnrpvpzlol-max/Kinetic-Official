package com.kinetic.app.engine

import kotlin.math.*

internal object GpuFx3 {
    private val none = IntArray(4)
    private fun f(vararg x: Float) = x

    fun texturize(p: FxIn): FxOp {
        val k = p.v("textureContrast")
        val a = p.v("lightDirection") * 6.2831855f / 360f
        if (k == 0f) return FxOp(0f) { t, _ -> t }
        val other = p.texture
        val mode = p.v("texturePlacement").roundToInt().toFloat()
        return FxOp(0f) { t, m ->
            var map = if (other == null) shade(HEIGHT, t.w, t.h, f(0f, 0f, 0f, 0f), none, t)
                else shade(PLACE, t.w, t.h, f(m.toFloat(), p.scale, mode, 0f, other.width, other.height, p.lw, p.lh), none, image(other))
            val soft = 0.7f * p.scale
            if (soft > 0.05f) map = fit(blur(map, soft, soft, true), t.w, t.h)
            shade(EMBOSS, t.w, t.h, f(k, cos(a), -sin(a), 0f), none, t, map)
        }
    }

    private fun FxHost.flow(now: GpuEffects.Tex, before: GpuEffects.Tex): GpuEffects.Tex {
        fun small(x: GpuEffects.Tex): GpuEffects.Tex {
            val half = fit(x, max(x.w / 2, 1), max(x.h / 2, 1))
            return fit(half, max(x.w / 4, 1), max(x.h / 4, 1))
        }
        val a = small(now)
        val b = small(before)
        val raw = shade(FLOW, max(a.w / 2, 1), max(a.h / 2, 1), f(now.w.toFloat() / a.w, now.h.toFloat() / a.h, 0f, 0f), none, a, b)
        return shade(SMOOTH, raw.w, raw.h, f(0f, 0f, 0f, 0f), none, raw)
    }

    fun motion(p: FxIn): FxOp {
        val angle = p.v("shutterAngle").coerceAtLeast(0f)
        val samples = p.v("shutterSamples").roundToInt().coerceIn(8, 32)
        return FxOp(0f) { t, _ ->
            val old = previous(p.seed, t, p.time)
            if (old == null || angle <= 0f) t else {
                val (before, gap) = old
                val length = (angle / 360f) * (1f / 30f) / gap
                shade(STREAK, t.w, t.h, f(length, samples.toFloat(), 0f, 0f), none, t, flow(t, before))
            }
        }
    }

    fun deblur(p: FxIn): FxOp {
        val sensitivity = p.v("shakeSensitivity").coerceIn(0f, 100f)
        val threshold = 1f + max(p.v("threshold"), 0f) / 100f * (100f - sensitivity) / 50f
        val strength = (p.v("strength") / 100f).coerceIn(1f, 2f)
        val step = (p.v("patchSize") * p.scale / 8f).coerceIn(1f, 8f)
        val show = if (p.v("showBlurryFrames") >= 0.5f) 1f else 0f
        return FxOp(0f) { t, _ ->
            val old = previous(p.seed, t, p.time)
            if (old == null) t else {
                val before = old.first
                shade(DEBLUR, t.w, t.h, f(threshold, strength, step.roundToInt().toFloat(), show), none, t, before, flow(t, before))
            }
        }
    }

    private val HEIGHT = GpuFx.fx("color = vec4(vec3(luma(p.rgb)), 1.0);")

    private val PLACE = GpuFx.fx("""vec2 at_ = (q - u[0].x) / u[0].y, os = u[1].xy, ls = u[1].zw;
int mode = int(u[0].z);
vec2 w = mode == 0 ? mod(at_, os) : (mode == 1 ? at_ + (os - ls) * 0.5 : at_ * os / ls);
vec2 n = w / os;
bool inside = n.x >= 0.0 && n.y >= 0.0 && n.x <= 1.0 && n.y <= 1.0;
color = vec4(vec3(inside ? luma(textureLod(t0, n, 0.0).rgb) : 0.0), 1.0);""")

    private val EMBOSS = GpuFx.fx("""float gx = (F(t1, at + ivec2(1, 0)).r - F(t1, at - ivec2(1, 0)).r) * 0.5;
float gy = (F(t1, at + ivec2(0, 1)).r - F(t1, at - ivec2(0, 1)).r) * 0.5;
color = vec4(p.rgb * max(1.0 - u[0].x * 4.0 * (gx * u[0].y + gy * u[0].z), 0.0), p.a);""")

    private val FLOW = GpuFx.fx("""ivec2 c = at * 2 + 1;
float best = 1e9; vec2 move = vec2(0.0);
for (int y = -6; y <= 6; y++) for (int x = -6; x <= 6; x++) {
    float cost = 0.004 * length(vec2(x, y));
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        ivec2 o = c + ivec2(i, j) * 2;
        vec4 d = abs(F(t0, o) - F(t1, o - ivec2(x, y)));
        cost += (d.r + d.g + d.b + d.a) / 9.0;
    }
    if (cost < best) { best = cost; move = vec2(x, y); }
}
color = vec4(move * u[0].xy, 0.0, 1.0);""")

    private val SMOOTH = GpuFx.fx("""vec2 sum = vec2(0.0);
for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) sum += F(t0, at + ivec2(x, y)).rg;
color = vec4(sum / 9.0, 0.0, 1.0);""")

    private val STREAK = GpuFx.fx("""vec2 d = BC(t1, q / size * vec2(textureSize(t1, 0))).rg * u[0].x;
int n = int(u[0].y);
color = p;
if (length(d) < 0.5) return;
vec4 sum = vec4(0.0);
for (int i = 0; i < n; i++) sum += BC(t0, q + d * (float(i) / float(n - 1) - 0.5));
color = sum / float(n);""")

    private val DEBLUR = GpuFx.HEAD + """float edge(sampler2D m, vec2 c) {
    float l = luma(BC(m, c).rgb);
    return abs(luma(BC(m, c + vec2(1.0, 0.0)).rgb) + luma(BC(m, c - vec2(1.0, 0.0)).rgb) + luma(BC(m, c + vec2(0.0, 1.0)).rgb) + luma(BC(m, c - vec2(0.0, 1.0)).rgb) - 4.0 * l);
}
void main() {
    vec2 q = gl_FragCoord.xy;
    ivec2 at = ivec2(q);
    vec4 p = F(t0, at);
    vec2 d = BC(t2, q / size * vec2(textureSize(t2, 0))).rg;
    float now = 0.0, old = 0.0, step_ = u[0].z;
    for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
        vec2 o = vec2(x, y) * step_;
        now += edge(t0, q + o);
        old += edge(t1, q + o - d);
    }
    color = p;
    if (old <= now * u[0].x + 0.01) return;
    vec4 w = BC(t1, q - d);
    vec4 soft = (BC(t1, q - d + vec2(1.0, 0.0)) + BC(t1, q - d - vec2(1.0, 0.0)) + BC(t1, q - d + vec2(0.0, 1.0)) + BC(t1, q - d - vec2(0.0, 1.0))) * 0.25;
    float trust = 1.0 - smooth01(0.12, 0.3, length(w.rgb - p.rgb));
    vec4 o = mix(p, clamp(w + (w - soft) * (u[0].y - 1.0), 0.0, 1.0), trust);
    o.rgb = min(o.rgb, vec3(o.a));
    color = u[0].w > 0.5 ? vec4(mix(o.rgb, vec3(o.a, 0.0, 0.0), 0.5), o.a) : o;
}"""
}

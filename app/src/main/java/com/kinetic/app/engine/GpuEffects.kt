package com.kinetic.app.engine

import android.graphics.Bitmap
import android.opengl.*
import android.opengl.GLES30 as G
import com.kinetic.app.model.EffectInstance
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * GLES3 half-float versions of EffectCraft's Gaussian Blur and Glow, using the same math.
 * Runs on its own thread and EGL context so it never disturbs the preview or export contexts.
 * Returns null for anything it can't do; the caller then uses the CPU engine.
 */
object GpuEffects {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "KineticGpuEffects") }
    private var ready: Boolean? = null
    private var program = 0

    private sealed class Pass(val pad: Float)
    private class Blur(val sx: Float, val sy: Float, val repeat: Boolean, pad: Float) : Pass(pad)
    private class Glow(val thr: Float, val sigma: Float, val kx: Float, val ky: Float,
                       val intensity: Float, val mode: Int, val alphaBased: Boolean, pad: Float) : Pass(pad)

    /** Kinetic's own Glow: a hot core and a wide soft skirt from four blur sizes. */
    private class Bloom(val threshold: Float, val smooth: Float, val sigma: Float, val falloff: Float,
                        val gain: Float, val tint: FloatArray, val tintAmount: Float, val chroma: Float,
                        val add: Boolean, val glowOnly: Boolean) : Pass(if (sigma > 0f) sigma * 3f + 2f else 0f)

    /** kind: 0 spin, 1 zoom for Radial Blur; the effect's type or mode for the other two. */
    private class Radial(val effect: Int, val cx: Float, val cy: Float, val amount: Float,
                         val kind: Int, val quality: Float) : Pass(0f)

    private const val GLOW_GAIN = 8f

    fun process(source: Bitmap, effects: List<EffectInstance>, time: Float, layerWidth: Float,
                layerHeight: Float, maxPixels: Int, adjustment: Boolean): EffectStackRunner.Effected? {
        if (effects.isEmpty() || (adjustment && effects.any { it.effectId != "kinetic.glow" }) || ready == false || layerWidth <= 0f ||
            source.config != Bitmap.Config.ARGB_8888 || !source.isPremultiplied) return null
        val scale = source.width / layerWidth
        val passes = effects.map { parse(it, time, scale, layerWidth, layerHeight) ?: return null }
        return runCatching {
            thread.submit(Callable { if (init()) render(source, passes, maxPixels, layerWidth, layerHeight) else null }).get()
        }.getOrNull()
    }

    private fun parse(effect: EffectInstance, time: Float, scale: Float, layerWidth: Float, layerHeight: Float): Pass? {
        val spec = EffectCatalog.find(effect.effectId) ?: return null
        val id = spec.renderId ?: effect.effectId
        fun v(name: String): Float? = spec.params.firstOrNull { it.id == name }?.components?.firstOrNull()
            ?.let { effect.parameterAt(it.key, time, it.default) }
        fun dims(name: String) = when (v(name)?.roundToInt()) { 1 -> 1f to 0f; 2 -> 0f to 1f; else -> 1f to 1f }
        /** A point parameter in source-bitmap pixels; stored as a fraction of the layer. */
        fun point(name: String): Pair<Float, Float>? {
            val parts = spec.params.firstOrNull { it.id == name }?.components ?: return null
            if (parts.size < 2) return null
            return effect.parameterAt(parts[0].key, time, parts[0].default) * layerWidth * scale to
                effect.parameterAt(parts[1].key, time, parts[1].default) * layerHeight * scale
        }
        return when (id) {
            "kinetic.glow" -> {
                fun channel(suffix: String) = effect.parameterAt("tintColor.$suffix", time, 1f).coerceIn(0f, 1f)
                Bloom(
                    threshold = (v("threshold") ?: 40f) / 100f,
                    smooth = (v("smooth") ?: 40f) / 100f,
                    sigma = (v("radius") ?: 60f).coerceIn(0f, 100f) * 1.1f * scale,
                    falloff = (v("falloff") ?: 15f).coerceIn(0f, 100f) / 100f,
                    // Curved so that high exposure brightens without turning letters into a blob.
                    gain = ((v("exposure") ?: 140f).coerceAtLeast(0f) / 140f).pow(0.4f) * GLOW_GAIN,
                    tint = floatArrayOf(channel("r"), channel("g"), channel("b")),
                    tintAmount = if ((v("tint") ?: 0f) >= 0.5f) (v("tintAmount") ?: 100f) / 100f else 0f,
                    chroma = (v("chromatic") ?: 0f) / 100f * 14f * scale,
                    add = (v("addMode") ?: 0f) >= 0.5f,
                    glowOnly = (v("glowOnly") ?: 0f) >= 0.5f
                )
            }
            "ec.blur.radial" -> {
                val (cx, cy) = point("center") ?: return null
                val zoom = (v("type") ?: 0f).roundToInt() == 1
                val amount = v("amount") ?: return null
                Radial(6, cx, cy, if (zoom) amount / 100f else amount, if (zoom) 1 else 0, 0f)
            }
            "ec.blur.ccradial" -> {
                val (cx, cy) = point("center") ?: return null
                Radial(7, cx, cy, v("amount") ?: return null, (v("type") ?: 1f).roundToInt(),
                    (v("quality") ?: 50f).coerceIn(1f, 100f))
            }
            "ec.blur.ccradialfast" -> {
                val (cx, cy) = point("center") ?: return null
                val s = ((v("amount") ?: return null) / 100f).coerceIn(0f, 1f) * 0.5f
                Radial(8, cx, cy, s, (v("zoom") ?: 0f).roundToInt(), 0f)
            }
            "ec.blur.gaussian" -> {
                val s = max(0f, v("blurriness") ?: return null) * 0.5f * scale
                val (kx, ky) = dims("dimensions")
                val repeat = (v("repeatEdge") ?: 0f) >= 0.5f
                Blur(s * kx, s * ky, repeat, if (repeat) 0f else ceil(s * 3f))
            }
            "ec.stylize.glow" -> {
                // Only Original Colors with the Add operation; other modes stay on the CPU.
                if ((v("colors") ?: 0f).roundToInt() != 0 || (v("glowOperation") ?: 1f).roundToInt() != 1) return null
                val radius = (v("radius") ?: return null) * scale
                val (kx, ky) = dims("glowDimensions")
                Glow((v("threshold") ?: 60f) / 100f, max(radius * 0.384f, 0.5f), kx, ky, v("intensity") ?: 1f,
                    (v("operation") ?: 0f).roundToInt(), (v("based") ?: 1f).roundToInt() == 0, ceil(max(radius * 0.384f, 0.5f) * 15f) + 2f)
            }
            else -> null
        }
    }

    private fun init(): Boolean {
        ready?.let { ok -> return ok }
        val ok = runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1))
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE,
                EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            val ext = G.glGetString(G.GL_EXTENSIONS).orEmpty()
            check("color_buffer_half_float" in ext || "color_buffer_float" in ext)
            program = link()
        }.isSuccess
        ready = ok
        return ok
    }

    private class Tex(val id: Int, val fbo: Int, val w: Int, val h: Int)

    private fun texture(w: Int, h: Int): Int {
        val id = IntArray(1)
        G.glGenTextures(1, id, 0)
        G.glBindTexture(G.GL_TEXTURE_2D, id[0])
        for ((k, value) in listOf(G.GL_TEXTURE_MIN_FILTER to G.GL_LINEAR, G.GL_TEXTURE_MAG_FILTER to G.GL_LINEAR,
            G.GL_TEXTURE_WRAP_S to G.GL_CLAMP_TO_EDGE, G.GL_TEXTURE_WRAP_T to G.GL_CLAMP_TO_EDGE))
            G.glTexParameteri(G.GL_TEXTURE_2D, k, value)
        return id[0]
    }

    private fun uniform(name: String) = G.glGetUniformLocation(program, name)

    private fun render(source: Bitmap, passes: List<Pass>, maxPixels: Int, lw: Float, lh: Float): EffectStackRunner.Effected? {
        val owned = ArrayList<Tex>()
        val inputId = intArrayOf(0)
        val limit = IntArray(1).also { G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        fun target(w: Int, h: Int, format: Int = G.GL_RGBA16F, type: Int = G.GL_HALF_FLOAT): Tex {
            val id = texture(w, h)
            G.glTexImage2D(G.GL_TEXTURE_2D, 0, format, w, h, 0, G.GL_RGBA, type, null)
            val fbo = IntArray(1)
            G.glGenFramebuffers(1, fbo, 0)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[0])
            G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, id, 0)
            val tex = Tex(id, fbo[0], w, h).also { owned.add(it) }
            check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE)
            G.glClearColor(0f, 0f, 0f, 0f)
            G.glClear(G.GL_COLOR_BUFFER_BIT)
            return tex
        }
        /** Samples [src] into [dst]; [pad] is the margin of dst around src, in dst pixels. */
        fun draw(src: Int, dst: Tex, mode: Int, pad: Int = 0, extra: () -> Unit = {}) {
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, dst.fbo)
            G.glViewport(0, 0, dst.w, dst.h)
            G.glUseProgram(program)
            G.glUniform1i(uniform("mode"), mode)
            G.glUniform1i(uniform("tex"), 0)
            G.glUniform1i(uniform("other"), 1)
            G.glUniform2f(uniform("size"), dst.w.toFloat(), dst.h.toFloat())
            G.glUniform1f(uniform("pad"), pad.toFloat())
            extra()
            G.glActiveTexture(G.GL_TEXTURE0)
            G.glBindTexture(G.GL_TEXTURE_2D, src)
            G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
        }
        fun blur(input: Tex, sx: Float, sy: Float, repeat: Boolean): Tex {
            // Large radii are blurred at reduced size, which keeps the tap count small.
            var current = input
            var factor = 1
            while (max(sx, sy) / factor > 8f && min(current.w, current.h) > 8) {
                val half = target(max(1, current.w / 2), max(1, current.h / 2))
                draw(current.id, half, 0)
                current = half
                factor *= 2
            }
            for ((sigma, x, y) in listOf(Triple(sx / factor, 1f, 0f), Triple(sy / factor, 0f, 1f))) {
                if (sigma <= 0.05f) continue
                val out = target(current.w, current.h)
                val w = current.w
                val h = current.h
                draw(current.id, out, 1) {
                    G.glUniform2f(uniform("step_"), x / w, y / h)
                    G.glUniform1f(uniform("sigma"), sigma)
                    G.glUniform1i(uniform("clampEdge"), if (repeat) 1 else 0)
                }
                current = out
            }
            return current
        }
        try {
            inputId[0] = texture(source.width, source.height)
            GLUtils.texImage2D(G.GL_TEXTURE_2D, 0, source, 0)
            var current = target(source.width, source.height)
            draw(inputId[0], current, 0)
            var margin = 0
            for (pass in passes) {
                if (pass is Radial) {
                    if (abs(pass.amount) < 1e-6f) continue
                    // The centre is relative to the layer, which sits `margin` pixels inside the buffer.
                    val cx = pass.cx + margin
                    val cy = pass.cy + margin
                    var pad = 0
                    if (pass.effect == 8) {
                        // Fast Radial Blur streaks past the edge; same growth as the CPU kernel.
                        val far = maxOf(
                            hypot(cx, cy), hypot(current.w - cx, cy),
                            hypot(cx, current.h - cy), hypot(current.w - cx, current.h - cy)
                        )
                        val want = min(ceil(far * pass.amount / (1f - pass.amount)) + 1f, 4096f).toInt()
                        val w = current.w + want * 2
                        val h = current.h + want * 2
                        if (w <= limit && h <= limit &&
                            w.toLong() * h <= max(maxPixels.toLong(), source.width.toLong() * source.height)) pad = want
                    }
                    val input = current
                    val out = target(input.w + pad * 2, input.h + pad * 2)
                    draw(input.id, out, pass.effect, pad) {
                        G.glUniform2f(uniform("center"), cx, cy)
                        G.glUniform2f(uniform("inSize"), input.w.toFloat(), input.h.toFloat())
                        G.glUniform1f(uniform("amount"), pass.amount)
                        G.glUniform1f(uniform("quality"), pass.quality)
                        G.glUniform1i(uniform("kind"), pass.kind)
                    }
                    current = out
                    margin += pad
                    continue
                }
                // As much margin as the pixel budget allows, so a big glow is never cut to the layer box.
                var pad = pass.pad.toInt()
                while (pad > 0 && (current.w + pad * 2 > limit || current.h + pad * 2 > limit ||
                        (current.w + pad * 2L) * (current.h + pad * 2L) > maxPixels)) pad = pad * 3 / 4
                val base = target(current.w + pad * 2, current.h + pad * 2)
                draw(current.id, base, 0, pad)
                margin += pad
                current = when (pass) {
                    is Radial -> error("radial passes are handled above")
                    is Bloom -> {
                        val bright = target(base.w, base.h)
                        draw(base.id, bright, 9) {
                            G.glUniform1f(uniform("thr"), pass.threshold)
                            G.glUniform1f(uniform("amount"), pass.smooth)
                        }
                        // Tightest to widest. Falloff takes weight away from the wide layers.
                        var sum = target(base.w, base.h)
                        var weight = 1f
                        var total = 0f
                        for (spread in floatArrayOf(0.07f, 0.18f, 0.42f, 1f)) {
                            val soft = blur(bright, pass.sigma * spread, pass.sigma * spread, false)
                            val next = target(base.w, base.h)
                            val below = sum
                            val share = weight
                            draw(soft.id, next, 10) {
                                G.glActiveTexture(G.GL_TEXTURE1)
                                G.glBindTexture(G.GL_TEXTURE_2D, below.id)
                                G.glUniform1f(uniform("amount"), share)
                            }
                            sum = next
                            total += weight
                            weight *= 1f - pass.falloff * 0.8f
                        }
                        val out = target(base.w, base.h)
                        val light = sum
                        draw(base.id, out, 11) {
                            G.glActiveTexture(G.GL_TEXTURE1)
                            G.glBindTexture(G.GL_TEXTURE_2D, light.id)
                            G.glUniform1f(uniform("intensity"), pass.gain / total)
                            G.glUniform1f(uniform("amount"), pass.tintAmount)
                            G.glUniform1f(uniform("quality"), pass.chroma)
                            G.glUniform3f(uniform("tintColor"), pass.tint[0], pass.tint[1], pass.tint[2])
                            G.glUniform1i(uniform("kind"), if (pass.glowOnly) 2 else if (pass.add) 1 else 0)
                        }
                        out
                    }
                    is Blur -> blur(base, pass.sx, pass.sy, pass.repeat)
                    is Glow -> {
                        val bright = target(base.w, base.h)
                        draw(base.id, bright, 2) {
                            G.glUniform1f(uniform("thr"), pass.thr)
                            G.glUniform1i(uniform("alphaBased"), if (pass.alphaBased) 1 else 0)
                        }
                        // Tight core, soft body and wide falloff, added together in half float.
                        var glow = target(base.w, base.h)
                        for ((spread, weight) in listOf(1f to 0.6f, 2.5f to 0.65f, 6f to 0.55f)) {
                            val layer = blur(bright, pass.sigma * spread * pass.kx, pass.sigma * spread * pass.ky, false)
                            val sum = target(base.w, base.h)
                            val below = glow
                            draw(layer.id, sum, 5) {
                                G.glUniform1f(uniform("intensity"), weight)
                                G.glActiveTexture(G.GL_TEXTURE1)
                                G.glBindTexture(G.GL_TEXTURE_2D, below.id)
                            }
                            glow = sum
                        }
                        val out = target(base.w, base.h)
                        draw(base.id, out, 3) {
                            G.glUniform1f(uniform("intensity"), pass.intensity)
                            G.glUniform1i(uniform("composite"), pass.mode)
                            G.glUniform1i(uniform("alphaBased"), if (pass.alphaBased) 1 else 0)
                            G.glActiveTexture(G.GL_TEXTURE1)
                            G.glBindTexture(G.GL_TEXTURE_2D, glow.id)
                        }
                        out
                    }
                }
                if (current.w != base.w || current.h != base.h) {
                    val full = target(base.w, base.h)
                    draw(current.id, full, 0)
                    current = full
                }
            }
            val bytes = target(current.w, current.h, G.GL_RGBA8, G.GL_UNSIGNED_BYTE)
            draw(current.id, bytes, 4)
            val buffer = ByteBuffer.allocateDirect(bytes.w * bytes.h * 4).order(ByteOrder.nativeOrder())
            G.glReadPixels(0, 0, bytes.w, bytes.h, G.GL_RGBA, G.GL_UNSIGNED_BYTE, buffer)
            if (G.glGetError() != G.GL_NO_ERROR) return null
            val result = Bitmap.createBitmap(bytes.w, bytes.h, Bitmap.Config.ARGB_8888)
            result.copyPixelsFromBuffer(buffer)
            val mx = margin * lw / source.width
            val my = margin * lh / source.height
            return EffectStackRunner.Effected(result, mx, my, mx, my)
        } finally {
            owned.forEach { G.glDeleteFramebuffers(1, intArrayOf(it.fbo), 0); G.glDeleteTextures(1, intArrayOf(it.id), 0) }
            G.glDeleteTextures(1, inputId, 0)
        }
    }

    private fun link(): Int {
        val vertex = """#version 300 es
            void main() { vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2); gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0); }"""
        val fragment = """#version 300 es
            precision highp float;
            const int SAMPLES = 32;
            uniform sampler2D tex, other;
            uniform int mode, clampEdge, alphaBased, composite, kind;
            uniform vec2 center, inSize;
            uniform float amount, quality;
            uniform vec3 tintColor;
            uniform vec2 size, step_;
            uniform float pad, sigma, thr, intensity;
            out vec4 color;
            vec4 at(vec2 uv) {
                if (clampEdge == 0 && (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0)) return vec4(0.0);
                return texture(tex, uv);
            }
            // Bilinear sample at a pixel position. Outside the image is transparent.
            vec4 px(vec2 q) {
                vec2 cover = clamp(q + 0.5, 0.0, 1.0) * clamp(inSize + 0.5 - q, 0.0, 1.0);
                return textureLod(tex, clamp(q, vec2(0.5), inSize - 0.5) / inSize, 0.0) * (cover.x * cover.y);
            }
            // The three radial blurs, sample for sample as in the CPU engine.
            vec4 radial(vec2 at_) {
                vec2 d = at_ - center;
                if (mode == 6) {
                    vec4 sum = vec4(0.0);
                    for (int i = 0; i < SAMPLES; i++) {
                        float t = float(i) / float(SAMPLES - 1) - 0.5;
                        vec2 q;
                        if (kind == 1) {
                            float k = abs(amount) <= 2.0 ? 1.0 + t * amount : (t + 0.5) * (1.0 + abs(amount) / 2.0);
                            q = center + d * k;
                        } else {
                            float a = radians(t * amount);
                            q = center + vec2(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));
                        }
                        // Radial Blur repeats the edge pixels.
                        sum += textureLod(tex, clamp(q, vec2(0.5), inSize - 0.5) / inSize, 0.0);
                    }
                    return sum / float(SAMPLES);
                }
                if (mode == 7) {
                    float zoom = clamp(amount / 100.0, -1.0, 1.0) * 0.5;
                    float arc = radians(amount) * 0.25;
                    float span = length(d) * (kind >= 3 ? abs(arc) : abs(zoom));
                    int n = int(clamp(ceil(span * quality / 50.0), 1.0, 256.0));
                    if (n <= 1) return px(at_);
                    vec4 sum = vec4(0.0); float total = 0.0;
                    for (int i = 0; i < n; i++) {
                        float t = float(i) / float(n - 1);
                        vec2 q; float w = 1.0;
                        if (kind == 0) q = center + d * (1.0 - zoom * t);
                        else if (kind == 1) { q = center + d * (1.0 - zoom * t); w = 1.0 - t + 0.05; }
                        else if (kind == 2) q = center + d * (1.0 + zoom * (t - 0.5));
                        else {
                            float a = arc * (t - 0.5);
                            q = center + vec2(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));
                            if (kind == 4) w = 1.0 - abs(2.0 * t - 1.0) + 0.05;
                        }
                        sum += px(q) * w; total += w;
                    }
                    return sum / total;
                }
                int n = int(clamp(ceil(length(d) * amount), 2.0, 64.0));
                vec4 acc = vec4(kind == 1 ? -1.0e9 : (kind == 2 ? 1.0e9 : 0.0));
                for (int i = 0; i < n; i++) {
                    vec4 s = px(center + d * (1.0 - amount * float(i) / float(n - 1)));
                    if (kind == 1) acc = max(acc, s);
                    else if (kind == 2) acc = min(acc, s);
                    else acc += s / float(n);
                }
                acc.rgb = max(min(acc.rgb, vec3(acc.a)), vec3(0.0));
                acc.a = clamp(acc.a, 0.0, 1.0);
                return acc;
            }
            void main() {
                if (mode >= 6 && mode <= 8) { color = radial(gl_FragCoord.xy - pad); return; }
                if (mode >= 9) {
                    vec2 p = gl_FragCoord.xy / size;
                    if (mode == 9) {
                        // Keep what is brighter than the threshold, with a soft knee.
                        vec4 c = texture(tex, p);
                        float level = max(c.r, max(c.g, c.b));
                        color = c * smoothstep(thr - amount * 0.5 - 0.001, thr + amount * 0.5 + 0.001, level);
                    } else if (mode == 10) {
                        color = texture(other, p) + texture(tex, p) * amount;
                    } else {
                        vec4 s = texture(tex, p);
                        vec2 split = vec2(quality / size.x, 0.0);
                        vec3 g = vec3(texture(other, p + split).r, texture(other, p).g, texture(other, p - split).b);
                        // Exponential exposure: the core goes white-hot without hard clipping.
                        vec3 light = 1.0 - exp(-g * intensity);
                        float level = max(light.r, max(light.g, light.b));
                        light = mix(light, level * tintColor, amount);
                        float strength = max(light.r, max(light.g, light.b));
                        if (kind == 2) color = vec4(light, strength);
                        else {
                            vec3 rgb = kind == 1 ? min(s.rgb + light, vec3(1.0)) : s.rgb + light * (1.0 - s.rgb);
                            float a = s.a + strength * (1.0 - s.a);
                            color = vec4(min(rgb, vec3(a)), a);
                        }
                    }
                    return;
                }
                vec2 uv = gl_FragCoord.xy / size;
                if (mode == 0) {
                    vec2 s = (gl_FragCoord.xy - pad) / (size - 2.0 * pad);
                    color = (s.x < 0.0 || s.y < 0.0 || s.x > 1.0 || s.y > 1.0) ? vec4(0.0) : texture(tex, s);
                } else if (mode == 1) {
                    int r = int(min(ceil(sigma * 3.0), 32.0));
                    vec4 sum = vec4(0.0); float total = 0.0;
                    for (int i = -r; i <= r; i++) {
                        float w = exp(-float(i * i) / (2.0 * sigma * sigma));
                        sum += at(uv + step_ * float(i)) * w; total += w;
                    }
                    color = sum / total;
                } else if (mode == 2) {
                    vec4 p = texture(tex, uv);
                    if (p.a <= 0.0) { color = vec4(0.0); }
                    else if (alphaBased == 1) {
                        float k = clamp((p.a - thr) / max(1.0 - thr, 0.001), 0.0, 1.0);
                        color = vec4(p.rgb * k, k * p.a);
                    } else {
                        vec3 c = clamp(8.0 * (p.rgb / p.a - thr + 0.0611), 0.0, 1.0) * 1.5 * p.a;
                        color = vec4(c, p.a);
                    }
                } else if (mode == 5) {
                    color = texture(other, uv) + texture(tex, uv) * intensity;
                } else if (mode == 3) {
                    vec4 o = texture(tex, uv);
                    vec4 g = texture(other, uv);
                    g.rgb *= intensity; if (alphaBased == 1) g.a *= intensity;
                    if (composite == 1) o += g * (1.0 - o.a);
                    else if (composite == 2) o = g;
                    else {
                        o.rgb += g.rgb;
                        // Coverage follows the light, so the halo isn't clipped away outside the shape.
                        o.a = max(o.a + g.a * (1.0 - o.a), min(max(o.r, max(o.g, o.b)), 1.0));
                    }
                    o.a = clamp(o.a, 0.0, 1.0);
                    color = o;
                } else {
                    vec4 p = texture(tex, uv);
                    float a = clamp(p.a, 0.0, 1.0);
                    color = vec4(clamp(p.rgb, 0.0, a), a);
                }
            }"""
        fun compile(type: Int, code: String): Int {
            val shader = G.glCreateShader(type)
            G.glShaderSource(shader, code.trimIndent().trim())
            G.glCompileShader(shader)
            val ok = IntArray(1)
            G.glGetShaderiv(shader, G.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { G.glGetShaderInfoLog(shader) }
            return shader
        }
        val id = G.glCreateProgram()
        G.glAttachShader(id, compile(G.GL_VERTEX_SHADER, vertex))
        G.glAttachShader(id, compile(G.GL_FRAGMENT_SHADER, fragment))
        G.glLinkProgram(id)
        val ok = IntArray(1)
        G.glGetProgramiv(id, G.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { G.glGetProgramInfoLog(id) }
        return id
    }
}

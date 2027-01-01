package com.kinetic.app.engine

import android.graphics.Bitmap
import android.opengl.*
import android.opengl.GLES30 as G
import com.kinetic.app.model.EffectInstance
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import android.opengl.GLUtils
import kotlin.math.*

/**
 * GLES3 half-float versions of EffectCraft effects.
 * Runs on its own thread and EGL context so it never disturbs the preview or export contexts.
 * Returns null for anything it can't do; the caller then uses the CPU engine.
 */
object GpuEffects {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "KineticGpuEffects") }
    private var ready: Boolean? = null
    private var program = 0
    private var warpProgram = 0
    private var styleProgram = 0

    private sealed class Pass(val pad: Float)
    private class Blur(val sx: Float, val sy: Float, val repeat: Boolean, pad: Float) : Pass(pad)
    /** Kinetic's own Glow: a hot core and a wide soft skirt from four blur sizes. */
    private class Bloom(val threshold: Float, val smooth: Float, val sigma: Float, val falloff: Float,
                        val gain: Float, val tint: FloatArray, val tintAmount: Float, val chroma: Float,
                        val add: Boolean, val glowOnly: Boolean) : Pass(if (sigma > 0f) sigma * 3f + 2f else 0f)

    /** kind: 0 spin, 1 zoom for Radial Blur; the effect's type or mode for the other two. */
    private class Radial(val effect: Int, val cx: Float, val cy: Float, val amount: Float,
                         val kind: Int, val quality: Float) : Pass(0f)

    private class Warp(val kind: Int, val cx: Float, val cy: Float, val a: FloatArray,
                       val b: FloatArray = floatArrayOf(0f, 0f, 0f, 0f), pad: Float = 0f, val clamp: Boolean = false) : Pass(pad)

    private class Style(val kind: Int, val a: FloatArray = FloatArray(4), val b: FloatArray = FloatArray(4),
                        val cx: Float = 0f, val cy: Float = 0f, pad: Float = 0f, val repeat: Boolean = false) : Pass(pad)
    private class Box(val radius: Float, val times: Int, val x: Boolean, val y: Boolean, val repeat: Boolean, pad: Float) : Pass(pad)
    private class Sharp(val amount: Float, val sigma: Float, val threshold: Float) : Pass(0f)
    private class Split(val sigma: FloatArray, val x: Float, val y: Float, val repeat: Boolean, pad: Float) : Pass(pad)
    private class Tiles(val across: Float, val down: Float) : Pass(0f)
    private class Custom(val op: FxOp) : Pass(op.pad)

    internal class Held(var time: Float, var now: Tex) {
        var before: Tex? = null
        var gap = 0f
    }

    private val extras = HashMap<String, Int>()
    private val past = HashMap<Int, Held>()
    private val images = HashMap<String, Pair<Bitmap, Tex>>()

    private const val GLOW_GAIN = 8f
    private const val TAU = 6.2831855f

    fun process(source: Bitmap, effects: List<EffectInstance>, time: Float, layerWidth: Float,
                layerHeight: Float, maxPixels: Int, adjustment: Boolean, layerTime: Float = time): EffectStackRunner.Effected? {
        if (effects.isEmpty() || (adjustment && effects.any { it.effectId != "kinetic.glow" }) || ready == false || layerWidth <= 0f ||
            source.config != Bitmap.Config.ARGB_8888 || !source.isPremultiplied) return null
        val scale = source.width / layerWidth
        val passes = effects.map { parse(it, time, layerTime, scale, layerWidth, layerHeight, true) ?: return null }
        return runCatching {
            thread.submit(Callable { if (init()) render(source, passes, maxPixels, layerWidth, layerHeight) else null }).get()
        }.getOrNull()
    }

    private fun parse(effect: EffectInstance, time: Float, layerTime: Float, scale: Float, layerWidth: Float, layerHeight: Float, wait: Boolean): Pass? {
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
        fun radians(name: String) = (v(name) ?: 0f) * TAU / 360f
        return when (id) {
            "ec.distort.warp" -> {
                val bend = (v("bend") ?: 0f) / 100f
                val across = (v("horizontalDistortion") ?: 0f) / 100f
                val down = (v("verticalDistortion") ?: 0f) / 100f
                val hx = max(layerWidth * scale * 0.5f, 1e-6f)
                val hy = max(layerHeight * scale * 0.5f, 1e-6f)
                if (bend == 0f && across == 0f && down == 0f) Warp(4, layerWidth * scale * 0.5f, layerHeight * scale * 0.5f, floatArrayOf(0f, 0f, 0f, 0f))
                else Warp(8, hx, hy, floatArrayOf(hx, hy, bend, across),
                    floatArrayOf(down, (v("warpStyle") ?: 0f).roundToInt().coerceIn(0, 14).toFloat(), if ((v("warpAxis") ?: 0f).roundToInt() == 1) 1f else 0f, 0f),
                    ceil((abs(bend) + abs(across) + abs(down)) * 0.6f * max(hx, hy)) + 1f)
            }
            "ec.distort.twirl" -> {
                val (cx, cy) = point("center") ?: return null
                val r = max((v("radius") ?: 30f) / 100f * max(layerWidth, layerHeight) * scale, 1f)
                Warp(0, cx, cy, floatArrayOf(r, radians("angle"), 0f, 0f))
            }
            "ec.distort.bulge" -> {
                val (cx, cy) = point("center") ?: return null
                val rx = max((v("hradius") ?: 50f) * scale, 1f)
                val ry = max((v("vradius") ?: 50f) * scale, 1f)
                val taper = 1f + max(v("taperRadius") ?: 0f, 0f) / 100f * 3f
                val edge = max(min(layerWidth, layerHeight) * scale * 0.1f, 1f)
                Warp(1, cx, cy, floatArrayOf(rx, ry, v("height") ?: 1f, taper),
                    floatArrayOf(if ((v("pinAllEdges") ?: 0f) >= 0.5f) 1f else 0f, edge, 0f, 0f))
            }
            "ec.distort.spherize" -> {
                val (cx, cy) = point("center") ?: return null
                Warp(2, cx, cy, floatArrayOf(max((v("radius") ?: 0f) * scale, 1f), 0f, 0f, 0f))
            }
            "ec.distort.mirror" -> {
                val (cx, cy) = point("center") ?: return null
                val angle = radians("angle")
                Warp(3, cx, cy, floatArrayOf(cos(angle), sin(angle), 0f, 0f))
            }
            "ec.distort.offset" -> {
                val (cx, cy) = point("shift") ?: return null
                Warp(4, cx, cy, floatArrayOf((v("blend") ?: 0f) / 100f, 0f, 0f, 0f))
            }
            "ec.distort.wavewarp" -> {
                val type = (v("waveType") ?: 0f).roundToInt()
                if (type > 6) return null
                val height = (v("height") ?: 10f) * scale
                val direction = (v("direction") ?: 90f) * TAU / 360f
                val phase = radians("phase") / TAU + layerTime * (v("speed") ?: 1f)
                Warp(5, 0f, 0f,
                    floatArrayOf(sin(direction), -cos(direction), max((v("width") ?: 40f) * scale, 1f), phase - floor(phase)),
                    floatArrayOf(type.toFloat(), (v("pinning") ?: 0f).roundToInt().toFloat(), height, 0f),
                    ceil(abs(height)) + 1f)
            }
            "ec.distort.ripple" -> {
                val (cx, cy) = point("center") ?: return null
                val r = max((v("radius") ?: 50f) / 100f * max(layerWidth, layerHeight) * 0.5f * scale, 1f)
                val phase = radians("phase") / TAU - layerTime * (v("speed") ?: 1f)
                Warp(6, cx, cy,
                    floatArrayOf(r, max((v("waveWidth") ?: 20f) * scale, 1f), (v("waveHeight") ?: 20f) * scale, (phase - floor(phase)) * TAU),
                    floatArrayOf(if ((v("conversion") ?: 0f).roundToInt() == 0) 1f else 0f, 0f, 0f, 0f))
            }
            "ec.distort.polar" -> Warp(7, 0f, 0f,
                floatArrayOf((v("interpolation") ?: 0f) / 100f, if ((v("conversion") ?: 0f).roundToInt() == 1) 1f else 0f, 0f, 0f),
                clamp = true)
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
            "ec.blur.fastbox" -> {
                val radius = max((v("radius") ?: 0f) * scale, 0f)
                val times = (v("iterations") ?: 3f).roundToInt().coerceIn(1, 50)
                val (kx, ky) = dims("dimensions")
                val repeat = (v("repeatEdge") ?: 0f) >= 0.5f
                Box(radius, times, kx > 0f, ky > 0f, repeat, if (repeat || radius <= 0f) 0f else ceil(radius) * times + 1f)
            }
            "ec.blur.directional" -> {
                val length = (v("length") ?: 0f) * scale
                val angle = radians("direction")
                if (length < 0.5f) Box(0f, 1, false, false, false, 0f)
                else Style(1, floatArrayOf(sin(angle), -cos(angle), length, (ceil(length) * 2f + 1f).coerceIn(3f, 64f)), pad = ceil(length) + 1f)
            }
            "ec.blur.sharpen" -> Sharp((v("amount") ?: 0f) / 50f, scale, 0f)
            "ec.blur.unsharp" -> Sharp((v("amount") ?: 50f) / 100f, max((v("radius") ?: 1f) * scale, 0.1f), v("threshold") ?: 0f)
            "ec.blur.channel" -> {
                val sigma = listOf("redBlurriness", "greenBlurriness", "blueBlurriness", "alphaBlurriness")
                    .map { max(v(it) ?: 0f, 0f) * 0.5f * scale }.toFloatArray()
                val (kx, ky) = dims("dimensions")
                val repeat = (v("repeatEdge") ?: 0f) >= 0.5f
                val most = sigma.maxOrNull() ?: 0f
                Split(sigma, kx, ky, repeat, if (repeat || most < 0.05f) 0f else ceil(most * 3f) + 1f)
            }
            "ec.stylize.posterize" -> Style(5, floatArrayOf((v("level") ?: 6f).roundToInt().coerceIn(2, 255) - 1f, 0f, 0f, 0f))
            "ec.stylize.threshold" -> Style(6, floatArrayOf((v("level") ?: 128f) / 255f, 0f, 0f, 0f))
            "ec.stylize.findedges" -> Style(7, floatArrayOf(v("invert") ?: 0f, (v("blend") ?: 0f) / 100f, 0f, 0f))
            "ec.stylize.emboss", "ec.stylize.coloremboss" -> {
                val angle = radians("direction")
                val relief = (v("relief") ?: 1.5f) * scale
                Style(if (id == "ec.stylize.emboss") 8 else 9, floatArrayOf(cos(angle) * relief, -sin(angle) * relief,
                    (v("contrast") ?: 100f) / 100f, (v("blend") ?: 0f) / 100f))
            }
            "ec.stylize.ccthreshold" -> Style(10, floatArrayOf((v("threshold") ?: 127f) / 255f, (v("channel") ?: 0f).roundToInt().toFloat(),
                v("invert") ?: 0f, (v("blend") ?: 0f) / 100f))
            "ec.stylize.ccthresholdrgb" -> Style(11,
                floatArrayOf((v("redThreshold") ?: 127f) / 255f, (v("greenThreshold") ?: 127f) / 255f,
                    (v("blueThreshold") ?: 127f) / 255f, (v("blend") ?: 0f) / 100f),
                floatArrayOf(v("invertRed") ?: 0f, v("invertGreen") ?: 0f, v("invertBlue") ?: 0f, 0f))
            "ec.stylize.mosaic" -> {
                val across = max((v("horizontal") ?: 10f).roundToInt(), 1).toFloat()
                val down = max((v("vertical") ?: 10f).roundToInt(), 1).toFloat()
                if ((v("sharpColors") ?: 0f) >= 0.5f) Style(12, floatArrayOf(across, down, 0f, 0f)) else Tiles(across, down)
            }
            "ec.stylize.ccvignette" -> {
                val (cx, cy) = point("center") ?: return null
                val amount = (v("amount") ?: 0f) / 100f
                val view = (v("angleOfView") ?: 0f).coerceIn(0f, 179f) * TAU / 360f
                val half = hypot(layerWidth * scale, layerHeight * scale) * 0.5f
                if (view <= 0f) Box(0f, 1, false, false, false, 0f)
                else Style(14, floatArrayOf(amount, max(half, 1f) / tan(view * 0.5f), (v("pinHighlights") ?: 0f) / 100f, 0f), cx = cx, cy = cy)
            }
            else -> {
                fun color(name: String) = spec.params.firstOrNull { it.id == name }?.components
                    ?.map { effect.parameterAt(it.key, time, it.default) }?.toFloatArray() ?: floatArrayOf(1f, 1f, 1f, 1f)
                GpuFx.parse(id, FxIn({ v(it) ?: 0f }, ::color, { point(it) ?: (0f to 0f) }, scale, layerWidth, layerHeight,
                    layerTime, effect.seed,
                    effect.texts[TextureLayers.PARAM]?.let { TextureLayers.frame(it, time, wait) }))?.let { Custom(it) }
            }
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
            warpProgram = link(WARP_SHADER)
            styleProgram = link(STYLE_SHADER)
        }.isSuccess
        ready = ok
        return ok
    }

    internal class Tex(val id: Int, val fbo: Int, val w: Int, val h: Int, val format: Int = 0)

    private fun texture(w: Int, h: Int): Int {
        val id = IntArray(1)
        G.glGenTextures(1, id, 0)
        G.glBindTexture(G.GL_TEXTURE_2D, id[0])
        for ((k, value) in listOf(G.GL_TEXTURE_MIN_FILTER to G.GL_LINEAR, G.GL_TEXTURE_MAG_FILTER to G.GL_LINEAR,
            G.GL_TEXTURE_WRAP_S to G.GL_CLAMP_TO_EDGE, G.GL_TEXTURE_WRAP_T to G.GL_CLAMP_TO_EDGE))
            G.glTexParameteri(G.GL_TEXTURE_2D, k, value)
        return id[0]
    }

    private fun create(w: Int, h: Int, format: Int, type: Int): Tex {
        val id = texture(w, h)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, format, w, h, 0, G.GL_RGBA, type, null)
        val fbo = IntArray(1)
        G.glGenFramebuffers(1, fbo, 0)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[0])
        G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, id, 0)
        check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE)
        return Tex(id, fbo[0], w, h, format)
    }

    private fun clear(tex: Tex) {
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, tex.fbo)
        G.glClearColor(0f, 0f, 0f, 0f)
        G.glClear(G.GL_COLOR_BUFFER_BIT)
    }

    private fun delete(tex: Tex) {
        G.glDeleteFramebuffers(1, intArrayOf(tex.fbo), 0)
        G.glDeleteTextures(1, intArrayOf(tex.id), 0)
    }

    private class Chain(val program: Int, val warp: Int, val style: Int, val alloc: (Int, Int, Int, Int) -> Tex,
                        val keep: (String, Int, Int) -> Pair<Tex, Boolean>, val programs: HashMap<String, Int>,
                        val history: HashMap<Int, Held>,
                        val uploads: HashMap<String, Pair<Bitmap, Tex>>) : FxHost {
        override fun image(picked: TextureLayers.Picked): Tex {
            val old = uploads[picked.id]
            if (old?.first === picked.bitmap) return old.second
            old?.let { delete(it.second) }
            val tex = create(picked.bitmap.width, picked.bitmap.height, G.GL_RGBA8, G.GL_UNSIGNED_BYTE)
            G.glActiveTexture(G.GL_TEXTURE0)
            G.glBindTexture(G.GL_TEXTURE_2D, tex.id)
            GLUtils.texSubImage2D(G.GL_TEXTURE_2D, 0, 0, 0, picked.bitmap)
            uploads[picked.id] = picked.bitmap to tex
            return tex
        }

        override fun previous(key: Int, input: Tex, time: Float): Pair<Tex, Float>? {
            fun copy(into: Tex) = into.also { draw(input.id, it, 0) }
            fun fresh() = create(input.w, input.h, G.GL_RGBA16F, G.GL_HALF_FLOAT)
            var held = history[key]
            if (held != null && (held.now.w != input.w || held.now.h != input.h)) {
                delete(held.now)
                held.before?.let { delete(it) }
                held = null
            }
            if (held == null) {
                history[key] = Held(time, copy(fresh()))
                return null
            }
            if (abs(time - held.time) > 1e-4f) {
                val spare = held.before ?: fresh()
                held.before = held.now
                held.now = copy(spare)
                held.gap = time - held.time
                held.time = time
            } else copy(held.now)
            val before = held.before ?: return null
            return if (held.gap > 0f && held.gap <= 0.25f) before to held.gap else null
        }

        override fun shade(body: String, w: Int, h: Int, u: FloatArray, s: IntArray, vararg t: Tex): Tex {
            val id = programs.getOrPut(body) { link(body) }
            val dst = target(w, h)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, dst.fbo)
            G.glViewport(0, 0, w, h)
            G.glUseProgram(id)
            for (n in 0..2) {
                G.glUniform1i(G.glGetUniformLocation(id, "t$n"), n)
                G.glActiveTexture(G.GL_TEXTURE0 + n)
                G.glBindTexture(G.GL_TEXTURE_2D, t.getOrNull(n)?.id ?: 0)
            }
            G.glUniform2f(G.glGetUniformLocation(id, "size"), w.toFloat(), h.toFloat())
            val values = if (u.size % 4 == 0) u else u.copyOf((u.size + 3) / 4 * 4)
            G.glUniform4fv(G.glGetUniformLocation(id, "u"), values.size / 4, values, 0)
            G.glUniform4ui(G.glGetUniformLocation(id, "s"), s[0], s[1], s[2], s[3])
            G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
            G.glActiveTexture(G.GL_TEXTURE2)
            G.glBindTexture(G.GL_TEXTURE_2D, 0)
            G.glActiveTexture(G.GL_TEXTURE0)
            return dst
        }

        override fun fit(input: Tex, w: Int, h: Int): Tex =
            if (input.w == w && input.h == h) input else target(w, h).also { draw(input.id, it, 0) }

        override fun boxed(input: Tex, radius: Float, x: Boolean, y: Boolean, repeat: Boolean): Tex =
            box(input, Box(radius, 3, x, y, repeat, 0f))

        private fun uniform(name: String) = G.glGetUniformLocation(program, name)

        fun target(w: Int, h: Int, format: Int = G.GL_RGBA16F, type: Int = G.GL_HALF_FLOAT) = alloc(w, h, format, type)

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
        fun bend(src: Int, dst: Tex, pass: Warp, margin: Int, kind: Int = pass.kind, map: Int = 0) {
            fun at(name: String) = G.glGetUniformLocation(warp, name)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, dst.fbo)
            G.glViewport(0, 0, dst.w, dst.h)
            G.glUseProgram(warp)
            G.glUniform1i(at("tex"), 0)
            G.glUniform1i(at("kind"), kind)
            G.glUniform1i(at("map"), 1)
            G.glActiveTexture(G.GL_TEXTURE1)
            G.glBindTexture(G.GL_TEXTURE_2D, map)
            G.glUniform1i(at("edge"), if (pass.clamp) 1 else 0)
            G.glUniform2f(at("center"), pass.cx + margin, pass.cy + margin)
            G.glUniform2f(at("size"), dst.w.toFloat(), dst.h.toFloat())
            G.glUniform4f(at("a"), pass.a[0], pass.a[1], pass.a[2], pass.a[3])
            G.glUniform4f(at("b"), pass.b[0], pass.b[1], pass.b[2], pass.b[3])
            G.glUniform4f(at("rect"), margin.toFloat(), margin.toFloat(), (dst.w - margin * 2).toFloat(), (dst.h - margin * 2).toFloat())
            G.glActiveTexture(G.GL_TEXTURE0)
            G.glBindTexture(G.GL_TEXTURE_2D, src)
            G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
        }
        fun filter(src: Tex, kind: Int, a: FloatArray, b: FloatArray = floatArrayOf(0f, 0f, 0f, 0f), map: Int = 0,
                   repeat: Boolean = false, cx: Float = 0f, cy: Float = 0f): Tex {
            fun at(name: String) = G.glGetUniformLocation(style, name)
            val dst = target(src.w, src.h)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, dst.fbo)
            G.glViewport(0, 0, dst.w, dst.h)
            G.glUseProgram(style)
            G.glUniform1i(at("tex"), 0)
            G.glUniform1i(at("map"), 1)
            G.glUniform1i(at("kind"), kind)
            G.glUniform1i(at("edge"), if (repeat) 1 else 0)
            G.glUniform2f(at("center"), cx, cy)
            G.glUniform2f(at("size"), dst.w.toFloat(), dst.h.toFloat())
            G.glUniform4f(at("a"), a[0], a[1], a[2], a[3])
            G.glUniform4f(at("b"), b[0], b[1], b[2], b[3])
            G.glActiveTexture(G.GL_TEXTURE1)
            G.glBindTexture(G.GL_TEXTURE_2D, map)
            G.glActiveTexture(G.GL_TEXTURE0)
            G.glBindTexture(G.GL_TEXTURE_2D, src.id)
            G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
            return dst
        }
        fun box(input: Tex, pass: Box): Tex {
            if (pass.radius < 1e-4f || (!pass.x && !pass.y)) return input
            if (pass.times > 5) {
                val width = 2f * pass.radius + 1f
                val sigma = sqrt(pass.times * (width * width - 1f) / 12f)
                return blur(input, if (pass.x) sigma else 0f, if (pass.y) sigma else 0f, pass.repeat)
            }
            var current = input
            var radius = pass.radius
            while (radius > 16f && min(current.w, current.h) > 8) {
                val half = target(max(1, current.w / 2), max(1, current.h / 2))
                draw(current.id, half, 0)
                current = half
                radius /= 2f
            }
            val whole = floor(radius)
            for ((use, x, y) in listOf(Triple(pass.x, 1f, 0f), Triple(pass.y, 0f, 1f))) {
                if (!use) continue
                repeat(pass.times) {
                    current = filter(current, 0, floatArrayOf(whole, radius - whole, x, y), repeat = pass.repeat)
                }
            }
            return current
        }
        fun split(input: Tex, pass: Split): Tex {
            if (pass.sigma.all { it < 0.05f }) return input
            val made = HashMap<Float, Tex>()
            var total = target(input.w, input.h)
            for (i in 0..3) {
                val sigma = pass.sigma[i]
                val soft = if (sigma < 0.05f) input else made.getOrPut(sigma) { blur(input, sigma * pass.x, sigma * pass.y, pass.repeat) }
                val full = if (soft.w == input.w && soft.h == input.h) soft else target(input.w, input.h).also { draw(soft.id, it, 0) }
                total = filter(full, 3, FloatArray(4).also { it[i] = 1f }, map = total.id)
            }
            return filter(total, 4, FloatArray(4))
        }
        override fun blur(input: Tex, sx: Float, sy: Float, repeat: Boolean): Tex {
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
        fun run(start: Tex, passes: List<Pass>, maxPixels: Int, limit: Int): Pair<Tex, Int> {
            var current = start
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
                            w.toLong() * h <= max(maxPixels.toLong(), start.w.toLong() * start.h)) pad = want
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
                    is Custom -> pass.op.run(this, base, margin)
                    is Blur -> blur(base, pass.sx, pass.sy, pass.repeat)
                    is Box -> box(base, pass)
                    is Split -> split(base, pass)
                    is Sharp -> {
                        var soft = blur(base, pass.sigma, pass.sigma, true)
                        if (soft.w != base.w || soft.h != base.h) soft = target(base.w, base.h).also { draw(soft.id, it, 0) }
                        filter(base, 2, floatArrayOf(pass.amount, pass.threshold, 0f, 0f), map = soft.id)
                    }
                    is Tiles -> {
                        val cell = max(base.w / pass.across, 1f)
                        val tall = max(base.h / pass.down, 1f)
                        filter(filter(base, 13, floatArrayOf(cell, 0f, 0f, 0f)), 13, floatArrayOf(tall, 1f, 0f, 0f))
                    }
                    is Style -> {
                        val values = if (pass.kind == 12) floatArrayOf(max(base.w / pass.a[0], 1f), max(base.h / pass.a[1], 1f), 0f, 0f) else pass.a
                        filter(base, pass.kind, values, pass.b, repeat = pass.repeat, cx = pass.cx + margin, cy = pass.cy + margin)
                    }
                    is Warp -> if (pass.kind == 8) {
                        val key = "${base.w},${base.h},$margin,${pass.cx},${pass.cy},${pass.a.joinToString()},${pass.b.joinToString()}"
                        val (map, fresh) = keep(key, base.w, base.h)
                        if (fresh) bend(base.id, map, pass, margin)
                        target(base.w, base.h, G.GL_RGBA8, G.GL_UNSIGNED_BYTE).also { bend(base.id, it, pass, margin, 9, map.id) }
                    } else {
                        target(base.w, base.h, G.GL_RGBA8, G.GL_UNSIGNED_BYTE).also { bend(base.id, it, pass, margin) }
                    }
                }
                if (current.w != base.w || current.h != base.h) {
                    val full = target(base.w, base.h)
                    draw(current.id, full, 0)
                    current = full
                }
            }
            return current to margin
        }
    }

    private fun render(source: Bitmap, passes: List<Pass>, maxPixels: Int, lw: Float, lh: Float): EffectStackRunner.Effected? {
        val owned = ArrayList<Tex>()
        val inputId = intArrayOf(0)
        val limit = IntArray(1).also { G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        val make = { w: Int, h: Int, format: Int, type: Int -> create(w, h, format, type).also { owned.add(it); clear(it) } }
        val chain = Chain(program, warpProgram, styleProgram, make, { _, w, h -> make(w, h, G.GL_RGBA16F, G.GL_HALF_FLOAT) to true }, extras, past, images)
        try {
            inputId[0] = texture(source.width, source.height)
            GLUtils.texImage2D(G.GL_TEXTURE_2D, 0, source, 0)
            val first = chain.target(source.width, source.height)
            chain.draw(inputId[0], first, 0)
            val (current, margin) = chain.run(first, passes, maxPixels, limit)
            val bytes = chain.target(current.w, current.h, G.GL_RGBA8, G.GL_UNSIGNED_BYTE)
            chain.draw(current.id, bytes, 4)
            val buffer = ByteBuffer.allocateDirect(bytes.w * bytes.h * 4).order(ByteOrder.nativeOrder())
            G.glReadPixels(0, 0, bytes.w, bytes.h, G.GL_RGBA, G.GL_UNSIGNED_BYTE, buffer)
            if (G.glGetError() != G.GL_NO_ERROR) return null
            val result = Bitmap.createBitmap(bytes.w, bytes.h, Bitmap.Config.ARGB_8888)
            result.copyPixelsFromBuffer(buffer)
            val mx = margin * lw / source.width
            val my = margin * lh / source.height
            return EffectStackRunner.Effected(result, mx, my, mx, my)
        } finally {
            owned.forEach { delete(it) }
            G.glDeleteTextures(1, inputId, 0)
        }
    }

    private val LIVE_IDS = setOf("kinetic.glow", "ec.blur.radial", "ec.blur.ccradial", "ec.blur.ccradialfast", "ec.blur.gaussian",
        "ec.distort.twirl", "ec.distort.bulge", "ec.distort.spherize", "ec.distort.mirror", "ec.distort.offset",
        "ec.distort.wavewarp", "ec.distort.ripple", "ec.distort.polar", "ec.distort.warp",
        "ec.blur.fastbox", "ec.blur.directional", "ec.blur.sharpen", "ec.blur.unsharp", "ec.blur.channel",
        "ec.stylize.posterize", "ec.stylize.threshold", "ec.stylize.findedges", "ec.stylize.emboss", "ec.stylize.coloremboss",
        "ec.stylize.ccthreshold", "ec.stylize.ccthresholdrgb", "ec.stylize.mosaic", "ec.stylize.ccvignette") + GpuFx.IDS + GpuFx2.IDS

    @Volatile private var liveBroken = false

    fun isLive(stack: List<EffectInstance>): Boolean {
        if (liveBroken) return false
        val visual = EffectStackRunner.visualEffects(stack)
        return visual.isNotEmpty() && visual.size <= 12 && visual.all {
            val id = EffectCatalog.find(it.effectId)?.renderId ?: it.effectId
            id in LIVE_IDS && (id != "ec.distort.wavewarp" || it.parameterAt("waveType", 0f, 0f) < 6.5f)
        }
    }

    class LiveResult(val textureId: Int, val left: Float, val top: Float)

    class Live {
        private var program = 0
        private var warp = 0
        private var style = 0
        private val pool = ArrayList<Tex>()
        private val used = HashSet<Tex>()
        private val done = HashMap<String, LiveResult>()
        private var limit = 0
        private val maps = HashMap<String, Tex>()
        private val usedMaps = HashSet<String>()
        private val programs = HashMap<String, Int>()
        private val history = HashMap<Int, Held>()
        private val uploads = HashMap<String, Pair<Bitmap, Tex>>()

        private fun prepare() {
            if (program != 0) return
            val ext = G.glGetString(G.GL_EXTENSIONS).orEmpty()
            check("color_buffer_half_float" in ext || "color_buffer_float" in ext)
            limit = IntArray(1).also { G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            warp = link(WARP_SHADER)
            style = link(STYLE_SHADER)
            program = link()
        }

        fun warmUp() {
            runCatching { prepare() }
            while (G.glGetError() != G.GL_NO_ERROR) Unit
        }

        fun reset() {
            program = 0
            warp = 0
            style = 0
            programs.clear()
            history.clear()
            uploads.clear()
            maps.clear()
            usedMaps.clear()
            pool.clear()
            used.clear()
        }

        fun begin() {
            used.clear()
            usedMaps.clear()
            done.clear()
        }

        fun end() {
            val stale = maps.keys.filter { it !in usedMaps }
            stale.forEach { key -> maps.remove(key)?.let { delete(it) } }
            val iterator = pool.iterator()
            while (iterator.hasNext()) {
                val tex = iterator.next()
                if (tex !in used) {
                    delete(tex)
                    iterator.remove()
                }
            }
        }

        fun process(
            key: String, effects: List<EffectInstance>, time: Float, width: Int, height: Int,
            layerWidth: Float, layerHeight: Float, layerTime: Float, drawSource: () -> Unit
        ): LiveResult? {
            if (liveBroken || layerWidth <= 0f || layerHeight <= 0f) return null
            done[key]?.let { return it }
            return runCatching {
                prepare()
                val scale = width / layerWidth
                val passes = EffectStackRunner.visualEffects(effects)
                    .map { checkNotNull(parse(it, time, layerTime, scale, layerWidth, layerHeight, false)) }
                val keep = { key: String, w: Int, h: Int ->
                    usedMaps.add(key)
                    maps[key]?.let { it to false } ?: create(w, h, G.GL_RGBA16F, G.GL_HALF_FLOAT).also { maps[key] = it; clear(it) }.let { it to true }
                }
                val alloc = { w: Int, h: Int, format: Int, type: Int ->
                    val tex = pool.firstOrNull { it.w == w && it.h == h && it.format == format && it !in used }
                        ?: create(w, h, format, type).also { pool.add(it) }
                    used.add(tex)
                    clear(tex)
                    tex
                }
                val chain = Chain(program, warp, style, alloc, keep, programs, history, uploads)
                val first = chain.target(width, height, G.GL_RGBA8, G.GL_UNSIGNED_BYTE)
                G.glViewport(0, 0, width, height)
                drawSource()
                G.glBindVertexArray(0)
                G.glDisable(G.GL_BLEND)
                val (result, margin) = chain.run(first, passes, width * height * 2, limit)
                check(G.glGetError() == G.GL_NO_ERROR)
                LiveResult(result.id, margin * layerWidth / width, margin * layerHeight / height).also { done[key] = it }
            }.onFailure {
                liveBroken = true
                android.util.Log.e("KineticGpu", "Live effects unavailable", it)
                while (G.glGetError() != G.GL_NO_ERROR) Unit
            }.also {
                G.glActiveTexture(G.GL_TEXTURE1)
                G.glBindTexture(G.GL_TEXTURE_2D, 0)
                G.glActiveTexture(G.GL_TEXTURE0)
                G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
            }.getOrNull()
        }
    }

    private fun link(source: String? = null): Int {
        val vertex = """#version 300 es
            void main() { vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2); gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0); }"""
        val fragment = """#version 300 es
            precision highp float;
            const int SAMPLES = 32;
            uniform sampler2D tex, other;
            uniform int mode, clampEdge, kind;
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
        G.glAttachShader(id, compile(G.GL_FRAGMENT_SHADER, source ?: fragment))
        G.glLinkProgram(id)
        val ok = IntArray(1)
        G.glGetProgramiv(id, G.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { G.glGetProgramInfoLog(id) }
        return id
    }
}

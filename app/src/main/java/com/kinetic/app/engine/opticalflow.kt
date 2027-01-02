package com.kinetic.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max

object opticalflow {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "KineticOpticalFlow") }
    private val durations = ConcurrentHashMap<String, Long>()
    private var ready: Boolean? = null
    private var match = 0
    private var warp = 0
    private var fbo = 0
    private val sources = IntArray(2)
    private val small = IntArray(6)
    private val flows = IntArray(3)
    private val sizes = Array(3) { IntArray(2) }
    private var output = 0
    private var outputWidth = 0
    private var outputHeight = 0
    private var lastKey = ""
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    fun frameUs(context: Context, uri: Uri): Long = durations.getOrPut(uri.toString()) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            extractor.selectTrack(track)
            val times = ArrayList<Long>()
            while (times.size < 40 && extractor.sampleTime >= 0L) {
                times.add(extractor.sampleTime)
                if (!extractor.advance()) break
            }
            times.sort()
            if (times.size < 2) 33_333L else ((times.last() - times.first()) / (times.size - 1)).coerceIn(4_000L, 200_000L)
        } catch (error: Exception) {
            33_333L
        } finally {
            extractor.release()
        }
    }

    fun blend(key: String, a: Bitmap, b: Bitmap, t: Float): Bitmap? =
        runCatching { thread.submit(Callable { render(key, a, b, t.coerceIn(0f, 1f)) }).get() }.getOrNull()

    private fun init(): Boolean {
        ready?.let { return it }
        val ok = runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1))
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            match = program(MATCH)
            warp = program(WARP)
            val ids = IntArray(1)
            GLES20.glGenFramebuffers(1, ids, 0)
            fbo = ids[0]
            texture(sources); texture(small); texture(flows)
            val out = IntArray(1)
            texture(out)
            output = out[0]
        }.isSuccess
        ready = ok
        return ok
    }

    private fun texture(ids: IntArray) {
        GLES20.glGenTextures(ids.size, ids, 0)
        ids.forEach {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, it)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
    }

    private fun program(fragment: String): Int {
        fun shader(type: Int, source: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, source)
            GLES20.glCompileShader(id)
            val status = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { GLES20.glGetShaderInfoLog(id) }
            return id
        }
        val id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(id, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glBindAttribLocation(id, 0, "p")
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { GLES20.glGetProgramInfoLog(id) }
        return id
    }

    private fun target(id: Int, width: Int, height: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, id, 0)
        GLES20.glViewport(0, 0, width, height)
    }

    private fun allocate(id: Int, width: Int, height: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
    }

    private fun bind(program: Int, name: String, unit: Int, id: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, name), unit)
    }

    private fun draw() {
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun upload(id: Int, bitmap: Bitmap) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    private fun prepare(frame: Bitmap, side: Int) {
        var current = frame
        val longest = max(frame.width, frame.height)
        for (level in 2 downTo 0) {
            val edge = 320 shr (2 - level)
            val width = max(2, frame.width * edge / longest)
            val height = max(2, frame.height * edge / longest)
            while (current.width > width * 2 && current.height > height * 2) {
                val half = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
                if (current !== frame) current.recycle()
                current = half
            }
            val scaled = Bitmap.createScaledBitmap(current, width, height, true)
            if (current !== frame && current !== scaled) current.recycle()
            current = scaled
            upload(small[level * 2 + side], current)
            sizes[level][0] = width
            sizes[level][1] = height
        }
        if (current !== frame) current.recycle()
    }

    private fun estimate() {
        GLES20.glUseProgram(match)
        for (level in 0..2) {
            val width = sizes[level][0]
            val height = sizes[level][1]
            allocate(flows[level], width, height)
            target(flows[level], width, height)
            bind(match, "a", 0, small[level * 2])
            bind(match, "b", 1, small[level * 2 + 1])
            bind(match, "prev", 2, flows[max(0, level - 1)].takeIf { level > 0 } ?: sources[0])
            GLES20.glUniform1f(GLES20.glGetUniformLocation(match, "first"), if (level == 0) 1f else 0f)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(match, "px"), 1f / width, 1f / height)
            draw()
        }
    }

    private fun render(key: String, a: Bitmap, b: Bitmap, t: Float): Bitmap? {
        if (!init() || a.isRecycled || b.isRecycled) return null
        upload(sources[0], a)
        upload(sources[1], b)
        val wanted = key + "|" + a.width + "x" + a.height
        if (wanted != lastKey) {
            prepare(a, 0)
            prepare(b, 1)
            estimate()
            lastKey = wanted
        }
        if (outputWidth != a.width || outputHeight != a.height) {
            allocate(output, a.width, a.height)
            outputWidth = a.width
            outputHeight = a.height
        }
        target(output, a.width, a.height)
        GLES20.glUseProgram(warp)
        bind(warp, "a", 0, sources[0])
        bind(warp, "b", 1, sources[1])
        bind(warp, "flow", 2, flows[2])
        GLES20.glUniform1f(GLES20.glGetUniformLocation(warp, "t"), t)
        draw()
        val pixels = ByteBuffer.allocateDirect(a.width * a.height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, a.width, a.height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        pixels.rewind()
        return Bitmap.createBitmap(a.width, a.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
    }

    private const val VERTEX = "attribute vec2 p; varying vec2 uv; void main(){ uv = p * 0.5 + 0.5; gl_Position = vec4(p, 0.0, 1.0); }"

    private const val COMMON = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 uv;
uniform sampler2D a;
uniform sampler2D b;
vec2 unpack(vec4 v){ return (vec2(v.r + v.g / 255.0, v.b + v.a / 255.0) - 0.5) * 0.4; }
vec4 pack(vec2 f){ vec2 n = clamp(f / 0.4 + 0.5, 0.0, 0.999) * 255.0; return vec4(floor(n.x) / 255.0, fract(n.x), floor(n.y) / 255.0, fract(n.y)); }
"""

    private const val MATCH = COMMON + """
uniform sampler2D prev;
uniform vec2 px;
uniform float first;
float diff(vec2 at, vec2 f){ return dot(abs(texture2D(a, at - f * 0.5).rgb - texture2D(b, at + f * 0.5).rgb), vec3(0.333)); }
void main(){
vec2 start = first > 0.5 ? vec2(0.0) : unpack(texture2D(prev, uv));
vec2 best = start;
float lowest = 1000.0;
for (int y = -2; y <= 2; y++) {
for (int x = -2; x <= 2; x++) {
vec2 step = vec2(float(x), float(y));
vec2 f = start + step * px;
float cost = diff(uv, f) * 2.0 + diff(uv + vec2(px.x * 1.5, 0.0), f) + diff(uv - vec2(px.x * 1.5, 0.0), f) + diff(uv + vec2(0.0, px.y * 1.5), f) + diff(uv - vec2(0.0, px.y * 1.5), f) + length(step) * 0.012;
if (cost < lowest) { lowest = cost; best = f; }
}
}
gl_FragColor = pack(best);
}
"""

    private const val WARP = COMMON + """
uniform sampler2D flow;
uniform float t;
void main(){
vec2 f = unpack(texture2D(flow, uv));
vec4 from = texture2D(a, uv - f * t);
vec4 to = texture2D(b, uv + f * (1.0 - t));
float error = dot(abs(from.rgb - to.rgb), vec3(0.333));
vec4 near = t < 0.5 ? texture2D(a, uv) : texture2D(b, uv);
gl_FragColor = mix(mix(from, to, t), near, smoothstep(0.22, 0.45, error));
}
"""
}

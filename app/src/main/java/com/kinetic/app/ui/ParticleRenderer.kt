package com.kinetic.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.kinetic.app.model.CAMERA_DEFAULT_ZOOM
import com.kinetic.app.model.COMP_H
import com.kinetic.app.model.COMP_W
import com.kinetic.app.model.Layer
import com.kinetic.app.model.PropId
import com.kinetic.app.model.activeCamera
import com.kinetic.app.model.layerWorld4
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

/**
 * Real 3D particle emitter. Nothing is simulated step by step: every particle is a pure function of
 * its index and age, so scrubbing, preview and export always agree.
 *
 * World space is composition pixels with +y down and +z away from the viewer. The emitter follows
 * the layer's transform and parents (3D nulls, cameras), and the active camera projects each particle.
 */
internal object ParticleRenderer {
    private const val MAX_ALIVE = 6000
    private const val SPRITE = 96
    private const val VOLLEY = .9f

    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val cores = ConcurrentHashMap<Int, Bitmap>()
    private val tints = ConcurrentHashMap<Int, PorterDuffColorFilter>()
    private val halo: Bitmap by lazy {
        // The same four-size falloff and exposure curve as the Glow effect, baked into one sprite.
        val stops = FloatArray(24) { it / 23f }
        val profile = IntArray(24) { n ->
            val r = stops[n]
            var sum = 0f
            var weight = 1f
            for (sigma in floatArrayOf(.07f, .14f, .24f, .40f)) {
                sum += weight * kotlin.math.exp(-r * r / (2f * sigma * sigma))
                weight *= .72f
            }
            val window = (1f - r * r)
            ((1f - kotlin.math.exp(-1.6f * sum)) * window * 255f).toInt().coerceIn(0, 255)
        }
        radial(profile, stops)
    }

    private fun radial(alphas: IntArray, stops: FloatArray): Bitmap {
        val bitmap = Bitmap.createBitmap(SPRITE, SPRITE, Bitmap.Config.ARGB_8888)
        val c = SPRITE / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(c, c, c, IntArray(alphas.size) { Color.argb(alphas[it], 255, 255, 255) }, stops, Shader.TileMode.CLAMP)
        Canvas(bitmap).drawCircle(c, c, c, paint)
        return bitmap
    }

    private fun core(feather: Int): Bitmap = cores.getOrPut(feather) {
        val solid = (1f - feather / 10f).coerceIn(0f, .96f)
        radial(intArrayOf(255, 255, 0), floatArrayOf(0f, solid, 1f))
    }

    private fun tint(color: Int): PorterDuffColorFilter {
        val key = color and 0x00F8F8F8 or 0x00040404 or (0xFF shl 24)
        return tints.getOrPut(key) { PorterDuffColorFilter(key, PorterDuff.Mode.SRC_IN) }
    }

    /** Stable 0..1 value for one property of one particle. */
    private fun rand(seed: Int, index: Int, channel: Int): Float {
        var h = seed * 374761393 + index * 668265263 + channel * -2048144789
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7FFFFFFF) / 2147483647f
    }

    private class View(val m: FloatArray, val x: Float, val y: Float, val z: Float, val zoom: Float)

    private fun view(t: Float, byId: Map<String, Layer>): View {
        val camera = activeCamera(byId, t)
            ?: return View(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), COMP_W / 2f, COMP_H / 2f,
                -CAMERA_DEFAULT_ZOOM, CAMERA_DEFAULT_ZOOM)
        val w = layerWorld4(camera, t, byId)
        fun axis(i: Int): FloatArray {
            val length = sqrt(w[i] * w[i] + w[4 + i] * w[4 + i] + w[8 + i] * w[8 + i]).coerceAtLeast(1e-6f)
            return floatArrayOf(w[i] / length, w[4 + i] / length, w[8 + i] / length)
        }
        // Rows of the view rotation are the camera's axes.
        return View(axis(0) + axis(1) + axis(2), w[3], w[7], w[11], camera.p(PropId.CAM_ZOOM).valueAt(t).coerceAtLeast(1f))
    }

    fun draw(canvas: Canvas, layer: Layer, time: Float, byId: Map<String, Layer>, alpha: Float = 1f) {
        val settings = layer.particles
        val map = if (byId.containsKey(layer.id)) byId else byId + (layer.id to layer)
        fun v(id: PropId, t: Float = time) = layer.p(id).valueAt(t)

        val life = v(PropId.PARTICLE_LIFETIME).coerceAtLeast(.02f)
        val rate = v(PropId.PARTICLE_RATE).coerceIn(0f, 4000f)
        val begin = layer.start - v(PropId.PARTICLE_PREROLL) / 1000f
        val oldest = time - life
        val seed = v(PropId.PARTICLE_RANDOM_SEED).toInt() + 1
        val burst = settings.preset == "Fireworks"

        // Which particles exist now, and when each was born.
        val ids = IntArray(MAX_ALIVE)
        val births = FloatArray(MAX_ALIVE)
        var count = 0
        fun born(index: Int, at: Float) {
            if (count < MAX_ALIVE && at >= oldest && at <= time) { ids[count] = index; births[count] = at; count++ }
        }
        // Fireworks leave in volleys: a whole group launches at once from one place in one colour.
        val volleySize = (rate * VOLLEY).roundToInt().coerceAtLeast(1)
        if (burst) {
            if (rate > 0f) {
                var volley = floor((time - begin) / VOLLEY).toInt()
                while (volley >= 0 && count < MAX_ALIVE && begin + volley * VOLLEY >= oldest) {
                    for (j in 0 until volleySize) born(volley * volleySize + j, begin + volley * VOLLEY)
                    volley--
                }
            }
        } else if (layer.p(PropId.PARTICLE_RATE).keys.isEmpty()) {
            if (rate > 0f) {
                var i = floor((time - begin) * rate).toInt()
                while (i >= 0 && count < MAX_ALIVE) {
                    val at = begin + i / rate
                    if (at < oldest) break
                    born(i, at); i--
                }
            }
        } else {
            val step = 1f / 30f
            var total = 0f
            var s = begin
            var next = 0
            while (s <= time && s - begin < 3600f) {
                val r = v(PropId.PARTICLE_RATE, s).coerceIn(0f, 4000f)
                val after = total + r * step
                while (next < after && r > 0f) { born(next, s + (next - total) / r); next++ }
                total = after; s += step
            }
        }
        if (count == 0) return

        val camera = view(time, map)
        val follow = settings.emitterMotion != "Leave Trail"
        val moving = !follow && generateSequence(layer) { it.parentId?.let(map::get) }.take(16).any { node ->
            node.props.values.any { it.keys.isNotEmpty() || it.expression != null }
        }
        val still = if (moving) null else layerWorld4(layer, time, map)
        val history = HashMap<Int, FloatArray>()
        fun emitter(at: Float): FloatArray = still ?: history.getOrPut((at * 120f).roundToInt()) {
            layerWorld4(layer, at, map)
        }

        val gravity = v(PropId.PARTICLE_GRAVITY)
        val drag = v(PropId.PARTICLE_DRAG) * .04f
        val windX = v(PropId.PARTICLE_WIND_X); val windY = v(PropId.PARTICLE_WIND_Y); val windZ = v(PropId.PARTICLE_WIND_Z)
        val turbulence = v(PropId.PARTICLE_TURBULENCE)
        val turbulenceSpeed = v(PropId.PARTICLE_TURBULENCE_SPEED)
        val speed = v(PropId.PARTICLE_VELOCITY)
        val speedRandom = v(PropId.PARTICLE_VELOCITY_RANDOM) / 100f
        val spread = Math.toRadians(v(PropId.PARTICLE_SPREAD).coerceIn(0f, 360f).toDouble()).toFloat() / 2f
        val tilt = Math.toRadians(v(PropId.PARTICLE_DIRECTION_TILT).toDouble()).toFloat()
        val spin = Math.toRadians(v(PropId.PARTICLE_DIRECTION_SPIN).toDouble()).toFloat()
        val size = v(PropId.PARTICLE_SIZE)
        val sizeRandom = v(PropId.PARTICLE_SIZE_RANDOM) / 100f
        val endSize = v(PropId.PARTICLE_END_SIZE) / 100f
        val opacity = v(PropId.PARTICLE_OPACITY) / 100f * alpha
        val fadeIn = v(PropId.PARTICLE_FADE_IN) / 100f
        val fadeOut = v(PropId.PARTICLE_FADE_OUT) / 100f
        val feather = (v(PropId.PARTICLE_FEATHER) / 10f).roundToInt().coerceIn(0, 10)
        val lifeRandom = v(PropId.PARTICLE_LIFE_RANDOM) / 100f
        val glow = v(PropId.PARTICLE_GLOW) / 100f
        val glowSize = v(PropId.PARTICLE_GLOW_SIZE) / 100f
        val colorRandom = v(PropId.PARTICLE_COLOR_RANDOM) / 100f
        val stretch = v(PropId.PARTICLE_MOTION_STRETCH) / 1000f
        val tail = v(PropId.PARTICLE_TAIL_LENGTH) / 1000f
        val segments = v(PropId.PARTICLE_TAIL_SEGMENTS).roundToInt().coerceIn(1, 32)
        val tailWidth = v(PropId.PARTICLE_TAIL_WIDTH) / 100f
        val taper = v(PropId.PARTICLE_TAIL_TAPER) / 100f
        val tailOpacity = v(PropId.PARTICLE_TAIL_OPACITY) / 100f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (settings.additive) paint.xfermode = add
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; if (settings.additive) xfermode = add }
        val box = RectF()
        val screen = FloatArray(3)

        for (n in 0 until count) {
            val i = ids[n]
            val at = births[n]
            val volley = if (burst) i / volleySize else i
            val span = life * (1f - lifeRandom * rand(seed, i, 1))
            val age = time - at
            if (age < 0f || age >= span) continue
            val k = age / span

            val ex = layer.p(PropId.PARTICLE_EMITTER_SIZE_X).valueAt(if (follow) time else at)
            val ey = layer.p(PropId.PARTICLE_EMITTER_SIZE_Y).valueAt(if (follow) time else at)
            val ez = layer.p(PropId.PARTICLE_EMITTER_SIZE_Z).valueAt(if (follow) time else at)
            var ox = rand(seed, volley, 2) - .5f
            var oy = rand(seed, volley, 3) - .5f
            var oz = rand(seed, volley, 4) - .5f
            if (settings.sphereEmitter) {
                val length = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-4f)
                val radius = .5f * rand(seed, volley, 5).pow(1f / 3f) / length
                ox *= radius; oy *= radius; oz *= radius
            }
            val lx = layer.width / 2f + layer.p(PropId.PARTICLE_POS_X).valueAt(if (follow) time else at) + ox * ex
            val ly = layer.height / 2f + layer.p(PropId.PARTICLE_POS_Y).valueAt(if (follow) time else at) + oy * ey
            val lz = layer.p(PropId.PARTICLE_POS_Z).valueAt(if (follow) time else at) + oz * ez

            // A direction inside a cone around "up", then tilted and spun.
            val cosMin = cos(spread)
            val cz = cosMin + (1f - cosMin) * rand(seed, i, 6)
            val sz = sqrt((1f - cz * cz).coerceAtLeast(0f))
            val phi = rand(seed, i, 7) * 6.2831855f
            var dx = sz * cos(phi); var dy = -cz; var dz = sz * sin(phi)
            val ty = dy * cos(tilt) - dz * sin(tilt); dz = dy * sin(tilt) + dz * cos(tilt); dy = ty
            val sx = dx * cos(spin) - dy * sin(spin); dy = dx * sin(spin) + dy * cos(spin); dx = sx
            val velocity = speed * (1f - speedRandom * rand(seed, i, 8))

            val m = if (follow) still!! else emitter(at)
            val px = m[0] * lx + m[1] * ly + m[2] * lz + m[3]
            val py = m[4] * lx + m[5] * ly + m[6] * lz + m[7]
            val pz = m[8] * lx + m[9] * ly + m[10] * lz + m[11]
            val vx = (m[0] * dx + m[1] * dy + m[2] * dz) * velocity
            val vy = (m[4] * dx + m[5] * dy + m[6] * dz) * velocity
            val vz = (m[8] * dx + m[9] * dy + m[10] * dz) * velocity

            /** Projects the particle as it was at age [a] into [screen]: x, y, pixels per world unit. */
            fun project(a: Float): Boolean {
                val f = if (drag < .001f) a else (1f - exp(-drag * a)) / drag
                val g = if (drag < .001f) a * a / 2f else (a - f) / drag
                var x = px + vx * f + windX * a
                var y = py + vy * f + windY * a + gravity * g
                var z = pz + vz * f + windZ * a
                if (turbulence > 0f) {
                    val w = a * turbulenceSpeed
                    val amount = turbulence * min(1f, a * 2f)
                    x += amount * (sin(w * 1.7f + rand(seed, i, 9) * 6.28f) + .5f * sin(w * 3.9f + rand(seed, i, 10) * 6.28f))
                    y += amount * (sin(w * 1.3f + rand(seed, i, 11) * 6.28f) + .5f * sin(w * 3.1f + rand(seed, i, 12) * 6.28f))
                    z += amount * (sin(w * 1.1f + rand(seed, i, 13) * 6.28f) + .5f * sin(w * 2.7f + rand(seed, i, 14) * 6.28f))
                }
                val rx = x - camera.x; val ry = y - camera.y; val rz = z - camera.z
                val depth = camera.m[6] * rx + camera.m[7] * ry + camera.m[8] * rz
                if (depth < 20f) return false
                val scale = camera.zoom / depth
                screen[0] = (camera.m[0] * rx + camera.m[1] * ry + camera.m[2] * rz) * scale + COMP_W / 2f
                screen[1] = (camera.m[3] * rx + camera.m[4] * ry + camera.m[5] * rz) * scale + COMP_H / 2f
                screen[2] = scale
                return true
            }
            if (!project(age)) continue
            val x = screen[0]; val y = screen[1]; val scale = screen[2]
            val radius = (size * (1f - sizeRandom * rand(seed, i, 15)) * (1f + (endSize - 1f) * k) * scale / 2f)
                .coerceAtMost(500f)
            if (radius < .15f) continue
            val reach = radius * (1f + glowSize * 6f) + 300f
            if (x < -reach || y < -reach || x > COMP_W + reach || y > COMP_H + reach) continue

            var fade = opacity
            if (fadeIn > 0f && k < fadeIn) fade *= k / fadeIn
            if (fadeOut > 0f && k > 1f - fadeOut) fade *= (1f - k) / fadeOut
            if (fade <= .004f) continue

            val a = settings.color; val b = settings.endColor or (0xFF shl 24)
            var red = Color.red(a) + (Color.red(b) - Color.red(a)) * k
            var green = Color.green(a) + (Color.green(b) - Color.green(a)) * k
            var blue = Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k
            if (colorRandom > 0f) {
                val hue = rand(seed, volley, 16) * 360f
                val other = Color.HSVToColor(floatArrayOf(hue, .7f, 1f))
                red += (Color.red(other) - red) * colorRandom
                green += (Color.green(other) - green) * colorRandom
                blue += (Color.blue(other) - blue) * colorRandom
            }
            val color = Color.rgb(red.toInt().coerceIn(0, 255), green.toInt().coerceIn(0, 255), blue.toInt().coerceIn(0, 255))

            if (tail > 0f && age > 0f) {
                var fromX = x; var fromY = y
                for (s in 1..segments) {
                    val back = age - tail * s / segments
                    if (back < 0f || !project(back)) break
                    val along = s.toFloat() / segments
                    line.color = color
                    line.alpha = (255f * fade * tailOpacity * (1f - along)).toInt().coerceIn(0, 255)
                    line.strokeWidth = radius * 2f * tailWidth * (1f - taper * along)
                    canvas.drawLine(fromX, fromY, screen[0], screen[1], line)
                    fromX = screen[0]; fromY = screen[1]
                }
            }
            if (glow > 0f) {
                val wide = radius * (1.5f + glowSize * 5f)
                box.set(x - wide, y - wide, x + wide, y + wide)
                paint.colorFilter = tint(color)
                paint.alpha = (255f * fade * glow * .8f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(halo, null, box, paint)
            }
            if (stretch > 0f && project((age - stretch).coerceAtLeast(0f))) {
                line.color = color
                line.alpha = (255f * fade).toInt().coerceIn(0, 255)
                line.strokeWidth = radius * 2f
                canvas.drawLine(screen[0], screen[1], x, y, line)
                continue
            }
            box.set(x - radius, y - radius, x + radius, y + radius)
            paint.colorFilter = tint(color)
            paint.alpha = (255f * fade).toInt().coerceIn(0, 255)
            canvas.drawBitmap(core(feather), null, box, paint)
            // A white-hot pinpoint keeps bright particles crisp.
            if (glow > 0f && radius > 2f) {
                box.inset(radius * .55f, radius * .55f)
                paint.colorFilter = null
                paint.alpha = (255f * fade * min(1f, glow) * .7f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(core(3), null, box, paint)
            }
        }
    }
}

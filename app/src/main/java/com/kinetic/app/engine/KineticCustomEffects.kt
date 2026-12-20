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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
        frameRate: Float,
        expandGlowBounds: Boolean = false
    ): Bitmap? {
        var current: Bitmap? = null
        for (effect in effects) {
            val base = current ?: source
            val next = when (effect.effectId) {
                "kinetic.raster.glow" -> glow(base, effect, time, expandGlowBounds)
                "kinetic.raster.edge_colorize" -> edgeColorize(base, effect, time)
                "kinetic.raster.psykoblobs" -> psykoBlobs(base, effect, time)
                "kinetic.raster.blur_mocurves" -> blurMoCurves(base, effect, time, frameRate)
                else -> if (effect.effectId.startsWith("kinetic.raster.mbl.")) magicBulletLooks(base, effect, time) else null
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

    // Deterministic smooth value-noise helpers. Interpolated lattice noise produces
    // rounded, organic blob contours instead of the hard binary bands from the old sine grid.
    private fun noiseHash(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return (n and 0x7fffffff).toFloat() / 1073741823.5f - 1f
    }

    private fun smoothNoise(x: Float, y: Float, seed: Int): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        val a = noiseHash(ix, iy, seed)
        val b = noiseHash(ix + 1, iy, seed)
        val c = noiseHash(ix, iy + 1, seed)
        val d = noiseHash(ix + 1, iy + 1, seed)
        val top = a + (b - a) * sx
        val bottom = c + (d - c) * sx
        return top + (bottom - top) * sy
    }


    /**
     * Directional edge colorization. Sobel gradients classify each detected contour by its
     * outward normal, then interpolate the four user colors around the compass. Source alpha
     * is retained so text and transparent layers are colored only on their visible pixels.
     */
    private fun edgeColorize(source: Bitmap, effect: EffectInstance, time: Float): Bitmap? {
        if (source.isRecycled) return null
        val w = source.width
        val h = source.height
        val size = w.toLong() * h.toLong()
        if (size <= 0L || size > 4_000_000L) return null
        val src = IntArray(size.toInt())
        val dst = IntArray(size.toInt())
        source.getPixels(src, 0, w, 0, 0, w, h)
        fun p(x: Int, y: Int) = src[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        fun luma(c: Int) = (Color.red(c) * 0.2126f + Color.green(c) * 0.7152f + Color.blue(c) * 0.0722f) / 255f
        fun channel(key: String, c: Char, fallback: Float) = value(effect, "$key.$c", time, fallback).coerceIn(0f, 1f)
        val colors = arrayOf(
            floatArrayOf(channel("top",'r',1f), channel("top",'g',1f), channel("top",'b',1f)),
            floatArrayOf(channel("right",'r',1f), channel("right",'g',0f), channel("right",'b',0f)),
            floatArrayOf(channel("bottom",'r',0.25f), channel("bottom",'g',0.25f), channel("bottom",'b',0.25f)),
            floatArrayOf(channel("left",'r',0.55f), channel("left",'g',0f), channel("left",'b',0f))
        )
        val bg = intArrayOf(
            (channel("background",'r',0f) * 255f).roundToInt(),
            (channel("background",'g',0f) * 255f).roundToInt(),
            (channel("background",'b',0f) * 255f).roundToInt()
        )
        val smooth = value(effect, "edge_smooth", time, 2f).coerceIn(0f, 20f)
        val brightness = value(effect, "brightness", time, 100f).coerceIn(0f, 300f) / 100f
        val rotation = value(effect, "rotate_colors", time, 0f) * (PI.toFloat() / 180f)
        val blend = value(effect, "blend_original", time, 0f).coerceIn(0f, 100f) / 100f
        val threshold = (0.035f / (1f + smooth * 0.55f)).coerceAtLeast(0.001f)
        val feather = (0.10f / (1f + smooth * 0.18f)).coerceAtLeast(0.008f)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val original = src[i]
            val alpha = Color.alpha(original)
            if (alpha == 0) { dst[i] = Color.TRANSPARENT; continue }
            val tl=luma(p(x-1,y-1)); val tc=luma(p(x,y-1)); val tr=luma(p(x+1,y-1))
            val ml=luma(p(x-1,y));                         val mr=luma(p(x+1,y))
            val bl=luma(p(x-1,y+1)); val bc=luma(p(x,y+1)); val br=luma(p(x+1,y+1))
            val gx = -tl + tr - 2f*ml + 2f*mr - bl + br
            val gy = -tl - 2f*tc - tr + bl + 2f*bc + br
            val magnitude = kotlin.math.sqrt(gx*gx + gy*gy)
            val edge = ((magnitude - threshold) / feather).coerceIn(0f, 1f)
            if (edge <= 0f) {
                dst[i] = Color.argb(alpha, bg[0], bg[1], bg[2])
                continue
            }
            var angle = kotlin.math.atan2(gy, gx) + rotation
            if (angle < 0f) angle += (2f * PI.toFloat())
            val sector = angle / (PI.toFloat() / 2f)
            val index = floor(sector).toInt().coerceIn(0, 3)
            val t = sector - floor(sector)
            val c0 = colors[index]
            val c1 = colors[(index + 1) % 4]
            val directional = FloatArray(3) { k -> (c0[k] * (1f-t) + c1[k] * t) * brightness }
            val edgeMix = edge * (1f - blend)
            val out = IntArray(3) { k ->
                val sourceC = when(k) { 0 -> Color.red(original); 1 -> Color.green(original); else -> Color.blue(original) }
                ((directional[k].coerceIn(0f,1f) * 255f) * edgeMix + sourceC * blend).roundToInt().coerceIn(0,255)
            }
            dst[i] = Color.argb(alpha, out[0], out[1], out[2])
        }
        return runCatching { Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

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
        val octaves = value(effect, "noise_octaves", time, 3f).toInt().coerceIn(1, 10)
        val seedValue = value(effect, "noise_seed", time, 0.23f) + effect.seed * 0.001f
        val seed = seedValue.toBits()
        val shiftX = value(effect, "noise_shift_x", time, 0f)
        val shiftY = value(effect, "noise_shift_y", time, 0f)
        val freqColors = value(effect, "freq_colors", time, 4f).coerceAtLeast(0f)
        val freqRed = value(effect, "freq_red", time, 1f).coerceAtLeast(0f)
        val freqGreen = value(effect, "freq_green", time, 1.1f).coerceAtLeast(0f)
        val freqBlue = value(effect, "freq_blue", time, 1.2f).coerceAtLeast(0f)
        val phase = value(effect, "phase_start", time, 0.5f) +
            value(effect, "phase_speed", time, 1f) * time
        val phaseRed = value(effect, "phase_red", time, 0f)
        val phaseGreen = value(effect, "phase_green", time, 0f)
        val phaseBlue = value(effect, "phase_blue", time, 0f)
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
        val sourceBlur = value(effect, "source_blur", time, 0.088f).coerceIn(0f, 1f)
        val phaseRadians = phase * twoPi
        val phaseRedRadians = phaseRed * twoPi
        val phaseGreenRadians = phaseGreen * twoPi
        val phaseBlueRadians = phaseBlue * twoPi

        for (y in 0 until h) {
            val ny = y.toFloat() / h
            for (x in 0 until w) {
                val nx = x.toFloat() / w
                val fieldX = nx * frequency + shiftX
                val fieldY = ny * frequency * relativeX + shiftY

                // Two low-frequency warp fields bend the contours into flowing,
                // rounded blobs rather than a regular checker/grid pattern.
                val warpX = smoothNoise(fieldX * 0.48f + 19.1f, fieldY * 0.48f - 7.7f, seed xor 0x13579BDF)
                val warpY = smoothNoise(fieldX * 0.48f - 13.3f, fieldY * 0.48f + 29.4f, seed xor 0x2468ACE)
                val warpedX = fieldX + warpX * 0.82f
                val warpedY = fieldY + warpY * 0.82f
                var noise = 0f
                for (octave in 0 until octaves) {
                    val octaveScale = (1 shl octave).toFloat()
                    val amplitude = 1f / octaveScale
                    noise += smoothNoise(warpedX * octaveScale, warpedY * octaveScale, seed + octave * 1013) * amplitude
                }
                noise /= totalAmplitude.coerceAtLeast(0.0001f)
                // Keep the field continuous through the whole range. The old implementation
                // clipped almost every sample to 0 or 1, which is what created checker-like blocks.
                val blob = (0.5f + noise * 0.5f).coerceIn(0f, 1f)

                val originalPixel = input[y * w + x]
                val sourcePixel = if (sourceBlur > 0f && x in 1 until w - 1 && y in 1 until h - 1) {
                    val p0 = input[y * w + x - 1]; val p1 = input[y * w + x + 1]
                    val p2 = input[(y - 1) * w + x]; val p3 = input[(y + 1) * w + x]
                    val br = (Color.red(originalPixel) * 4 + Color.red(p0) + Color.red(p1) + Color.red(p2) + Color.red(p3)) / 8
                    val bg = (Color.green(originalPixel) * 4 + Color.green(p0) + Color.green(p1) + Color.green(p2) + Color.green(p3)) / 8
                    val bb0 = (Color.blue(originalPixel) * 4 + Color.blue(p0) + Color.blue(p1) + Color.blue(p2) + Color.blue(p3)) / 8
                    // Sapphire PsykoBlobs copies the Source alpha to its output.
                    // Color.rgb() silently forces alpha to 255, turning transparent text/shape
                    // pixels opaque whenever Source Blur is non-zero. Keep the original alpha.
                    Color.argb(
                        Color.alpha(originalPixel),
                        (Color.red(originalPixel) * (1f-sourceBlur) + br * sourceBlur).toInt().coerceIn(0,255),
                        (Color.green(originalPixel) * (1f-sourceBlur) + bg * sourceBlur).toInt().coerceIn(0,255),
                        (Color.blue(originalPixel) * (1f-sourceBlur) + bb0 * sourceBlur).toInt().coerceIn(0,255)
                    )
                } else originalPixel
                val alpha = (Color.alpha(sourcePixel) * ca).toInt().coerceIn(0, 255)
                if (alpha == 0) {
                    output[y * w + x] = Color.TRANSPARENT
                    continue
                }
                val sr = Color.red(sourcePixel) / 255f
                val sg = Color.green(sourcePixel) / 255f
                val sb = Color.blue(sourcePixel) / 255f
                val sourceLuma = (sr * 0.2126f + sg * 0.7152f + sb * 0.0722f) *
                    value(effect, "source_scale", time, 1f)
                val colorPhase = blob * freqColors * twoPi + phaseRadians
                var rr = (0.5f + 0.5f * sin(colorPhase * freqRed + phaseRedRadians)) * cr
                var gg = (0.5f + 0.5f * sin(colorPhase * freqGreen + phaseGreenRadians + 2.1f)) * cg
                var bb = (0.5f + 0.5f * sin(colorPhase * freqBlue + phaseBlueRadians + 4.2f)) * cb
                val gray = rr * 0.2126f + gg * 0.7152f + bb * 0.0722f
                rr = gray + (rr - gray) * saturation
                gg = gray + (gg - gray) * saturation
                bb = gray + (bb - gray) * saturation
                val sourceFactor = (1f - scaleBySource) + min(1f, sourceLuma * sourceAmp) * scaleBySource
                val factor = ((0.35f + blob * 0.9f + offset) * brightness * sourceFactor).coerceAtLeast(0f)
                rr = (rr * factor).coerceIn(0f, 1f)
                gg = (gg * factor).coerceIn(0f, 1f)
                bb = (bb * factor).coerceIn(0f, 1f)
                rr = rr * (1f - mix) + sr * mix
                gg = gg * (1f - mix) + sg * mix
                bb = bb * (1f - mix) + sb * mix
                output[y * w + x] = Color.argb(
                    alpha,
                    (rr * 255f).toInt().coerceIn(0, 255),
                    (gg * 255f).toInt().coerceIn(0, 255),
                    (bb * 255f).toInt().coerceIn(0, 255)
                )
            }
        }
        return runCatching {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(output, 0, w, 0, 0, w, h) }
        }.getOrNull()
    }


    private fun magicBulletLooks(source: Bitmap, effect: EffectInstance, time: Float): Bitmap? {
        if (source.isRecycled) return null
        val w=source.width; val h=source.height
        val n=w.toLong()*h
        if(n<=0 || n>4_000_000) return null
        val input=IntArray(n.toInt()); val output=IntArray(n.toInt())
        source.getPixels(input,0,w,0,0,w,h)
        fun v(key:String,d:Float)=value(effect,key,time,d)
        fun v(key:String,t:Float,d:Float)=value(effect,key,t,d)
        fun clamp(x:Float)=x.coerceIn(0f,1f)
        val id=effect.effectId.substringAfterLast('.')
        val stops=v("stops",0f); val exposure=2.0.pow(stops.toDouble()).toFloat()
        val contrast=v("contrast",0f)/100f
        val pivot=v("pivot",50f)/100f
        val sat=v("saturation",100f)/100f
        val strength=v("strength",100f)/100f
        val colorR=v("color.r",time,0.2f); val colorG=v("color.g",time,0.5f); val colorB=v("color.b",time,1f)
        val shadowR=v("shadow.r",time,0.08f); val shadowG=v("shadow.g",time,0.12f); val shadowB=v("shadow.b",time,0.3f)
        val highR=v("highlight.r",time,1f); val highG=v("highlight.g",time,0.75f); val highB=v("highlight.b",time,0.45f)
        val lr=v("light_color.r",time,1f); val lg=v("light_color.g",time,0.85f); val lb=v("light_color.b",time,0.65f)
        val hsv=FloatArray(3)
        fun mask(x:Float,y:Float,cx:Float,cy:Float,r:Float,aspect:Float=1f,spread:Float=25f):Float {
            val dx=(x-cx)/max(0.001f,r); val dy=(y-cy)/max(0.001f,r/aspect)
            val d=kotlin.math.sqrt(dx*dx+dy*dy)
            val edge=1f+spread/100f
            return (1f-((d-1f)/(edge-1f).coerceAtLeast(0.001f)).coerceIn(0f,1f)).let { it*it*(3f-2f*it) }
        }
        for(y in 0 until h) for(x in 0 until w) {
            val i=y*w+x; val p=input[i]
            val a=Color.alpha(p); var r=Color.red(p)/255f; var g=Color.green(p)/255f; var b=Color.blue(p)/255f
            val l=0.2126f*r+0.7152f*g+0.0722f*b
            when(id) {
                "exposure" -> { r*=exposure; g*=exposure; b*=exposure }
                "contrast","s_curve" -> {
                    val c=if(id=="s_curve") contrast else contrast
                    val q=if(id=="s_curve") 1f+c else 1f+c
                    fun curve(z:Float)=clamp((z-pivot)*q+pivot+v("brightness",0f)/100f)
                    r=curve(r); g=curve(g); b=curve(b)
                    val e=2.0.pow(v("exposure_comp",0f).toDouble()).toFloat(); r*=e;g*=e;b*=e
                }
                "hue_saturation","color_remap" -> {
                    Color.RGBToHSV((clamp(r)*255).toInt(),(clamp(g)*255).toInt(),(clamp(b)*255).toInt(),hsv)
                    if(id=="hue_saturation") hsv[0]=(hsv[0]+v("hue",0f)+360f)%360f
                    else {
                        val delta=((hsv[0]-v("source_hue",0f)+540f)%360f)-180f
                        val range=v("range",30f).coerceAtLeast(1f)
                        val m=(1f-abs(delta)/range).coerceIn(0f,1f)
                        hsv[0]=(hsv[0]+delta*m+(v("target_hue",180f)-v("source_hue",0f))*m+720f)%360f
                    }
                    hsv[1]=(hsv[1]*(if(id=="hue_saturation") 1f+v("saturation",0f)/100f else sat)).coerceIn(0f,1f)
                    hsv[2]=(hsv[2]+v("lightness",0f)/100f).coerceIn(0f,1f)
                    val rgb=Color.HSVToColor(hsv); r=Color.red(rgb)/255f;g=Color.green(rgb)/255f;b=Color.blue(rgb)/255f
                }
                "black_white" -> { val gray=clamp((r*v("red",30f)+g*v("green",59f)+b*v("blue",11f))/100f); r=r*(1-strength)+gray*strength;g=g*(1-strength)+gray*strength;b=b*(1-strength)+gray*strength }
                "channel_mixer" -> { val nr=r*v("rr",100f)/100f+g*v("rg",0f)/100f+b*v("rb",0f)/100f; val ng=r*v("gr",0f)/100f+g*v("gg",100f)/100f+b*v("gb",0f)/100f; val nb=r*v("br",0f)/100f+g*v("bg",0f)/100f+b*v("bb",100f)/100f; r=nr;g=ng;b=nb }
                "color_blend" -> { val s=v("strength",50f)/100f; val blend=v("blend",0f).toInt(); val mix: (Float, Float) -> Float = { a, c -> when(blend){1->a*c;2->1f-(1f-a)*(1f-c);3->if(a<0.5f)2f*a*c else 1f-2f*(1f-a)*(1f-c);else->c} }; r=r*(1-s)+mix(r,colorR)*s;g=g*(1-s)+mix(g,colorG)*s;b=b*(1-s)+mix(b,colorB)*s }
                "duotone" -> { val t=clamp((l-0.0f)*(1f+contrast)); r=r*(1-strength)+(shadowR*(1-t)+highR*t)*strength;g=g*(1-strength)+(shadowG*(1-t)+highG*t)*strength;b=b*(1-strength)+(shadowB*(1-t)+highB*t)*strength }
                "colorista","four_way_color" -> {
                    val sh=(1f-l).coerceIn(0f,1f); val hi=l.coerceIn(0f,1f); val mid=1f-abs(l-0.5f)*2f
                    val master=if(id=="four_way_color") 1f else 0f
                    r += (v("shadow_r",0f)*sh+v("midtone_r",0f)*mid+v("highlight_r",0f)*hi+v("master_r",0f)*master)*0.35f
                    g += (v("shadow_g",0f)*sh+v("midtone_g",0f)*mid+v("highlight_g",0f)*hi+v("master_g",0f)*master)*0.35f
                    b += (v("shadow_b",0f)*sh+v("midtone_b",0f)*mid+v("highlight_b",0f)*hi+v("master_b",0f)*master)*0.35f
                    r += v("temperature",0f)/500f-v("tint",0f)/700f; b -= v("temperature",0f)/500f; g += v("tint",0f)/700f
                    val e=2.0.pow(v("exposure",0f).toDouble()).toFloat(); r*=e;g*=e;b*=e
                    val q=1f+v("contrast",0f)/100f; r=(r-0.5f)*q+0.5f;g=(g-0.5f)*q+0.5f;b=(b-0.5f)*q+0.5f
                }
                "mojo_ii" -> { val amount=v("strength",0f)/100f; val cool=(1f-l)*amount*0.18f; val warm=l*amount*0.18f; r+=warm-cool*0.25f; g+=warm*0.08f+cool*0.12f; b+=cool-warm*0.22f; val gray=l; r=gray+(r-gray)*sat;g=gray+(g-gray)*sat;b=gray+(b-gray)*sat }
                "lut" -> { val look=v("look",0f).toInt(); val rr=r; val gg=g; val bb=b; when(look){1->{r=rr*1.08f;g=gg*0.98f;b=bb*1.15f};2->{r=rr*1.12f;g=gg*1.02f;b=bb*0.86f};3->{r=rr*0.9f;g=gg*1.02f;b=bb*1.12f};4->{r=rr*1.15f;g=gg*0.98f;b=bb*0.82f};5->{r=l;g=l;b=l};6->{r=rr*0.92f+0.04f;g=gg*0.9f+0.04f;b=bb*0.82f+0.08f}}; r=rr*(1-strength)+r*strength;g=gg*(1-strength)+g*strength;b=bb*(1-strength)+b*strength }
                "huenity" -> { Color.RGBToHSV((clamp(r)*255).toInt(),(clamp(g)*255).toInt(),(clamp(b)*255).toInt(),hsv); val d=abs(((hsv[0]-v("skin_hue",25f)+540f)%360f)-180f); val keep=(d/v("skin_range",35f).coerceAtLeast(1f)).coerceIn(0f,1f); val smooth=(1f-v("soften",0f)/100f*(1f-keep))*v("strength",100f)/100f; val avg=(r+g+b)/3f; r=r*(1f-smooth*0.12f)+avg*smooth*0.12f;g=g*(1f-smooth*0.12f)+avg*smooth*0.12f;b=b*(1f-smooth*0.12f)+avg*smooth*0.12f }
                "fill_light","spot_fill" -> { val m=if(id=="spot_fill") mask(x.toFloat()/w*100f,y.toFloat()/h*100f,v("center_x",50f),v("center_y",50f),v("radius",50f),1f,v("spread",25f)) else 1f; val sh=(1f-l).coerceIn(0f,1f); val amt=v("fill",25f)/100f*sh*m; r+=lr*amt;g+=lg*amt;b+=lb*amt }
                "spot_exposure" -> { var m=mask(x.toFloat()/w*100f,y.toFloat()/h*100f,v("center_x",50f),v("center_y",50f),v("radius",50f),v("aspect",1f),v("spread",25f)); if(v("invert",0f)>=0.5f)m=1f-m; val e=2.0.pow((stops*m).toDouble()).toFloat();r*=e;g*=e;b*=e }
                "gradient","grad_exposure" -> { val x1=v("x1",0f)/100f;val y1=v("y1",0f)/100f;val dx=v("x2",100f)/100f-x1;val dy=v("y2",100f)/100f-y1;val t=(((x.toFloat()/w-x1)*dx+(y.toFloat()/h-y1)*dy)/(dx*dx+dy*dy).coerceAtLeast(0.0001f)).coerceIn(0f,1f);val f=if(v("falloff",50f)>0f) t.pow((100f/v("falloff",50f)).coerceIn(0.2f,8f)) else t; if(id=="gradient"){val a=v("strength",50f)/100f*f;r=r*(1-a)+colorR*a;g=g*(1-a)+colorG*a;b=b*(1-a)+colorB*a}else{val e=2.0.pow((stops*f).toDouble()).toFloat();r*=e;g*=e;b*=e} }
                "shadows_highlights" -> { val sm=(1f-l).coerceIn(0f,1f).pow(1.5f);val hm=l.coerceIn(0f,1f).pow(1.5f);r+=v("shadows",0f)/100f*sm+v("highlights",0f)/100f*hm;g+=v("shadows",0f)/100f*sm+v("highlights",0f)/100f*hm;b+=v("shadows",0f)/100f*sm+v("highlights",0f)/100f*hm }
                "pop" -> { val amt=v("pop",0f)/100f; val detail=(1f-v("preserve_detail",50f)/100f); val local=if(x>0&&x<w-1&&y>0&&y<h-1){val a=input[i-1];val b0=input[i+1];val c=input[i-w];val d=input[i+w];((Color.red(a)+Color.red(b0)+Color.red(c)+Color.red(d))/4f)/255f}else l; val delta=(l-local)*amt*detail; r+=delta;g+=delta;b+=delta }
            }
            output[i]=Color.argb(a,(clamp(r)*255f).roundToInt(),(clamp(g)*255f).roundToInt(),(clamp(b)*255f).roundToInt())
        }
        return runCatching { Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also { it.setPixels(output,0,w,0,0,w,h) } }.getOrNull()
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

    /** Kinetic-owned Glow: threshold extraction, separable Gaussian blur, remap and composite. */
    private fun glow(source: Bitmap, effect: EffectInstance, time: Float, expandBounds: Boolean = false): Bitmap? {
        if (source.isRecycled) return null
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0 || w.toLong() * h.toLong() > 4_000_000L) return null
        fun p(key: String, fallback: Float) = value(effect, key, time, fallback)
        fun color(group: String, component: String, fallback: Float) =
            p("$group.$component", fallback).coerceIn(0f, 1f)

        val basedOnAlpha = p("based_on", 0f) >= 0.5f
        val threshold = p("threshold", 60f).coerceIn(0f, 100f) / 100f
        val radius = p("radius", 10f).coerceAtLeast(0f)
        val intensity = p("intensity", 1f).coerceAtLeast(0f)
        // Large glow radii must not disable the effect just because a full 3x-radius
        // border would exceed the preview bitmap budget. Find the largest safe border
        // that fits the 4M-pixel ceiling, then render at that size.
        val requestedPad = if (expandBounds) (radius * 3f).roundToInt().coerceIn(0, 1024) else 0
        val pad = if (requestedPad > 0) {
            var low = 0
            var high = requestedPad
            while (low < high) {
                val candidate = (low + high + 1) ushr 1
                val candidateWidth = w.toLong() + candidate * 2L
                val candidateHeight = h.toLong() + candidate * 2L
                if (candidateWidth * candidateHeight <= 4_000_000L) low = candidate else high = candidate - 1
            }
            low
        } else 0
        val working = if (pad > 0) {
            val ow = w.toLong() + pad * 2L
            val oh = h.toLong() + pad * 2L
            runCatching {
                Bitmap.createBitmap(ow.toInt(), oh.toInt(), if (source.config == Bitmap.Config.RGBA_F16) Bitmap.Config.RGBA_F16 else Bitmap.Config.ARGB_8888).also { padded ->
                    Canvas(padded).drawBitmap(source, pad.toFloat(), pad.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
                }
            }.getOrNull() ?: return null
        } else source
        val rw = working.width
        val rh = working.height
        val renderPixels = rw.toLong() * rh.toLong()
        if (renderPixels <= 0L || renderPixels > 4_000_000L) { if (working !== source) working.recycle(); return null }
        val input = IntArray(renderPixels.toInt())
        working.getPixels(input, 0, rw, 0, 0, rw, rh)
        val dimensions = p("dimensions", 0f).roundToInt()
        val colorMode = p("colors", 0f).roundToInt()
        val operation = p("operation", 10f).roundToInt()
        val composite = p("composite_original", 0f).roundToInt()
        val colorA = floatArrayOf(color("color_a","r",1f), color("color_a","g",1f), color("color_a","b",1f))
        val colorB = floatArrayOf(color("color_b","r",0f), color("color_b","g",0f), color("color_b","b",0f))
        val loops = p("loops", 1f).coerceIn(0f, 100f)
        val phase = p("phase", 0f) / 360f
        val midpoint = (p("midpoint", 50f) / 100f).coerceIn(0.01f, 0.99f)
        val looping = p("looping", 0f).roundToInt()

        // Primary path: Kinetic's independent GLES 3.0 RGBA16F pipeline.
        // It keeps highlight extraction, both blur passes and compositing on the GPU.
        // If half-float render targets or GLES3 are unavailable, retain the CPU fallback.
        GlowGpuRenderer.render(
            source = working,
            threshold = threshold * 100f,
            radius = radius,
            intensity = intensity,
            basedOnAlpha = basedOnAlpha,
            horizontalOnly = dimensions == 1,
            verticalOnly = dimensions == 2,
            colorMode = colorMode,
            colorA = colorA,
            colorB = colorB,
            looping = looping,
            loops = loops,
            phaseDegrees = phase * 360f,
            midpoint = midpoint * 100f,
            composite = composite,
            operation = operation
         )?.let { if (working !== source) working.recycle(); return it }

        // Compatibility fallback for devices without floating-point render targets.
        // Work at a bounded resolution and extract highlights while downsampling.
        // This avoids allocating a full-resolution four-channel FloatArray (64 MB at
        // 4 MP) before allocating the blur buffers, which caused OOM on lower-memory phones.
        val scale = max(
            max(1, (radius / 18f).roundToInt()),
            kotlin.math.ceil(kotlin.math.sqrt(renderPixels / 500_000.0)).toInt()
        )
        val sw = max(1, (rw + scale - 1) / scale)
        val sh = max(1, (rh + scale - 1) / scale)
        fun downsample(): FloatArray {
            val result = FloatArray(sw * sh * 4)
            for (y in 0 until sh) for (x in 0 until sw) {
                val x0 = x * scale
                val y0 = y * scale
                val x1 = min(rw, x0 + scale)
                val y1 = min(rh, y0 + scale)
                val dst = (y * sw + x) * 4
                var samples = 0
                for (sy in y0 until y1) for (sx in x0 until x1) {
                    val c = input[sy * rw + sx]
                    val a = Color.alpha(c) / 255f
                    val r = Color.red(c) / 255f
                    val g = Color.green(c) / 255f
                    val b = Color.blue(c) / 255f
                    val level = if (basedOnAlpha) a else max(r, max(g, b))
                    val knee = 0.12f
                    val t = if (threshold <= 0f) 1f else {
                        val v = ((level - threshold) / knee + 0.5f).coerceIn(0f, 1f)
                        v * v * (3f - 2f * v)
                    }
                    val m = t * a
                    result[dst] += r * m
                    result[dst + 1] += g * m
                    result[dst + 2] += b * m
                    result[dst + 3] += m
                    samples++
                }
                if (samples > 0) for (ch in 0..3) result[dst + ch] /= samples.toFloat()
            }
            return result
        }
        fun gaussian(inputBuffer: FloatArray, sigmaPixels: Float): FloatArray {
            if (sigmaPixels < 0.35f) return inputBuffer
            val sigma = (sigmaPixels / scale).coerceAtLeast(0.35f)
            val support = (sigma * 3f).roundToInt().coerceIn(1, 48)
            val kernel = FloatArray(support * 2 + 1)
            var total = 0f
            for (d in -support..support) {
                val weight = exp(-(d * d).toFloat() / (2f * sigma * sigma))
                kernel[d + support] = weight
                total += weight
            }
            for (i in kernel.indices) kernel[i] /= total
            fun pass(src: FloatArray, horizontal: Boolean): FloatArray {
                val dst = FloatArray(src.size)
                for (y in 0 until sh) for (x in 0 until sw) {
                    val offset = (y * sw + x) * 4
                    for (ch in 0..3) {
                        var sum = 0f
                        for (d in -support..support) {
                            val xx = if (horizontal) (x + d).coerceIn(0, sw - 1) else x
                            val yy = if (horizontal) y else (y + d).coerceIn(0, sh - 1)
                            sum += src[(yy * sw + xx) * 4 + ch] * kernel[d + support]
                        }
                        dst[offset + ch] = sum
                    }
                }
                return dst
            }
            var result = inputBuffer
            if (dimensions != 2) result = pass(result, true)
            if (dimensions != 1) result = pass(result, false)
            return result
        }
        val reduced = downsample()
        val tight = if (radius <= 0f) reduced else gaussian(reduced, radius * 0.55f)
        val wide = if (radius <= 0f) reduced else gaussian(reduced, radius * 1.55f)
        fun sample(buffer: FloatArray, x: Int, y: Int, channel: Int): Float {
            val xx = (x / scale).coerceIn(0, sw - 1)
            val yy = (y / scale).coerceIn(0, sh - 1)
            return buffer[(yy * sw + xx) * 4 + channel]
        }

        fun blend(base: Float, glow: Float): Float {
            val g = glow.coerceAtLeast(0f)
            return when (operation) {
                0 -> base
                1, 2, 3 -> g
                4 -> min(base, g)
                5 -> base * g
                6, 7 -> if (g >= 1f) 1f else (base / (1f - g).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
                8 -> (base + g - 1f).coerceAtLeast(0f)
                9 -> min(base, g)
                10, 15, 37, 38 -> base + g
                11, 16 -> max(base, g)
                12 -> 1f - (1f - base) * (1f - g)
                13, 14 -> if (g >= 1f) 1f else (base / (1f - g).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
                17 -> if (base < 0.5f) 2f * base * g else 1f - 2f * (1f - base) * (1f - g)
                18 -> if (g < 0.5f) 2f * base * g else 1f - 2f * (1f - base) * (1f - g)
                19 -> (base + 2f * g - 1f).coerceIn(0f, 1f)
                20 -> if (g < 0.5f) base - (1f - 2f * g) * base * (1f - base) else base + (2f * g - 1f) * (sqrt(base) - base)
                21 -> if (g < 0.5f) min(base, 2f * g) else max(base, 2f * g - 1f)
                22 -> if (base + g < 1f) 0f else 1f
                24, 25 -> abs(base - g)
                26 -> base + g - 2f * base * g
                27 -> (base - g).coerceAtLeast(0f)
                28 -> if (g <= 0.0001f) 1f else (base / g).coerceIn(0f, 1f)
                else -> base + g
            }
        }

        fun remapColor(t0: Float): FloatArray {
            var t = t0.coerceIn(0f, 1f)
            if (looping != 0) {
                val q = t * loops + phase
                val f = q - floor(q)
                t = when (looping) {
                    1 -> f
                    2 -> 1f - f
                    3 -> 1f - abs(2f * f - 1f)
                    4 -> abs(2f * f - 1f)
                    else -> t
                }
            }
            val u = if (t < midpoint) 0.5f * t / midpoint
                else 0.5f + 0.5f * (t - midpoint) / (1f - midpoint)
            return FloatArray(3) { ch -> colorB[ch] + (colorA[ch] - colorB[ch]) * u }
        }

        val output = IntArray(input.size)
        for (y in 0 until rh) for (x in 0 until rw) {
            val i = y * rw + x
            val original = input[i]
            val srcA = Color.alpha(original) / 255f
            val sr = Color.red(original) / 255f
            val sg = Color.green(original) / 255f
            val sb = Color.blue(original) / 255f
            var gr = (sample(tight, x, y, 0) * 0.72f + sample(wide, x, y, 0) * 0.88f) * intensity
            var gg = (sample(tight, x, y, 1) * 0.72f + sample(wide, x, y, 1) * 0.88f) * intensity
            var gb = (sample(tight, x, y, 2) * 0.72f + sample(wide, x, y, 2) * 0.88f) * intensity
            var glowAlpha = ((sample(tight, x, y, 3) * 0.72f + sample(wide, x, y, 3) * 0.88f) * intensity * 1.35f).coerceIn(0f, 1f)
            if (colorMode == 1) {
                val l = (0.2126f * gr + 0.7152f * gg + 0.0722f * gb).coerceIn(0f, 1f)
                var t = l
                if (looping != 0) {
                    val q = t * loops + phase
                    val f = q - floor(q)
                    t = when (looping) { 1 -> f; 2 -> 1f - f; 3 -> 1f - abs(2f*f-1f); 4 -> abs(2f*f-1f); else -> t }
                }
                val u = if (t < midpoint) 0.5f*t/midpoint else 0.5f+0.5f*(t-midpoint)/(1f-midpoint)
                gr = colorB[0] + (colorA[0]-colorB[0])*u
                gg = colorB[1] + (colorA[1]-colorB[1])*u
                gb = colorB[2] + (colorA[2]-colorB[2])*u
            } else if (colorMode == 2) {
                // Arbitrary Map remains an optional LUT mode; retain source glow
                // colors until an actual LUT input is connected.
                gr = sample(tight, x, y, 0) * intensity
                gg = sample(tight, x, y, 1) * intensity
                gb = sample(tight, x, y, 2) * intensity
            }
            val br = blend(sr, gr)
            val bg = blend(sg, gg)
            val bb = blend(sb, gb)
            val outAlpha: Float
            val outR: Float
            val outG: Float
            val outB: Float
            when (composite) {
                2 -> {
                    outAlpha = glowAlpha
                    outR = gr; outG = gg; outB = gb
                }
                0 -> {
                    // On Top: composite the glow over the original, including
                    // the bright glow contribution inside the glyphs themselves.
                    outAlpha = glowAlpha + srcA * (1f - glowAlpha)
                    val remain = if (outAlpha > 0f) 1f / outAlpha else 0f
                    outR = (br*glowAlpha + sr*srcA*(1f-glowAlpha))*remain
                    outG = (bg*glowAlpha + sg*srcA*(1f-glowAlpha))*remain
                    outB = (bb*glowAlpha + sb*srcA*(1f-glowAlpha))*remain
                }
                else -> {
                    // Behind: preserve the source fully and put glow only into
                    // the uncovered pixels around it.
                    outAlpha = srcA + glowAlpha * (1f - srcA)
                    val remain = if (outAlpha > 0f) 1f / outAlpha else 0f
                    outR = (sr*srcA + br*glowAlpha*(1f-srcA))*remain
                    outG = (sg*srcA + bg*glowAlpha*(1f-srcA))*remain
                    outB = (sb*srcA + bb*glowAlpha*(1f-srcA))*remain
                }
            }
            output[i] = Color.argb(
                (outAlpha.coerceIn(0f, 1f) * 255f).roundToInt(),
                (outR.coerceIn(0f, 1f) * 255f).roundToInt(),
                (outG.coerceIn(0f, 1f) * 255f).roundToInt(),
                (outB.coerceIn(0f, 1f) * 255f).roundToInt()
            )
        }
        val result = runCatching { Bitmap.createBitmap(output, rw, rh, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (working !== source) working.recycle()
        return result
    }

}

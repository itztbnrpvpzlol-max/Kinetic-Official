package com.kinetic.app.engine

import org.json.JSONArray
import org.json.JSONObject

/** Control kinds, one per EffectCraft parameter UI type. */
enum class EcKind(val tag: String) {
    NUMBER("number"), SLIDER("slider"), PERCENT("percent"), ANGLE("angle"), PIXELS("pixels"),
    POINT("point"), POINT3("point3"), COLOR("color"), CHECKBOX("checkbox"), POPUP("popup"),
    LAYER("layer"), MASK("mask"), PATH("path"), TEXT("text"), FILE("file"), GRADIENT("gradient"),
    HIDDEN("hidden");

    companion object {
        fun from(tag: String): EcKind = entries.firstOrNull { it.tag == tag } ?: HIDDEN
    }
}

/** One animatable component of a parameter: its storage key and label suffix. */
data class EcComponent(val key: String, val suffix: String, val default: Float)

data class EcParam(
    val id: String,
    val name: String,
    val kind: EcKind,
    val defaults: List<Float>,
    val defaultText: String?,
    val min: Float,
    val max: Float,
    val decimals: Int,
    val options: List<String>
) {
    /**
     * Numeric components, stored in [com.kinetic.app.model.EffectInstance.parameters]. A point
     * is `id.x`/`id.y` (fractions of the layer), a colour `id.r/g/b/a`, everything else `id`.
     * Parameters that carry no number (layer references, paths, gradients) have none and keep
     * the engine default.
     */
    val components: List<EcComponent> by lazy {
        fun d(i: Int) = defaults.getOrElse(i) { 0f }
        when (kind) {
            EcKind.POINT -> listOf(EcComponent("$id.x", " X", d(0)), EcComponent("$id.y", " Y", d(1)))
            EcKind.POINT3 -> listOf(EcComponent("$id.x", " X", d(0)), EcComponent("$id.y", " Y", d(1)), EcComponent("$id.z", " Z", d(2)))
            EcKind.COLOR -> listOf(
                EcComponent("$id.r", " R", d(0)), EcComponent("$id.g", " G", d(1)),
                EcComponent("$id.b", " B", d(2)), EcComponent("$id.a", " A", if (defaults.size > 3) d(3) else 1f)
            )
            EcKind.NUMBER, EcKind.SLIDER, EcKind.PERCENT, EcKind.ANGLE, EcKind.PIXELS,
            EcKind.CHECKBOX, EcKind.POPUP, EcKind.MASK -> listOf(EcComponent(id, "", d(0)))
            else -> emptyList()
        }
    }
}

data class EcEffect(
    val id: String,
    val name: String,
    /** EffectCraft's own category (Effects & Presets tree). */
    val sourceCategory: String,
    /** One of Kinetic's browser categories ([EffectCategories]). */
    val category: String,
    val gpu: Boolean,
    val float: Boolean,
    val audio: Boolean,
    val params: List<EcParam>,
    /** Native EffectCraft renderer used by a documented Sapphire-compatible alias. */
    val renderId: String? = null
) {
    val components: List<EcComponent> get() = params.flatMap { it.components }
    fun param(id: String): EcParam? = params.firstOrNull { it.id == id }
}

/** The effect library, loaded once from the native engine. */
object EffectCatalog {
    @Volatile private var loaded: List<EcEffect>? = null
    @Volatile private var failure: String? = null

    val error: String? get() = failure ?: if (!EffectCraftNative.available) EffectCraftNative.loadError else null

    val effects: List<EcEffect> get() = loaded ?: load()
    private val byId: Map<String, EcEffect> by lazy { effects.associateBy { it.id } }

    fun find(id: String): EcEffect? = byId[id]

    fun inCategory(category: String): List<EcEffect> =
        effects.filter { it.category == category }.sortedBy { it.name.lowercase() }

    fun search(query: String): List<EcEffect> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return effects.filter { it.name.lowercase().contains(q) || it.sourceCategory.lowercase().contains(q) }
            .sortedWith(compareBy({ !it.name.lowercase().startsWith(q) }, { it.name.lowercase() }))
    }

    @Synchronized
    private fun load(): List<EcEffect> {
        loaded?.let { return it }
        if (!EffectCraftNative.available) return (KineticMotionEffects.effects + KineticLooksEffects.effects + KineticGlowEffect.effects).also { loaded = it }
        val parsed = runCatching {
            val json = EffectCraftNative.nativeCatalogJson() ?: error("native catalog returned nothing")
            // Keep the native After Effects-style Glow effect in the catalog; its native renderer handles the blur/composite pipeline.
            parse(JSONObject(json).getJSONArray("effects"))
        }.onFailure { failure = it.message ?: it.javaClass.simpleName }.getOrDefault(emptyList())
        // Kinetic owns Glow; never expose EffectCraft's incompatible implementation.
        val withoutExternalGlow = parsed.filterNot { it.name.equals("Glow", true) || it.id.contains("glow", true) }
        val combined = withoutExternalGlow + SapphireEffectAliases.build(withoutExternalGlow) +
            KineticMotionEffects.effects + KineticLooksEffects.effects + KineticGlowEffect.effects
        if (combined.isNotEmpty()) loaded = combined
        return combined
    }

    private fun parse(array: JSONArray): List<EcEffect> = List(array.length()) { i ->
        val e = array.getJSONObject(i)
        val source = e.getString("category")
        val name = e.getString("name")
        EcEffect(
            id = e.getString("id"), name = name, sourceCategory = source,
            category = EffectCategories.of(source, name),
            gpu = e.optBoolean("gpu"), float = e.optBoolean("float"), audio = e.optBoolean("audio"),
            params = e.getJSONArray("params").let { ps -> List(ps.length()) { parseParam(ps.getJSONObject(it)) } }
        )
    }

    private fun parseParam(p: JSONObject): EcParam {
        val kind = EcKind.from(p.getString("type"))
        val d = p.opt("default")
        val defaults = when (d) {
            is JSONArray -> List(d.length()) { d.optDouble(it).toFloat() }
            is Number -> listOf(d.toFloat())
            is Boolean -> listOf(if (d) 1f else 0f)
            else -> emptyList()
        }
        val options = p.optJSONArray("options")?.let { o -> List(o.length()) { o.getString(it) } } ?: emptyList()
        val (min, max) = when {
            p.has("sliderMin") -> p.getDouble("sliderMin").toFloat() to p.getDouble("sliderMax").toFloat()
            kind == EcKind.PERCENT -> 0f to 100f
            kind == EcKind.ANGLE -> -360f to 360f
            kind == EcKind.PIXELS -> 0f to 1000f
            kind == EcKind.POINT || kind == EcKind.POINT3 -> -1f to 2f
            kind == EcKind.COLOR -> 0f to 1f
            kind == EcKind.POPUP -> 0f to (options.size - 1).coerceAtLeast(0).toFloat()
            else -> -1000f to 1000f
        }
        return EcParam(
            id = p.getString("id"), name = p.getString("name"), kind = kind, defaults = defaults,
            defaultText = d as? String, min = min, max = if (max > min) max else min + 1f,
            decimals = p.optInt("decimals", if (kind == EcKind.ANGLE || kind == EcKind.PIXELS) 1 else 2),
            options = options
        )
    }
}

/**
 * Maps EffectCraft's 21 categories onto Kinetic's 11 browser categories. Whole categories map by
 * default; individual effects are moved where their function belongs elsewhere (a glow is light,
 * a strobe is motion, a median filter is a blur).
 */
/**
 * Kinetic-native motion effects. These operate on layer transform matrices instead of
 * EffectCraft's bitmap stack, so they remain lightweight and work in preview and export.
 */
private object KineticMotionEffects {
    private fun slider(id: String, name: String, default: Float, min: Float, max: Float, decimals: Int = 2) =
        EcParam(id, name, EcKind.SLIDER, listOf(default), null, min, max, decimals, emptyList())
    private fun popup(id: String, name: String, default: Float, options: List<String>) =
        EcParam(id, name, EcKind.POPUP, listOf(default), null, 0f, (options.size - 1).coerceAtLeast(1).toFloat(), 0, options)
    private fun effect(id: String, name: String, vararg params: EcParam) = EcEffect(
        id = "kinetic.motion.$id", name = name, sourceCategory = "Motion", category = "MOTION",
        gpu = false, float = true, audio = false, params = params.toList()
    )
    private fun customEffect(id: String, name: String, source: String, category: String, vararg params: EcParam) =
        EcEffect("kinetic.$id", name, source, category, false, true, false, params.toList())
    private fun color(id: String, name: String, r: Float, g: Float, b: Float, a: Float = 1f) =
        EcParam(id, name, EcKind.COLOR, listOf(r, g, b, a), null, 0f, 1f, 3, emptyList())

    val effects = listOf(
        effect("oscillate", "Oscillate",
            slider("angle", "Angle", 45f, -3600f, 3600f),
            slider("frequency", "Frequency", 2f, 0f, 16f),
            slider("magnitude", "Magnitude", 25f, 0f, 4000f),
            popup("wave", "Wave", 0f, listOf("Sine", "Triangle")),
            slider("phase", "Phase", 0f, 0f, 1000f)),
        effect("jolt", "Jolt",
            slider("amplitude", "Amplitude", 28f, 0f, 1000f),
            slider("frequency", "Frequency", 3f, 0.1f, 30f),
            slider("decay", "Decay", 5f, 0.1f, 30f),
            slider("angle", "Angle", 0f, -360f, 360f)),
        effect("swing", "Swing",
            slider("angle", "Angle", 20f, -360f, 360f),
            slider("frequency", "Frequency", 1f, 0f, 30f),
            slider("phase", "Phase", 0f, -360f, 360f)),
        effect("spin", "Spin",
            slider("speed", "Speed", 180f, -1440f, 1440f),
            slider("phase", "Phase", 0f, -360f, 360f)),
        effect("camera_shake", "Camera Shake",
            slider("position", "Position", 18f, 0f, 500f),
            slider("rotation", "Rotation", 2f, 0f, 90f),
            slider("frequency", "Frequency", 8f, 0.1f, 60f),
            slider("smoothness", "Smoothness", 0.65f, 0f, 1f)),
        effect("pulse_size", "Pulse Size",
            slider("amount", "Amount", 10f, 0f, 300f),
            slider("frequency", "Frequency", 1.5f, 0f, 30f),
            slider("phase", "Phase", 0f, -360f, 360f),
            popup("waveform", "Waveform", 0f, listOf("Sine", "Triangle"))),
        effect("stretch_axis", "Stretch Axis",
            slider("amount", "Amount", 25f, 0f, 300f),
            slider("frequency", "Frequency", 1f, 0f, 30f),
            slider("angle", "Axis Angle", 0f, -360f, 360f),
            slider("phase", "Phase", 0f, -360f, 360f))
    ) + listOf(
        customEffect("raster.edge_colorize", "Edge Colorize", "Color & Light", EffectCategories.COLOR_LIGHT,
            color("background", "Background", 0f, 0f, 0f),
            slider("edge_smooth", "Edge Smooth", 2f, 0f, 20f),
            slider("brightness", "Brightness", 100f, 0f, 300f),
            slider("rotate_colors", "Rotate Colors", 0f, -180f, 180f),
            slider("blend_original", "Blend With Original", 0f, 0f, 100f),
            color("top", "Top", 1f, 1f, 1f),
            color("right", "Right", 1f, 0f, 0f),
            color("bottom", "Bottom", 0.25f, 0.25f, 0.25f),
            color("left", "Left", 0.55f, 0f, 0f)),
        customEffect("raster.blur_mocurves", "Blur MoCurves", "Motion", EffectCategories.MOTION,
            popup("mode", "Mode", 0f, listOf("Transform and Blur", "Blur Only")),
            slider("center_x", "Center X", 0f, -2000f, 2000f),
            slider("center_y", "Center Y", 0f, -2000f, 2000f),
            slider("z_dist", "Z Dist", 1f, 0.001f, 10f),
            slider("rotate", "Rotate", 0f, -3600f, 3600f),
            slider("shift_x", "Shift X", 0f, -2000f, 2000f),
            slider("shift_y", "Shift Y", 0f, -2000f, 2000f),
            slider("samples", "Samples", 8f, 2f, 24f, 0),
            slider("shutter", "Shutter", 180f, 0f, 360f)),
        customEffect("raster.psykoblobs", "PsykoBlobs", "Distortion", EffectCategories.DISTORTION,
            slider("source_scale", "Source Scale", 1f, 0f, 4f),
            slider("freq_colors", "Freq Colors", 4f, 0f, 20f),
            slider("noise_freq", "Noise Freq", 4f, 0.01f, 40f),
            slider("noise_freq_rel_x", "Noise Freq Relx", 1f, 0.01f, 10f),
            slider("noise_octaves", "Noise Octaves", 1f, 1f, 10f, 0),
            slider("noise_seed", "Noise Seed", 0.23f, 0f, 100f),
            slider("noise_shift_x", "Noise Shift X", 0f, -10f, 10f),
            slider("noise_shift_y", "Noise Shift Y", 0f, -10f, 10f),
            slider("source_blur", "Source Blur", 0.088f, 0f, 1f),
            slider("freq_red", "Freq Red", 1f, 0f, 10f),
            slider("freq_green", "Freq Green", 1.1f, 0f, 10f),
            slider("freq_blue", "Freq Blue", 1.2f, 0f, 10f),
            slider("phase_start", "Phase Start", 0.5f, -10f, 10f),
            slider("phase_speed", "Phase Speed", 1f, -20f, 20f),
            slider("phase_red", "Phase Red", 0f, -10f, 10f),
            slider("phase_green", "Phase Green", 0f, -10f, 10f),
            slider("phase_blue", "Phase Blue", 0f, -10f, 10f),
            slider("brightness", "Brightness", 1f, 0f, 4f),
            color("color", "Color", 1f, 1f, 1f),
            slider("offset", "Offset", 0f, -8f, 2f),
            slider("saturation", "Saturation", 1f, 0f, 10f),
            slider("scale_by_source", "Scale By Source", 0f, 0f, 1f),
            slider("scale_by_src_amp", "Scale By Src Amp", 1f, 0f, 10f),
            slider("mix_with_source", "Mix With Source", 0f, 0f, 1f)),
        customEffect("temporal.feedback", "Feedback", "Time", EffectCategories.MOTION,
            slider("max_steps", "Max Steps", 15f, 2f, 100f, 0),
            slider("prev_brightness", "Prev Brightness", 0.8f, 0f, 2f),
            slider("prev_hue_shift", "Prev Hue Shift", 0f, -360f, 360f),
            color("prev_color", "Prev Color", 1f, 1f, 1f),
            popup("combine_new", "Combine New", 0f, listOf("Average", "Max", "Screen", "Add", "Over", "Under", "Min")),
            color("new_color", "New Color", 1f, 1f, 1f),
            slider("new_opacity", "New Opacity", 1f, 0f, 10f),
            slider("z_dist", "Z Dist", 0.95f, 0.001f, 10f),
            slider("rotate", "Rotate", 3f, -360f, 360f),
            slider("shift_x", "Shift X", 0f, -1000f, 1000f),
            slider("shift_y", "Shift Y", 0f, -1000f, 1000f)),
        customEffect("temporal.feedback_bubble", "Feedback Bubble", "Time", EffectCategories.MOTION,
            slider("max_steps", "Max Steps", 15f, 2f, 100f, 0),
            slider("prev_brightness", "Prev Brightness", 0.8f, 0f, 2f),
            color("prev_color", "Prev Color", 1f, 1f, 1f),
            popup("combine_new", "Combine New", 0f, listOf("Average", "Max", "Screen", "Add", "Over", "Under", "Min")),
            color("new_color", "New Color", 1f, 1f, 1f),
            slider("new_opacity", "New Opacity", 1f, 0f, 10f),
            slider("bubble_amount", "Bubble Amount", 0.05f, 0f, 1f),
            slider("bubble_freq", "Bubble Freq", 16f, 0.01f, 100f),
            slider("bubble_freq_rel_x", "Bubble Freq Rel X", 1f, 0.01f, 10f),
            slider("bubble_shift_x", "Bubble Shift X", 0f, -100f, 100f),
            slider("bubble_shift_y", "Bubble Shift Y", 0f, -100f, 100f),
            slider("bubble_speed_x", "Bubble Shift Speed X", 0f, -10f, 10f),
            slider("bubble_speed_y", "Bubble Shift Speed Y", 0.07f, -10f, 10f),
            slider("bubble_octaves", "Bubble Octaves", 1f, 1f, 10f, 0),
            slider("bubble_seed", "Bubble Seed", 0.123f, 0f, 100f))
    )
}


/** Kinetic implementations of the documented Magic Bullet Looks grading tools. */
private object KineticLooksEffects {
    private fun s(id:String,name:String,d:Float,min:Float,max:Float,decimals:Int=2)=EcParam(id,name,EcKind.SLIDER,listOf(d),null,min,max,decimals,emptyList())
    private fun col(id:String,name:String,r:Float=1f,g:Float=1f,b:Float=1f)=EcParam(id,name,EcKind.COLOR,listOf(r,g,b,1f),null,0f,1f,3,emptyList())
    private fun pop(id:String,name:String,d:Float,options:List<String>)=EcParam(id,name,EcKind.POPUP,listOf(d),null,0f,(options.size-1).toFloat(),0,options)
    private fun fx(id:String,name:String,vararg p:EcParam)=EcEffect("kinetic.raster.mbl.$id",name,"Magic Bullet Looks",EffectCategories.LOOKS,false,true,false,p.toList())
    val effects = listOf(
        fx("colorista","Colorista",s("temperature","Temperature",0f,-100f,100f),s("tint","Tint",0f,-100f,100f),s("exposure","Exposure",0f,-8f,8f),s("contrast","Contrast",0f,-100f,100f),s("shadow_r","Shadow Red",0f,-1f,1f),s("shadow_g","Shadow Green",0f,-1f,1f),s("shadow_b","Shadow Blue",0f,-1f,1f),s("midtone_r","Midtone Red",0f,-1f,1f),s("midtone_g","Midtone Green",0f,-1f,1f),s("midtone_b","Midtone Blue",0f,-1f,1f),s("highlight_r","Highlight Red",0f,-1f,1f),s("highlight_g","Highlight Green",0f,-1f,1f),s("highlight_b","Highlight Blue",0f,-1f,1f)),
        fx("pop","Pop",s("pop","Pop",0f,-100f,100f),s("size","Size",8f,1f,80f),s("preserve_detail","Preserve Detail",50f,0f,100f)),
        fx("four_way_color","4-Way Color",s("shadow_r","Shadow Red",0f,-1f,1f),s("shadow_g","Shadow Green",0f,-1f,1f),s("shadow_b","Shadow Blue",0f,-1f,1f),s("midtone_r","Midtone Red",0f,-1f,1f),s("midtone_g","Midtone Green",0f,-1f,1f),s("midtone_b","Midtone Blue",0f,-1f,1f),s("highlight_r","Highlight Red",0f,-1f,1f),s("highlight_g","Highlight Green",0f,-1f,1f),s("highlight_b","Highlight Blue",0f,-1f,1f),s("master_r","Master Red",0f,-1f,1f),s("master_g","Master Green",0f,-1f,1f),s("master_b","Master Blue",0f,-1f,1f)),
        fx("hue_saturation","Hue/Saturation",s("hue","Hue",0f,-180f,180f),s("saturation","Saturation",0f,-100f,200f),s("lightness","Lightness",0f,-100f,100f)),
        fx("mojo_ii","Mojo II",s("strength","Mojo",0f,0f,100f),s("tint","Tint",50f,0f,100f),s("warmth","Warmth",50f,0f,100f),s("saturation","Saturation",100f,0f,200f)),
        fx("lut","LUT",pop("look","Look",0f,listOf("Neutral","Cinematic Teal","Warm Film","Cool Film","Bleach","Vintage","Mono")),s("strength","Strength",100f,0f,100f)),
        fx("huenity","Huenity",s("skin_hue","Skin Hue",25f,0f,60f),s("skin_range","Skin Range",35f,1f,90f),s("soften","Soften",0f,0f,100f),s("strength","Strength",100f,0f,100f)),
        fx("color_remap","Color Remap",s("source_hue","Source Hue",0f,0f,360f),s("range","Range",30f,1f,180f),s("target_hue","Target Hue",180f,0f,360f),s("saturation","Saturation",100f,0f,200f),s("lightness","Lightness",0f,-100f,100f)),
        fx("channel_mixer","Channel Mixer",s("rr","Red from Red",100f,-200f,200f),s("rg","Red from Green",0f,-200f,200f),s("rb","Red from Blue",0f,-200f,200f),s("gr","Green from Red",0f,-200f,200f),s("gg","Green from Green",100f,-200f,200f),s("gb","Green from Blue",0f,-200f,200f),s("br","Blue from Red",0f,-200f,200f),s("bg","Blue from Green",0f,-200f,200f),s("bb","Blue from Blue",100f,-200f,200f)),
        fx("color_blend","Color Blend",col("color","Color",0.2f,0.5f,1f),s("strength","Strength",50f,0f,100f),pop("blend","Blend Mode",0f,listOf("Color","Multiply","Screen","Overlay"))),
        fx("duotone","Duotone",col("shadow","Shadow Color",0.08f,0.12f,0.3f),col("highlight","Highlight Color",1f,0.75f,0.45f),s("strength","Strength",100f,0f,100f),s("contrast","Contrast",0f,-100f,100f)),
        fx("s_curve","S Curve",s("contrast","Contrast",35f,-100f,100f),s("pivot","Pivot",50f,1f,99f),s("brightness","Brightness",0f,-100f,100f)),
        fx("exposure","Exposure",s("stops","Stops",0f,-16f,16f)),
        fx("contrast","Contrast",s("contrast","Contrast",0f,-100f,100f),s("pivot","Pivot",50f,0f,100f),s("exposure_comp","Exposure Compensation",0f,-8f,8f)),
        fx("black_white","Black & White",s("red","Red",30f,-200f,300f),s("green","Green",59f,-200f,300f),s("blue","Blue",11f,-200f,300f),s("strength","Strength",100f,0f,100f)),
        fx("gradient","Gradient",col("color","Color",1f,0.35f,0.1f),s("x1","Start X",0f,-100f,200f),s("y1","Start Y",0f,-100f,200f),s("x2","End X",100f,-100f,200f),s("y2","End Y",100f,-100f,200f),s("falloff","Falloff",50f,0f,100f),s("strength","Strength",50f,0f,100f)),
        fx("grad_exposure","Grad Exposure",s("stops","Stops",1f,-16f,16f),s("x1","Start X",0f,-100f,200f),s("y1","Start Y",0f,-100f,200f),s("x2","End X",100f,-100f,200f),s("y2","End Y",100f,-100f,200f),s("falloff","Falloff",50f,0f,100f)),
        fx("spot_exposure","Spot Exposure",s("stops","Stops",1f,-16f,16f),s("center_x","Center X",50f,-100f,200f),s("center_y","Center Y",50f,-100f,200f),s("radius","Radius",50f,0f,200f),s("aspect","Aspect",1f,0.1f,5f),s("spread","Spread",25f,0f,100f),s("falloff","Falloff",50f,0f,100f),s("invert","Invert",0f,0f,1f)),
        fx("fill_light","Fill Light",s("fill","Fill",25f,0f,200f),col("light_color","Light Color",1f,0.85f,0.65f)),
        fx("spot_fill","Spot Fill",s("fill","Fill",25f,0f,200f),s("center_x","Center X",50f,-100f,200f),s("center_y","Center Y",50f,-100f,200f),s("radius","Radius",50f,0f,200f),s("spread","Spread",25f,0f,100f),s("falloff","Falloff",50f,0f,100f),col("light_color","Light Color",1f,0.85f,0.65f)),
        fx("shadows_highlights","Shadows/Highlights",s("shadows","Shadows",0f,-100f,100f),s("highlights","Highlights",0f,-100f,100f))
    )
}

object EffectCategories {
    const val COLOR_LIGHT = "COLOR & LIGHT"
    const val LOOKS = "MAGIC BULLET LOOKS"
    const val STYLIZE = "STYLIZE"
    const val DRAWING_EDGE = "DRAWING & EDGE"
    const val MOTION = "MOTION"
    const val DISTORTION = "DISTORTION & WARP"
    const val PROCEDURAL = "PROCEDURAL"
    const val BLUR = "BLUR"
    const val THREE_D = "3D"
    const val TEXT = "TEXT"
    const val AUDIO = "AUDIO"
    const val OTHER = "OTHER"

    val all = listOf(COLOR_LIGHT, LOOKS, STYLIZE, DRAWING_EDGE, MOTION, DISTORTION, PROCEDURAL, BLUR, THREE_D, TEXT, AUDIO, OTHER)

    private val bySource = mapOf(
        "3D Channel" to THREE_D, "Audio" to AUDIO, "Blur & Sharpen" to BLUR, "Channel" to COLOR_LIGHT,
        "Color Correction" to COLOR_LIGHT, "Distort" to DISTORTION, "Expression Controls" to OTHER,
        "Generate" to PROCEDURAL, "Immersive Video" to THREE_D, "Keying" to DRAWING_EDGE,
        "Matte" to DRAWING_EDGE, "Noise & Grain" to STYLIZE, "Obsolete" to OTHER, "Paint" to DRAWING_EDGE,
        "Perspective" to THREE_D, "Simulation" to PROCEDURAL, "Stylize" to STYLIZE, "Text" to TEXT,
        "Time" to MOTION, "Transition" to MOTION, "Utility" to OTHER
    )

    private val byName: Map<String, String> = buildMap {
        fun move(category: String, vararg names: String) = names.forEach { put(it, category) }
        // Stylize
        move(STYLIZE, "Glow")
        move(COLOR_LIGHT, "Posterize", "Threshold", "RGB Threshold", "Channel Threshold", "Palette Map", "Vignette", "Film Burn")
        move(MOTION, "Strobe Light")
        move(DISTORTION, "Motion Tile", "Edge Tile Repeat", "Kaleidoscope", "Hexagonal Tiles", "Scatter")
        move(MOTION, "Transform")
        move(DRAWING_EDGE, "Find Edges", "Roughen Edges", "Brush Strokes", "Cartoon")
        // Noise & Grain: generators are procedural, denoisers are blurs
        move(PROCEDURAL, "Fractal Noise", "Curl Noise", "Turbulent Noise")
        move(BLUR, "Median", "Median (Legacy)", "Remove Grain", "Dust & Scratches")
        // Perspective
        move(COLOR_LIGHT, "Drop Shadow", "Radial Shadow", "Surface Spotlight")
        move(DRAWING_EDGE, "Bevel Alpha", "Bevel Edges")
        // Simulation
        move(MOTION, "Card Dance", "Shatter", "Pixel Shatter", "Pixel Scatter")
        // Generate
        move(AUDIO, "Audio Spectrum", "Audio Waveform")
        move(COLOR_LIGHT, "Lens Flare", "Light Rays", "Light Sweep", "Radial Light Burst", "Beam", "Advanced Lightning", "Fill", "Eyedropper Fill")
        move(DRAWING_EDGE, "Stroke", "Scribble", "Paint Beads", "Paint Bucket", "Write-on", "Vegas")
        // Channel
        move(DRAWING_EDGE, "Set Matte", "Remove Color Matting")
        // Utility
        move(COLOR_LIGHT, "Apply Color LUT", "Cineon Converter", "Color Profile Converter", "HDR Compander", "HDR Highlight Compression", "Out-of-Range Display")
        // Obsolete
        move(TEXT, "Basic Text", "Path Text")
        move(THREE_D, "Basic 3D")
        move(COLOR_LIGHT, "Lightning")
        move(DRAWING_EDGE, "Color Key", "Luma Key", "Spill Suppressor")
        move(BLUR, "Gaussian Blur (Legacy)")
    }

    fun of(sourceCategory: String, name: String): String =
        byName[name] ?: bySource[sourceCategory] ?: OTHER
}


/** Independent Kinetic Glow control definition. */
private object KineticGlowEffect {
    private fun p(id:String,name:String,kind:EcKind,d:Float,min:Float,max:Float,decimals:Int=2,options:List<String> = emptyList()) =
        EcParam(id,name,kind,listOf(d),null,min,max,decimals,options)
    private fun color(id:String,name:String,r:Float,g:Float,b:Float) =
        EcParam(id,name,EcKind.COLOR,listOf(r,g,b,1f),null,0f,1f,3,emptyList())
    private val blend = listOf("None","Normal","Dissolve","Dancing Dissolve","Darken","Multiply","Color Burn","Classic Color Burn","Linear Burn","Darker Color","Add","Lighten","Screen","Color Dodge","Classic Color Dodge","Linear Dodge","Lighter Color","Overlay","Soft Light","Hard Light","Linear Light","Vivid Light","Pin Light","Hard Mix","Difference","Classic Difference","Exclusion","Subtract","Divide","Hue","Saturation","Color","Luminosity","Stencil Alpha","Stencil Luma","Silhouette Alpha","Silhouette Luma","Alpha Add","Luminescent Premul")
    val effects = listOf(EcEffect("kinetic.raster.glow","Glow","Stylize",EffectCategories.STYLIZE,true,true,false,listOf(
        p("based_on","Glow Based On",EcKind.POPUP,0f,0f,1f,0,listOf("Color Channels","Alpha Channel")),
        p("threshold","Glow Threshold",EcKind.PERCENT,12f,0f,100f,1),
        p("radius","Glow Radius",EcKind.PIXELS,48f,0f,1000f,1),
        p("intensity","Glow Intensity",EcKind.NUMBER,2.5f,0f,10f,2),
        p("composite_original","Composite Original",EcKind.POPUP,0f,0f,2f,0,listOf("On Top","Behind","None")),
        p("operation","Glow Operation",EcKind.POPUP,10f,0f,38f,0,blend),
        p("dimensions","Glow Dimensions",EcKind.POPUP,0f,0f,2f,0,listOf("Horizontal and Vertical","Horizontal","Vertical")),
        p("colors","Glow Colors",EcKind.POPUP,1f,0f,2f,0,listOf("Original Colors","A & B Colors","Arbitrary Map")),
        p("looping","Color Looping",EcKind.POPUP,0f,0f,4f,0,listOf("None","Sawtooth B>A","Sawtooth A>B","Triangle A>B>A","Triangle B>A>B")),
        p("loops","Color Loops",EcKind.NUMBER,1f,0f,100f,2),
        p("phase","Color Phase",EcKind.ANGLE,0f,-360f,360f,1),
        p("midpoint","A & B Midpoint",EcKind.PERCENT,50f,1f,99f,1),
        color("color_a","Color A",0.0f,0.62f,1.0f),color("color_b","Color B",1.0f,0.015f,0.55f)
    )))
}

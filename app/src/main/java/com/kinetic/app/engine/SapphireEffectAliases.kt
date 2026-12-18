package com.kinetic.app.engine

/**
 * Sapphire-compatible entries backed by Kinetic's independently implemented EffectCraft kernels.
 *
 * These are aliases, not claims of pixel-identical proprietary Sapphire algorithms. The displayed
 * names and browser groups follow Boris FX's published AE catalogue; render controls are the
 * corresponding native Kinetic effect controls.
 */
internal object SapphireEffectAliases {
    private data class Alias(val name: String, val target: String, val category: String)

    private val aliases = listOf(
        // Adjust
        Alias("S_ChannelSwitcher", "ec.channel.shiftchannels", EffectCategories.COLOR_LIGHT),
        Alias("S_DuoTone", "ec.color.cctoner", EffectCategories.COLOR_LIGHT),
        Alias("S_Gamma", "ec.color.gammapedestalgain", EffectCategories.COLOR_LIGHT),
        Alias("S_HueSatBright", "ec.color.huesaturation", EffectCategories.COLOR_LIGHT),
        Alias("S_Invert", "ec.channel.invert", EffectCategories.COLOR_LIGHT),
        Alias("S_Monochrome", "ec.color.blackwhite", EffectCategories.COLOR_LIGHT),
        Alias("S_MultiTone", "ec.color.cctoner", EffectCategories.COLOR_LIGHT),
        Alias("S_QuadTone", "ec.color.cctoner", EffectCategories.COLOR_LIGHT),
        Alias("S_Threshold", "ec.stylize.threshold", EffectCategories.COLOR_LIGHT),
        Alias("S_Tint", "ec.color.tint", EffectCategories.COLOR_LIGHT),
        // Blur & Sharpen
        Alias("S_Blur", "ec.blur.gaussian", EffectCategories.BLUR),
        Alias("S_BlurChannels", "ec.blur.channel", EffectCategories.BLUR),
        Alias("S_BlurDirectional", "ec.blur.directional", EffectCategories.BLUR),
        Alias("S_Median", "ec.noise.median", EffectCategories.BLUR),
        Alias("S_Sharpen", "ec.blur.sharpen", EffectCategories.BLUR),
        Alias("S_AdvancedDefocus", "ec.blur.cameralens", EffectCategories.BLUR),
        Alias("S_BlurMotion", "ec.time.pixelmotionblur", EffectCategories.BLUR),
        // Distort / Warp
        Alias("S_WarpBubble", "ec.distort.ccblobbylize", EffectCategories.DISTORTION),
        Alias("S_WarpMagnify", "ec.distort.magnify", EffectCategories.DISTORTION),
        Alias("S_WarpPerspective", "ec.distort.cornerpin", EffectCategories.DISTORTION),
        Alias("S_WarpPolar", "ec.distort.polar", EffectCategories.DISTORTION),
        Alias("S_WarpTransform", "ec.distort.transform", EffectCategories.DISTORTION),
        Alias("S_WarpWaves", "ec.distort.wavewarp", EffectCategories.DISTORTION),
        Alias("S_Distort", "ec.distort.warp", EffectCategories.DISTORTION),
        Alias("S_DistortBlur", "ec.distort.ccsmear", EffectCategories.DISTORTION),
        Alias("S_WarpChroma", "ec.vr.chromaticaberrations", EffectCategories.DISTORTION),
        Alias("S_DistortChroma", "ec.vr.chromaticaberrations", EffectCategories.DISTORTION),
        Alias("S_DistortRGB", "ec.vr.chromaticaberrations", EffectCategories.DISTORTION),
        Alias("S_Shake", "kinetic.motion.camera_shake", EffectCategories.MOTION),
        // Lighting / Render
        Alias("S_Glow", "ec.stylize.glow", EffectCategories.COLOR_LIGHT),
        Alias("S_LensFlare", "ec.generate.lensflare", EffectCategories.COLOR_LIGHT),
        Alias("S_Rays", "ec.generate.cclightrays", EffectCategories.COLOR_LIGHT),
        Alias("S_LightLeak", "ec.stylize.ccburnfilm", EffectCategories.COLOR_LIGHT),
        Alias("S_DropShadow", "ec.perspective.dropshadow", EffectCategories.COLOR_LIGHT),
        Alias("S_Gradient", "ec.generate.gradientramp", EffectCategories.PROCEDURAL),
        Alias("S_Grid", "ec.generate.grid", EffectCategories.PROCEDURAL),
        Alias("S_Sparkles", "ec.sim.ccstarburst", EffectCategories.PROCEDURAL),
        Alias("S_Caustics", "ec.sim.caustics", EffectCategories.PROCEDURAL),
        Alias("S_Clouds", "ec.noise.fractal", EffectCategories.PROCEDURAL),
        // Stylize
        Alias("S_Cartoon", "ec.stylize.cartoon", EffectCategories.STYLIZE),
        Alias("S_Mosaic", "ec.stylize.mosaic", EffectCategories.STYLIZE),
        Alias("S_Posterize", "ec.stylize.posterize", EffectCategories.STYLIZE),
        Alias("S_Vignette", "ec.stylize.ccvignette", EffectCategories.STYLIZE),
        Alias("S_FilmBurn", "ec.stylize.ccburnfilm", EffectCategories.STYLIZE),
        Alias("S_BleachBypass", "ec.color.cctoner", EffectCategories.STYLIZE),
        Alias("S_Emboss", "ec.stylize.emboss", EffectCategories.DRAWING_EDGE),
        Alias("S_EdgeDetect", "ec.stylize.findedges", EffectCategories.DRAWING_EDGE),
        Alias("S_ScanLines", "ec.stylize.texturize", EffectCategories.STYLIZE),
        // Time
        Alias("S_Echo", "ec.time.echo", EffectCategories.MOTION),
        Alias("S_PosterizeTime", "ec.time.posterizetime", EffectCategories.MOTION),
        Alias("S_TimeDisplace", "ec.time.timedisplacement", EffectCategories.MOTION),
        // Transitions
        Alias("S_Dissolve", "ec.transition.linearwipe", EffectCategories.MOTION),
        Alias("S_WipeCircle", "ec.transition.iriswipe", EffectCategories.MOTION),
        Alias("S_WipeChecker", "ec.transition.blockdissolve", EffectCategories.MOTION),
        Alias("S_WipeStripes", "ec.transition.venetian", EffectCategories.MOTION),
        Alias("S_WipeWedge", "ec.transition.radialwipe", EffectCategories.MOTION),
        Alias("S_WipeRectangle", "ec.transition.iriswipe", EffectCategories.MOTION),
        Alias("S_WipeTiles", "ec.transition.gridwipe", EffectCategories.MOTION),
        Alias("S_CardFlip", "ec.transition.cardwipe", EffectCategories.MOTION)
    )

    fun build(native: List<EcEffect>): List<EcEffect> {
        val byId = native.associateBy { it.id }
        val motion = KineticMotionEffects.effects.associateBy { it.id }
        return aliases.mapNotNull { alias ->
            val target = byId[alias.target] ?: motion[alias.target] ?: return@mapNotNull null
            EcEffect(
                id = "sapphire.${alias.name.removePrefix("S_").lowercase()}",
                name = alias.name,
                sourceCategory = "Sapphire",
                category = alias.category,
                gpu = target.gpu,
                float = target.float,
                audio = false,
                params = target.params,
                renderId = target.renderId ?: target.id
            )
        }.distinctBy { it.id }
    }
}

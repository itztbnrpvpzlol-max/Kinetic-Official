package com.kinetic.app.ui

import android.graphics.BlendMode
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build

/** After Effects style blend mode groups. */
internal val BlendCategories = listOf(
    "Normal" to listOf("Normal"),
    "Darken" to listOf("Darken", "Multiply", "Color Burn"),
    "Lighten" to listOf("Add", "Lighten", "Screen", "Color Dodge"),
    "Contrast" to listOf("Overlay", "Soft Light", "Hard Light"),
    "Difference" to listOf("Difference", "Exclusion"),
    "Color" to listOf("Hue", "Saturation", "Color", "Luminosity")
)

/** Modes the GLES compositor can draw itself; the rest use the Canvas compositor. */
internal val GlBlendModes = setOf("Normal", "Multiply", "Screen", "Add")

private val legacyModes = mapOf(
    "Multiply" to PorterDuff.Mode.MULTIPLY, "Screen" to PorterDuff.Mode.SCREEN, "Add" to PorterDuff.Mode.ADD,
    "Overlay" to PorterDuff.Mode.OVERLAY, "Darken" to PorterDuff.Mode.DARKEN, "Lighten" to PorterDuff.Mode.LIGHTEN
)

/** Android 8 and 9 only have the legacy modes. */
internal fun blendSupported(name: String) = Build.VERSION.SDK_INT >= 29 || name == "Normal" || name in legacyModes

internal fun Paint.applyBlend(name: String) {
    if (Build.VERSION.SDK_INT < 29) {
        xfermode = legacyModes[name]?.let { PorterDuffXfermode(it) }
        return
    }
    blendMode = when (name) {
        "Multiply" -> BlendMode.MULTIPLY
        "Screen" -> BlendMode.SCREEN
        "Add" -> BlendMode.PLUS
        "Overlay" -> BlendMode.OVERLAY
        "Darken" -> BlendMode.DARKEN
        "Lighten" -> BlendMode.LIGHTEN
        "Color Burn" -> BlendMode.COLOR_BURN
        "Color Dodge" -> BlendMode.COLOR_DODGE
        "Soft Light" -> BlendMode.SOFT_LIGHT
        "Hard Light" -> BlendMode.HARD_LIGHT
        "Difference" -> BlendMode.DIFFERENCE
        "Exclusion" -> BlendMode.EXCLUSION
        "Hue" -> BlendMode.HUE
        "Saturation" -> BlendMode.SATURATION
        "Color" -> BlendMode.COLOR
        "Luminosity" -> BlendMode.LUMINOSITY
        else -> null
    }
}

package com.kinetic.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kinetic.app.model.CompSettings
import kotlin.math.roundToInt

/** Resolution that effects run at during export, as a fraction of full. */
object ExportQuality { @Volatile var effectScale = 0.67f }

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("kinetic_prefs", Context.MODE_PRIVATE)
    companion object {
        val ACCENTS = listOf("Kinetic" to 0xFF347FF0, "Purple" to 0xFF8B5CF6, "Red" to 0xFFE5484D,
            "Orange" to 0xFFF76B15, "Green" to 0xFF2EAD6B, "Pink" to 0xFFE93D82)
        /** name, background, card, raised */
        val THEMES = listOf(
            listOf("Black", 0xFF000000, 0xFF141414, 0xFF1E1E1E),
            listOf("Graphite", 0xFF121214, 0xFF1E1E22, 0xFF2A2A2F),
            listOf("Midnight", 0xFF0A0F1C, 0xFF141B2D, 0xFF1D2740)
        )
        val PREVIEW_QUALITIES = listOf("Auto", "Full", "Half", "Quarter")
        val INTERFACE_SIZES = listOf(
            "Smaller (70%)" to 0.70f,
            "Small (85%)" to 0.85f,
            "Automatic" to 1.00f,
            "Large (115%)" to 1.15f,
            "Larger (130%)" to 1.30f
        )
    }
    var lastComp by mutableStateOf(loadComp()); private set
    var snap by mutableStateOf(prefs.getBoolean("snap", true)); private set
    var loop by mutableStateOf(prefs.getBoolean("loop", false)); private set
    var previewQualityIndex by mutableIntStateOf(prefs.getInt("previewQualityIndex", 0).coerceIn(0, 3)); private set
    var showPreviewDiagnostics by mutableStateOf(prefs.getBoolean("showPreviewDiagnostics", false)); private set
    var interfaceScale by mutableStateOf(prefs.getFloat("interfaceScale", 1f).coerceIn(0.70f, 1.30f)); private set
    var accentIndex by mutableIntStateOf(prefs.getInt("accent", 0).coerceIn(0, ACCENTS.lastIndex)); private set
    /** 0 means one of the presets is in use. */
    var customAccent by mutableStateOf(prefs.getLong("customAccent", 0L)); private set
    init { applyAccent() }
    private fun applyAccent() {
        val argb = customAccent.takeIf { it != 0L } ?: ACCENTS[accentIndex].second
        com.kinetic.app.ui.KColors.Accent = androidx.compose.ui.graphics.Color(argb)
    }
    fun updateAccent(i: Int) {
        accentIndex = i.coerceIn(0, ACCENTS.lastIndex); customAccent = 0L
        prefs.edit().putInt("accent", accentIndex).putLong("customAccent", 0L).apply(); applyAccent()
    }
    fun updateCustomAccent(argb: Long) {
        customAccent = argb; prefs.edit().putLong("customAccent", argb).apply(); applyAccent()
    }
    var exportEffectScale by mutableStateOf(prefs.getFloat("exportEffectScale", 0.67f)); private set
    init { ExportQuality.effectScale = exportEffectScale }
    fun updateExportEffectScale(v: Float) {
        exportEffectScale = v; ExportQuality.effectScale = v
        prefs.edit().putFloat("exportEffectScale", v).apply()
    }
    var reduceMotion by mutableStateOf(prefs.getBoolean("reduceMotion", false)); private set
    init { com.kinetic.app.ui.Motion.reduce = reduceMotion }
    fun updateReduceMotion(v: Boolean) {
        reduceMotion = v; com.kinetic.app.ui.Motion.reduce = v
        prefs.edit().putBoolean("reduceMotion", v).apply()
    }
    var themeIndex by mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, THEMES.lastIndex)); private set
    init { applyTheme() }
    private fun applyTheme() {
        val theme = THEMES[themeIndex]
        com.kinetic.app.ui.KColors.Bg = androidx.compose.ui.graphics.Color(theme[1] as Long)
        com.kinetic.app.ui.KColors.Surface = androidx.compose.ui.graphics.Color(theme[2] as Long)
        com.kinetic.app.ui.KColors.Surface2 = androidx.compose.ui.graphics.Color(theme[3] as Long)
    }
    fun updateTheme(i: Int) { themeIndex = i.coerceIn(0, THEMES.lastIndex); prefs.edit().putInt("theme", themeIndex).apply(); applyTheme() }
    var language by mutableStateOf(prefs.getString("language", "en") ?: "en"); private set
    init {
        com.kinetic.app.ui.AutoTranslate.init(context)
        com.kinetic.app.ui.Tr.code = language
    }
    fun updateLanguage(code: String) { language = code; com.kinetic.app.ui.AutoTranslate.retry(); prefs.edit().putString("language", code).apply(); com.kinetic.app.ui.Tr.code = code }
    private fun loadComp(): CompSettings {
        val oldFps = listOf(24, 30, 60).getOrElse(prefs.getInt("frameRate", 1)) { 30 }
        val oldLength = listOf(5, 10, 30, 60).getOrElse(prefs.getInt("compLength", 0)) { 5 }
        return CompSettings(
            width = prefs.getInt("compW", 1920), height = prefs.getInt("compH", 1080),
            fps = prefs.getInt("compFps", oldFps), duration = prefs.getFloat("compDur", oldLength.toFloat()),
            background = prefs.getLong("compBg", 0xFF000000L),
            shutterAngle = prefs.getFloat("compShutterAngle", 180f)
        ).sanitized()
    }
    fun rememberComp(c: CompSettings) {
        lastComp = c.sanitized()
        prefs.edit().putInt("compW", lastComp.width).putInt("compH", lastComp.height).putInt("compFps", lastComp.fps)
            .putFloat("compDur", lastComp.duration).putLong("compBg", lastComp.background)
            .putFloat("compShutterAngle", lastComp.shutterAngle).apply()
    }
    fun updateSnap(v: Boolean) { snap = v; prefs.edit().putBoolean("snap", v).apply() }
    fun updateLoop(v: Boolean) { loop = v; prefs.edit().putBoolean("loop", v).apply() }
    fun updatePreviewQuality(i: Int) { previewQualityIndex = i.coerceIn(0, 3); prefs.edit().putInt("previewQualityIndex", previewQualityIndex).apply() }
    fun updateShowPreviewDiagnostics(v: Boolean) { showPreviewDiagnostics = v; prefs.edit().putBoolean("showPreviewDiagnostics", v).apply() }
    fun updateInterfaceScale(v: Float) {
        interfaceScale = v.coerceIn(0.70f, 1.30f)
        prefs.edit().putFloat("interfaceScale", interfaceScale).apply()
    }
    val fps: Int get() = lastComp.fps
    /** Timeline and transport values are always displayed as absolute frame numbers. */
    fun formatTime(t: Float): String = (t.coerceAtLeast(0f) * fps).roundToInt().toString()
}

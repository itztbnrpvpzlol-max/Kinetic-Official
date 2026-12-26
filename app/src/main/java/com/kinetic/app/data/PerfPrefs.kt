package com.kinetic.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Preview performance choices, read by the renderers. Export quality is never affected. */
object PerfPrefs {
    private var prefs: SharedPreferences? = null

    /** 0 = faster, 1 = balanced, 2 = sharper. */
    var effects by mutableIntStateOf(1); private set
    /** 0 = small, 1 = normal, 2 = large. */
    var cache by mutableIntStateOf(1); private set

    val effectScale: Float get() = floatArrayOf(0.5f, 1f, 1.5f)[effects]
    val cacheScale: Float get() = floatArrayOf(0.5f, 1f, 2f)[cache]

    fun load(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("kinetic_perf", Context.MODE_PRIVATE)
        prefs = p
        effects = p.getInt("effects", 1).coerceIn(0, 2)
        cache = p.getInt("cache", 1).coerceIn(0, 2)
    }

    fun updateEffects(v: Int) { effects = v.coerceIn(0, 2); prefs?.edit()?.putInt("effects", effects)?.apply() }
    fun updateCache(v: Int) { cache = v.coerceIn(0, 2); prefs?.edit()?.putInt("cache", cache)?.apply() }
}

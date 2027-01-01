package com.kinetic.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object ClipPrefs {
    var autoClose by mutableStateOf(false)
        private set
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("kinetic_prefs", Context.MODE_PRIVATE)
    fun load(context: Context) { autoClose = prefs(context).getBoolean("autoCloseClips", false) }
    fun update(context: Context, value: Boolean) {
        autoClose = value
        prefs(context).edit().putBoolean("autoCloseClips", value).apply()
    }
}

package com.kinetic.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * On-device translation for wording that has no hand-written entry. The language model downloads
 * once; results are saved, and English shows until they are ready.
 */
object AutoTranslate {
    private val done = mutableStateMapOf<String, String>()
    private val asked = HashSet<String>()
    private var prefs: SharedPreferences? = null
    private var translator: Pair<String, Translator>? = null

    fun init(context: Context) {
        if (prefs != null) return
        val saved = context.applicationContext.getSharedPreferences("kinetic_translations", Context.MODE_PRIVATE)
        prefs = saved
        saved.all.forEach { (key, value) -> if (value is String) done[key] = value }
    }

    /** Lets failed downloads try again. */
    fun retry() { asked.clear() }

    fun find(code: String, text: String): String? {
        if (code == "en" || text !in UI_STRINGS) return null
        val key = "$code|$text"
        done[key]?.let { return it }
        if (asked.add(key)) translate(code, key, text)
        return null
    }

    private fun translate(code: String, key: String, text: String) {
        val client = clientFor(code) ?: return
        client.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .onSuccessTask { client.translate(text) }
            .addOnSuccessListener { result ->
                done[key] = result
                prefs?.edit()?.putString(key, result)?.apply()
            }
    }

    private fun clientFor(code: String): Translator? {
        translator?.let { (current, client) -> if (current == code) return client }
        val target = TranslateLanguage.fromLanguageTag(code) ?: return null
        translator?.second?.close()
        val client = Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(target).build())
        translator = code to client
        return client
    }
}

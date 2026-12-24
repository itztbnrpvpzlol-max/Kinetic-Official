package com.kinetic.app.data

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object imagecache {
    private val mem = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val locks = ConcurrentHashMap<String, Any>()
    private var dir: File? = null
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val app = context.applicationContext
        dir = File(app.cacheDir, "images").apply { mkdirs() }
        prefs = app.getSharedPreferences("kinetic_images", Context.MODE_PRIVATE)
        Thread {
            trim()
            listOfNotNull(saved("avatar"), saved("banner")).forEach { load(it) }
        }.start()
    }

    fun peek(url: String?): Bitmap? = if (url.isNullOrBlank()) null else mem.get(url)

    fun saved(kind: String): String? = prefs?.getString(kind, null)

    fun keep(kind: String, url: String?) {
        prefs?.edit()?.putString(kind, url)?.apply()
    }

    fun forget() {
        prefs?.edit()?.clear()?.apply()
    }

    fun load(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        mem.get(url)?.let { return it }
        return synchronized(locks.getOrPut(url) { Any() }) {
            mem.get(url) ?: fetch(url)?.also { mem.put(url, it) }
        }
    }

    fun peekframe(url: String?): Bitmap? = if (url.isNullOrBlank()) null else mem.get("video:$url")

    fun frame(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        val key = "video:$url"
        mem.get(key)?.let { return it }
        return synchronized(locks.getOrPut(key) { Any() }) {
            mem.get(key) ?: grab(key, url)?.also { mem.put(key, it) }
        }
    }

    private fun named(key: String) =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun grab(key: String, url: String): Bitmap? = runCatching {
        val folder = dir ?: error("cache unavailable")
        val file = File(folder, named(key))
        if (!file.isFile) {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(url, HashMap<String, String>())
                val raw = reader.getFrameAtTime(1_000_000L) ?: reader.getFrameAtTime() ?: error("no frame")
                val scale = minOf(1f, 960f / maxOf(raw.width, raw.height))
                val small = Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true)
                file.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            } finally {
                reader.release()
            }
        }
        decode(file)
    }.getOrNull()

    private fun fetch(url: String): Bitmap? = runCatching {
        val folder = dir ?: error("cache unavailable")
        val file = File(folder, named(url))
        val stale = System.currentTimeMillis() - file.lastModified() > 7L * 24 * 60 * 60 * 1000
        if (!file.isFile || stale) download(url, file)
        if (file.isFile) decode(file) else null
    }.getOrNull()

    private fun download(url: String, file: File) {
        val part = File(file.path + ".part")
        runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
            }
            try {
                if (connection.responseCode in 200..299) {
                    connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                    part.renameTo(file)
                }
            } finally {
                connection.disconnect()
            }
        }
        part.delete()
    }

    private fun decode(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 1600) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(file.path, options)
    }

    private fun trim() {
        var total = 0L
        dir?.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
            total += it.length()
            if (total > 100L * 1024 * 1024) it.delete()
        }
    }
}

package com.kinetic.app.data

import android.content.Context
import android.net.Uri
import com.kinetic.app.model.EffectInstance
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Blocking calls for AI tools and effect templates. Run them on Dispatchers.IO. */
object ToolsApi {
    private fun open(context: Context, path: String): HttpURLConnection {
        val token = AuthSessionStore(context).read() ?: error("Please sign in first.")
        return (URL(KineticApiConfig.BASE_URL + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 180_000
            setRequestProperty("Authorization", "Bearer $token")
        }
    }

    private fun HttpURLConnection.json(): JSONObject {
        val ok = responseCode in 200..299
        val body = (if (ok) inputStream else errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val result = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        if (!ok) error(result.optString("error").ifBlank { "Server error $responseCode" })
        return result
    }

    /** Uploads [uri], waits for the server to finish and returns the downloaded result. */
    suspend fun run(context: Context, tool: String, uri: Uri, option: String, status: (String) -> Unit): File {
        val type = context.contentResolver.getType(uri) ?: "video/mp4"
        val boundary = "kinetic" + System.nanoTime()
        status("Uploading\u2026")
        val job = open(context, "/v1/tools/$tool").run {
            requestMethod = "POST"; doOutput = true; setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            outputStream.use { out ->
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"option\"\r\n\r\n$option\r\n".toByteArray())
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"input\"\r\nContent-Type: $type\r\n\r\n".toByteArray())
                context.contentResolver.openInputStream(uri)!!.use { it.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            json()
        }
        val id = job.getString("id")
        while (true) {
            kotlinx.coroutines.delay(3000)
            val state = try { open(context, "/v1/tools/jobs/$id").json() }
                catch (e: java.io.IOException) { status("Reconnecting\u2026"); continue }
            when (state.getString("status")) {
                "done" -> break
                "failed" -> error(state.optString("error", "Processing failed."))
                "queued" -> status("Waiting in line\u2026")
                else -> status("Processing on the server\u2026")
            }
        }
        status("Downloading\u2026")
        val file = File(context.cacheDir, "exports/$id.${job.getString("ext")}").apply { parentFile?.mkdirs() }
        open(context, "/v1/tools/jobs/$id/result").inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    class Template(val title: String, val effects: List<EffectInstance>, val category: String, val thumb: android.graphics.Bitmap?, val featured: Boolean)
    class Catalog(val templates: List<Template>, val categories: List<String>)

    fun templates(context: Context): Catalog {
        val root = open(context, "/v1/templates").json()
        val list = root.getJSONArray("templates")
        val names = root.optJSONArray("categories") ?: JSONArray()
        return Catalog((0 until list.length()).map { i ->
            val t = list.getJSONObject(i)
            val fx = t.getJSONArray("effects")
            val image = runCatching {
                val bytes = android.util.Base64.decode(t.optString("thumb"), android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            Template(t.getString("title"), (0 until fx.length()).map { n ->
                val e = fx.getJSONObject(n)
                val p = e.getJSONObject("p")
                val s = e.getJSONObject("t")
                EffectInstance(name = e.getString("name"), effectId = e.getString("effectId"), enabled = e.getBoolean("enabled"),
                    parameters = p.keys().asSequence().associateWith { p.getDouble(it).toFloat() },
                    texts = s.keys().asSequence().associateWith { s.getString(it) })
            }, t.optString("category"), image, t.optBoolean("featured"))
        }, (0 until names.length()).map { names.getString(it) })
    }

    private fun post(context: Context, path: String, body: JSONObject) {
        open(context, path).run {
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Content-Type", "application/vnd.kinetic+json")
            outputStream.use { it.write(body.toString().toByteArray()) }
            json()
        }
    }

    fun addCategory(context: Context, name: String) = post(context, "/v1/templates/categories", JSONObject().put("name", name))

    /** Admin only (the server checks). Settings are saved; keyframes are not. */
    fun postTemplate(context: Context, title: String, effects: List<EffectInstance>, category: String, featured: Boolean, thumbnail: Uri) {
        val resolver = context.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(thumbnail)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 960) sample *= 2
        val source = resolver.openInputStream(thumbnail)!!.use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Couldn't read that image.")
        val k = minOf(1f, 480f / maxOf(source.width, source.height))
        val small = android.graphics.Bitmap.createScaledBitmap(source, (source.width * k).toInt().coerceAtLeast(1), (source.height * k).toInt().coerceAtLeast(1), true)
        val jpeg = java.io.ByteArrayOutputStream().also { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        val array = JSONArray()
        effects.forEach { e ->
            array.put(JSONObject().put("name", e.name).put("effectId", e.effectId).put("enabled", e.enabled)
                .put("p", JSONObject(e.parameters as Map<*, *>)).put("t", JSONObject(e.texts as Map<*, *>)))
        }
        post(context, "/v1/templates", JSONObject().put("title", title).put("effects", array).put("category", category)
            .put("featured", featured).put("thumb", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)))
    }
}

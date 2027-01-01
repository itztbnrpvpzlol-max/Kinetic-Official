package com.kinetic.app.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Blocking calls for AI tools. Run them on Dispatchers.IO. */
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
        try {
            while (true) {
                kotlinx.coroutines.delay(3000)
                val state = try { open(context, "/v1/tools/jobs/$id").json() }
                    catch (e: java.io.IOException) { status("Reconnecting\\u2026"); continue }
                when (state.getString("status")) {
                    "done" -> break
                    "failed" -> error(state.optString("error", "Processing failed."))
                    "cancelled", "cancelling" -> error("Processing cancelled.")
                    "queued" -> status("Waiting in line\\u2026")
                    else -> status("Processing on the server\\u2026")
                }
            }
            status("Downloading\\u2026")
            val file = File(context.cacheDir, "exports/$id.${job.getString("ext")}").apply { parentFile?.mkdirs() }
            open(context, "/v1/tools/jobs/$id/result").inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
            return file
        } finally {
            // CancellationException is delivered when the user taps Stop waiting.
            // Run DELETE even while the calling coroutine is being cancelled.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    open(context, "/v1/tools/jobs/$id").apply {
                        requestMethod = "DELETE"
                        connectTimeout = 5000
                        readTimeout = 5000
                        responseCode
                        disconnect()
                    }
                }
            }
        }
    }

}

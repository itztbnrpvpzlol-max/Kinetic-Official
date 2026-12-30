package com.kinetic.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class apprelease(val versioncode: Long, val versionname: String, val notes: String, val url: String, val sha256: String, val size: Long)

data class apkfile(val file: File, val versioncode: Long, val versionname: String)

object appupdate {
    private fun open(path: String, token: String? = null): HttpURLConnection {
        val c = URL(KineticApiConfig.BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 120000
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    private fun json(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val body = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        if (code !in 200..299) error(body.optString("error").ifBlank { "Update request failed ($code)." })
        return body
    }

    private fun parse(j: JSONObject) = apprelease(
        j.optLong("versionCode"), j.optString("versionName"), j.optString("notes"),
        j.optString("url"), j.optString("sha256"), j.optLong("size")
    )

    fun latest(): apprelease? {
        val c = open("/v1/app/update")
        return try { json(c).optJSONObject("release")?.let(::parse) } finally { c.disconnect() }
    }

    fun releases(token: String): List<apprelease> {
        val c = open("/v1/admin/releases", token)
        return try {
            val a = json(c).optJSONArray("releases")
            if (a == null) emptyList() else (0 until a.length()).map { parse(a.getJSONObject(it)) }
        } finally { c.disconnect() }
    }

    fun withdraw(token: String, versioncode: Long) {
        val c = open("/v1/admin/releases/$versioncode", token)
        try { c.requestMethod = "DELETE"; json(c) } finally { c.disconnect() }
    }

    private fun copy(input: InputStream, output: java.io.OutputStream, total: Long, progress: (Float) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        var shown = -1
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            done += n
            val percent = if (total > 0) (done * 100 / total).toInt() else 0
            if (percent != shown) { shown = percent; progress(percent / 100f) }
        }
    }

    @Suppress("DEPRECATION")
    private fun info(context: Context, file: File): PackageInfo =
        context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: error("That file is not a valid APK.")

    @Suppress("DEPRECATION")
    private fun code(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    private fun folder(context: Context) = File(context.cacheDir, "updates").apply { mkdirs() }

    fun pick(context: Context, uri: Uri): apkfile {
        val file = File(folder(context), "publish.apk")
        context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            ?: error("Couldn't read that file.")
        val info = info(context, file)
        if (info.packageName != context.packageName) error("That APK is not Kinetic.")
        return apkfile(file, code(info), info.versionName.orEmpty())
    }

    fun publish(token: String, apk: apkfile, notes: String, progress: (Float) -> Unit) {
        val boundary = "kinetic" + System.nanoTime()
        val c = open("/v1/admin/releases", token)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setChunkedStreamingMode(64 * 1024)
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.outputStream.use { out ->
                fun text(value: String) = out.write(value.toByteArray())
                listOf("versionCode" to apk.versioncode.toString(), "versionName" to apk.versionname, "notes" to notes).forEach { (name, value) ->
                    text("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                }
                text("--$boundary\r\nContent-Disposition: form-data; name=\"apk\"; filename=\"kinetic.apk\"\r\nContent-Type: application/vnd.android.package-archive\r\n\r\n")
                apk.file.inputStream().use { copy(it, out, apk.file.length(), progress) }
                text("\r\n--$boundary--\r\n")
            }
            json(c)
        } finally { c.disconnect() }
    }

    fun download(context: Context, release: apprelease, progress: (Float) -> Unit): File {
        val file = File(folder(context), "kinetic-${release.versioncode}.apk")
        val c = open(release.url)
        try {
            if (c.responseCode !in 200..299) error("Download failed (${c.responseCode}).")
            c.inputStream.use { input -> file.outputStream().use { copy(input, it, release.size, progress) } }
        } finally { c.disconnect() }
        val sum = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; sum.update(buffer, 0, n) }
        }
        val hex = sum.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (hex != release.sha256 || info(context, file).packageName != context.packageName) {
            file.delete()
            error("The downloaded update is damaged. Try again.")
        }
        return file
    }

    fun install(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

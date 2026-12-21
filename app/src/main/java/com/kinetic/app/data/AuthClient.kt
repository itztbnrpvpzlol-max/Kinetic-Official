package com.kinetic.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** HTTPS origin of the deployed Kinetic API. */
object KineticApiConfig {
    const val BASE_URL = "https://api.onixnodes.com"
}

data class KineticBadge(val id: String, val name: String, val assetUrl: String)
data class CloudProject(val id:String,val name:String,val updatedAt:Long)
data class CloudRenderJob(val id: String, val status: String, val progress: Float, val error: String? = null)

data class KineticUser(
    val id: String, val email: String, val username: String,
    val displayName: String = "", val statusMessage: String = "", val aboutMe: String = "",
    val avatarUrl: String? = null, val bannerUrl: String? = null, val badges: List<KineticBadge> = emptyList(), val posts: Int = 0, val followers: Int = 0, val following: Int = 0
)

data class AuthResult(
    val success: Boolean,
    val token: String? = null,
    val user: KineticUser? = null,
    val message: String? = null,
    val unauthorized: Boolean = false
)

class AuthSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kinetic_auth", Context.MODE_PRIVATE)
    private val alias = "kinetic_auth_session_key"

    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        prefs.edit().putString("session", Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).apply()
    }

    fun read(): String? {
        val encoded = prefs.getString("session", null) ?: return null
        return runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            require(payload.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
            String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
        }.getOrElse {
            clear()
            null
        }
    }

    fun clear() { prefs.edit().remove("session").apply() }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}

class KineticAuthApi {
    fun register(email: String, username: String, password: String) =
        post("/v1/auth/register", JSONObject().put("email", email.trim()).put("username", username.trim()).put("password", password))

    fun login(email: String, password: String) =
        post("/v1/auth/login", JSONObject().put("email", email.trim()).put("password", password))

    fun me(token: String) = request("GET", "/v1/auth/me", null, token)

    fun updateProfile(token: String, displayName: String, statusMessage: String, aboutMe: String) =
        request("PATCH", "/v1/users/me", JSONObject().put("displayName", displayName)
            .put("statusMessage", statusMessage).put("aboutMe", aboutMe), token)

    fun publicProfile(username: String) =
        request("GET", "/v1/users/" + java.net.URLEncoder.encode(username, "UTF-8"), null, null)

    fun uploadProfileImage(token: String, kind: String, context: Context, uri: android.net.Uri): AuthResult {
        var connection: HttpURLConnection? = null
        return try {
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            if (mime !in setOf("image/jpeg", "image/png", "image/webp")) return AuthResult(false, message = "Choose a JPG, PNG or WebP image.")
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return AuthResult(false, message = "Could not read image.")
            if (bytes.size > 8 * 1024 * 1024) return AuthResult(false, message = "Images must be 8 MB or smaller.")
            val boundary = "Kinetic-" + java.util.UUID.randomUUID().toString()
            connection = (URL(KineticApiConfig.BASE_URL.trimEnd('/') + "/v1/users/me/" + kind).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 30000; readTimeout = 60000; doOutput = true
                setRequestProperty("Authorization", "Bearer " + token)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
            }
            connection.outputStream.use { out ->
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"profile-image\"\r\nContent-Type: " + mime + "\r\n\r\n").toByteArray())
                out.write(bytes)
                out.write(("\r\n--" + boundary + "--\r\n").toByteArray())
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val json = org.json.JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            if (code !in 200..299) AuthResult(false, message = json.optString("error").ifBlank { "Upload failed (" + code + ")." })
            else AuthResult(true, message = json.optString("imageUrl"))
        } catch (e: Exception) { AuthResult(false, message = e.message ?: "Image upload failed.") }
        finally { connection?.disconnect() }
    }
    fun uploadCloudProject(token: String, projectId: String, name: String, packageFile: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): AuthResult {
        var connection: HttpURLConnection? = null
        return try {
            require(packageFile.isFile) { "Cloud project package was not created." }
            val boundary = "Kinetic-" + java.util.UUID.randomUUID().toString()
            val prefix = buildString {
                append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"projectId\"\r\n\r\n").append(projectId).append("\r\n")
                append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\n").append(name.take(100)).append("\r\n")
                append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"package\"; filename=\"project.kpkg\"\r\nContent-Type: application/zip\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
            val suffix = ("\r\n--" + boundary + "--\r\n").toByteArray(Charsets.UTF_8)
            val total = prefix.size.toLong() + packageFile.length() + suffix.size
            connection = (URL(KineticApiConfig.BASE_URL.trimEnd('/') + "/v1/projects/" + projectId).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = 30000
                readTimeout = 180000
                doOutput = true
                setFixedLengthStreamingMode(total)
                setRequestProperty("Authorization", "Bearer " + token)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
            }
            var sent = 0L
            connection.outputStream.buffered().use { out ->
                out.write(prefix); sent += prefix.size
                onProgress(sent, total)
                packageFile.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        sent += count
                        onProgress(sent, total)
                    }
                }
                out.write(suffix); sent += suffix.size
                onProgress(sent, total)
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val json = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            if (code !in 200..299) AuthResult(false, message = json.optString("error").ifBlank { "Cloud save failed ($code)." })
            else AuthResult(true, message = "Saved to Kinetic Cloud.")
        } catch (e: Exception) {
            AuthResult(false, message = e.message ?: "Cloud save failed.")
        } finally { connection?.disconnect() }
    }

    fun submitCloudRender(token: String, projectId: String, settings: JSONObject): CloudRenderJob {
        val c = URL(KineticApiConfig.BASE_URL.trimEnd('/') + "/v1/projects/" + projectId + "/render").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 30000; c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer " + token)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val payload = settings.toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(payload.size)
            c.outputStream.use { it.write(payload) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val json = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            if (code !in 200..299) error(json.optString("error").ifBlank { "Could not queue cloud export ($code)." })
            val job = json.getJSONObject("job")
            return CloudRenderJob(job.getString("id"), job.optString("status", "queued"), 0f)
        } finally { c.disconnect() }
    }

    fun cloudRenderStatus(token: String, jobId: String): CloudRenderJob {
        val c = URL(KineticApiConfig.BASE_URL.trimEnd('/') + "/v1/render/" + jobId).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "GET"; c.connectTimeout = 15000; c.readTimeout = 20000
            c.setRequestProperty("Authorization", "Bearer " + token)
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val json = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            if (code !in 200..299) error(json.optString("error").ifBlank { "Could not check cloud export ($code)." })
            val job = json.getJSONObject("job")
            return CloudRenderJob(job.getString("id"), job.optString("status"), job.optDouble("progress", 0.0).toFloat(), job.optString("error").takeIf { it.isNotBlank() && it != "null" })
        } finally { c.disconnect() }
    }

    fun downloadCloudRender(token: String, jobId: String, target: File): Boolean {
        var c: HttpURLConnection? = null
        return try {
            c = (URL(KineticApiConfig.BASE_URL.trimEnd('/') + "/v1/render/" + jobId + "/download").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"; connectTimeout = 20000; readTimeout = 10 * 60 * 1000
                setRequestProperty("Authorization", "Bearer " + token)
            }
            if (c.responseCode !in 200..299) {
                val message = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                error(runCatching { JSONObject(message).optString("error") }.getOrDefault("Cloud export download failed (" + c.responseCode + ")."))
            }
            c.inputStream.use { input -> target.outputStream().buffered().use { input.copyTo(it) } }
            target.isFile && target.length() > 0
        } catch (e: Exception) { target.delete(); throw e }
        finally { c?.disconnect() }
    }

    fun projectAccess(token:String,id:String):Boolean? {
        var c:HttpURLConnection?=null
        return try {
            c=(URL(KineticApiConfig.BASE_URL.trimEnd('/')+"/v1/projects/"+id+"/access").openConnection() as HttpURLConnection).apply {
                requestMethod="GET";connectTimeout=10000;readTimeout=15000;setRequestProperty("Authorization","Bearer "+token)
            }
            when(c.responseCode){200->true;403->false;else->null}
        }catch(_:Exception){null}finally{c?.disconnect()}
    }
    fun cloudProjects(token:String):List<CloudProject> {
        val c=(URL(KineticApiConfig.BASE_URL.trimEnd('/')+"/v1/projects").openConnection() as HttpURLConnection)
        try {
            c.requestMethod="GET";c.connectTimeout=20000;c.readTimeout=30000
            c.setRequestProperty("Authorization","Bearer "+token)
            val json=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
            val array=json.optJSONArray("projects")?:org.json.JSONArray()
            return (0 until array.length()).map{array.getJSONObject(it).let{p->CloudProject(p.optString("id"),p.optString("name"),runCatching{java.time.Instant.parse(p.optString("updatedAt")).toEpochMilli()}.getOrDefault(0L))}}
        }finally{c.disconnect()}
    }
    fun downloadCloudProject(token:String,id:String,target:File):Boolean {
        var c:HttpURLConnection?=null
        return try {
            c=(URL(KineticApiConfig.BASE_URL.trimEnd('/')+"/v1/projects/"+id+"/package").openConnection() as HttpURLConnection).apply { requestMethod="GET";connectTimeout=20000;readTimeout=180000;setRequestProperty("Authorization","Bearer "+token) }
            if(c.responseCode !in 200..299) error("Cloud download failed ("+c.responseCode+").")
            c.inputStream.use{input->target.outputStream().buffered().use{input.copyTo(it)}}
            true
        }catch(e:Exception){target.delete();false}
        finally{c?.disconnect()}
    }
    fun logout(token: String) { runCatching { request("POST", "/v1/auth/logout", JSONObject(), token) } }

    private fun post(path: String, body: JSONObject) = request("POST", path, body, null)

    private fun request(method: String, path: String, body: JSONObject?, token: String?): AuthResult {
        val base = KineticApiConfig.BASE_URL.trimEnd('/')
        if (!base.startsWith("https://") || base.contains("YOUR_DOMAIN")) {
            return AuthResult(false, message = "Kinetic's server address has not been configured yet.")
        }
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 20_000
                readTimeout = 30_000
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                // Send a fixed-length JSON body rather than chunked transfer encoding.
                // This avoids stalls with some Android/reverse-proxy network combinations.
                val payload = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
            if (code !in 200..299) {
                AuthResult(false, message = json.optString("error").ifBlank { "Server error ($code)." }, unauthorized = code == 401)
            } else {
                val userJson = json.optJSONObject("user")
                val user = userJson?.let {
                    KineticUser(
                        it.optString("id"), it.optString("email"), it.optString("username"),
                        it.optString("displayName"), it.optString("statusMessage"), it.optString("aboutMe"),
                        it.optString("avatarUrl").takeIf { v -> v.isNotBlank() && v != "null" },
                        it.optString("bannerUrl").takeIf { v -> v.isNotBlank() && v != "null" },
                        (it.optJSONArray("badges") ?: org.json.JSONArray()).let { array ->
                            (0 until array.length()).map { index -> array.getJSONObject(index).let { badge ->
                                KineticBadge(badge.optString("id"), badge.optString("name"), badge.optString("assetUrl"))
                            } }
                        },
                        it.optInt("posts"), it.optInt("followers"), it.optInt("following")
                    )
                }
                AuthResult(
                    success = true,
                    token = json.optString("accessToken").takeIf { it.isNotBlank() && it != "null" },
                    user = user
                )
            }
        } catch (error: Exception) {
            AuthResult(false, message = when (error) {
                is java.net.UnknownHostException -> "Cannot reach Kinetic's server. Check your connection."
                is java.net.SocketTimeoutException -> "Kinetic's server took too long to respond. Try again."
                else -> error.message ?: "Unable to connect to Kinetic's server."
            })
        } finally {
            connection?.disconnect()
        }
    }
}
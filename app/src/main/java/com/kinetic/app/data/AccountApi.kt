package com.kinetic.app.data

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

data class AccountInfo(val email: String, val username: String, val hideBadges: Boolean, val google: Boolean)

/** Account settings calls. All of them block, so call from a background thread. */
object AccountApi {
    fun load(token: String): Result<AccountInfo> = runCatching {
        val json = call("GET", "/v1/account", token, null).getJSONObject("account")
        AccountInfo(json.getString("email"), json.getString("username"), json.optBoolean("hideBadges"), json.optBoolean("google"))
    }

    fun update(token: String, changes: JSONObject): Result<Unit> = runCatching { call("PATCH", "/v1/account", token, changes); Unit }

    fun signOutOthers(token: String): Result<Unit> = runCatching { call("POST", "/v1/account/signout-others", token, JSONObject()); Unit }

    private fun call(method: String, path: String, token: String, body: JSONObject?): JSONObject {
        val connection = URL(KineticApiConfig.BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val json = runCatching { JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty()) }.getOrDefault(JSONObject())
            if (code == 404) error("The server needs updating before account settings work.")
            if (code !in 200..299) error(json.optString("error").ifBlank { "Server error ($code)." })
            return json
        } finally {
            connection.disconnect()
        }
    }
}

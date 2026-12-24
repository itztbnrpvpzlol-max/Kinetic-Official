package com.kinetic.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class notice(val kind: String, val createdat: String, val username: String, val displayname: String, val avatar: String?, val preview: String)

object socialapi {
    private fun call(method: String, path: String, token: String?): JSONObject {
        val c = URL(KineticApiConfig.BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            if (!token.isNullOrBlank()) c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Request failed ($code)." }
            return JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    private fun JSONObject.link(key: String) = optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun <T> JSONArray?.map(block: (JSONObject) -> T): List<T> =
        if (this == null) emptyList() else (0 until length()).map { block(getJSONObject(it)) }

    private fun posts(path: String, token: String): List<CommunityPost>? = runCatching {
        call("GET", path, token).optJSONArray("posts").map { p ->
            CommunityPost(p.optString("id"), p.optString("type"), p.optString("body"), p.link("mediaUrl"), p.optString("createdAt"),
                p.optString("userId"), p.link("projectId"), p.optString("username"), p.optString("displayName"), p.link("avatarUrl"),
                p.optInt("likes"), p.optInt("comments"), p.optInt("reposts"),
                p.optJSONArray("pollOptions").map { CommunityPollOption(it.optString("id"), it.optString("label"), it.optInt("votes")) })
                .copy(views = p.optInt("views"), liked = p.optBoolean("liked"), reposted = p.optBoolean("reposted"),
                    saved = p.optBoolean("saved"), voted = p.link("voted"), repostedby = p.link("repostedBy"))
        }.also { social.absorb(it) }
    }.getOrNull()

    private fun name(username: String) = URLEncoder.encode(username, "UTF-8")

    fun feed(token: String) = posts("/v1/social/feed", token)
    fun userposts(token: String, username: String) = posts("/v1/social/users/${name(username)}/posts", token)
    fun userreposts(token: String, username: String) = posts("/v1/social/users/${name(username)}/reposts", token)
    fun saved(token: String) = posts("/v1/social/saved", token)

    fun send(method: String, path: String, token: String) = runCatching { call(method, path, token) }.isSuccess

    fun search(term: String): List<CommunityAccount> = runCatching {
        call("GET", "/v1/social/search?q=${name(term)}", null).optJSONArray("users").map {
            CommunityAccount(it.optString("id"), it.optString("username"), it.optString("display_name"), it.link("avatar_url"))
        }
    }.getOrDefault(emptyList())

    fun notices(token: String): List<notice>? = runCatching {
        call("GET", "/v1/social/notifications", token).optJSONArray("items").map {
            notice(it.optString("kind"), it.optString("createdAt"), it.optString("username"), it.optString("displayName"), it.link("avatarUrl"), it.optString("preview"))
        }
    }.getOrNull()
}

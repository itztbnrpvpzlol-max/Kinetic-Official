package com.kinetic.app.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object social {
    var feed by mutableStateOf<List<CommunityPost>?>(null)
    var mine by mutableStateOf<List<CommunityPost>?>(null)
    var me by mutableStateOf<KineticUser?>(null)
    var name = ""
    var removed by mutableStateOf<Set<String>>(emptySet())
    var shelf by mutableStateOf<List<CommunityPost>>(emptyList())
    private val seen = java.util.Collections.synchronizedSet(HashSet<String>())
    var extra by mutableStateOf<CommunityPost?>(null)
    var pages by mutableStateOf<List<String>>(emptyList())

    fun open(username: String) {
        if (username.isNotBlank()) pages = pages + username
    }

    fun back() {
        pages = pages.dropLast(1)
    }

    fun sync(kind: String, id: String, on: Boolean) = mark(kind, id, on)
    private var stamp by mutableIntStateOf(0)
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("kinetic_social", Context.MODE_PRIVATE)
    }

    fun reset() {
        feed = null
        mine = null
        me = null
        name = ""
        extra = null
        shelf = emptyList()
        seen.clear()
        pages = emptyList()
    }

    fun has(kind: String, id: String): Boolean {
        stamp
        return prefs?.getBoolean("$name:$kind:$id", false) == true
    }

    fun choice(id: String): String? {
        stamp
        return prefs?.getString("$name:vote:$id", null)
    }

    private fun mark(kind: String, id: String, on: Boolean) {
        prefs?.edit()?.putBoolean("$name:$kind:$id", on)?.apply()
        stamp++
    }

    fun change(id: String, block: (CommunityPost) -> CommunityPost) {
        feed = feed?.map { if (it.id == id) block(it) else it }
        mine = mine?.map { if (it.id == id) block(it) else it }
        shelf = shelf.map { if (it.id == id) block(it) else it }
        extra = extra?.let { if (it.id == id) block(it) else it }
    }

    private fun send(call: () -> Boolean, undo: () -> Unit) {
        Thread { if (!call()) Handler(Looper.getMainLooper()).post(undo) }.start()
    }

    fun like(token: String, id: String) {
        val on = !has("like", id)
        fun apply(state: Boolean) {
            mark("like", id, state)
            change(id) { it.copy(likes = (it.likes + if (state) 1 else -1).coerceAtLeast(0)) }
        }
        apply(on)
        send({ CommunityApi().like(token, id, on).success }) { apply(!on) }
    }

    fun repost(token: String, id: String) {
        val on = !has("repost", id)
        fun apply(state: Boolean) {
            mark("repost", id, state)
            change(id) { it.copy(reposts = (it.reposts + if (state) 1 else -1).coerceAtLeast(0)) }
        }
        apply(on)
        send({ if (on) CommunityApi().repost(token, id).success else socialapi.send("DELETE", "/v1/social/posts/$id/repost", token) }) { apply(!on) }
    }

    fun save(token: String, id: String) {
        val on = !has("save", id)
        mark("save", id, on)
        send({ socialapi.send(if (on) "POST" else "DELETE", "/v1/social/posts/$id/save", token) }) { mark("save", id, !on) }
    }

    fun view(token: String, id: String) {
        if (seen.add(id)) Thread { if (!socialapi.send("POST", "/v1/social/posts/$id/view", token)) seen.remove(id) }.start()
    }

    fun remove(token: String, id: String, failed: () -> Unit) {
        Thread {
            val done = socialapi.send("DELETE", "/v1/social/posts/$id", token)
            Handler(Looper.getMainLooper()).post {
                if (done) {
                    removed = removed + id
                    feed = feed?.filter { it.id != id }
                    mine = mine?.filter { it.id != id }
                    shelf = shelf.filter { it.id != id }
                } else failed()
            }
        }.start()
    }

    fun absorb(list: List<CommunityPost>) {
        val edit = prefs?.edit() ?: return
        list.forEach {
            edit.putBoolean("$name:like:${it.id}", it.liked)
            edit.putBoolean("$name:repost:${it.id}", it.reposted)
            edit.putBoolean("$name:save:${it.id}", it.saved)
            edit.putString("$name:vote:${it.id}", it.voted)
        }
        edit.apply()
        Handler(Looper.getMainLooper()).post { stamp++ }
    }

    fun follow(token: String, userid: String) {
        val on = !has("follow", userid)
        mark("follow", userid, on)
        send({ CommunityApi().follow(token, userid, on).success }) { mark("follow", userid, !on) }
    }

    fun vote(token: String, id: String, option: String) {
        val old = choice(id)
        if (old == option) return
        fun apply(from: String?, to: String?) {
            prefs?.edit()?.putString("$name:vote:$id", to)?.apply()
            stamp++
            change(id) { post ->
                post.copy(pollOptions = post.pollOptions.map {
                    when (it.id) {
                        to -> it.copy(votes = it.votes + 1)
                        from -> it.copy(votes = (it.votes - 1).coerceAtLeast(0))
                        else -> it
                    }
                })
            }
        }
        apply(old, option)
        send({ CommunityApi().vote(token, id, option).success }) { apply(option, old) }
    }
}

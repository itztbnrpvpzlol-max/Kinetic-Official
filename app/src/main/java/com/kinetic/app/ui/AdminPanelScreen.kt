package com.kinetic.app.ui

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AdminApi
import org.json.JSONArray
import org.json.JSONObject

private val card: Color get() = KColors.Surface
private val inset = Color(0xFF1E1E1E)
private val muted = Color(0xFF8A909B)
private val accent: Color get() = KColors.Accent
private val danger = Color(0xFFFF5D6C)
private val good = Color(0xFF4CD687)

private class pending(val title: String, val note: String, val run: () -> Unit)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

private fun background(work: () -> Unit) {
    Thread(work).apply { name = "KineticAdmin" }.start()
}

private fun onmain(work: () -> Unit) {
    Handler(Looper.getMainLooper()).post(work)
}

@Composable
fun AdminPanelScreen(token: String, onClose: () -> Unit) {
    val api = remember { AdminApi() }
    var permissions by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tab by remember { mutableStateOf("Overview") }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var loadedtab by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    var roles by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<pending?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var newrole by remember { mutableStateOf(false) }

    fun can(permission: String) = permission in permissions

    fun load(target: String = tab) {
        busy = true
        val search = query
        background {
            val result = runCatching {
                when (target) {
                    "Users" -> api.get(token, "/v1/admin/users?q=" + java.net.URLEncoder.encode(search, "UTF-8"))
                    "Content" -> api.get(token, "/v1/admin/posts")
                    "Roles" -> api.get(token, "/v1/admin/roles")
                    "Activity" -> api.get(token, "/v1/admin/audit")
                    else -> api.get(token, "/v1/admin/overview")
                }
            }
            onmain {
                if (target == tab) {
                    busy = false
                    data = result.getOrNull()
                    loadedtab = target
                    message = result.exceptionOrNull()?.message
                    if (target == "Roles") roles = result.getOrNull()?.optJSONArray("roles").objects()
                }
            }
        }
    }

    fun open(id: String) {
        busy = true
        background {
            val result = runCatching { api.get(token, "/v1/admin/users/$id") }
            val list = runCatching { api.get(token, "/v1/admin/roles").optJSONArray("roles").objects() }.getOrNull()
            onmain {
                busy = false
                detail = result.getOrNull()
                if (list != null) roles = list
                message = result.exceptionOrNull()?.message
            }
        }
    }

    fun act(path: String, body: JSONObject = JSONObject(), method: String = "POST", done: String = "Done.") {
        if (busy) return
        busy = true
        val userid = detail?.optJSONObject("user")?.text("id")
        background {
            val result = runCatching { api.action(token, path, body, method) }
            onmain {
                busy = false
                if (userid != null) open(userid) else load()
                message = result.fold({ done }, { it.message })
            }
        }
    }

    LaunchedEffect(Unit) {
        background {
            val result = runCatching { api.get(token, "/v1/admin/me").optJSONArray("permissions") }
            onmain {
                val array = result.getOrNull()
                if (array != null) permissions = (0 until array.length()).map { array.getString(it) }.toSet()
            }
        }
    }
    LaunchedEffect(tab) {
        data = null
        load(tab)
    }
    BackHandler { if (detail != null) detail = null else onClose() }

    val tabs = buildList {
        add("Overview")
        add("Users")
        if (can("posts.moderate")) add("Content")
        if (can("roles.manage")) add("Roles")
        add("Activity")
        if (can("roles.manage")) add("Updates")
    }

    Column(Modifier.fillMaxSize().background(KColors.Bg).statusBarsPadding().navigationBarsPadding().padding(bottom = 76.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            chip(if (detail != null) "Back" else "Close") { if (detail != null) detail = null else onClose() }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Admin", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Kinetic control center", color = muted, fontSize = 12.sp)
            }
            if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            else chip("Refresh") {
                val current = detail?.optJSONObject("user")?.text("id")
                if (current != null) open(current) else load()
            }
        }
        if (detail == null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEach { name -> chip(name, selected = name == tab) { tab = name; filter = "All" } }
        }
        message?.let {
            Text(it, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth()
                .clip(RoundedCornerShape(12.dp)).background(inset).clickable { message = null }.padding(12.dp))
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val shown = detail
            if (shown == null && tab == "Updates") updateadmin(token)
            val current = if (loadedtab == tab) data else null
            if (shown != null) {
                val user = shown.getJSONObject("user")
                val id = user.text("id")
                val handle = user.text("username")
                val banned = user.text("banned_at").isNotBlank()
                val suspended = runCatching { java.time.Instant.parse(user.text("suspended_until")).isAfter(java.time.Instant.now()) }.getOrDefault(false)
                val self = handle.equals(ownname(), true)
                panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        initial(handle, 52)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(user.text("display_name").ifBlank { handle }, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("@$handle", color = muted, fontSize = 13.sp)
                        }
                        status(banned, suspended)
                    }
                    field("Email", user.text("email"))
                    field("Joined", user.text("created_at").take(10))
                    field("Last IP", user.text("last_login_ip").ifBlank { "Unknown" })
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        metric("Posts", user.optInt("posts_count"), Modifier.weight(1f), inset)
                        metric("Followers", user.optInt("followers_count"), Modifier.weight(1f), inset)
                        metric("Following", user.optInt("following_count"), Modifier.weight(1f), inset)
                    }
                    chip("View public profile", modifier = Modifier.padding(top = 12.dp)) { com.kinetic.app.data.social.open(handle) }
                }
                if (can("users.ban") || can("users.suspend") || can("users.signout") || can("users.password")) panel {
                    heading("Account actions")
                    if (self) Text("This is your own account, so these are turned off.", color = muted, fontSize = 13.sp)
                    else {
                        if (can("users.ban")) row(if (banned || suspended) "Lift ban or suspension" else "Ban user", if (banned || suspended) good else danger) {
                            val path = if (banned || suspended) "unban" else "ban"
                            confirm = pending(if (banned || suspended) "Restore @$handle?" else "Ban @$handle?",
                                if (banned || suspended) "They will be able to sign in again." else "They are signed out and can't sign back in.") {
                                act("/v1/admin/users/$id/$path")
                            }
                        }
                        if (can("users.suspend") && !banned) listOf(24 to "Suspend for 24 hours", 168 to "Suspend for 7 days", 720 to "Suspend for 30 days").forEach { (hours, label) ->
                            row(label) { confirm = pending("$label?", "@$handle is signed out until it ends.") { act("/v1/admin/users/$id/suspend", JSONObject().put("hours", hours)) } }
                        }
                        if (can("users.signout")) row("Sign out all devices") { confirm = pending("Sign out @$handle?", "All of their sessions end now.") { act("/v1/admin/users/$id/signout") } }
                        if (can("users.password")) row("Set a new password") { password = "" }
                    }
                }
                if (can("roles.manage")) panel {
                    heading("Roles")
                    val owned = shown.optJSONArray("roles").objects().map { it.text("id") }.toSet()
                    if (roles.isEmpty()) Text("No roles yet.", color = muted, fontSize = 13.sp)
                    roles.forEach { role ->
                        val has = role.text("id") in owned
                        toggle(role.text("name"), has) {
                            confirm = pending("${if (has) "Remove" else "Grant"} ${role.text("name")}?", "This changes what @$handle can do.") {
                                act("/v1/admin/users/$id/roles/${role.text("id")}", method = if (has) "DELETE" else "POST")
                            }
                        }
                    }
                }
                if (can("badges.manage")) panel {
                    heading("Badges")
                    val owned = shown.optJSONArray("badges").objects().map { it.text("id") }.toSet()
                    listOf("verified", "pro", "admin", "developer", "owner").forEach { badge ->
                        val has = badge in owned
                        toggle(badge.replaceFirstChar { it.uppercase() }, has) { act("/v1/admin/users/$id/badges/$badge", method = if (has) "DELETE" else "POST") }
                    }
                }
                val projects = shown.optJSONArray("projects").objects()
                panel {
                    heading("Cloud projects (${projects.size})")
                    if (projects.isEmpty()) Text("None.", color = muted, fontSize = 13.sp)
                    projects.forEach { project ->
                        val blocked = project.text("blocked_at").isNotBlank()
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(project.text("name"), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("%.1f MB".format(project.optLong("package_bytes") / 1048576.0) + if (blocked) "  Blocked" else "", color = if (blocked) danger else muted, fontSize = 12.sp)
                            }
                            if (can("projects.block")) chip(if (blocked) "Unblock" else "Block") {
                                confirm = pending("${if (blocked) "Unblock" else "Block"} ${project.text("name")}?", "This changes access to the cloud copy.") {
                                    act("/v1/admin/projects/${project.text("id")}/${if (blocked) "unblock" else "block"}", JSONObject().put("reason", "Blocked by staff"))
                                }
                            }
                        }
                    }
                }
            } else if (tab == "Overview" && current != null) {
                val totals = current.optJSONObject("totals") ?: JSONObject()
                listOf(listOf("Users" to "users", "New this week" to "newUsers"), listOf("Posts" to "posts", "Comments" to "comments"),
                    listOf("Cloud projects" to "projects", "Blocked posts" to "blockedPosts"), listOf("Banned" to "banned", "Suspended" to "suspended")).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { (label, key) -> metric(label, totals.optInt(key), Modifier.weight(1f), card) }
                    }
                }
                val days = current.optJSONArray("signups").objects()
                val peak = days.maxOfOrNull { it.optInt("count") }?.coerceAtLeast(1) ?: 1
                panel {
                    heading("Signups, last 7 days")
                    Row(Modifier.fillMaxWidth().height(132.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        days.forEach { day ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${day.optInt("count")}", color = Color.White, fontSize = 11.sp)
                                Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height((4 + 84 * day.optInt("count") / peak).dp).clip(RoundedCornerShape(6.dp)).background(accent))
                                Text(day.text("day"), color = muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            } else if (tab == "Users") {
                OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("Username or email") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { load() }))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Banned", "Suspended").forEach { name -> chip(name, selected = filter == name) { filter = name } }
                }
                val users = current?.optJSONArray("users").objects().filter {
                    val held = runCatching { java.time.Instant.parse(it.text("suspended_until")).isAfter(java.time.Instant.now()) }.getOrDefault(false)
                    when (filter) { "Banned" -> it.text("banned_at").isNotBlank(); "Suspended" -> held; else -> true }
                }
                if (current != null && users.isEmpty()) Text("No users found.", color = muted)
                users.forEach { user ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).clickable { open(user.text("id")) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        initial(user.text("username"), 42)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text("@" + user.text("username"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(user.text("email"), color = muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${user.optInt("posts")} posts, ${user.optInt("followers")} followers, ${user.optInt("projects")} projects", color = muted, fontSize = 11.sp)
                        }
                        status(user.text("banned_at").isNotBlank(), runCatching { java.time.Instant.parse(user.text("suspended_until")).isAfter(java.time.Instant.now()) }.getOrDefault(false))
                    }
                }
            } else if (tab == "Content" && current != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Live", "Blocked").forEach { name -> chip(name, selected = filter == name) { filter = name } }
                }
                val posts = current.optJSONArray("posts").objects().filter {
                    val blocked = it.text("blocked_at").isNotBlank()
                    filter == "All" || (filter == "Blocked") == blocked
                }
                if (posts.isEmpty()) Text("No posts here.", color = muted)
                posts.forEach { post ->
                    val blocked = post.text("blocked_at").isNotBlank()
                    panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("@" + post.text("username"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(post.text("post_type").replaceFirstChar { it.uppercase() } + "  " + post.text("created_at").take(10), color = muted, fontSize = 12.sp)
                            }
                            chip(if (blocked) "Restore" else "Block", tint = if (blocked) good else danger) {
                                confirm = pending(if (blocked) "Restore this post?" else "Block this post?",
                                    if (blocked) "It becomes visible again." else "It is hidden from everyone.") {
                                    act("/v1/admin/posts/${post.text("id")}/${if (blocked) "unblock" else "block"}")
                                }
                            }
                        }
                        if (post.text("body").isNotBlank()) Text(post.text("body"), color = Color(0xFFD5D8DE), fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            } else if (tab == "Roles" && current != null) {
                chip("New role", selected = true) { newrole = true }
                roles.forEach { role ->
                    panel {
                        heading(role.text("name"))
                        val list = role.optJSONArray("permissions")
                        val names = if (list == null) emptyList() else (0 until list.length()).map { list.getString(it) }
                        Text(if (names.isEmpty()) "No permissions" else names.joinToString("\n") { label(it) }, color = muted, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            } else if (tab == "Activity" && current != null) {
                val entries = current.optJSONArray("entries").objects()
                if (entries.isEmpty()) Text("No staff actions yet.", color = muted)
                entries.forEach { entry ->
                    panel {
                        Text(entry.text("actor").ifBlank { "Deleted account" } + "  " + entry.text("action").replace('.', ' ').replace('_', ' '), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        val target = entry.text("target")
                        Text((if (target.isBlank()) "" else "@$target  ") + entry.text("createdAt").take(16).replace('T', ' ') + " UTC", color = muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    confirm?.let { ask ->
        AlertDialog(onDismissRequest = { confirm = null }, containerColor = card,
            title = { Text(ask.title, color = Color.White) }, text = { Text(ask.note, color = muted) },
            confirmButton = { TextButton(onClick = { confirm = null; ask.run() }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
    password?.let { value ->
        AlertDialog(onDismissRequest = { password = null }, containerColor = card,
            title = { Text("New password", color = Color.White) },
            text = { OutlinedTextField(value, { password = it.take(72) }, singleLine = true, label = { Text("At least 10 characters") }) },
            confirmButton = {
                TextButton(enabled = value.length >= 10, onClick = {
                    val id = detail?.optJSONObject("user")?.text("id")
                    password = null
                    if (id != null) act("/v1/admin/users/$id/password", JSONObject().put("password", value), done = "Password changed.")
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { password = null }) { Text("Cancel") } })
    }
    if (newrole) roledialog({ newrole = false }) { title, picked ->
        newrole = false
        act("/v1/admin/roles", JSONObject().put("name", title).put("description", "Custom staff role").put("permissions", JSONArray(picked.toList())), done = "Role created.")
    }
}

private fun ownname() = com.kinetic.app.data.social.name

private fun label(permission: String) = when (permission) {
    "users.read" -> "View users"
    "users.ban" -> "Ban users"
    "users.suspend" -> "Suspend users"
    "users.signout" -> "Sign users out"
    "users.password" -> "Set passwords"
    "roles.manage" -> "Manage roles"
    "badges.manage" -> "Manage badges"
    "projects.read" -> "View projects"
    "projects.block" -> "Block projects"
    "posts.moderate" -> "Moderate posts"
    "renders.manage" -> "Manage renders"
    else -> permission
}

@Composable
private fun roledialog(onclose: () -> Unit, oncreate: (String, Set<String>) -> Unit) {
    var title by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(onDismissRequest = onclose, containerColor = card,
        title = { Text("New role", color = Color.White) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(title, { title = it.take(32) }, singleLine = true, label = { Text("Role name") })
                listOf("users.read", "users.ban", "users.suspend", "users.signout", "users.password", "roles.manage", "badges.manage", "projects.read", "projects.block", "posts.moderate", "renders.manage").forEach {
                    toggle(label(it), it in picked) { picked = if (it in picked) picked - it else picked + it }
                }
            }
        },
        confirmButton = { TextButton(enabled = title.trim().length >= 2, onClick = { oncreate(title.trim(), picked) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onclose) { Text("Cancel") } })
}

@Composable
private fun chip(text: String, selected: Boolean = false, tint: Color = Color.White, modifier: Modifier = Modifier, onclick: () -> Unit) {
    Text(text, color = if (selected) Color.Black else tint, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.clip(RoundedCornerShape(20.dp)).background(if (selected) Color.White else inset).clickable(onClick = onclick).padding(horizontal = 15.dp, vertical = 9.dp))
}

@Composable
private fun panel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).padding(16.dp), content = content)
}

@Composable
private fun heading(text: String) {
    Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun metric(title: String, value: Int, modifier: Modifier, fill: Color) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(fill).padding(14.dp)) {
        Text("$value", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(title, color = muted, fontSize = 12.sp)
    }
}

@Composable
private fun field(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(title, color = muted, fontSize = 13.sp, modifier = Modifier.width(72.dp))
        Text(value, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun initial(name: String, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(inset), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun status(banned: Boolean, suspended: Boolean) {
    if (banned || suspended) Text(if (banned) "Banned" else "Suspended", color = if (banned) danger else Color(0xFFFFB454), fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(inset).padding(horizontal = 9.dp, vertical = 4.dp))
}

@Composable
private fun row(text: String, tint: Color = Color.White, onclick: () -> Unit) {
    Text(text, color = tint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(inset).clickable(onClick = onclick).padding(14.dp))
}

@Composable
private fun toggle(text: String, on: Boolean, onclick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onclick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) Color.White else inset), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(KColors.Bg))
        }
    }
}

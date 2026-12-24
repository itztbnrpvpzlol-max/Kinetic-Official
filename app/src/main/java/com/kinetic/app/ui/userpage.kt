package com.kinetic.app.ui

import com.kinetic.app.data.socialapi
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.data.CommunityAccount
import com.kinetic.app.data.CommunityApi
import com.kinetic.app.data.CommunityPost
import com.kinetic.app.data.CommunityUser
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.data.social
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun userpage(name: String, token: String, username: String, onopen: (ProjectStore.ProjectInfo) -> Unit, onclose: () -> Unit) {
    var user by remember { mutableStateOf<CommunityUser?>(null) }
    var posts by remember { mutableStateOf<List<CommunityPost>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var listkind by remember { mutableStateOf<String?>(null) }
    var accounts by remember { mutableStateOf<List<CommunityAccount>?>(null) }
    var followed by remember { mutableStateOf<Boolean?>(null) }
    val own = name.equals(username, true)
    var tab by remember { mutableStateOf("Posts") }
    var reposts by remember { mutableStateOf<List<CommunityPost>?>(null) }
    LaunchedEffect(tab) {
        if (tab == "Reposts") reposts = withContext(Dispatchers.IO) { socialapi.userreposts(token, name).orEmpty() }
    }
    LaunchedEffect(name) {
        withContext(Dispatchers.IO) {
            val api = CommunityApi()
            val found = api.user(name)
            user = found.value
            error = found.error
            found.value?.let { target ->
                posts = socialapi.userposts(token, target.username) ?: api.userPosts(target.username).value.orEmpty()
                val fans = api.connections(target.id, "followers").value
                if (!own) {
                    if (fans != null) {
                        val mine = fans.any { it.username.equals(username, true) }
                        if (mine || fans.size < 200) social.sync("follow", target.id, mine)
                    }
                    followed = social.has("follow", target.id)
                }
            }
        }
    }
    LaunchedEffect(listkind) {
        val kind = listkind
        val id = user?.id
        accounts = null
        if (kind != null && id != null) accounts = withContext(Dispatchers.IO) { CommunityApi().connections(id, kind).value.orEmpty() }
    }
    fun current(post: CommunityPost): CommunityPost {
        val live = social.feed?.firstOrNull { it.id == post.id } ?: social.mine?.firstOrNull { it.id == post.id }
        return live ?: post
    }
    Dialog(onDismissRequest = onclose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val target = user
            if (target == null) {
                if (error == null) CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                else Text(error.orEmpty(), color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp))
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
                item {
                    Box(Modifier.fillMaxWidth().height(184.dp)) {
                        val banner = rememberimage(target.bannerUrl)
                        Box(Modifier.fillMaxWidth().height(140.dp).background(Color(0xFF141414))) {
                            if (banner != null) Image(banner.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                        val photo = rememberimage(target.avatarUrl)
                        Box(Modifier.align(Alignment.BottomStart).padding(start = 18.dp).size(88.dp).clip(CircleShape).background(Color.Black).padding(4.dp).clip(CircleShape).background(Color(0xFF1E1E1E)), contentAlignment = Alignment.Center) {
                            if (photo != null) Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(target.username.take(1).uppercase(), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!own) followed?.let { state ->
                            Text(if (state) "Following" else "Follow", color = if (state) Color.White else Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp).clip(RoundedCornerShape(20.dp))
                                    .background(if (state) Color(0xFF1E1E1E) else Color.White)
                                    .clickable {
                                        social.follow(token, target.id)
                                        followed = !state
                                        user = target.copy(followers = (target.followers + if (state) -1 else 1).coerceAtLeast(0))
                                    }.padding(horizontal = 24.dp, vertical = 10.dp))
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 10.dp)) {
                        Text(target.displayName.ifBlank { target.username }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("@${target.username}", color = Color(0xFF8A909B), fontSize = 13.sp)
                        if (target.statusMessage.isNotBlank()) Text(target.statusMessage, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
                        if (target.aboutMe.isNotBlank()) Text(target.aboutMe, color = Color(0xFFC9CDD4), fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                        if (target.badges.isNotEmpty()) Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            target.badges.forEach { badge ->
                                val art = rememberimage(badge.assetUrl)
                                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E1E1E)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (art != null) Image(art.asImageBitmap(), null, Modifier.size(16.dp))
                                    Text(badge.name, color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                        Row(Modifier.padding(top = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            stat(target.posts, "Posts") {}
                            stat(target.followers, "Followers") { listkind = "followers" }
                            stat(target.following, "Following") { listkind = "following" }
                        }
                        tabrow(listOf("Posts", "Reposts"), tab) { tab = it }
                        val loaded = if (tab == "Posts") posts else reposts
                        if (loaded == null) Text("Loading...", color = Color(0xFF8A909B))
                        else if (loaded.isEmpty()) Text("Nothing here yet", color = Color(0xFF8A909B))
                    }
                }
                items((if (tab == "Posts") posts else reposts).orEmpty().filter { it.id !in social.removed }.chunked(3)) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { post -> posttile(current(post), Modifier.weight(1f).aspectRatio(0.75f)) { viewing = post.id } }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Text("Back", color = Color.White, fontWeight = FontWeight.Bold,
                modifier = Modifier.statusBarsPadding().padding(12.dp).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = 0.65f))
                    .clickable(onClick = onclose).padding(horizontal = 16.dp, vertical = 9.dp))
        }
    }
    (if (tab == "Posts") posts else reposts)?.firstOrNull { it.id == viewing && it.id !in social.removed }?.let { post ->
        LaunchedEffect(post.id) { if (social.feed?.none { it.id == post.id } != false && social.mine?.none { it.id == post.id } != false) social.extra = post }
        postviewer(social.extra?.takeIf { it.id == post.id } ?: current(post), token, username, onopen) {
            social.extra?.let { fresh -> posts = posts?.map { if (it.id == fresh.id) fresh else it }
                reposts = reposts?.map { if (it.id == fresh.id) fresh else it } }
            social.extra = null
            viewing = null
        }
    }
    listkind?.let { kind ->
        AlertDialog(
            onDismissRequest = { listkind = null },
            containerColor = Color(0xFF141414),
            title = { Text(kind.replaceFirstChar { it.uppercase() }, color = Color.White) },
            text = { accountlist(accounts) },
            confirmButton = { TextButton(onClick = { listkind = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun stat(value: Int, label: String, onclick: () -> Unit) {
    Column(Modifier.clickable(onClick = onclick)) {
        Text("$value", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color(0xFF8A909B), fontSize = 12.sp)
    }
}

@Composable
fun accountlist(accounts: List<CommunityAccount>?) {
    Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        if (accounts == null) Text("Loading...", color = Color.LightGray)
        else if (accounts.isEmpty()) Text("No accounts to show.", color = Color.LightGray)
        else accounts.forEach { account ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { social.open(account.username) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val photo = rememberimage(account.avatarUrl)
                Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF1E1E1E)), contentAlignment = Alignment.Center) {
                    if (photo != null) Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text(account.username.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.padding(start = 10.dp)) {
                    Text(account.displayName.takeIf { it.isNotBlank() && it != "null" } ?: account.username, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("@${account.username}", color = Color(0xFF8A909B), fontSize = 12.sp)
                }
            }
        }
    }
}

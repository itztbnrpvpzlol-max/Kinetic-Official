package com.kinetic.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import android.media.MediaPlayer
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.kinetic.app.R
import com.kinetic.app.data.CommunityApi
import com.kinetic.app.data.CommunityComment
import com.kinetic.app.data.CommunityPost
import com.kinetic.app.data.KineticApiConfig
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.data.social
import java.io.File
import java.time.Duration
import java.time.Instant

private val cardcolor: Color get() = KColors.Surface
private val insetcolor = Color(0xFF1E1E1E)
private val dim = Color(0xFF8A909B)
private val blue: Color get() = KColors.Accent
private val red = Color(0xFFFF4D6D)

private fun full(url: String?) = url?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("http")) it else KineticApiConfig.BASE_URL.trimEnd('/') + it }

private fun ago(stamp: String): String = runCatching {
    val d = Duration.between(Instant.parse(stamp), Instant.now())
    when {
        d.toMinutes() < 1 -> "now"
        d.toHours() < 1 -> "${d.toMinutes()}m"
        d.toDays() < 1 -> "${d.toHours()}h"
        d.toDays() < 30 -> "${d.toDays()}d"
        else -> "${d.toDays() / 30}mo"
    }
}.getOrDefault("")

private fun onmain(block: () -> Unit) {
    android.os.Handler(android.os.Looper.getMainLooper()).post(block)
}

@Composable
private fun icon(id: Int, tint: Color, size: Int = 22) {
    Icon(painterResource(id), null, tint = tint, modifier = Modifier.size(size.dp))
}

@Composable
private fun avatar(url: String?, name: String, size: Int) {
    val bitmap = rememberimage(url)
    Box(Modifier.size(size.dp).clip(CircleShape).background(insetcolor), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.6f).sp)
    }
}

@Composable
private fun action(id: Int, count: Int, tint: Color, onclick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onclick).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        icon(id, tint)
        Text("$count", color = tint, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
fun postcard(post: CommunityPost, token: String, username: String, onopen: (ProjectStore.ProjectInfo) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var playing by remember(post.id) { mutableStateOf(false) }
    var talking by remember(post.id) { mutableStateOf(false) }
    var note by remember(post.id) { mutableStateOf<String?>(null) }
    var busy by remember(post.id) { mutableStateOf(false) }
    val url = full(post.mediaUrl)
    val liked = social.has("like", post.id)
    val saved = social.has("save", post.id)
    val own = post.username.equals(username, true)
    var menu by remember(post.id) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(post.id) { social.view(token, post.id) }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cardcolor).padding(vertical = 14.dp)) {
        post.repostedby?.let { who ->
            Row(Modifier.padding(start = 16.dp, bottom = 10.dp).clickable { social.open(who) }, verticalAlignment = Alignment.CenterVertically) {
                icon(R.drawable.ic_k_repost, dim, 15)
                Text(if (who.equals(username, true)) "You reposted" else "$who reposted", color = dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 7.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(CircleShape).clickable { social.open(post.username) }) { avatar(post.avatarUrl, post.displayName.ifBlank { post.username }, 42) }
            Column(Modifier.weight(1f).clickable { social.open(post.username) }.padding(start = 11.dp)) {
                Text(post.displayName.ifBlank { post.username }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("@${post.username}  ${ago(post.createdAt)}", color = dim, fontSize = 12.sp, maxLines = 1)
            }
            if (post.userId.isNotBlank() && !post.username.equals(username, true)) {
                val following = social.has("follow", post.userId)
                Text(if (following) "Following" else "Follow", color = if (following) dim else Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(if (following) insetcolor else Color.White)
                        .clickable { social.follow(token, post.userId) }.padding(horizontal = 14.dp, vertical = 7.dp))
            }
            Box {
                Text("\u22EE", color = Color.White, fontSize = 20.sp, modifier = Modifier.clip(CircleShape).clickable { menu = true }.padding(horizontal = 10.dp, vertical = 4.dp))
                kmenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (post.body.isNotBlank()) kitem(text = { Text("Copy text") }, onClick = { menu = false; clipboard.setText(AnnotatedString(post.body)) })
                    kitem(text = { Text("View profile") }, onClick = { menu = false; social.open(post.username) })
                    if (own) kitem(text = { Text("Delete post", color = red) }, onClick = {
                        menu = false
                        social.remove(token, post.id) { note = "Couldn't delete this post." }
                    })
                }
            }
        }
        if (post.body.isNotBlank()) {
            val big = post.type == "text" && post.body.length < 90
            Text(post.body, color = Color.White, fontSize = if (big) 21.sp else 15.sp, lineHeight = if (big) 28.sp else 21.sp,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp))
        }
        val media = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)
        when (post.type) {
            "image" -> {
                val bitmap = rememberimage(url)
                if (bitmap != null) Image(bitmap.asImageBitmap(), "Post image", media.aspectRatio((bitmap.width.toFloat() / bitmap.height).coerceIn(0.8f, 1.9f)), contentScale = ContentScale.Crop)
                else Box(media.aspectRatio(1.4f).background(insetcolor))
            }
            "video" -> {
                val bitmap = rememberimage(url, video = true)
                val ratio = bitmap?.let { (it.width.toFloat() / it.height).coerceIn(0.8f, 1.9f) } ?: 1.6f
                Box(media.aspectRatio(ratio).clickable { playing = true }, contentAlignment = Alignment.Center) {
                    if (bitmap != null) Image(bitmap.asImageBitmap(), "Video thumbnail", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.size(62.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { icon(R.drawable.ic_k_play, Color.White, 30) }
                }
            }
            "audio" -> if (url != null) audiobar(url)
            "project" -> {
                val bitmap = rememberimage(url)
                Column(media.background(insetcolor)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
                        if (bitmap != null) Image(bitmap.asImageBitmap(), "Project thumbnail", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Image(painterResource(R.drawable.kinetic_k), null, Modifier.width(140.dp))
                    }
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Kinetic project", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(if (busy) "Getting..." else "Get project", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(blue).clickable(enabled = !busy) {
                                busy = true
                                Thread {
                                    val file = File(context.cacheDir, "shared-${post.id}.kpkg")
                                    val result = CommunityApi().downloadProjectPackage(token, post.id, file)
                                    val restored = if (result.success) runCatching {
                                        val store = ProjectStore(context)
                                        store.importCloudPackage(file.inputStream())
                                        store.list().firstOrNull { it.id == post.projectId }
                                    }.getOrNull() else null
                                    file.delete()
                                    onmain {
                                        busy = false
                                        if (restored != null) onopen(restored) else note = result.error ?: "Project couldn't be restored."
                                    }
                                }.start()
                            }.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
            "poll" -> {
                val total = post.pollOptions.sumOf { it.votes }
                val mine = social.choice(post.id)
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp)) {
                    post.pollOptions.forEach { option ->
                        val share = if (total == 0) 0f else option.votes.toFloat() / total
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(46.dp).clip(RoundedCornerShape(14.dp)).background(insetcolor)
                            .border(1.dp, if (mine == option.id) blue else Color.Transparent, RoundedCornerShape(14.dp))
                            .clickable { social.vote(token, post.id, option.id) }) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(share).background(if (mine == option.id) blue.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.08f)))
                            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(option.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("${(share * 100).toInt()}%", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(if (total == 1) "1 vote" else "$total votes", color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        note?.let { Text(it, color = red, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            action(if (liked) R.drawable.ic_k_heart_full else R.drawable.ic_k_heart, post.likes, if (liked) red else Color.White) { social.like(token, post.id) }
            action(R.drawable.ic_k_comment, post.comments, Color.White) { talking = true }
            action(R.drawable.ic_k_repost, post.reposts, if (social.has("repost", post.id)) Color(0xFF4CD687) else Color.White) { social.repost(token, post.id) }
            Spacer(Modifier.weight(1f))
            icon(R.drawable.ic_k_eye, dim, 17)
            Text("${post.views}", color = dim, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, end = 4.dp))
            Box(Modifier.clip(CircleShape).clickable { social.save(token, post.id) }.padding(9.dp)) { icon(if (saved) R.drawable.ic_k_save_full else R.drawable.ic_k_save, Color.White, 21) }
        }
    }
    if (playing && url != null) videoviewer(url) { playing = false }
    if (talking) commentsheet(token, post.id) { talking = false }
}

@Composable
fun posttile(post: CommunityPost, modifier: Modifier, onclick: () -> Unit) {
    val video = post.type == "video"
    val bitmap = rememberimage(if (video || post.type == "image" || post.type == "project") full(post.mediaUrl) else null, video)
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(cardcolor).clickable(onClick = onclick)) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 34.dp), verticalArrangement = Arrangement.Center) {
            val label = post.body.ifBlank { post.type.replaceFirstChar { it.uppercase() } }
            Text(label, color = Color.White, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
                maxLines = if (post.type == "poll") 2 else 5, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (post.type == "poll") post.pollOptions.take(3).forEach {
                Text(it.label, color = dim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp).fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(insetcolor).padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        if (video) Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) { icon(R.drawable.ic_k_play, Color.White, 18) }
        if (post.type == "project") Text("Project", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(7.dp).clip(RoundedCornerShape(8.dp)).background(blue).padding(horizontal = 6.dp, vertical = 2.dp))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            icon(R.drawable.ic_k_heart_full, Color.White, 13)
            Text("${post.likes}", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp, end = 10.dp))
            icon(R.drawable.ic_k_comment, Color.White, 13)
            Text("${post.comments}", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
            Spacer(Modifier.weight(1f))
            icon(R.drawable.ic_k_eye, Color.White, 13)
            Text("${post.views}", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
fun postviewer(post: CommunityPost, token: String, username: String, onopen: (ProjectStore.ProjectInfo) -> Unit, onclose: () -> Unit) {
    Dialog(onDismissRequest = onclose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(10.dp)) {
            Text("Back", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onclose).padding(14.dp))
            postcard(post, token, username, onopen)
        }
    }
}

@Composable
private fun videoviewer(url: String, onclose: () -> Unit) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Dialog(onDismissRequest = onclose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { PlayerView(it).apply { this.player = player } }, modifier = Modifier.fillMaxSize())
            Text("Close", color = Color.White, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(14.dp).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onclose).padding(horizontal = 16.dp, vertical = 9.dp))
        }
    }
}

@Composable
private fun audiobar(url: String) {
    val player = remember(url) { MediaPlayer() }
    var ready by remember(url) { mutableStateOf(false) }
    var playing by remember(url) { mutableStateOf(false) }
    DisposableEffect(url) {
        player.setOnPreparedListener { ready = true }
        player.setOnCompletionListener { playing = false }
        runCatching { player.setDataSource(url); player.prepareAsync() }
        onDispose { player.release() }
    }
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp).clip(RoundedCornerShape(16.dp)).background(insetcolor)
        .clickable(enabled = ready) {
            if (playing) player.pause() else player.start()
            playing = !playing
        }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(blue), contentAlignment = Alignment.Center) {
            if (playing) Text("II", color = Color.White, fontWeight = FontWeight.Bold) else icon(R.drawable.ic_k_play, Color.White, 20)
        }
        Text(if (!ready) "Loading audio..." else if (playing) "Playing" else "Play audio", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun commentsheet(token: String, id: String, onclose: () -> Unit) {
    var list by remember(id) { mutableStateOf<List<CommunityComment>?>(null) }
    var text by remember(id) { mutableStateOf("") }
    var busy by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        Thread {
            val result = CommunityApi().comments(id)
            onmain { list = result.value.orEmpty(); error = result.error }
        }.start()
    }
    ModalBottomSheet(onDismissRequest = onclose, containerColor = cardcolor) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 18.dp).imePadding()) {
            Text("Comments", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Column(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                val items = list
                if (items == null) Text("Loading...", color = dim)
                else if (items.isEmpty()) Text("No comments yet.", color = dim)
                else items.forEach { comment ->
                    Row(Modifier.fillMaxWidth().clickable { social.open(comment.username) }.padding(vertical = 8.dp)) {
                        avatar(null, comment.displayName.ifBlank { comment.username }, 34)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(comment.displayName.ifBlank { comment.username }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(comment.body, color = Color(0xFFD5D8DE), fontSize = 14.sp)
                        }
                    }
                }
            }
            error?.let { Text(it, color = red, fontSize = 12.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(2000) }, modifier = Modifier.weight(1f), placeholder = { Text("Add a comment") }, shape = RoundedCornerShape(24.dp), maxLines = 3)
                TextButton(enabled = text.isNotBlank() && !busy, onClick = {
                    busy = true
                    Thread {
                        val api = CommunityApi()
                        val result = api.comment(token, id, text)
                        val fresh = if (result.success) api.comments(id).value else null
                        onmain {
                            busy = false
                            error = result.error
                            if (result.success) text = ""
                            if (fresh != null) {
                                list = fresh
                                social.change(id) { it.copy(comments = fresh.size) }
                            }
                        }
                    }.start()
                }) { Text("Send") }
            }
        }
    }
}

package com.kinetic.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import android.widget.VideoView
import android.widget.MediaController
import android.media.MediaPlayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.CommunityApi
import com.kinetic.app.data.CommunityPost
import com.kinetic.app.data.CommunityComment
import com.kinetic.app.data.KineticApiConfig
import com.kinetic.app.data.ProjectStore
import java.io.File
import java.net.URL

private val CommunityBg = Color(0xFF000000)
private val CommunityCard = Color(0xFF1B1B1B)
private val CommunityBlue = Color(0xFF087FF5)
private val CommunityMuted = Color(0xFF999999)

@Composable
fun CommunityScreen(token: String, username: String, projects: List<ProjectStore.ProjectInfo>, onOpenCloudProject: (ProjectStore.ProjectInfo) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val api = remember { CommunityApi() }
    var posts by remember { mutableStateOf<List<CommunityPost>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var commentTarget by remember { mutableStateOf<CommunityPost?>(null) }
    var commentText by remember { mutableStateOf("") }
    var comments by remember { mutableStateOf<List<CommunityComment>>(emptyList()) }
    var mediaSending by remember { mutableStateOf(false) }
    var showProjectPicker by remember { mutableStateOf(false) }
    var pollMode by remember { mutableStateOf(false) }
    var pollOptionOne by remember { mutableStateOf("") }
    var pollOptionTwo by remember { mutableStateOf("") }
    fun refresh() {
        Thread {
            val result = api.feed()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                loading = false
                if (result.success) posts = result.value.orEmpty() else message = result.error
            }
        }.apply { name = "KineticCommunityFeed"; start() }
    }
    LaunchedEffect(Unit) { refresh() }
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !mediaSending) {
            mediaSending = true
            Thread {
                try {
                    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    val kind = mime.substringBefore("/")
                    if (kind !in setOf("image", "video", "audio")) error("Choose an image, video or audio file.")
                    val extension = when (mime) { "image/jpeg" -> ".jpg"; "image/png" -> ".png"; "image/webp" -> ".webp"; "video/mp4" -> ".mp4"; "video/webm" -> ".webm"; "audio/mpeg" -> ".mp3"; "audio/mp4" -> ".m4a"; "audio/wav" -> ".wav"; else -> "" }
                    val file = File(context.cacheDir, "community-upload-${System.nanoTime()}$extension")
                    context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: error("Cannot read selected file.")
                    val uploaded = api.uploadMedia(token, file, mime)
                    file.delete()
                    if (!uploaded.success || uploaded.value == null) error(uploaded.error ?: "Media upload failed.")
                    val created = api.createMediaPost(token, uploaded.value.second, draft, uploaded.value.first)
                    if (!created.success) error(created.error ?: "Post creation failed.")
                    android.os.Handler(android.os.Looper.getMainLooper()).post { draft = ""; mediaSending = false; message = "Post published."; refresh() }
                } catch (e: Exception) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post { mediaSending = false; message = e.message }
                }
            }.apply { name = "KineticCommunityMedia"; start() }
        }
    }
    Column(Modifier.fillMaxSize().background(CommunityBg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Community", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("☷", color = Color.White, fontSize = 27.sp, modifier = Modifier.padding(horizontal = 10.dp))
            Text("＋", color = Color.White, fontSize = 30.sp, modifier = Modifier.clickable { mediaPicker.launch("*/*") }.padding(horizontal = 8.dp))
            Text("▢", color = Color.White, fontSize = 26.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
        Column(Modifier.fillMaxWidth().background(CommunityCard).padding(14.dp)) {
            BasicTextField(
                value = draft, onValueChange = { draft = it.take(5000) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                decorationBox = { inner -> Box { if (draft.isBlank()) Text("Share something with the community...", color = CommunityMuted); inner() } }
            )
            if (pollMode) {
                OutlinedTextField(pollOptionOne, { pollOptionOne = it.take(160) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Poll option 1") }, singleLine = true)
                OutlinedTextField(pollOptionTwo, { pollOptionTwo = it.take(160) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("Poll option 2") }, singleLine = true)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (pollMode) "Text post" else "Poll", color = CommunityBlue, modifier = Modifier.clickable { pollMode = !pollMode })
                Spacer(Modifier.width(12.dp))
                Text("＋ Media", color = CommunityBlue, modifier = Modifier.clickable { mediaPicker.launch("*/*") })
                Spacer(Modifier.width(16.dp))
                Box {
                    Text("Share project", color = CommunityBlue, modifier = Modifier.clickable { showProjectPicker = true })
                    DropdownMenu(expanded = showProjectPicker, onDismissRequest = { showProjectPicker = false }) {
                        if (projects.isEmpty()) DropdownMenuItem(text = { Text("No saved projects") }, onClick = { showProjectPicker = false })
                        projects.forEach { project -> DropdownMenuItem(text = { Text(project.name) }, onClick = {
                            showProjectPicker = false
                            Thread { val result = api.createProjectPost(token, project.id, draft); android.os.Handler(android.os.Looper.getMainLooper()).post { if (result.success) { draft = ""; message = "Project shared."; refresh() } else message = result.error } }.apply { name = "KineticShareProject"; start() }
                        }) }
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    if (draft.isNotBlank() && !sending) {
                        sending = true
                        Thread {
                            val result = if (pollMode) api.createPollPost(token, draft, listOf(pollOptionOne, pollOptionTwo)) else api.createTextPost(token, draft)
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                sending = false
                                if (result.success) { draft = ""; pollOptionOne = ""; pollOptionTwo = ""; message = "Post published."; refresh() } else message = result.error
                            }
                        }.apply { name = "KineticCreatePost"; start() }
                    }
                }, enabled = draft.isNotBlank() && !sending, colors = ButtonDefaults.buttonColors(containerColor = CommunityBlue), shape = RoundedCornerShape(22.dp)) {
                    Text(if (sending) "Posting..." else "Post")
                }
            }
        }
        message?.let { Text(it, color = CommunityBlue, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CommunityBlue) }
        else if (posts.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No posts yet. Be the first to post.", color = CommunityMuted) }
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(posts, key = { it.id }) { post ->
                CommunityPostCard(post, token, username, api,
                    onComment = { commentTarget = post; commentText = ""; Thread { val result = api.comments(post.id); android.os.Handler(android.os.Looper.getMainLooper()).post { comments = result.value.orEmpty() } }.apply { name = "KineticLoadComments"; start() } },
                    onFollow = { userId, follow ->
                        Thread { api.follow(token, userId, follow) }.apply { name = "KineticFollow"; start() }
                    },
                    onVote = { postId, optionId ->
                        Thread { val vote = api.vote(token, postId, optionId); android.os.Handler(android.os.Looper.getMainLooper()).post { if (!vote.success) message = vote.error else refresh() } }.apply { name = "KineticPollVote"; start() }
                    },
                    onDownload = { post ->
                        val projectId = post.projectId ?: return@CommunityPostCard
                        Thread {
                            val file = File(context.cacheDir, "shared-${projectId}.kpkg")
                            val result = api.downloadProjectPackage(token, post.id, file)
                            if (result.success) {
                                val store = ProjectStore(context)
                                val restored = runCatching { store.importCloudPackage(file.inputStream()); store.list().firstOrNull { it.id == projectId } }.getOrNull()
                                file.delete()
                                android.os.Handler(android.os.Looper.getMainLooper()).post { if (restored != null) { message = "Project downloaded. Opening..."; onOpenCloudProject(restored) } else message = "Project downloaded but couldn't be restored." }
                            } else android.os.Handler(android.os.Looper.getMainLooper()).post { message = result.error }
                        }.apply { name = "KineticDownloadProject"; start() }
                    })
            }
        }
    }
    if (commentTarget != null) {
        AlertDialog(
            onDismissRequest = { commentTarget = null },
            title = { Text("Comment") },
            text = {
                Column(Modifier.heightIn(max = 340.dp)) {
                    if (comments.isEmpty()) Text("No comments yet.", color = CommunityMuted, fontSize = 12.sp)
                    comments.forEach { comment ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(comment.displayName.ifBlank { comment.username }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(comment.body, color = Color.LightGray, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(commentText, { commentText = it.take(2000) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Write a comment") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = commentTarget ?: return@TextButton
                    Thread {
                        val result = api.comment(token, target.id, commentText)
                        val refreshed = if (result.success) api.comments(target.id) else null
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            if (result.success) { message = "Comment posted."; comments = refreshed?.value.orEmpty(); commentText = "" } else message = result.error
                        }
                    }.apply { name = "KineticPostComment"; start() }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { commentTarget = null }) { Text("Cancel") } },
            containerColor = CommunityCard
        )
    }
}

@Composable
private fun CommunityAudioPlayer(url:String) {
    var player by remember(url) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(url) { mutableStateOf(false) }
    var playing by remember(url) { mutableStateOf(false) }
    DisposableEffect(url) {
        val mp=MediaPlayer()
        player=mp
        mp.setOnPreparedListener { ready=true }
        mp.setOnCompletionListener { playing=false }
        runCatching { mp.setDataSource(url); mp.prepareAsync() }.onFailure { ready=false }
        onDispose { runCatching { mp.release() }; player=null }
    }
    Row(Modifier.fillMaxWidth().background(Color(0xFF101010)).padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
        Button(onClick={val p=player;if(ready&&p!=null){if(playing){p.pause();playing=false}else{p.start();playing=true}}},enabled=ready,colors=ButtonDefaults.buttonColors(containerColor=CommunityBlue)) {
            Text(if(playing)"Pause audio" else "Play audio")
        }
        Text(if(ready)"Audio post" else "Loading audio...",color=CommunityMuted,modifier=Modifier.padding(start=12.dp))
    }
}

@Composable
private fun CommunityPostCard(
    post: CommunityPost, token: String, username: String, api: CommunityApi,
    onComment: () -> Unit, onFollow: (String, Boolean) -> Unit, onVote: (String, String) -> Unit, onDownload: (CommunityPost) -> Unit
) {
    var liked by remember(post.id) { mutableStateOf(false) }
    var following by remember(post.userId) { mutableStateOf(false) }
    var likes by remember(post.id) { mutableIntStateOf(post.likes) }
    var reposts by remember(post.id) { mutableIntStateOf(post.reposts) }
    var avatarBitmap by remember(post.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(post.avatarUrl) {
        val avatar = post.avatarUrl
        avatarBitmap = if (avatar.isNullOrBlank()) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { URL(avatar).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }
    Column(Modifier.fillMaxWidth().background(CommunityCard)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF303030)), contentAlignment = Alignment.Center) {
                if (avatarBitmap != null) Image(avatarBitmap!!.asImageBitmap(), contentDescription = "Profile picture", modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                else Text((post.displayName.ifBlank { post.username }).take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(post.displayName.ifBlank { post.username }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("@${post.username}", color = CommunityMuted, fontSize = 12.sp)
            }
            if (post.userId.isNotBlank() && post.username != username) {
                Text(if (following) "Following" else "Follow", color = CommunityBlue, fontSize = 13.sp,
                    modifier = Modifier.clickable { following = !following; onFollow(post.userId, following) }.padding(8.dp))
            }
            Text("•••", color = CommunityMuted, fontSize = 20.sp)
        }
        if (post.body.isNotBlank()) Text(post.body, color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (post.type == "project") Text("Download project", color = CommunityBlue, modifier = Modifier.clickable { onDownload(post) }.padding(horizontal = 16.dp, vertical = 10.dp))
        if (post.type == "poll") post.pollOptions.forEach { option ->
            Text(option.label + "  ·  " + option.votes + " votes", color = Color.White, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF292929)).clickable { onVote(post.id, option.id) }.padding(12.dp))
        }
        if (post.mediaUrl != null) {
            val url = if (post.mediaUrl.startsWith("http")) post.mediaUrl else KineticApiConfig.BASE_URL + post.mediaUrl
            when (post.type) {
                "image" -> {
                    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(url) {
                        bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                        }
                    }
                    Box(Modifier.fillMaxWidth().heightIn(min = 190.dp, max = 440.dp).background(Color(0xFF101010)), contentAlignment = Alignment.Center) {
                        if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription = "Post image", modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
                        else Text("IMAGE", color = CommunityMuted)
                    }
                }
                "video" -> AndroidView(
                    factory = { ctx -> VideoView(ctx).apply { setMediaController(MediaController(ctx)); setVideoURI(Uri.parse(url)) } },
                    modifier = Modifier.fillMaxWidth().height(320.dp)
                )
                "audio" -> CommunityAudioPlayer(url)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (liked) "♥" else "♡", color = if (liked) Color(0xFFFF4D73) else Color.White, fontSize = 25.sp,
                modifier = Modifier.clickable {
                    liked = !liked; likes += if (liked) 1 else -1
                    Thread { api.like(token, post.id, liked) }.apply { name = "KineticPostLike"; start() }
                })
            Text("$likes", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 5.dp, end = 18.dp))
            Text("▢", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable(onClick = onComment))
            Text("${post.comments}", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 5.dp, end = 18.dp))
            Text("↻", color = Color.White, fontSize = 25.sp, modifier = Modifier.clickable {
                reposts++; Thread { api.repost(token, post.id) }.apply { name = "KineticPostRepost"; start() }
            })
            Text("$reposts", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(start = 5.dp))
        }
    }
}

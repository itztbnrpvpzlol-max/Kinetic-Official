package com.kinetic.app.ui

import com.kinetic.app.R
import androidx.compose.ui.res.painterResource
import com.kinetic.app.data.social
import com.kinetic.app.data.covers
import com.kinetic.app.data.KineticAuthApi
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
    val posts = social.feed.orEmpty()
    var loading by remember { mutableStateOf(social.feed == null) }
    var message by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(false) }
    if (searching) searchsheet { searching = false }
    if (alerts) noticesheet(token) { alerts = false }
    var mediaSending by remember { mutableStateOf(false) }
    var showProjectPicker by remember { mutableStateOf(false) }
    var pollMode by remember { mutableStateOf(false) }
    var pollOptionOne by remember { mutableStateOf("") }
    var pollOptionTwo by remember { mutableStateOf("") }
    fun refresh() {
        Thread {
            val fresh = com.kinetic.app.data.socialapi.feed(token)
            val result = if (fresh != null) com.kinetic.app.data.CommunityResponse(true, fresh) else api.feed()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                loading = false
                if (result.success) social.feed = result.value.orEmpty() else message = result.error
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
    Column(Modifier.fillMaxSize().background(CommunityBg).statusBarsPadding().navigationBarsPadding().padding(bottom = 76.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Community", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            headerbutton(R.drawable.ic_k_search, "Search") { searching = true }
            headerbutton(R.drawable.ic_k_bell, "Notifications") { alerts = true }
            Box(Modifier.size(42.dp).clip(CircleShape).background(CommunityCard).clickable { message = null; refresh() }, contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_k_refresh), "Refresh", tint = Color.White, modifier = Modifier.size(21.dp))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(CommunityCard).padding(14.dp)) {
            BasicTextField(cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                value = draft, onValueChange = { draft = it.take(5000) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                decorationBox = { inner -> Box { if (draft.isBlank()) Text("Share something with the community...", color = CommunityMuted); inner() } }
            )
            if (pollMode) {
                OutlinedTextField(pollOptionOne, { pollOptionOne = it.take(160) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Poll option 1") }, singleLine = true)
                OutlinedTextField(pollOptionTwo, { pollOptionTwo = it.take(160) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("Poll option 2") }, singleLine = true)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                composerbutton(R.drawable.ic_k_poll, "Poll", Modifier.weight(1f), pollMode) { pollMode = !pollMode }
                composerbutton(R.drawable.ic_k_media, if (mediaSending) "Uploading" else "Media", Modifier.weight(1f)) { if (!mediaSending) mediaPicker.launch("*/*") }
                Box(Modifier.weight(1f)) {
                    composerbutton(R.drawable.ic_k_project, "Project", Modifier.fillMaxWidth()) { showProjectPicker = true }
                    kmenu(expanded = showProjectPicker, onDismissRequest = { showProjectPicker = false }) {
                        if (projects.isEmpty()) kitem(text = { Text("No saved projects") }, onClick = { showProjectPicker = false })
                        projects.forEach { project -> kitem(text = { Text(project.name) }, onClick = {
                            showProjectPicker = false
                            message = "Sharing project..."
                            Thread {
                                val result = runCatching {
                                    val pack = File(context.cacheDir, "share-${project.id}.kpkg")
                                    ProjectStore(context).exportCloudPackage(project.id, pack.outputStream())
                                    val synced = KineticAuthApi().uploadCloudProject(token, project.id, project.name, pack)
                                    pack.delete()
                                    if (!synced.success) error(synced.message ?: "Project upload failed.")
                                    val cover = covers.load(context, project.id)
                                        ?: kotlinx.coroutines.runBlocking { ProjectThumbnailRenderer.render(context, project.id, edge = 1280) }
                                    val media = cover?.let {
                                        val file = File(context.cacheDir, "cover-${project.id}.jpg")
                                        file.outputStream().use { out -> it.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out) }
                                        val uploaded = api.uploadMedia(token, file, "image/jpeg")
                                        file.delete()
                                        uploaded.value?.first
                                    }
                                    val made = api.createProjectPost(token, project.id, draft, media)
                                    if (!made.success) error(made.error ?: "Couldn't share project.")
                                }
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    if (result.isSuccess) { draft = ""; message = "Project shared."; refresh() } else message = result.exceptionOrNull()?.message
                                }
                            }.apply { name = "KineticShareProject"; start() }
                        }) }
                    }
                }
            }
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
                }, enabled = draft.isNotBlank() && !sending, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), colors = ButtonDefaults.buttonColors(containerColor = CommunityBlue, contentColor = Color.White, disabledContainerColor = Color(0xFF262626), disabledContentColor = CommunityMuted), shape = RoundedCornerShape(16.dp)) {
                    Text(if (sending) "Posting..." else "Post", fontWeight = FontWeight.Bold)
                }
        }
        }
        message?.let { item { Text(it, color = CommunityBlue, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp)) } }
        if (loading) item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CommunityBlue) } }
        else if (posts.isEmpty()) item { Text("No posts yet. Be the first to post.", color = CommunityMuted, modifier = Modifier.padding(20.dp)) }
        items(posts, key = { it.id }) { post -> postcard(post, token, username, onOpenCloudProject) }
        }
    }
}

@Composable
private fun composerbutton(icon: Int, label: String, modifier: Modifier, selected: Boolean = false, onclick: () -> Unit) {
    Row(modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) Color.White else Color(0xFF262626)).clickable(onClick = onclick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, tint = if (selected) Color.Black else Color.White, modifier = Modifier.size(19.dp))
        Text(label, color = if (selected) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
    }
}

@Composable
private fun headerbutton(icon: Int, label: String, onclick: () -> Unit) {
    Box(Modifier.padding(end = 8.dp).size(42.dp).clip(CircleShape).background(Color(0xFF141414)).clickable(onClick = onclick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, tint = Color.White, modifier = Modifier.size(21.dp))
    }
}

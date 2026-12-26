package com.kinetic.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.ToolsApi
import com.kinetic.app.export.ExportStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ToolCard = Color(0xFF141414)
private val ToolMuted = Color(0xFF8C8C8C)

private class Tool(val id: String, val badge: String, val title: String, val note: String,
                   val optionName: String, val options: List<Pair<String, String>>)

private val toolList = listOf(
    Tool("anime-upscale", "2D", "Anime upscaler", "Sharper anime", "Output size", listOf("2x" to "2x", "4x" to "4x")),
    Tool("real-upscale", "HD", "Real-life upscaler", "Sharper footage", "Output size", listOf("2x" to "2x", "4x" to "4x")),
    Tool("remove-bg", "BG", "Background remover", "Cut out subjects", "Video background", listOf("Green" to "green", "Black" to "black", "White" to "white")),
    Tool("depth", "3D", "Depth map", "For depth effects", "Style", listOf("Near is white" to "normal", "Near is black" to "inverted"))
)

@Composable
internal fun ToolsScreen(onDetail: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf<Tool?>(null) }
    var option by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var stage by remember { mutableStateOf("") }
    var seconds by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf<java.io.File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val running = job?.isActive == true
    LaunchedEffect(running) { seconds = 0; while (running) { kotlinx.coroutines.delay(1000); seconds++ } }
    val picker = rememberKineticPicker { uri: Uri? ->
        val current = tool
        if (uri != null && current != null) {
            error = null; result = null; stage = "Preparing\u2026"
            job = scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val file = ToolsApi.run(context, current.id, uri, option) { stage = it }
                        saveResult(context, file, current.id)
                        file
                    }
                }.onSuccess { result = it }.onFailure { if (it !is kotlinx.coroutines.CancellationException) error = it.message ?: "Something went wrong." }
            }
        }
    }
    fun back() { if (running) return; tool = null; result = null; error = null }
    val current = tool
    // The dock is hidden while a tool is open, so switching tabs cannot kill a running job.
    LaunchedEffect(current != null) { onDetail(current != null) }
    DisposableEffect(Unit) { onDispose { onDetail(false) } }
    androidx.activity.compose.BackHandler(enabled = current != null) { back() }
    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}.statusBarsPadding().navigationBarsPadding()
        .padding(bottom = if (current == null) 76.dp else 0.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            if (current != null) Box(Modifier.padding(end = 12.dp).size(42.dp).clip(CircleShape).background(ToolCard).clickable { back() }, contentAlignment = Alignment.Center) {
                KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
            }
            Text(current?.title ?: "Tools", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
        val done = result
        when {
            current == null -> listOf("Upscale" to toolList.take(2), "Cutout and depth" to toolList.drop(2)).forEach { (group, tools) ->
                Text(group, color = ToolMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 10.dp))
                tools.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { t ->
                        Column(Modifier.weight(1f).height(150.dp).clip(RoundedCornerShape(18.dp)).background(ToolCard)
                            .clickable { tool = t; option = t.options.first().second }.padding(14.dp)) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                                androidx.compose.material3.Icon(when (t.id) {
                                    "anime-upscale" -> androidx.compose.material.icons.Icons.Filled.Face
                                    "real-upscale" -> androidx.compose.material.icons.Icons.Filled.Star
                                    "remove-bg" -> androidx.compose.material.icons.Icons.Filled.Person
                                    else -> androidx.compose.material.icons.Icons.Filled.Place
                                }, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            Text(t.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Text(t.note, color = ToolMuted, fontSize = 11.sp)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                }
            }
            running -> Column(Modifier.fillMaxWidth().padding(top = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(96.dp), color = KColors.Accent, strokeWidth = 7.dp)
                Spacer(Modifier.height(28.dp))
                Text(stage, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("%d:%02d elapsed".format(seconds / 60, seconds % 60), color = ToolMuted, fontSize = 13.sp)
                Text("Keep this screen open.", color = ToolMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(32.dp))
                WideButton("Stop waiting", ToolCard, Color.White) { job?.cancel(); job = null }
            }
            done != null -> {
                Box(Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(18.dp)).background(ToolCard), contentAlignment = Alignment.Center) {
                    if (done.extension == "mp4") androidx.compose.ui.viewinterop.AndroidView(factory = { c ->
                        android.widget.VideoView(c).apply {
                            setVideoPath(done.absolutePath)
                            setOnPreparedListener { it.isLooping = true; start() }
                        }
                    }) else {
                        val bitmap = remember(done) { android.graphics.BitmapFactory.decodeFile(done.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) }
                        if (bitmap != null) androidx.compose.foundation.Image(bitmap.asImageBitmap(), "Result", Modifier.fillMaxSize())
                    }
                }
                Text("Saved to your gallery \u2713", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(vertical = 14.dp))
                WideButton("Process another", Color.White, Color.Black) { result = null }
            }
            else -> {
                error?.let {
                    Text(it, color = Color.White, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A1518)).padding(14.dp))
                }
                Text(current.optionName, color = ToolMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    current.options.forEach { (label, value) ->
                        Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (option == value) Color.White else ToolCard)
                            .clickable { option = value }, contentAlignment = Alignment.Center) {
                            Text(label, color = if (option == value) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Text("Videos up to 1 minute and 100 MB. Long videos can take hours.", color = ToolMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 16.dp))
                WideButton("Choose photo or video", Color.White, Color.Black) {
                    picker.launch("*/*")
                }
            }
        }
        }
    }
}

@Composable
private fun WideButton(label: String, fill: Color, ink: Color, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp)).background(fill).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Copies the result into the gallery and leaves the original for the preview. */
private fun saveResult(context: android.content.Context, file: java.io.File, tool: String) {
    if (file.extension == "mp4") {
        val copy = java.io.File(file.parentFile, "save-" + file.name)
        file.copyTo(copy, overwrite = true)
        ExportStorage.saveToGallery(context, copy, "Kinetic-$tool")
    } else {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Kinetic-$tool-${System.currentTimeMillis()}.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
        }
        val target = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Could not save the photo.")
        context.contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    }
}


package com.kinetic.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.data.ToolsApi
import com.kinetic.app.export.ExportStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ToolCard = Color(0xFF141414)
private val ToolMuted = Color(0xFF8C8C8C)

/** Full-screen black page with a back button, shared by Tools and Templates. */
@Composable
internal fun HomePage(title: String, onClose: () -> Unit, dock: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(ToolCard).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
                }
                Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), content = content)
            dock()
        }
    }
}

private class Tool(val id: String, val badge: String, val title: String, val note: String,
                   val optionName: String, val options: List<Pair<String, String>>)

private val toolList = listOf(
    Tool("anime-upscale", "2D", "Anime upscaler", "Sharper anime", "Output size", listOf("2x" to "2x", "4x" to "4x")),
    Tool("real-upscale", "HD", "Real-life upscaler", "Sharper footage", "Output size", listOf("2x" to "2x", "4x" to "4x")),
    Tool("slowmo", "SLO", "Slow motion", "Video only", "Slow down", listOf("2x" to "2x", "4x" to "4x")),
    Tool("remove-bg", "BG", "Background remover", "Cut out subjects", "Video background", listOf("Green" to "green", "Black" to "black", "White" to "white")),
    Tool("depth", "3D", "Depth map", "For depth effects", "Style", listOf("Near is white" to "normal", "Near is black" to "inverted"))
)

@Composable
internal fun ToolsScreen(onClose: () -> Unit, onSection: (String) -> Unit) {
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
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
    fun back() { if (running) return; if (tool != null) { tool = null; result = null; error = null } else onClose() }
    val current = tool
    HomePage(current?.title ?: "Tools", { back() }, dock = {
        if (current == null) HomeDock(profileOpen = true, onHome = onClose, onNewComposition = onClose, onSection = { if (it != "Tools") onSection(it) })
    }) {
        val done = result
        when {
            current == null -> toolList.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { t ->
                        Column(Modifier.weight(1f).height(150.dp).clip(RoundedCornerShape(18.dp)).background(ToolCard)
                            .clickable { tool = t; option = t.options.first().second }.padding(14.dp)) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                                Text(t.badge, color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.weight(1f))
                            Text(t.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Text(t.note, color = ToolMuted, fontSize = 11.sp)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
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
                WideButton(if (current.id == "slowmo") "Choose video" else "Choose photo or video", Color.White, Color.Black) {
                    val kind = if (current.id == "slowmo") ActivityResultContracts.PickVisualMedia.VideoOnly else ActivityResultContracts.PickVisualMedia.ImageAndVideo
                    picker.launch(PickVisualMediaRequest(kind))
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

/** Template list. With [onApply] it applies to a layer; without, it's the home browser. */
@Composable
internal fun TemplatesScreen(onClose: () -> Unit, onApply: ((ToolsApi.Template) -> Unit)? = null) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<ToolsApi.Template>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { ToolsApi.templates(context) } }
            .onSuccess { items = it }.onFailure { error = it.message ?: "Could not load templates." }
    }
    HomePage("Templates", onClose) {
        val list = items
        if (list == null || list.isEmpty()) Text(error ?: if (list == null) "Loading\u2026" else "No templates yet.", color = ToolMuted, fontSize = 13.sp)
        else list.forEach { t ->
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(ToolCard)
                .clickable(enabled = onApply != null) { onApply?.invoke(t); onClose() }.padding(14.dp)) {
                Text(t.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(t.effects.joinToString(" \u00B7 ") { it.name }, color = ToolMuted, fontSize = 12.sp)
            }
        }
        if (onApply == null) Text("To use one, select a layer, open Effects and tap Templates.", color = ToolMuted, fontSize = 12.sp)
    }
}

/** Buttons above the effect controls. Posting is checked again on the server. */
@Composable
internal fun TemplateBar(editor: com.kinetic.app.model.EditorState, layer: com.kinetic.app.model.Layer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var browsing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var isAdmin by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val token = com.kinetic.app.data.AuthSessionStore(context).read() ?: return@LaunchedEffect
        isAdmin = withContext(Dispatchers.IO) { runCatching { com.kinetic.app.data.AdminApi().isAdmin(token) }.getOrDefault(false) }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun Button(label: String, onClick: () -> Unit) {
            Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(9.dp)).background(KColors.Row).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
                Text(label, color = KColors.Text, fontSize = 12.sp)
            }
        }
        Button("Templates") { browsing = true }
        if (isAdmin && layer.effectStack.isNotEmpty()) Button("Save as template") { naming = true }
    }
    if (browsing) TemplatesScreen(onClose = { browsing = false }) { t ->
        editor.effectClipboard = t.effects
        editor.beginEdit()
        editor.pasteEffects(layer.id)
    }
    if (naming) androidx.compose.material3.AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text("Template name") },
        text = { androidx.compose.material3.OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = name.isNotBlank(), onClick = {
                naming = false
                scope.launch {
                    val message = runCatching { withContext(Dispatchers.IO) { ToolsApi.postTemplate(context, name, layer.effectStack) } }
                        .fold({ "Template posted" }, { it.message ?: "Could not post the template" })
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }) { Text("Post") }
        }
    )
}

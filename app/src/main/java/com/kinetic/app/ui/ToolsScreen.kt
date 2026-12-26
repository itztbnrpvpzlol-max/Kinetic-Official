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
internal fun HomePage(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(ToolCard).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
                }
                Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), content = content)
        }
    }
}

@Composable
internal fun ToolsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch {
            busy = true
            status = runCatching {
                withContext(Dispatchers.IO) {
                    val file = ToolsApi.run(context, tool, uri) { status = it }
                    if (file.extension == "mp4") ExportStorage.saveToGallery(context, file, "Kinetic-$tool")
                    else {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Kinetic-$tool-${System.currentTimeMillis()}.png")
                            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                        }
                        val target = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                        context.contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                    }
                }
                "Saved to your gallery \u2713"
            }.getOrElse { it.message ?: "Something went wrong." }
            busy = false
        }
    }
    HomePage("Tools", onClose) {
        status?.let {
            Text(it, color = Color.White, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color(0xFF242424)).padding(14.dp))
        }
        val groups = listOf(
            "Upscale" to listOf(Triple("anime-upscale", "Anime upscaler", "Photo or video, 2x"), Triple("real-upscale", "Real-life upscaler", "Photo or video, 2x")),
            "Motion" to listOf(Triple("slowmo", "Smooth slow motion", "Video, 4x slower")),
            "Cutout and depth" to listOf(Triple("remove-bg", "Background remover", "Video gets a green screen"), Triple("depth", "Depth map", "Photo or video"))
        )
        groups.forEach { (name, items) ->
            Text(name, color = ToolMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
            items.forEach { (id, title, note) ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(ToolCard)
                    .clickable(enabled = !busy) {
                        tool = id
                        val kind = if (id == "slowmo") ActivityResultContracts.PickVisualMedia.VideoOnly else ActivityResultContracts.PickVisualMedia.ImageAndVideo
                        picker.launch(PickVisualMediaRequest(kind))
                    }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(note, color = ToolMuted, fontSize = 12.sp)
                    }
                    Text("Choose", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Color.White).padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Text("Runs on the Kinetic server. Videos are limited to 10 seconds and 60 MB. Keep this page open until it finishes.",
            color = ToolMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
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

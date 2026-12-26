package com.kinetic.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
    fun back() { if (running) return; if (tool != null) { tool = null; result = null; error = null } else onClose() }
    val current = tool
    HomePage(current?.title ?: "Tools", { back() }, dock = {
        if (current == null) HomeDock(profileOpen = true, onHome = onClose, onNewComposition = onClose, onSection = { if (it != "Tools") onSection(it) })
    }) {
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

/** Loops between the plain thumbnail and frames with the template's effects applied. */
@Composable
private fun TemplatePreview(t: ToolsApi.Template, modifier: Modifier) {
    val source = t.thumb
    val frames by produceState(emptyList<android.graphics.Bitmap>(), t) {
        if (source != null) value = withContext(Dispatchers.Default) {
            (0 until 8).mapNotNull { i ->
                runCatching {
                    com.kinetic.app.engine.EffectStackRunner.processBitmap(source.copy(android.graphics.Bitmap.Config.ARGB_8888, false), t.effects,
                        i * .25f, i * .25f, 30f, source.width.toFloat(), source.height.toFloat(), cacheResult = false)
                }.getOrNull()
            }
        }
    }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(125); tick++ } }
    // Effects fade in, run, then fade out, so static effects visibly do something too.
    val phase = tick % 24
    val strength by androidx.compose.animation.core.animateFloatAsState(if (phase < 18) 1f else 0f, androidx.compose.animation.core.tween(400), label = "fx")
    val moves = t.effects.any { e -> listOf("oscillate", "shake", "wiggle", "jitter").any { e.name.contains(it, true) } }
    val clock by androidx.compose.animation.core.rememberInfiniteTransition(label = "shake").animateFloat(0f, 6.2832f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(600, easing = androidx.compose.animation.core.LinearEasing)), label = "clock")
    Box(modifier.clipToBounds().background(Color(0xFF1E1E1E)).graphicsLayer {
        if (moves) {
            scaleX = 1.14f; scaleY = 1.14f
            translationX = kotlin.math.sin(clock * 2) * size.width * .045f
            translationY = kotlin.math.cos(clock * 3) * size.height * .035f
            rotationZ = kotlin.math.sin(clock) * 1.5f
        }
    }) {
        if (source != null) androidx.compose.foundation.Image(source.asImageBitmap(), t.title, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        if (frames.isNotEmpty()) androidx.compose.foundation.Image(frames[tick % frames.size].asImageBitmap(), null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop, alpha = strength)
    }
}

/** Template browser. With [onApply] it applies to a layer; from home it shows the dock. */
@Composable
internal fun TemplatesScreen(onClose: () -> Unit, onApply: ((ToolsApi.Template) -> Unit)? = null, onSection: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<ToolsApi.Catalog?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        runCatching { withContext(Dispatchers.IO) { ToolsApi.templates(context) } }
            .onSuccess { catalog = it }.onFailure { error = it.message ?: "Could not load templates." }
    }
    LaunchedEffect(Unit) { admin = isKineticAdmin(context) }
    HomePage("Templates", onClose, dock = {
        if (onSection != null) HomeDock(profileOpen = true, onHome = onClose, onNewComposition = onClose, onSection = { if (it != "Templates") onSection(it) })
    }) {
        val data = catalog
        if (data == null) { Text(error ?: "Loading\u2026", color = ToolMuted, fontSize = 13.sp); return@HomePage }
        val featured = data.templates.filter { it.featured }.ifEmpty { data.templates.take(5) }
        if (featured.isNotEmpty()) {
            val pager = androidx.compose.foundation.pager.rememberPagerState { featured.size }
            LaunchedEffect(pager.settledPage, featured.size) {
                kotlinx.coroutines.delay(4000)
                if (featured.size > 1) pager.animateScrollToPage((pager.settledPage + 1) % featured.size)
            }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxWidth().height(230.dp), pageSpacing = 10.dp) { page ->
                val t = featured[page]
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(26.dp)).clickable(enabled = onApply != null) { onApply?.invoke(t); onClose() }) {
                    TemplatePreview(t, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = .92f))))
                    Text("\u2605 Featured", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(14.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(horizontal = 11.dp, vertical = 5.dp))
                    Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                        Text(t.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(t.effects.joinToString(" \u00B7 ") { it.name }, color = Color(0xFFBDBDBD), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
            if (featured.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) {
                repeat(featured.size) { i ->
                    Box(Modifier.padding(horizontal = 3.dp).size(width = if (i == pager.currentPage) 18.dp else 6.dp, height = 6.dp)
                        .clip(CircleShape).background(if (i == pager.currentPage) Color.White else Color(0xFF444444)))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("") + data.categories).forEach { c -> Pill(c.ifEmpty { "All" }, category == c) { category = c } }
            if (admin) Pill("+ Category", false) { adding = true }
        }
        val shown = data.templates.filter { category.isEmpty() || it.category == category }
        if (shown.isEmpty()) Text("No templates yet.", color = ToolMuted, fontSize = 13.sp)
        shown.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { t ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(ToolCard)
                        .clickable(enabled = onApply != null) { onApply?.invoke(t); onClose() }) {
                        TemplatePreview(t, Modifier.fillMaxWidth().height(120.dp))
                        Text(t.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 10.dp, top = 8.dp))
                        Text(t.effects.joinToString(" \u00B7 ") { it.name }, color = ToolMuted, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (onApply == null) Text("To use one, select a layer, open Effects and tap Templates.", color = ToolMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
    }
    if (adding) androidx.compose.material3.AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("New category") },
        text = { androidx.compose.material3.OutlinedTextField(newName, { newName = it.take(24) }, singleLine = true) },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = newName.isNotBlank(), onClick = {
                adding = false
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { ToolsApi.addCategory(context, newName) } }
                        .onSuccess { newName = ""; reload++ }
                        .onFailure { android.widget.Toast.makeText(context, it.message, android.widget.Toast.LENGTH_LONG).show() }
                }
            }) { Text("Add") }
        }
    )
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) Color.White else ToolCard).clickable(onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (on) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private suspend fun isKineticAdmin(context: android.content.Context): Boolean {
    val token = com.kinetic.app.data.AuthSessionStore(context).read() ?: return false
    return withContext(Dispatchers.IO) { runCatching { com.kinetic.app.data.AdminApi().isAdmin(token) }.getOrDefault(false) }
}

/** Buttons above the effect controls. Posting is checked again on the server. */
@Composable
internal fun TemplateBar(editor: com.kinetic.app.model.EditorState, layer: com.kinetic.app.model.Layer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var browsing by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var categories by remember { mutableStateOf(emptyList<String>()) }
    var featured by remember { mutableStateOf(false) }
    var thumb by remember { mutableStateOf<Uri?>(null) }
    var isAdmin by remember { mutableStateOf(false) }
    val pickThumb = rememberKineticPicker { if (it != null) thumb = it }
    LaunchedEffect(Unit) { isAdmin = isKineticAdmin(context) }
    LaunchedEffect(posting) {
        if (posting) runCatching { withContext(Dispatchers.IO) { ToolsApi.templates(context) } }.onSuccess { categories = it.categories }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun Button(label: String, onClick: () -> Unit) {
            Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(9.dp)).background(KColors.Row).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
                Text(label, color = KColors.Text, fontSize = 12.sp)
            }
        }
        Button("Templates") { browsing = true }
        if (isAdmin && layer.effectStack.isNotEmpty()) Button("Save as template") { posting = true }
    }
    if (browsing) TemplatesScreen(onClose = { browsing = false }, onApply = { t ->
        editor.effectClipboard = t.effects
        editor.beginEdit()
        editor.pasteEffects(layer.id)
    })
    if (posting) androidx.compose.material3.AlertDialog(
        onDismissRequest = { posting = false },
        title = { Text("Post template") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true)
                if (categories.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { c -> Pill(c, category == c) { category = c } }
                }
                Pill(if (thumb == null) "Choose thumbnail" else "Thumbnail chosen \u2713", false) {
                    pickThumb.launch("image/*")
                }
                Pill(if (featured) "Featured \u2713" else "Feature it", featured) { featured = !featured }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = name.isNotBlank() && thumb != null, onClick = {
                val image = thumb ?: return@TextButton
                posting = false
                scope.launch {
                    val message = runCatching { withContext(Dispatchers.IO) { ToolsApi.postTemplate(context, name, layer.effectStack, category, featured, image) } }
                        .fold({ "Template posted" }, { it.message ?: "Could not post the template" })
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }) { Text("Post") }
        }
    )
}

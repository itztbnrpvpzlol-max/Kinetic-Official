package com.kinetic.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.export.ExportBitrateMode
import com.kinetic.app.export.ExportCapabilities
import com.kinetic.app.export.ExportCodec
import com.kinetic.app.export.ExportEngine
import com.kinetic.app.export.ExportFailure
import com.kinetic.app.export.ExportFrameRenderer
import com.kinetic.app.export.ExportPhase
import com.kinetic.app.export.ExportProgress
import com.kinetic.app.export.ExportQuality
import com.kinetic.app.export.ExportRange
import com.kinetic.app.export.ExportSettings
import com.kinetic.app.export.ExportStorage
import com.kinetic.app.export.formatBytes
import com.kinetic.app.export.formatClock
import com.kinetic.app.model.EditorState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

private val previewThread by lazy { java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher() }

private enum class ExportStage { SETTINGS, RENDERING, DONE, FAILED }

/** Full-screen export flow: choose settings and check the result, render with live progress, then share. */
@Composable
fun ExportScreen(editor: EditorState, onClose: () -> Unit, backTick: Int = 0) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val comp = editor.compSettings

    var settings by remember { mutableStateOf(defaultExportSettings(editor)) }
    var range by remember { mutableStateOf(ExportRange.FULL) }
    var stage by remember { mutableStateOf(ExportStage.SETTINGS) }
    var progress by remember { mutableStateOf<ExportProgress?>(null) }
    var live by remember { mutableStateOf<Bitmap?>(null) }
    var result by remember { mutableStateOf<File?>(null) }
    var saved by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    fun leave() { if (stage == ExportStage.DONE && !saved) confirmLeave = true else onClose() }
    var resultBytes by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    var previewTime by remember { mutableFloatStateOf(editor.time.coerceIn(settings.start, settings.end)) }

    DisposableEffect(stage) {
        view.keepScreenOn = stage == ExportStage.RENDERING
        onDispose { view.keepScreenOn = false }
    }
    // Back presses arrive from the hosting dialog as ticks (a dialog window consumes them before Compose handlers run).
    // The tick outlives this screen, so only presses made after it opened count.
    val openedAtTick = remember { backTick }
    androidx.compose.runtime.LaunchedEffect(backTick) {
        if (backTick > openedAtTick) { if (stage == ExportStage.RENDERING) confirmCancel = true else leave() }
    }

    fun startExport() {
        editor.playing = false
        stage = ExportStage.RENDERING
        progress = null
        live = null
        error = null
        val layers = editor.projectPreviewLayers.toList()
        val compSnapshot = editor.compSettings
        val s = settings.copy(fileName = settings.safeFileName)
        job = scope.launch {
            val work = ExportStorage.workFile(ctx, s.safeFileName)
            try {
                val prepared = PreRender.cachedExport(layers, compSnapshot, s)
                if (prepared != null) {
                    withContext(Dispatchers.IO) { prepared.copyTo(work, overwrite = true) }
                } else {
                    ExportEngine.run(ctx, layers, compSnapshot, s, work, onProgress = { progress = it }, onPreview = { live = it })
                }
                resultBytes = work.length()
                result = work
                saved = false
                stage = ExportStage.DONE
            } catch (e: CancellationException) {
                work.delete()
                stage = ExportStage.SETTINGS
                throw e
            } catch (e: ExportFailure) {
                error = e.message
                stage = ExportStage.FAILED
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
                stage = ExportStage.FAILED
            }
        }
    }

    Box(Modifier.entrance().fillMaxSize().background(KColors.Bg).statusBarsPadding().navigationBarsPadding()) {
        when (stage) {
            ExportStage.SETTINGS -> SettingsStage(
                editor = editor, settings = settings, range = range, previewTime = previewTime,
                onSettings = { settings = it },
                onRange = { r ->
                    range = r
                    val end = editor.duration
                    settings = when (r) {
                        ExportRange.FULL -> settings.copy(start = 0f, end = end)
                        ExportRange.FROM_PLAYHEAD -> settings.copy(start = min(editor.time, end - 0.1f).coerceAtLeast(0f), end = end)
                        ExportRange.TO_PLAYHEAD -> settings.copy(start = 0f, end = max(editor.time, 0.1f).coerceAtMost(end))
                    }
                    previewTime = previewTime.coerceIn(settings.start, settings.end)
                },
                onPreviewTime = { previewTime = it },
                onClose = onClose, onExport = ::startExport,
            )
            ExportStage.RENDERING -> RenderingStage(progress, live, settings, onCancel = { confirmCancel = true })
            ExportStage.DONE -> result?.let { file ->
                DoneStage(ctx, file, settings.safeFileName, resultBytes, saved, onSave = {
                    scope.launch {
                        // saveToGallery removes its input, so hand it a copy and keep the preview playable.
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val copy = File(file.parentFile, "save-" + file.name)
                                file.copyTo(copy, overwrite = true)
                                ExportStorage.saveToGallery(ctx, copy, settings.safeFileName)
                            }
                        }.onSuccess { saved = true }
                            .onFailure { android.widget.Toast.makeText(ctx, "Could not save the video", android.widget.Toast.LENGTH_LONG).show() }
                    }
                }, onClose = ::leave)
            }
            ExportStage.FAILED -> FailedStage(error ?: "Something went wrong.", onBack = { stage = ExportStage.SETTINGS }, onClose = onClose)
        }
        if (confirmLeave) ActionDialog("Leave without saving?", onDismiss = { confirmLeave = false }) {
            DialogItem("Stay") { confirmLeave = false }
            DialogItem("Discard video", danger = true) { confirmLeave = false; onClose() }
        }
        if (confirmCancel) ActionDialog("Stop exporting?", onDismiss = { confirmCancel = false }) {
            DialogItem("Keep exporting") { confirmCancel = false }
            DialogItem("Stop and discard", danger = true) { confirmCancel = false; job?.cancel() }
        }
    }
}

internal fun defaultExportSettings(editor: EditorState): ExportSettings {
    val comp = editor.compSettings
    val heights = ExportSettings.heightPresets.filter { h ->
        val (w, hh) = ExportSettings.sizeFor(comp.width, comp.height, h)
        ExportCapabilities.supportsSize(ExportCodec.H264, w, hh)
    }
    val wanted = comp.height.coerceAtMost(1080)
    val height = heights.filter { it <= wanted }.maxOrNull() ?: heights.minOrNull() ?: 720
    val (w, h) = ExportSettings.sizeFor(comp.width, comp.height, height)
    val fps = comp.fps.coerceIn(1, 120)
    return ExportSettings(width = w, height = h, fps = fps, start = 0f, end = editor.duration, fileName = editor.projectName)
}

// ---------------------------------------------------------------------------------------------
// Settings

@Composable
private fun SettingsStage(
    editor: EditorState, settings: ExportSettings, range: ExportRange, previewTime: Float,
    onSettings: (ExportSettings) -> Unit, onRange: (ExportRange) -> Unit, onPreviewTime: (Float) -> Unit,
    onClose: () -> Unit, onExport: () -> Unit
) {
    val comp = editor.compSettings
    var tab by remember { mutableStateOf("Video") }
    val hasAudio = remember(editor.projectPreviewLayers.hashCode(), settings.start, settings.end) {
        com.kinetic.app.export.ExportAudioProbe.hasAudibleLayers(editor.projectPreviewLayers, settings.start, settings.end)
    }
    val heights = remember(comp.width, comp.height, settings.codec) {
        ExportSettings.heightPresets.filter { h ->
            val (w, hh) = ExportSettings.sizeFor(comp.width, comp.height, h)
            ExportCapabilities.supportsSize(settings.codec, w, hh)
        }
    }
    val rates = ExportSettings.frameRates
    val codecs = remember { ExportCodec.entries.filter { ExportCapabilities.supportsCodec(it) } }

    Column(Modifier.fillMaxSize()) {
        TopBar("Export", onClose)
        ExportPreview(editor, settings, previewTime, onPreviewTime, Modifier.weight(1f).padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(14.dp)).background(KColors.Surface).padding(4.dp)) {
            listOf("Video", "Audio", "File").forEach { t ->
                Chip(t, tab == t, Modifier.weight(1f)) { tab = t }
            }
        }
        Column(Modifier.fillMaxWidth().height(232.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            when (tab) {
                "Video" -> {
                    Heading("Resolution")
                    Options(heights.map { h ->
                        val (w, hh) = ExportSettings.sizeFor(comp.width, comp.height, h)
                        Triple(if (h == 2160) "4K" else "${h}p", settings.height == hh) { onSettings(settings.copy(width = w, height = hh)) }
                    })
                    Heading("Frame rate")
                    Options(rates.map { r -> Triple("$r fps", settings.fps == r) { onSettings(settings.copy(fps = r)) } })
                    Heading("Quality")
                    Options(ExportQuality.entries.map { q ->
                        Triple(q.label, settings.customBitrateMbps == 0 && settings.quality == q) {
                            onSettings(settings.copy(quality = q, customBitrateMbps = 0))
                        }
                    })
                    Heading("Bitrate: " + if (settings.customBitrateMbps > 0) "${settings.customBitrateMbps} Mbps" else "Auto, %.1f Mbps".format(settings.videoBitrate / 1e6f))
                    Slider(
                        value = settings.customBitrateMbps.toFloat(),
                        onValueChange = { onSettings(settings.copy(customBitrateMbps = it.toInt())) },
                        valueRange = 0f..ExportSettings.MAX_MBPS.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = KColors.Accent, activeTrackColor = KColors.Accent, inactiveTrackColor = KColors.Surface2)
                    )
                    Heading("Codec")
                    Options(codecs.map { c -> Triple(c.label, settings.codec == c) { onSettings(settings.copy(codec = c)) } })
                    Text(settings.codec.note, color = KColors.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    Heading("Bitrate mode")
                    Options(ExportBitrateMode.entries.map { m -> Triple(m.label, settings.bitrateMode == m) { onSettings(settings.copy(bitrateMode = m)) } })
                    Heading("Keyframe every")
                    Options(ExportSettings.keyframeIntervals.map { k -> Triple("$k s", settings.keyframeSeconds == k) { onSettings(settings.copy(keyframeSeconds = k)) } })
                }
                "Audio" -> if (hasAudio) {
                    Heading("Sound")
                    Options(listOf(
                        Triple("On", settings.includeAudio) { onSettings(settings.copy(includeAudio = true)) },
                        Triple("Off", !settings.includeAudio) { onSettings(settings.copy(includeAudio = false)) }
                    ))
                    if (settings.includeAudio) {
                        Heading("Audio quality")
                        Options(ExportSettings.audioBitrates.map { b -> Triple("${b / 1000} kbps", settings.audioBitrate == b) { onSettings(settings.copy(audioBitrate = b)) } })
                    }
                } else Text("There's no audio in this video.", color = KColors.Muted, fontSize = 13.sp)
                else -> {
                    Heading("Name")
                    NameField(settings.fileName) { onSettings(settings.copy(fileName = it)) }
                    Heading("What to export")
                    Options(ExportRange.entries.map { r -> Triple(r.label, range == r) { onRange(r) } })
                }
            }
        }
        Text(
            "${settings.width}\u00D7${settings.height} \u00B7 ${"%.1f".format(settings.duration)} s \u00B7 about ${formatBytes(settings.estimatedBytes)}",
            color = KColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        FilledButton("Export video", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), onExport)
    }
}

@Composable
private fun TopBar(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            KIcon(IconKind.BACK, KColors.Text)
        }
        Text(title, color = KColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
    }
}

/** Playable preview, drawn by the same renderer the export uses (effects and all). No sound. */
@Composable
private fun ExportPreview(editor: EditorState, settings: ExportSettings, time: Float, onTime: (Float) -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var playing by remember { mutableStateOf(false) }
    val latestTime by rememberUpdatedState(time)
    // One thread and one renderer: opening a renderer per frame is far too slow to play.
    val thread = previewThread
    val layersKey = editor.projectPreviewLayers.hashCode()
    LaunchedEffect(settings.width, settings.height, settings.fps, layersKey, editor.compSettings) {
        val layers = editor.projectPreviewLayers.toList()
        val comp = editor.compSettings
        val k = min(1f, 720f / max(settings.width, settings.height))
        val pw = ((settings.width * k).toInt() and 1.inv()).coerceAtLeast(2)
        val ph = ((settings.height * k).toInt() and 1.inv()).coerceAtLeast(2)
        withContext(thread) {
            runCatching { ExportFrameRenderer(ctx, layers, comp, pw, ph, settings.fps) }.getOrNull()
        }?.let { renderer ->
            try {
                var shown = Float.NaN
                while (true) {
                    val wanted = latestTime
                    if (wanted != shown) {
                        frame = withContext(thread) { runCatching { renderer.render(wanted).copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() }
                        shown = wanted
                    }
                    delay(16)
                }
            } finally {
                thread.executor.execute { runCatching { renderer.close() } }
            }
        }
    }
    LaunchedEffect(playing, settings.start, settings.end) {
        var last = System.nanoTime()
        while (playing) {
            delay(33)
            val now = System.nanoTime()
            val next = latestTime + (now - last) / 1e9f
            last = now
            onTime(if (next >= settings.end) settings.start else next)
        }
    }
    val end = max(settings.end, settings.start + 0.001f)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.Black).clickable { playing = !playing },
            contentAlignment = Alignment.Center) {
            val bmp = frame
            if (bmp != null) Image(bmp.asImageBitmap(), "Export preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text("Loading preview\u2026", color = KColors.Dim, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (playing) "Pause" else "Play", color = KColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { playing = !playing }.padding(8.dp))
            Slider(value = time.coerceIn(settings.start, end), onValueChange = { playing = false; onTime(it) },
                valueRange = settings.start..end, modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                colors = SliderDefaults.colors(thumbColor = KColors.Accent, activeTrackColor = KColors.Accent, inactiveTrackColor = KColors.Surface2))
            Text(formatClock(time), color = KColors.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = KColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
}

@Composable
private fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) KColors.Accent else KColors.Surface)
        .clickable(onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) Color.White else KColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Equal-width choices, up to four per row. */
@Composable
private fun Options(items: List<Triple<String, Boolean, () -> Unit>>) {
    val perRow = if (items.any { it.first.length > 9 }) 2 else 4
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (label, selected, pick) -> Chip(label, selected, Modifier.weight(1f), pick) }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun NameField(value: String, onChange: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(KColors.Surface).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        BasicTextField(value = value, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(color = KColors.Text, fontSize = 15.sp), cursorBrush = SolidColor(KColors.Accent),
            modifier = Modifier.fillMaxWidth())
    }
}

// ---------------------------------------------------------------------------------------------
// Rendering

@Composable
private fun RenderingStage(progress: ExportProgress?, live: Bitmap?, settings: ExportSettings, onCancel: () -> Unit) {
    val fraction = progress?.fraction ?: 0f
    val phase = when (progress?.phase) {
        ExportPhase.AUDIO -> "Mixing audio"
        ExportPhase.VIDEO -> "Rendering frame ${progress?.frame} of ${progress?.totalFrames}"
        ExportPhase.FINISHING -> "Finishing the file"
        else -> "Preparing…"
    }
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Exporting", color = KColors.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(settings.safeFileName, color = KColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.Black).border(1.dp, KColors.Line, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = live
            if (bmp != null) Image(bmp.asImageBitmap(), "Frame being rendered", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text(if (progress?.phase == ExportPhase.AUDIO) "Preparing audio\u2026" else "Preparing\u2026", color = KColors.Dim, fontSize = 13.sp)
        }
        Spacer(Modifier.height(18.dp))
        LinearProgressIndicator(
            progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = KColors.Accent, trackColor = KColors.Surface2
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(phase, color = KColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("${(fraction * 100).toInt()}%", color = KColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val elapsed = (progress?.elapsedMs ?: 0L) / 1000
            val eta = progress?.etaMs?.let { "about ${max(1L, it / 1000)} s left" } ?: "estimating\u2026"
            Text("Elapsed ${elapsed} s \u00B7 $eta", color = KColors.Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            val fps = progress?.renderFps ?: 0f
            if (fps > 0f) Text("%.1f frames/s".format(fps), color = KColors.Dim, fontSize = 12.sp)
        }
        Text("Keep Kinetic open until the export finishes.", color = KColors.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.height(16.dp))
        SolidButton("Cancel", onClick = onCancel)
    }
}

// ---------------------------------------------------------------------------------------------
// Result

@Composable
private fun DoneStage(ctx: android.content.Context, file: File, name: String, bytes: Long, saved: Boolean, onSave: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Your video is ready", onClose)
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            // Plays the exported file itself, looping. Tap to pause.
            AndroidView(factory = { context ->
                android.widget.VideoView(context).apply {
                    setVideoPath(file.absolutePath)
                    setOnPreparedListener { it.isLooping = true; start() }
                    setOnClickListener { if (isPlaying) pause() else start() }
                }
            })
        }
        Text("$name.mp4 \u00B7 ${formatBytes(bytes)}", color = KColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledButton(if (saved) "Saved \u2713" else "Save", Modifier.weight(1f)) { if (!saved) onSave() }
            SolidButton("Share", Modifier.weight(1f)) {
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.exports", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(Intent.createChooser(send, "Share video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

@Composable
private fun FailedStage(message: String, onBack: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(26.dp)).background(KColors.Surface2), contentAlignment = Alignment.Center) {
            KIcon(IconKind.CLOSE, KColors.Danger, Modifier.size(26.dp))
        }
        Text("Export didn't finish", color = KColors.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        Text(message, color = KColors.Muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledButton("Change settings", Modifier.weight(1f), onBack)
            SolidButton("Close", Modifier.weight(1f), onClose)
        }
    }
}

@Composable
private fun FilledButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(KColors.Accent).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SolidButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(KColors.Row).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = KColors.Text, fontSize = 15.sp)
    }
}

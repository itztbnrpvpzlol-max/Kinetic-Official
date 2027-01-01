package com.kinetic.app.ui
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.window.DialogProperties

import android.net.Uri
import android.app.ActivityManager
import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.scaleIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import android.os.SystemClock
import com.kinetic.app.engine.NativePlaybackEngine
import com.kinetic.app.engine.KreEngine
import com.kinetic.app.engine.EffectCatalog
import com.kinetic.app.engine.EffectCraftNative
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AppSettings
import com.kinetic.app.data.KineticAuthApi
import com.kinetic.app.data.AudioEngine
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.MediaWorkers
import com.kinetic.app.data.PreviewDiagnostics
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.model.COMP_H
import androidx.compose.foundation.verticalScroll
import com.kinetic.app.model.fmt
import com.kinetic.app.model.cameraZoomForLens
import com.kinetic.app.model.COMP_W
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.PropId
import com.kinetic.app.model.isDescendantOf
import com.kinetic.app.model.isTextProp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun EditorScreen(editor: EditorState, onExit: () -> Unit, onOpenSettings: () -> Unit, authToken: String = "") {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    var showImport by remember { mutableStateOf(false) }
    var importStartTime by remember { mutableFloatStateOf(editor.time) }
    val mediaImportPrefs = remember(ctx) { ctx.getSharedPreferences("kinetic_prefs", Context.MODE_PRIVATE) }
    val autoCloseMediaImport = mediaImportPrefs.getBoolean("autoCloseMediaImport", false)
    fun openMediaImport() { importStartTime = editor.time; showImport = true }
    var showAddWheel by remember { mutableStateOf(false) }
    var show3DMenu by remember { mutableStateOf(false) }
    var showCompSettings by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showRenderMenu by remember { mutableStateOf(false) }
    var editVectorId by remember { mutableStateOf<String?>(null) }
    val vecState = remember(editVectorId) { VectorEditState() }
    var showLayers by remember { mutableStateOf(false) }
    var customizingDock by remember { mutableStateOf(false) }
    var panelTab by remember { mutableIntStateOf(0) }
    var showPropertiesPanel by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Layer?>(null) }
    var parentPicker by remember { mutableStateOf(false) }
    var previewExpanded by remember { mutableStateOf(false) }
    val previewView = remember { PreviewView() }
    var previewHeight by remember { mutableFloatStateOf(210f) }
    var dockTool by remember { mutableStateOf("Select") }
    var overlayH by remember { mutableIntStateOf(0) }
    var showToolPanel by remember { mutableStateOf(false) }
    var showCameraDialog by remember { mutableStateOf(false) }
    var pendingTextTool by remember { mutableStateOf<String?>(null) }
    var exportBackTick by remember { mutableIntStateOf(0) }
    var openCameraPanelOnSelect by remember { mutableStateOf(false) }
    var showShapePanel by remember { mutableStateOf(false) }
    var maskTool by remember { mutableStateOf("Pen") }
    var rotoForeground by remember { mutableStateOf(true) }
    var showEffectsScreen by remember { mutableStateOf(false) }
    val dockPrefs = remember(ctx) { ctx.getSharedPreferences("kinetic_layer_type_dock", Context.MODE_PRIVATE) }
    val dockLayerTypes = listOf("Text", "Solid", "Adjustment", "Null", "Shape", "Vector")
    var customDockItems by remember {
        mutableStateOf(dockPrefs.getString("items", "")!!.split("|").filter { it in dockLayerTypes }.distinct())
    }
    fun saveCustomDock(items: List<String>) {
        customDockItems = items.distinct().filter { it in dockLayerTypes }
        dockPrefs.edit().putString("items", customDockItems.joinToString("|")).apply()
    }
    var dockRootStartX by remember { mutableFloatStateOf(0f) }
    var dockRootStartY by remember { mutableFloatStateOf(0f) }
    var dockRootWidth by remember { mutableFloatStateOf(0f) }
    var dockRootHeight by remember { mutableFloatStateOf(0f) }
    fun pinLayerTypeToDock(type: String, dropX: Float, dropY: Float) {
        if (type !in dockLayerTypes || type in customDockItems) return
        if (dropY < dockRootStartY || dropY > dockRootStartY + dockRootHeight) return
        val usableWidth = (dockRootWidth - 58.dp.value * density).coerceAtLeast(1f)
        val fraction = ((dropX - dockRootStartX) / usableWidth).coerceIn(0f, 1f)
        val insertion = (fraction * (customDockItems.size + 1)).toInt().coerceIn(0, customDockItems.size)
        saveCustomDock(customDockItems.toMutableList().also { it.add(insertion, type) })
    }
    fun closeVector() {
        val id = editVectorId
        if (id != null) {
            editor.layers.firstOrNull { it.id == id }?.let { if (it.vectorPoints.size < 2) editor.deleteLayer(it.id) }
            editVectorId = null
            if (dockTool == "Masking") dockTool = "Select"
        }
    }
    LaunchedEffect(editor.particlePanelRequest) {
        if (editor.particlePanelRequest > 0 && editor.selected?.type == LayerType.PARTICULAR) {
            dockTool = "Particles"; showPropertiesPanel = false; showToolPanel = true
        }
    }
    LaunchedEffect(editor.selectedId) {
        if (editVectorId != null && editor.selectedId != editVectorId) closeVector()
        showToolPanel = false
        showShapePanel = false
        if (editor.selectedId == null) {
            showPropertiesPanel = false
            dockTool = "Select"
        } else {
            // Selection and panel visibility are deliberately independent.
            dockTool = if (editVectorId != null && editVectorId == editor.selectedId) "Masking" else "Properties"
            if (editor.selected?.type == LayerType.TEXT) {
                pendingTextTool?.let { t ->
                    pendingTextTool = null
                    dockTool = t
                    showToolPanel = true
                }
            }
            if (openCameraPanelOnSelect && editor.selected?.type == LayerType.CAMERA) {
                openCameraPanelOnSelect = false
                dockTool = "Camera"
                showToolPanel = true
            }
        }
    }

    fun leave() { if (editor.layers.isEmpty()) onExit() else onExit() }

    // Full-clip disk prewarming is intentionally disabled. Timeline rows
    // request only their visible representative thumbnails; scanning hundreds
    // of frames after import can hold the same retriever lock as live preview.
    // Playback starts immediately from original media; thumbnail caching is
    // independent and does not block the transport.
    fun togglePlayback() {
        editor.playing = !editor.playing
    }
    // Back-button priority, lowest to highest (the last registered handler wins):
    // leave project < deselect layer < close open panel < exit vector editing < collapse preview.
    // Screens opened later (effects browser, export...) register their own handlers above these.
    BackHandler { leave() }
    BackHandler(enabled = editor.selectedId != null) { editor.select(null) }
    BackHandler(enabled = showPropertiesPanel || showToolPanel || showShapePanel) {
        showPropertiesPanel = false
        showToolPanel = false
        showShapePanel = false
    }
    BackHandler(enabled = editVectorId != null) { closeVector() }
    BackHandler(enabled = previewExpanded) { previewExpanded = false }

    val audio = remember { AudioEngine(ctx) }
    val playback = remember { NativePlaybackEngine() }
    DisposableEffect(Unit) {
        onDispose {
            playback.release()
            audio.release()
            MediaLoader.releaseAll()
        }
    }
    DisposableEffect(ctx) {
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                MediaLoader.trimMemory(level)
                when {
                    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                        KreEngine.clearCalculationCache()
                        KreEngine.setCalculationCacheBudget(64 * 1024)
                    }
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                        // LRU residency may have changed; discard the old
                        // working-set indicator and rebuild it after pressure.
                        KreEngine.setCalculationCacheBudget(64 * 1024)
                    }
                }
            }

            override fun onLowMemory() {
                MediaLoader.trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
                KreEngine.clearCalculationCache()
                KreEngine.setCalculationCacheBudget(64 * 1024)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        ctx.applicationContext.registerComponentCallbacks(callbacks)
        onDispose { ctx.applicationContext.unregisterComponentCallbacks(callbacks) }
    }
    val projectStore = remember { ProjectStore(ctx) }
    LaunchedEffect(editor.playing) {
        KreEngine.setCalculationCacheBudget(
            if (MediaWorkers.isConstrainedDevice) 512 * 1024 else 2 * 1024 * 1024
        )
    }
    // Read the layer list inside snapshotFlow so the whole screen does not recompose on every edit.
    LaunchedEffect(editor) {
        snapshotFlow { editor.projectPreviewLayers.map { it.id to it.uri } }
            .distinctUntilChanged()
            .collect { audio.prepare(editor.projectPreviewLayers) }
    }

    // Preview frames are prepared once during media import and read from disk.

    val cloudApi = remember { KineticAuthApi() }
    LaunchedEffect(editor, authToken) {
        snapshotFlow { listOf(editor.projectLayers, editor.duration, editor.compSettings, editor.projectName, editor.beatMarkers) }
            .collectLatest {
                delay(2500)
                withContext(Dispatchers.IO) {
                    val localSave = runCatching { projectStore.save(editor) }
                    if (localSave.isSuccess && authToken.isNotBlank()) {
                        val packageFile = File(ctx.cacheDir, "cloud-${editor.projectId}.kpkg")
                        try {
                            projectStore.exportCloudPackage(editor.projectId, packageFile.outputStream())
                            val upload = cloudApi.uploadCloudProject(authToken, editor.projectId, editor.projectName, packageFile)
                            if (!upload.success) android.util.Log.w("KineticCloud", upload.message ?: "Automatic cloud sync failed.")
                        } catch (error: Exception) {
                            android.util.Log.w("KineticCloud", "Automatic project sync failed", error)
                        } finally {
                            packageFile.delete()
                        }
                    }
                }
            }
    }

    // The comp shrinks when clips are trimmed or deleted; keep the playhead inside it.
    // Build low-resolution preview copies in the background, one at a time. Nothing waits for them.
    val proxyContext = androidx.compose.ui.platform.LocalContext.current
    val videoSources = editor.projectPreviewLayers
        .filter { it.type == com.kinetic.app.model.LayerType.VIDEO }.mapNotNull { it.uri }.distinct()
    LaunchedEffect(videoSources) {
        MediaLoader.trimSavedFrames(proxyContext)
        videoSources.forEach { com.kinetic.app.data.PreviewProxyStore.getOrCreate(proxyContext, android.net.Uri.parse(it)) }
    }
    LaunchedEffect(editor.duration) { if (editor.time > editor.duration) editor.time = editor.duration }
    LaunchedEffect(editor.playing, editor.duration, editor.settings.loop, editor.fps) {
        if (editor.playing) {
            if (editor.time >= editor.duration - 0.01f) editor.time = 0f
            playback.configure(editor.duration, editor.settings.loop, 1f)
            playback.seek(editor.time)
            // Start the sound first and hold the picture until it is actually audible.
            if (audio.start(editor.projectPreviewLayers, editor.time, editor.duration, editor.settings.loop)) {
                var waited = 0
                while (audio.positionSeconds() == null && waited < 1000) { delay(5); waited += 5 }
                audio.positionSeconds()?.let { playback.seek(it) }
            }
            playback.play()
            PreviewDiagnostics.resetSession()

            // Keep the native clock and audio at full precision, but cap Compose
            // playhead publication at 30 Hz. Publishing 60-120 UI states per
            // second needlessly recomposes the editor and timeline on low-RAM
            // phones; video output is scheduled directly from the native clock.
            val uiFps = editor.fps.coerceIn(1, 30)
            var publishedFrame = (editor.time * uiFps).toInt()
            var lastAudioSyncMs = 0L
            var heardMark = -1f
            var heardMarkMs = 0L

            while (editor.playing) {
                delay(16L)
                if (!editor.playing) break
                // Sample frame position and transport time from one clock snapshot.
                val clock = playback.clockSnapshot()
                val elapsedSinceSnapshot = if (clock.playing) {
                    ((System.nanoTime() - clock.monotonicNs).coerceAtLeast(0L) /
                        1_000_000_000.0 * clock.speed).toFloat()
                } else 0f
                val transportTime = ((clock.positionUs / 1_000_000.0).toFloat() + elapsedSinceSnapshot)
                    .coerceIn(0f, editor.duration.coerceAtLeast(0f))
                val nextFrame = (transportTime * uiFps).toInt().coerceIn(0, Int.MAX_VALUE)

                // The playhead only moves forward; after an audio resync it holds until
                // the clock catches up. A large jump back is the loop wrapping.
                if (nextFrame > publishedFrame || publishedFrame - nextFrame > editor.duration * uiFps / 2f) {
                    editor.time = (nextFrame / uiFps.toFloat()).coerceAtMost(editor.duration)
                    publishedFrame = nextFrame
                }

                val now = SystemClock.elapsedRealtime()
                if (now - lastAudioSyncMs >= 33L) {
                    audio.update(editor.projectPreviewLayers)
                    // The picture follows the sound, never the other way round.
                    audio.positionSeconds()?.let { heard ->
                        if (heardMark < 0f || heard < heardMark) {
                            heardMark = heard
                            heardMarkMs = now
                        } else if (now - heardMarkMs >= 500L) {
                            val keepingUp = heard - heardMark >= (now - heardMarkMs) / 1000f * 0.9f
                            val drift = kotlin.math.abs(heard - transportTime)
                            if (keepingUp && drift > 0.08f && drift < editor.duration / 2f && playback.isPlaying()) {
                                playback.seek(heard)
                            }
                            heardMark = heard
                            heardMarkMs = now
                        }
                    }
                    lastAudioSyncMs = now
                }
            }

            val completed = editor.playing && !playback.isPlaying() && !editor.settings.loop
            if (completed) {
                editor.time = editor.duration
                editor.playing = false
            }
            audio.stop()
        } else {
            playback.pause()
            audio.stop()
        }
    }

    fun importUris(uris: List<Uri>, type: LayerType) {
        scope.launch {
            for (u in uris) {
                runCatching { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                // Keep the provider URI as the source. Import only reads metadata;
                // it does not copy the file or pre-render/cache video frames.
                val info = withContext(MediaWorkers.cpuDispatcher) { MediaLoader.probe(ctx, u, type) }
                val name = MediaLoader.displayName(ctx, u)
                // Initialize the embedded audio decoder before the clip becomes
                // visible on the timeline. Clips without an audio stream continue normally.
                if (type == LayerType.VIDEO || type == LayerType.AUDIO) {
                    audio.prepareSource(u.toString())
                }
                editor.addMedia(type, name, u.toString(), info.width, info.height, info.length)
            }
        }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris(it, LayerType.VIDEO) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris(it, LayerType.IMAGE) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris(it, LayerType.AUDIO) }


    BoxWithConstraints(Modifier.fillMaxSize().background(KColors.Bg)) {
        val windowMaxHeight = maxHeight
        val compactHeight = windowMaxHeight < 520.dp
        val maxPreviewHeight = (windowMaxHeight.value * if (compactHeight) 0.30f else 0.48f).coerceAtLeast(100f)
        val adaptivePreviewHeight = previewHeight.coerceIn(100f, maxPreviewHeight)
        Column(Modifier.widthIn(max = 1440.dp).fillMaxSize().align(Alignment.Center)
            .statusBarsPadding().navigationBarsPadding()) {
        TopBar(editor, onMenuHome = { leave() }, onOpenSettings = {
            editor.playing = false; onOpenSettings()
        }, onCompSettings = {
            editor.playing = false; showCompSettings = true
        }, onExport = { editor.playing = false; showExport = true },
            onPrecompose = { if (!editor.precomposeSelected()) Toast.makeText(ctx, "Select a non-pre-comp layer first", Toast.LENGTH_SHORT).show() },
            onDeselect = { editor.select(null) })
        if (showCompSettings) CompSettingsDialog(
            "Composition Settings", "OK", editor.compSettings,
            onConfirm = { editor.applyComp(it); editor.settings.rememberComp(it); showCompSettings = false },
            onDismiss = { showCompSettings = false }
        )

        if (previewExpanded) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
            PreviewStage(editor, previewView, true, Modifier.fillMaxSize()) {
                PreviewCanvas(editor, Modifier.fillMaxSize(), editor.settings.previewQualityIndex, playback = playback)
            }
            PreviewQualityControl(editor, Modifier.align(Alignment.TopStart).padding(8.dp))
                if (editor.settings.showPreviewDiagnostics) {
                    PreviewDiagnosticsBadge(editor.playing, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                }
            }
        } else {
            val visiblePreviewHeight = if (showPropertiesPanel || showToolPanel || showShapePanel || editVectorId != null) minOf(adaptivePreviewHeight, 150f) else adaptivePreviewHeight
            Box(Modifier.fillMaxWidth().height(visiblePreviewHeight.dp)) {
                PreviewStage(editor, previewView, editVectorId == null && !(showToolPanel && dockTool == "Masking"), Modifier.fillMaxSize()) {
                    PreviewCanvas(editor, Modifier.fillMaxSize(), editor.settings.previewQualityIndex, playback = playback)
                    if (showToolPanel && dockTool == "Masking") {
                        MaskEditingOverlay(editor, maskTool, rotoForeground, Modifier.fillMaxSize())
                    }
                    editVectorId?.let { VectorEditOverlay(editor, it, vecState, Modifier.fillMaxSize()) }
                }
                PreviewQualityControl(editor, Modifier.align(Alignment.TopStart).padding(8.dp))
                if (editor.settings.showPreviewDiagnostics) {
                    PreviewDiagnosticsBadge(editor.playing, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                }
                }
            Box(Modifier.fillMaxWidth().height(10.dp).background(KColors.Bg).pointerInput(Unit) {
                detectVerticalDragGestures { change, drag -> change.consume(); previewHeight = (previewHeight + drag / density).coerceIn(100f, maxPreviewHeight) }
            }, contentAlignment = Alignment.Center) {
                Box(Modifier.width(44.dp).height(4.dp).clip(CircleShape).background(KColors.Muted))
            }
        }
        PreviewToolsBar(
            editor,
            previewView,
            isExpanded = previewExpanded,
            onTogglePreview = { previewExpanded = !previewExpanded },
            onPlay = { togglePlayback() },
            onPlayLongPress = { editor.playing = false; showRenderMenu = true }
        )
        if (!previewExpanded) {
            val activeLayer = editor.selected
            Box(Modifier.weight(1f).fillMaxWidth()) {
                TimelinePane(editor, Modifier.fillMaxSize())
            }
            val panelOpen = !compactHeight && (if (activeLayer != null) (editVectorId != null || showPropertiesPanel || showToolPanel) else showShapePanel)
            if (panelOpen) Spacer(Modifier.fillMaxWidth().height((overlayH / density).dp))

        }
        }
        if (!previewExpanded) {
            val activeLayer = editor.selected
            Box(
                Modifier.widthIn(max = 1440.dp).fillMaxSize().align(Alignment.Center).navigationBarsPadding(),
                contentAlignment = Alignment.BottomCenter
            ) {
            Column(Modifier.fillMaxWidth().onSizeChanged { overlayH = it.height }, horizontalAlignment = Alignment.CenterHorizontally) {
            if (activeLayer != null) AlightCutBar(editor, activeLayer, showSplit = !(showToolPanel && dockTool == "Speed"))
            if (activeLayer != null) {
                val vectorId = editVectorId
                if (!compactHeight && vectorId != null) {
                    VectorEditPanel(
                        editor, vectorId, vecState, onClose = { closeVector() },
                        modifier = Modifier.fillMaxWidth().height((windowMaxHeight.value * 0.33f).coerceIn(220f, 290f).dp)
                    )
                } else if (!compactHeight && (showPropertiesPanel || showToolPanel)) {
                    // Every dock tool shares the Properties panel shell and workspace footprint.
                    val adaptivePanelHeight = if (dockTool == "Masking") (windowMaxHeight.value * 0.43f).coerceIn(280f, 390f) else (windowMaxHeight.value * 0.27f).coerceIn(180f, 228f)
                    if (showPropertiesPanel) {
                        EditPanel(editor, activeLayer, panelTab, { panelTab = it }, { showPropertiesPanel = false },
                            onRename = { renameTarget = activeLayer }, onParent = { parentPicker = true },
                            modifier = Modifier.fillMaxWidth().height(adaptivePanelHeight.dp))
                    } else {
                        ToolEditPanel(dockTool, editor, activeLayer,
                            onClose = { showToolPanel = false },
                            onExtractAudio = { editor.extractAudio(activeLayer.id); showToolPanel = false },
                            maskTool = maskTool, onMaskToolChange = { maskTool = it },
                            rotoForeground = rotoForeground, onRotoForegroundChange = { rotoForeground = it },
                            onOpenEffects = { showEffectsScreen = true },
                            onOpenMasking = { editor.playing = false; dockTool = "Masking"; showToolPanel = true },
                            modifier = Modifier.fillMaxWidth().height(adaptivePanelHeight.dp))
                    }
                }
            } else if (showShapePanel && !compactHeight) {
                val adaptivePanelHeight = (windowMaxHeight.value * 0.27f).coerceIn(180f, 228f)
                ShapeLibraryPanel(
                    onClose = { showShapePanel = false },
                    onDraw = {
                        showShapePanel = false
                        editor.playing = false
                        editVectorId = editor.addVectorLayer()
                    },
                    onSelect = { preset ->
                        editor.addShape(preset.name, preset.points)
                        showShapePanel = false
                        showPropertiesPanel = true
                        showToolPanel = false
                        panelTab = 0
                        dockTool = "Properties"
                    },
                    modifier = Modifier.fillMaxWidth().height(adaptivePanelHeight.dp)
                )
            }
            FloatingEditingDock(
                dockTool,
                activeLayer != null,
                activeLayer?.type == LayerType.CAMERA,
                activeLayer?.type == LayerType.TEXT,
                showAddWheel,
                particlesSelected = activeLayer?.type == LayerType.PARTICULAR,
                customItems = customDockItems,
                onCustomize = { customizingDock = true; showLayers = true },
                onReorderCustom = { from, to ->
                    if (from in customDockItems.indices && to in customDockItems.indices) {
                        val reordered = customDockItems.toMutableList()
                        val moved = reordered.removeAt(from)
                        reordered.add(to, moved)
                        saveCustomDock(reordered)
                    }
                },
                onRemoveCustom = { index ->
                    if (index in customDockItems.indices) saveCustomDock(customDockItems.toMutableList().also { it.removeAt(index) })
                },
                onDockBounds = { left, top, width, height -> dockRootStartX = left; dockRootStartY = top; dockRootWidth = width; dockRootHeight = height }
            ) { tool ->
                dockTool = tool
                when (tool) {
                    "Select" -> { editor.select(null); showShapePanel = false; showToolPanel = false }
                    "Particles" -> if (activeLayer?.type == LayerType.PARTICULAR) {
                        showPropertiesPanel = false; showShapePanel = false; showToolPanel = true
                    }
                    "Properties" -> if (activeLayer != null) { showToolPanel = false; showShapePanel = false; panelTab = 0; showPropertiesPanel = true }
                    "Extract audio" -> {
                        if (activeLayer?.type == LayerType.VIDEO) {
                            showPropertiesPanel = false
                            showToolPanel = false
                            showShapePanel = false
                            editor.extractAudio(activeLayer.id)
                        } else Toast.makeText(ctx, "Select a video layer first", Toast.LENGTH_SHORT).show()
                    }
                    "Camera" -> {
                        if (activeLayer?.type == LayerType.CAMERA) {
                            showPropertiesPanel = false
                            showShapePanel = false
                            showToolPanel = true
                        } else {
                            dockTool = "Select"
                            showCameraDialog = true
                        }
                    }
                    "Solid" -> { dockTool = "Select"; editor.addSolid() }
                    "Null" -> { dockTool = "Select"; editor.addNull() }
                    "Adjustment" -> { dockTool = "Select"; editor.addAdjustment() }
                    "Edit", "Animate" -> {
                        showPropertiesPanel = false
                        showShapePanel = false
                        showToolPanel = true
                    }
                    "Masking", "Vector" -> if (activeLayer?.type == LayerType.TEXT) {
                        showPropertiesPanel = false
                        showShapePanel = false
                        editor.playing = false
                        dockTool = "Masking"
                        showToolPanel = true
                    } else {
                        showPropertiesPanel = false
                        showToolPanel = false
                        showShapePanel = false
                        editor.playing = false
                        val current = activeLayer
                        editVectorId = if (current != null && current.isVector) current.id else editor.addVectorLayer()
                        dockTool = "Masking"
                    }
                    "Speed", "Volume", "Effects", "Blending" -> {
                        if (activeLayer != null) {
                            showPropertiesPanel = false
                            showShapePanel = false
                            showToolPanel = true
                            when (tool) {
                                "Speed" -> editor.selectProp(PropId.SPEED)
                                "Volume" -> editor.selectProp(PropId.VOLUME)
                                "Blending" -> editor.selectProp(PropId.OPACITY)
                            }
                        } else Toast.makeText(ctx, "Select a layer first", Toast.LENGTH_SHORT).show()
                    }
                    "Text" -> { dockTool = "Select"; pendingTextTool = "Edit"; editor.addText() }
                    "Shapes" -> {
                        showToolPanel = false
                        showPropertiesPanel = false
                        showShapePanel = activeLayer == null
                    }
                    "Layers" -> showLayers = true
                    "Import" -> openMediaImport()
                    "Open wheel" -> showAddWheel = true
                    "Close wheel" -> showAddWheel = false
                    "Media" -> { showAddWheel = false; openMediaImport() }
                    "Layers" -> { showAddWheel = false; showLayers = true }
                    "3D" -> { showAddWheel = false; show3DMenu = true }
                }
            }
            }
            }
        }

        if (showEffectsScreen) {
            EffectsBrowserScreen(
                layerType = editor.selected?.type,
                onClose = { showEffectsScreen = false },
                onAddEffect = { effectId ->
                    val layer = editor.selected
                    when {
                        layer == null -> {
                            Toast.makeText(ctx, "Select a layer before adding an effect", Toast.LENGTH_SHORT).show()
                        }
                        !EffectCraftNative.available -> {
                            val reason = EffectCraftNative.loadError?.take(96) ?: "unknown linker error"
                            Toast.makeText(ctx, "EffectCraft engine failed: $reason", Toast.LENGTH_LONG).show()
                        }
                        !editor.addEffect(layer.id, effectId) -> {
                            val label = EffectCatalog.find(effectId)?.name ?: effectId
                            Toast.makeText(ctx, "The effects engine could not create $label", Toast.LENGTH_LONG).show()
                        }
                        else -> {
                            EffectPrefs.record(ctx, effectId)
                            showEffectsScreen = false
                            showPropertiesPanel = false
                            showToolPanel = true
                            dockTool = "Effects"
                        }
                    }
                }
            )
        }
    }

    if (showAddWheel) {
        AddWheelDialog(
            onDismiss = { showAddWheel = false },
            onChoose = { choice ->
                when (choice) {
                    "Media" -> { showAddWheel = false; showImport = true }
                    "Layers" -> { showAddWheel = false; showLayers = true }
                    "3D" -> { showAddWheel = false; show3DMenu = true }
                }
            }
        )
    }
    if (show3DMenu) {
        Dialog(
            onDismissRequest = { show3DMenu = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                Modifier.fillMaxSize().clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                ) { show3DMenu = false },
                contentAlignment = Alignment.Center
            ) {
                AnimatedVisibility(visible = true, enter = fadeIn() + scaleIn(initialScale = 0.82f)) {
                    Box(Modifier.size(284.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                            val radius = size.minDimension / 2f
                            for (index in 0 until 6) {
                                drawArc(
                                    color = if (index % 2 == 0) KColors.Row else KColors.Surface,
                                    startAngle = -120f + index * 60f,
                                    sweepAngle = 60f,
                                    useCenter = true
                                )
                            }
                            drawCircle(KColors.Line, radius, center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
                            drawCircle(KColors.Surface, 43.dp.toPx(), center)
                            drawCircle(KColors.Line, 43.dp.toPx(), center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                        }
                        AddLayerWheelButton("Camera", IconKind.CAMERA,
                            Modifier.align(Alignment.CenterStart).offset(x = 25.dp)) {
                            show3DMenu = false
                            showCameraDialog = true
                        }
                        Box(
                            Modifier.size(58.dp).clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color(0xFFE53935))
                                .clickable(onClick = { show3DMenu = false }),
                            contentAlignment = Alignment.Center
                        ) {
                            KIcon(IconKind.CLOSE, KColors.Text, Modifier.size(27.dp))
                        }
                    }
                }
            }
        }
    }
    if (showCameraDialog) {
        CameraSettingsDialog(
            onDismiss = { showCameraDialog = false },
            onCreate = { twoNode, zoom ->
                showCameraDialog = false
                openCameraPanelOnSelect = true
                editor.addCamera(twoNode, zoom)
            }
        )
    }
    if (showImport) {
        MediaImportSheet(
                onDismiss = { showImport = false },
                autoCloseAfterImport = autoCloseMediaImport,
                onImport = { item, trimIn, trimOut ->
                    // Finish media inspection and audio decoder preparation before
                    // the clip is inserted into the timeline.
                    runCatching {
                        ctx.contentResolver.takePersistableUriPermission(
                            item.uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    // Copy provider-owned content into Kinetic's persistent workspace so
                    // cloud project packages always carry the source media with them.
                    val stableUri = withContext(Dispatchers.IO) {
                        MediaLoader.cacheMedia(ctx, item.uri)
                    }
                    val info = withContext(MediaWorkers.cpuDispatcher) {
                        MediaLoader.probe(ctx, stableUri, item.type)
                    }
                    if (item.type == LayerType.VIDEO || item.type == LayerType.AUDIO) {
                        audio.prepareSource(stableUri.toString())
                    }
                    editor.addMediaTrimmed(item.type, item.name, stableUri.toString(),
                        if (info.width > 0) info.width else item.width,
                        if (info.height > 0) info.height else item.height,
                        if (item.type == LayerType.IMAGE) null else item.duration,
                        trimIn, trimOut, importStartTime)
                }
        )
    }
    if (showLayers) {
        Dialog(
            onDismissRequest = { showLayers = false; customizingDock = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                Modifier.fillMaxSize().clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                ) { showLayers = false; customizingDock = false },
                contentAlignment = Alignment.Center
            ) {
                AnimatedVisibility(visible = true, enter = fadeIn() + scaleIn(initialScale = 0.82f)) {
                    Box(Modifier.size(284.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                            val radius = size.minDimension / 2f
                            val colors = listOf(KColors.Row, KColors.Surface, KColors.Row, KColors.Surface, KColors.Row, KColors.Surface)
                            colors.forEachIndexed { index, color ->
                                drawArc(color, -120f + index * 60f, 60f, true)
                            }
                            drawCircle(KColors.Line, radius, center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
                            drawCircle(KColors.Surface, 43.dp.toPx(), center)
                            drawCircle(KColors.Line, 43.dp.toPx(), center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                        }
                        AddLayerWheelButton("Text", IconKind.TEXT, Modifier.align(Alignment.TopCenter).offset(y = 23.dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Text", x, y) }) else null) {
                            if (!customizingDock) { showLayers = false; pendingTextTool = "Edit"; editor.addText() }
                        }
                        AddLayerWheelButton("Solid", IconKind.SOLID, Modifier.align(Alignment.TopEnd).offset(x = (-26).dp, y = 68.dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Solid", x, y) }) else null) {
                            if (!customizingDock) { showLayers = false; editor.addSolid() }
                        }
                        AddLayerWheelButton("Adjustment", IconKind.ADJ, Modifier.align(Alignment.BottomEnd).offset(x = (-26).dp, y = (-68).dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Adjustment", x, y) }) else null) {
                            if (!customizingDock) { showLayers = false; editor.addAdjustment() }
                        }
                        AddLayerWheelButton("Null", IconKind.NULL, Modifier.align(Alignment.BottomCenter).offset(y = (-23).dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Null", x, y) }) else null) {
                            if (!customizingDock) { showLayers = false; editor.addNull() }
                        }
                        AddLayerWheelButton("Shape", IconKind.SHAPES, Modifier.align(Alignment.BottomStart).offset(x = 26.dp, y = (-68).dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Shape", x, y) }) else null) {
                            if (!customizingDock) {
                            showLayers = false
                            showToolPanel = false
                            showPropertiesPanel = false
                            dockTool = "Select"
                            showShapePanel = true
                            }
                        }
                        AddLayerWheelButton("Vector", IconKind.VECTOR, Modifier.align(Alignment.TopStart).offset(x = 26.dp, y = 68.dp), onPin = if (customizingDock) ({ x, y -> pinLayerTypeToDock("Vector", x, y) }) else null) {
                            if (!customizingDock) { showLayers = false; editVectorId = editor.addVectorLayer() }
                        }
                        Box(
                            Modifier.size(58.dp).clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color(0xFFE53935))
                                .clickable(onClick = { showLayers = false; customizingDock = false }),
                            contentAlignment = Alignment.Center
                        ) {
                            KIcon(IconKind.CLOSE, KColors.Text, Modifier.size(27.dp))
                        }
                    }
                }
            }
        }
    }
    if (showExport) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { exportBackTick++ },
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = true, dismissOnClickOutside = false,
                usePlatformDefaultWidth = false, decorFitsSystemWindows = false
            )
        ) { ExportScreen(editor = editor, onClose = { showExport = false }, backTick = exportBackTick) }
    }
}

@Composable
private fun TopBar(
    editor: EditorState,
    onMenuHome: () -> Unit,
    onOpenSettings: () -> Unit,
    onCompSettings: () -> Unit,
    onExport: () -> Unit,
    onPrecompose: () -> Unit,
    onDeselect: () -> Unit
) {
    val comp = editor.compSettings
    if (editor.multiSelected.isNotEmpty()) {
        androidx.activity.compose.BackHandler { editor.selectMany(emptySet()) }
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { editor.selectMany(emptySet()) }) {
                KIcon(IconKind.CLOSE, KColors.Text, Modifier.size(22.dp))
            }
            Text("${editor.multiSelected.size} selected", color = KColors.Text, fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 6.dp))
            IconButton(onClick = { editor.precomposeMany() }) { KIcon(IconKind.LAYERS, KColors.Text, Modifier.size(23.dp)) }
            IconButton(onClick = { editor.duplicateSelected() }) { KIcon(IconKind.DUPLICATE, KColors.Text, Modifier.size(23.dp)) }
            IconButton(onClick = { editor.deleteSelected() }) { KIcon(IconKind.DELETE, KColors.Text, Modifier.size(23.dp)) }
        }
        return
    }
    if (editor.selectedId != null) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDeselect, modifier = Modifier.size(width = 56.dp, height = 56.dp)) {
                KIcon(IconKind.CLOSE, KColors.Text, Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onPrecompose, modifier = Modifier.size(width = 56.dp, height = 56.dp)) {
                KIcon(IconKind.LAYERS, KColors.Text, Modifier.size(23.dp))
            }
            editor.selected?.let { LayerOverflowMenu(editor, it) }
        }
        return
    }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMenuHome) { KIcon(IconKind.HOME, KColors.Text) }
        Text(
            editor.projectName, color = KColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        val shape = RoundedCornerShape(10.dp)
        Row(
            Modifier.clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape)
                .clickable(onClick = onCompSettings).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("${comp.width}\u00D7${comp.height} \u00B7 ${comp.fps}", color = KColors.Text, fontSize = 13.sp)
            KIcon(IconKind.CHEVRON_DOWN, KColors.Muted, Modifier.size(18.dp))
        }
        IconButton(onClick = onExport) { KIcon(IconKind.EXPORT, KColors.Text, Modifier.size(24.dp)) }
        IconButton(onClick = onOpenSettings) { KIcon(IconKind.SETTINGS, KColors.Text) }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FloatingEditingDock(
    active: String,
    hasSelection: Boolean,
    cameraSelected: Boolean,
    textSelected: Boolean,
    wheelOpen: Boolean,
    customItems: List<String>,
    onCustomize: () -> Unit,
    onReorderCustom: (Int, Int) -> Unit,
    onRemoveCustom: (Int) -> Unit,
    onDockBounds: (Float, Float, Float, Float) -> Unit,
    particlesSelected: Boolean = false,
    onSelect: (String) -> Unit
) {
    // Creation shortcuts move into the radial + wheel. Contextual controls for
    // an already-selected layer remain visible in the dock.
    val tools = when {
        !hasSelection -> emptyList()
        textSelected -> listOf(
            "Properties" to IconKind.SLIDERS,
            "Edit" to IconKind.EDIT,
            "Animate" to IconKind.MOTION,
            "Effects" to IconKind.EFFECTS
        )
        particlesSelected -> listOf(
            "Particles" to IconKind.LAYERS,
            "Properties" to IconKind.SLIDERS,
            "Effects" to IconKind.EFFECTS,
            "Blending" to IconKind.BLEND
        )
        cameraSelected -> listOf(
            "Camera" to IconKind.CAMERA,
            "Properties" to IconKind.SLIDERS
        )
        else -> listOf(
            "Properties" to IconKind.SLIDERS,
            "Speed" to IconKind.STOPWATCH,
            "Volume" to IconKind.VOLUME,
            "Effects" to IconKind.EFFECTS,
            "Blending" to IconKind.BLEND,
            "Extract audio" to IconKind.EXTRACT
        )
    }
    val shape = RoundedCornerShape(32.dp)
    val density = LocalDensity.current.density
    var dockOpen by rememberSaveable { mutableStateOf(false) }
    var dockMounted by remember { mutableStateOf(dockOpen) }
    val progress = remember { Animatable(if (dockOpen) 1f else 0f) }
    val dockScope = rememberCoroutineScope()
    LaunchedEffect(dockOpen) { if (!dockOpen) onDockBounds(0f, 0f, 0f, 0f) }
    fun toggleDock() {
        dockOpen = !dockOpen
        val target = if (dockOpen) 1f else 0f
        dockScope.launch {
            if (dockOpen) dockMounted = true
            progress.animateTo(target, spring(dampingRatio = 0.56f, stiffness = 340f))
            if (!dockOpen) dockMounted = false
        }
    }
    LaunchedEffect(hasSelection) { if (hasSelection != dockOpen) toggleDock() }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().height(64.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
        if (dockMounted) {
        Row(
            Modifier.fillMaxWidth().height(64.dp)
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    translationX = (1f - p) * size.width
                    alpha = p
                }
                .onGloballyPositioned { coordinates ->
                    onDockBounds(coordinates.positionOnScreen().x, coordinates.positionOnScreen().y, coordinates.size.width.toFloat(), coordinates.size.height.toFloat())
                }
                .clip(shape)
                .background(KColors.Row)
                .border(1.dp, KColors.Line, shape)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (tools.isNotEmpty()) {
                Row(
                    Modifier.weight(1f).fillMaxHeight()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tools.forEach { (label, icon) ->
                        val selected = active == label
                        Column(
                            Modifier.padding(horizontal = 6.dp).width(50.dp).height(38.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) KColors.Accent else Color.Transparent)
                                .clickable { onSelect(label) }
                                .padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            val itemColor = if (selected) Color.White
                                else if (label == "Extract audio") Color(0xFF438BFF)
                                else KColors.Muted
                            KIcon(icon, itemColor, Modifier.size(20.dp))
                            Text(
                                label,
                                color = itemColor,
                                fontSize = 8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Box(
                    Modifier.padding(horizontal = 7.dp)
                        .width(1.dp).height(34.dp)
                        .background(KColors.Line)
                )
            } else {
                Row(
                    Modifier.weight(1f).fillMaxHeight()
                        .combinedClickable(onClick = {}, onLongClick = onCustomize)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (customItems.isEmpty()) {
                        Text("click and hold to customize the dock", color = KColors.Muted,
                            fontSize = 10.sp, maxLines = 1,
                            modifier = Modifier.animateContentSize())
                    } else {
                        val customIcons = mapOf(
                            "Text" to IconKind.TEXT, "Solid" to IconKind.SOLID,
                            "Adjustment" to IconKind.ADJ, "Null" to IconKind.NULL,
                            "Shape" to IconKind.SHAPES, "Vector" to IconKind.VECTOR
                        )
                        customItems.forEachIndexed { index, label ->
                            key(label) {
                            var dragX by remember(label) { mutableFloatStateOf(0f) }
                            var dragY by remember(label) { mutableFloatStateOf(0f) }
                            var dragging by remember(label) { mutableStateOf(false) }
                            var appeared by remember(label) { mutableStateOf(false) }
                            LaunchedEffect(Unit) { appeared = true }
                            var holdingToDelete by remember(label) { mutableStateOf(false) }
                            val itemShift = remember(label) { Animatable(0f) }
                            var previousIndex by remember(label) { mutableIntStateOf(index) }
                            LaunchedEffect(index) {
                                if (previousIndex != index) {
                                    val oldIndex = previousIndex
                                    previousIndex = index
                                    // The stable key(label) keeps this Animatable attached to
                                    // the same shortcut as its index changes. Start at the old
                                    // slot and spring into the new slot; do not reset it from a
                                    // cancellation finally block during rapid consecutive moves.
                                    itemShift.snapTo((oldIndex - index) * 62.dp.value * density)
                                    itemShift.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 380f))
                                }
                            }
                            val scale by animateFloatAsState(if (dragging || holdingToDelete) 1.18f else if (!appeared) 0.72f else 1f, spring(dampingRatio = 0.58f, stiffness = 420f), label = "dockItemScale")
                            val elevation by animateFloatAsState(if (dragging || holdingToDelete) 9f else 0f, spring(stiffness = 420f), label = "dockItemElevation")
                            val iconColor by animateColorAsState(if (holdingToDelete) Color(0xFFFF5555) else KColors.Muted, tween(180), label = "dockItemDeleteColor")
                            Column(
                                Modifier.width(62.dp).fillMaxHeight()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = dragX + itemShift.value
                                        translationY = dragY
                                        shadowElevation = elevation
                                        alpha = if (dragging) 0.92f else if (!appeared) 0.6f else 1f
                                    }
                                    .pointerInput(label, customItems) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            val startedAt = SystemClock.uptimeMillis()
                                            var moved = false
                                            var removed = false
                                            var totalDragX = 0f
                                            try {
                                                dragX = 0f
                                                dragY = 0f
                                                dragging = false
                                                holdingToDelete = false
                                                while (true) {
                                                    val event = withTimeoutOrNull(60L) { awaitPointerEvent() }
                                                    val heldFor = SystemClock.uptimeMillis() - startedAt
                                                    if (event == null) {
                                                        if (!moved && heldFor >= 500L) holdingToDelete = true
                                                        if (!moved && heldFor >= 1000L) {
                                                            onRemoveCustom(index)
                                                            removed = true
                                                            break
                                                        }
                                                        continue
                                                    }
                                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                    val delta = change.positionChange()
                                                    if (delta != Offset.Zero) {
                                                        moved = true
                                                        dragging = true
                                                        totalDragX += delta.x
                                                        dragX = totalDragX
                                                        dragY += delta.y
                                                        change.consume()
                                                    }
                                                    if (!moved && heldFor >= 500L) holdingToDelete = true
                                                    if (!moved && heldFor >= 1000L) {
                                                        onRemoveCustom(index)
                                                        removed = true
                                                        break
                                                    }
                                                    if (!change.pressed) break
                                                }
                                                if (moved && !removed) {
                                                    val step = 62.dp.toPx()
                                                    val steps = (totalDragX / step).toInt()
                                                    val target = (index + steps).coerceIn(0, customItems.lastIndex)
                                                    if (target != index) onReorderCustom(index, target)
                                                }
                                            } finally {
                                                // Gesture cancellation (for example, the wheel opening or
                                                // item removal) must always return the shortcut to rest.
                                                dragX = 0f
                                                dragY = 0f
                                                dragging = false
                                                holdingToDelete = false
                                            }
                                        }
                                    }
                                    .clickable { onSelect(if (label == "Shape") "Shapes" else label) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                KIcon(customIcons[label] ?: IconKind.GRID, iconColor, Modifier.size(21.dp))
                                Text(label, color = KColors.Muted, fontSize = 8.sp, maxLines = 1)
                            }
                            }
                        }
                    }
                }
            }
        }
        }
        }
        Box(
            Modifier.padding(start = 8.dp)
                .graphicsLayer { rotationZ = progress.value * 360f }
                .size(48.dp).clip(CircleShape)
                .background(KColors.Fab)
                .border(1.dp, KColors.Line, CircleShape)
                .combinedClickable(
                    onClick = { toggleDock() },
                    onLongClick = { onSelect(if (wheelOpen) "Close wheel" else "Open wheel") }
                ),
            contentAlignment = Alignment.Center
        ) {
            KIcon(IconKind.PLUS, KColors.Text, Modifier.size(23.dp))
        }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun AddLayerWheelButton(
    label: String,
    icon: IconKind,
    modifier: Modifier = Modifier,
    onPin: ((Float, Float) -> Unit)? = null,
    onClick: () -> Unit
) {
    var dragging by remember(label, onPin) { mutableStateOf(false) }
    var dragOffset by remember(label, onPin) { mutableStateOf(Offset.Zero) }
    var rootLeft by remember(label, onPin) { mutableFloatStateOf(0f) }
    var itemTop by remember(label, onPin) { mutableFloatStateOf(0f) }
    var itemWidth by remember(label, onPin) { mutableFloatStateOf(0f) }
    var itemHeight by remember(label, onPin) { mutableFloatStateOf(0f) }
    val scale by animateFloatAsState(if (dragging) 1.22f else 1f, spring(dampingRatio = 0.52f, stiffness = 360f), label = "wheelItemScale")
    val lift by animateFloatAsState(if (dragging) 10f else 0f, spring(dampingRatio = 0.62f, stiffness = 360f), label = "wheelItemLift")
    var dragModifier: Modifier = Modifier
    if (onPin != null) {
        dragModifier = Modifier.onGloballyPositioned {
            rootLeft = it.positionOnScreen().x
            itemTop = it.positionOnScreen().y
            itemWidth = it.size.width.toFloat()
            itemHeight = it.size.height.toFloat()
        }.pointerInput(label, onPin) {
            detectDragGesturesAfterLongPress(
                onDragStart = { dragging = true; dragOffset = Offset.Zero },
                onDragEnd = {
                    if (dragging && dragOffset.getDistance() > 70.dp.toPx()) onPin(rootLeft + itemWidth / 2f + dragOffset.x, itemTop + itemHeight / 2f + dragOffset.y)
                    dragging = false
                    dragOffset = Offset.Zero
                },
                onDragCancel = { dragging = false; dragOffset = Offset.Zero },
                onDrag = { change, amount -> change.consume(); dragOffset += amount }
            )
        }
    }
    Column(modifier.size(width = 76.dp, height = 58.dp).then(dragModifier)
        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = dragOffset.x; translationY = dragOffset.y - lift; shadowElevation = if (dragging) 14f else 0f }
        .clip(CircleShape).clickable(enabled = !dragging, onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        KIcon(icon, KColors.Text, Modifier.size(25.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = KColors.Text, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}
@Composable
private fun AddWheelDialog(
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize().clickable(
                indication = null,
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            ) { onDismiss() }
        ) {
            // Compact menu sits directly above the dock control and stays on-screen.
            AnimatedVisibility(
                visible = entered,
                enter = fadeIn() + scaleIn(initialScale = 0.88f),
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 24.dp)
            ) {
                Column(
                    modifier = Modifier.width(216.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AddWheelSectorItem("Media", IconKind.VIDEO) { onChoose("Media") }
                        AddWheelSectorItem("Layers", IconKind.NEW_LAYER) { onChoose("Layers") }
                        AddWheelSectorItem("3D", IconKind.CUBE) { onChoose("3D") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.align(Alignment.End).size(62.dp).clip(CircleShape)
                            .background(Color(0xFFE53935))
                            .border(1.dp, KColors.Line, CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        KIcon(IconKind.CLOSE, Color.White, Modifier.size(29.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AddWheelSectorItem(
    label: String,
    icon: IconKind,
    onClick: () -> Unit
) {
    Column(
        Modifier.size(width = 64.dp, height = 66.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(KColors.Surface)
            .border(1.dp, KColors.Line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KIcon(icon, KColors.Text, Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = KColors.Text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ToolEditPanel(
    tool: String,
    editor: EditorState,
    layer: Layer,
    onClose: () -> Unit,
    onExtractAudio: () -> Unit,
    maskTool: String,
    onMaskToolChange: (String) -> Unit,
    rotoForeground: Boolean,
    onRotoForegroundChange: (Boolean) -> Unit,
    onOpenEffects: () -> Unit,
    onOpenMasking: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayTime = rememberEditorDisplayTime(editor)
    var showGraph by remember(tool, layer.id) { mutableStateOf(false) }
    val isTextTool = tool == "Edit" || tool == "Animate"
    var textTab by remember(layer.id) { mutableStateOf(if (tool == "Animate") "Animator" else "Text") }
    androidx.compose.runtime.LaunchedEffect(tool) { if (tool == "Animate") textTab = "Animator" else if (tool == "Edit") textTab = "Text" }
    val animatedProp = when (tool) {
        "Speed" -> PropId.SPEED
        "Volume" -> PropId.VOLUME
        "Blending" -> PropId.OPACITY
        "Camera" -> editor.selectedProp
        "Particles" -> editor.selectedProp?.takeIf { it.isParticleProp } ?: PropId.PARTICLE_RATE
        "Edit", "Animate" -> editor.selectedProp?.takeIf { it.isTextProp }
        else -> null
    }
    val selectedEffect = layer.effectStack.firstOrNull { it.id == editor.selectedEffectId }
    val selectedEffectParameter = editor.selectedEffectParameter?.takeIf { selectedEffect != null }
    val selectedEffectKeys = selectedEffectParameter?.let { selectedEffect?.parameterKeys?.get(it).orEmpty() }.orEmpty()
    val hasEffectKey = selectedEffectKeys.any { kotlin.math.abs(it.t - displayTime) <= editor.frame / 2f }
    val hasAnimatedKey = animatedProp?.let { id -> layer.p(id).keys.any { kotlin.math.abs(it.t - displayTime) <= editor.frame / 2f } } == true
    val panelShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    Column(modifier.clip(panelShape).background(KColors.Surface).border(1.dp, KColors.Line, panelShape)) {
        Row(Modifier.fillMaxWidth().height(38.dp).padding(start = 13.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isTextTool) {
                Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    listOf("Text", "Style", "Layout", "Animator").forEach { t ->
                        Box(Modifier.weight(1f).fillMaxHeight().clickable { textTab = t; showGraph = false }, contentAlignment = Alignment.Center) {
                            Text(t, fontSize = 12.sp, fontWeight = if (textTab == t) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (textTab == t) KColors.Accent else KColors.Muted)
                            if (textTab == t) Box(Modifier.align(Alignment.BottomCenter).width(24.dp).height(2.dp).background(KColors.Accent))
                        }
                    }
                }
            } else Text("${layer.name}  ·  $tool", color = KColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(Modifier.size(32.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                KIcon(IconKind.CLOSE, KColors.Muted, Modifier.size(16.dp))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.width(44.dp).fillMaxHeight().background(KColors.Bg).padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                RailAction(IconKind.SLIDERS, !showGraph, enabled = true) {
                    showGraph = false
                    animatedProp?.let { editor.selectProp(it) }
                }
                if (tool == "Effects") {
                    RailAction(IconKind.GRAPH, showGraph, enabled = selectedEffectParameter != null) {
                        showGraph = true
                    }
                    Box(Modifier.padding(vertical = 5.dp).width(24.dp).height(1.dp).background(KColors.Line))
                    RailAction(if (hasEffectKey) IconKind.DIAMOND_FILLED else IconKind.DIAMOND,
                        hasEffectKey, enabled = selectedEffect != null && selectedEffectParameter != null) {
                        val effectId = selectedEffect?.id
                        val parameter = selectedEffectParameter
                        if (effectId != null && parameter != null) {
                            editor.toggleEffectParameterKey(layer.id, effectId, parameter)
                            val updatedKeys = editor.layers.firstOrNull { it.id == layer.id }
                                ?.effectStack?.firstOrNull { it.id == effectId }
                                ?.parameterKeys?.get(parameter).orEmpty()
                            val keyIndex = updatedKeys.indexOfFirst {
                                kotlin.math.abs(it.t - editor.time) <= editor.frame / 2f
                            }
                            editor.selectEffectKey(keyIndex)
                        }
                    }
                } else if (animatedProp != null) {
                    RailAction(IconKind.GRAPH, showGraph) {
                        editor.selectProp(animatedProp)
                        showGraph = !showGraph
                    }
                    Box(Modifier.padding(vertical = 5.dp).width(24.dp).height(1.dp).background(KColors.Line))
                    RailAction(if (hasAnimatedKey) IconKind.DIAMOND_FILLED else IconKind.DIAMOND, hasAnimatedKey, enabled = true) {
                        editor.selectProp(animatedProp)
                        editor.toggleKeyAtTime(layer.id, animatedProp)
                    }
                }
                if (tool == "Effects" || showGraph) {
                    Spacer(Modifier.weight(1f))
                    if (showGraph) GraphRailMenu(editor) else EffectRailMenu(editor, layer)
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (showGraph) {
                    if (tool == "Effects") EffectGraphPanel(editor, layer, Modifier.fillMaxSize())
                    else GraphPanel(editor, layer)
                } else {
                    ToolPanelControls(tool, editor, layer, displayTime, onExtractAudio, maskTool,
                        onMaskToolChange, rotoForeground, onRotoForegroundChange, onOpenEffects, onOpenMasking, textTab)
                }
            }
        }
    }
}

@Composable
private fun ToolPanelControls(tool: String, editor: EditorState, layer: Layer, displayTime: Float, onExtractAudio: () -> Unit, maskTool: String, onMaskToolChange: (String) -> Unit, rotoForeground: Boolean, onRotoForegroundChange: (Boolean) -> Unit, onOpenEffects: () -> Unit, onOpenMasking: () -> Unit, textTab: String) {
    var speedGestureOpen by remember(layer.id) { mutableStateOf(false) }
    val textTool = tool == "Edit" || tool == "Animate"
    Column(
        Modifier.entrance(tool).fillMaxSize().background(KColors.Surface).then(
            if (tool == "Speed" || tool == "Blending") Modifier.verticalScroll(rememberScrollState()) else Modifier
        ).then(
            if (tool == "Effects" || textTool) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ),
        verticalArrangement = if (tool == "Effects" || textTool) Arrangement.spacedBy(0.dp)
            else Arrangement.spacedBy(5.dp)
    ) {
        when (tool) {
            "Particles" -> ParticlePanel(editor, layer)
            "Speed" -> {
                val speed = layer.p(PropId.SPEED).valueAt(displayTime)
                PropertyLine("Speed", editor, layer, listOf(PropId.SPEED))
                ChoiceFloatUnitRow(listOf("0.25×" to .25f, "0.5×" to .5f, "1×" to 1f, "2×" to 2f, "4×" to 4f),
                    speed) { editor.beginEdit(); editor.setPropValue(layer.id, PropId.SPEED, it) }
                // One compact row, so it's on screen without scrolling.
                if (layer.type == LayerType.VIDEO) {
                    SmoothSlowMoRow(editor, layer)
                    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Reverse", color = KColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Switch(
                            checked = layer.reverse,
                            onCheckedChange = { enabled ->
                                editor.beginEdit()
                                editor.updateLayer(layer.id) { it.copy(reverse = enabled) }
                            }
                        )
                    }
                }
            }
            "Volume" -> {
                PropertyLine("Volume", editor, layer, listOf(PropId.VOLUME))
                Text("Audio level for this layer.", color = KColors.Muted, fontSize = 9.sp)
                ChoiceFloatUnitRow(listOf("0%" to 0f, "25%" to .25f, "50%" to .5f, "100%" to 1f, "150%" to 1.5f, "200%" to 2f),
                    layer.p(PropId.VOLUME).valueAt(displayTime)) { editor.beginEdit(); editor.setPropValue(layer.id, PropId.VOLUME, it) }
            }
            "Blending" -> {
                PropertyLine("Opacity", editor, layer, listOf(PropId.OPACITY))
                ChoiceFloatUnitRow(listOf("0%" to 0f, "25%" to 25f, "50%" to 50f, "75%" to 75f, "100%" to 100f),
                    layer.p(PropId.OPACITY).valueAt(displayTime)) { editor.beginEdit(); editor.setPropValue(layer.id, PropId.OPACITY, it) }
                BlendCategories.forEach { (category, modes) ->
                    val usable = modes.filter { blendSupported(it) }
                    if (usable.isNotEmpty()) {
                        Text(category, color = KColors.Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp))
                        usable.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { mode ->
                                    val on = layer.blendMode == mode
                                    Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(9.dp))
                                        .background(if (on) KColors.Accent else KColors.Row)
                                        .clickable { editor.beginEdit(); editor.updateLayer(layer.id) { it.copy(blendMode = mode) } },
                                        contentAlignment = Alignment.Center) {
                                        Text(mode, color = if (on) Color.White else KColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
            "Masking" -> {
                MaskingPanel(editor, layer, maskTool, onMaskToolChange, rotoForeground, onRotoForegroundChange)
            }
            "Effects" -> {
                EffectControlsPanel(editor, layer, onOpenEffects)
            }
            "Camera" -> CameraControls(editor, layer)
            "Edit", "Animate" -> TextEditorPanel(editor, layer, textTab, onOpenMasking)
        }
    }
}

@Composable
private fun ChoiceFloatUnitRow(choices: List<Pair<String, Float>>, value: Float, onSelect: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        choices.forEach { (label, choice) ->
            val selected = kotlin.math.abs(value - choice) < .01f
            Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(6.dp))
                .background(if (selected) KColors.Accent else KColors.Row)
                .clickable { onSelect(choice) }, contentAlignment = Alignment.Center) {
                Text(label, color = if (selected) Color.White else KColors.Text, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ChoiceStringUnitRow(choices: List<Pair<String, String>>, value: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        choices.forEach { (label, choice) ->
            val selected = value == choice
            Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(6.dp))
                .background(if (selected) KColors.Accent else KColors.Row)
                .clickable { onSelect(choice) }, contentAlignment = Alignment.Center) {
                Text(label, color = if (selected) Color.White else KColors.Text, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun UnitAction(label: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(32.dp).clip(RoundedCornerShape(6.dp))
        .background(if (selected) KColors.Accent else KColors.Row)
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart) {
        Text(label, color = if (enabled) (if (selected) Color.White else KColors.Text) else KColors.Dim,
            fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ResizeHandle(density: Float, onHeight: (Float) -> Unit) {
    var current by remember { mutableFloatStateOf(210f) }
    Box(Modifier.fillMaxWidth().height(9.dp).background(KColors.Bg).pointerInput(Unit) {
        detectVerticalDragGestures { change, drag -> change.consume(); current = (current - drag / density).coerceIn(130f, 360f); onHeight(current) }
    }, contentAlignment = Alignment.Center) {
        Box(Modifier.width(42.dp).height(4.dp).clip(CircleShape).background(KColors.Muted))
    }
}

@Composable
private fun rememberEditorDisplayTime(editor: EditorState): Float {
    val displayed = remember(editor) { mutableFloatStateOf(0f) }
    LaunchedEffect(editor, editor.playing) {
        displayed.floatValue = editor.time
        // Freeze secondary property/control UI while playing. The preview has
        // its own draw-phase clock; these controls catch up immediately on pause.
        if (!editor.playing) {
            snapshotFlow { editor.time }.collect { displayed.floatValue = it }
        }
    }
    return displayed.floatValue
}

@Composable
private fun AlightCutBar(editor: EditorState, layer: Layer, showSplit: Boolean = true) {
    val speedMode = !showSplit
    val displayTime = rememberEditorDisplayTime(editor)
    val beforeLayer = displayTime < layer.start - editor.frame
    val afterLayer = displayTime > layer.end + editor.frame
    val inside = !beforeLayer && !afterLayer
    Row(
        Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Duplicate and Delete stay at the outside edges; timing actions stay grouped.
        CutAction("Duplicate", IconKind.DUPLICATE, Modifier.weight(1f)) { editor.duplicate(layer.id) }
        if (inside) {
            CutAction("Trim start", IconKind.TRIM_START, Modifier.weight(1f)) {
                if (speedMode) editor.fitSpeedToPlayhead(layer.id, fromStart = true)
                else editor.trimLeft(layer.id, editor.time - layer.start)
            }
            if (showSplit) CutAction("Split", IconKind.SPLIT, Modifier.weight(1f)) { editor.splitSelected() }
            CutAction("Trim end", IconKind.TRIM_END, Modifier.weight(1f)) {
                if (speedMode) editor.fitSpeedToPlayhead(layer.id, fromStart = false)
                else editor.moveLayerEndToPlayhead(layer.id)
            }
        } else {
            // Tap aligns the edge nearest the playhead. Holding aligns the opposite edge.
            CutAction(
                "Bring to playhead",
                if (beforeLayer) IconKind.BRING_TO_PLAYHEAD_LEFT else IconKind.BRING_TO_PLAYHEAD,
                Modifier.weight(1f),
                onLongClick = { editor.bringLayerToPlayhead(layer.id, alignEnd = !afterLayer) }
            ) { editor.bringLayerToPlayhead(layer.id, alignEnd = afterLayer) }
            CutAction("Extend to playhead", if (beforeLayer) IconKind.EXTEND_TO_PLAYHEAD_LEFT else IconKind.EXTEND_TO_PLAYHEAD, Modifier.weight(1f)) {
                if (speedMode) editor.fitSpeedToPlayhead(layer.id, fromStart = beforeLayer)
                else editor.extendLayerToPlayhead(layer.id)
            }
        }
        CutAction("Delete", IconKind.DELETE, Modifier.weight(1f)) { editor.deleteLayer(layer.id) }
    }
}

@Composable
private fun CutAction(
    label: String,
    icon: IconKind,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Box(
        modifier.height(36.72.dp).clip(RoundedCornerShape(8.dp))
            .background(KColors.Row)
            .pointerInput(onClick, onLongClick) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { (onLongClick ?: onClick).invoke() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        KIcon(icon, KColors.Text, Modifier.size(17.dp))
    }
}

@Composable
private fun AlightDock(active: String, onSelect: (String) -> Unit) {
    val tools = listOf(
        "Properties" to IconKind.SLIDERS, "Speed" to IconKind.STOPWATCH,
        "Volume" to IconKind.VOLUME, "Extract audio" to IconKind.EXTRACT,
        "Effects" to IconKind.EFFECTS,
        "Blending & opacity" to IconKind.BLEND
    )
    Row(Modifier.fillMaxWidth().height(58.dp).background(KColors.Surface).horizontalScroll(rememberScrollState()).padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        tools.forEach { (label, icon) ->
            Column(Modifier.width(64.dp).fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable { onSelect(label) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                KIcon(icon, if (active == label) KColors.Accent else KColors.Muted, Modifier.size(17.dp))
                Text(label, color = if (active == label) KColors.Accent else KColors.Muted, fontSize = 7.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PreviewToolsBar(
    editor: EditorState,
    previewView: PreviewView,
    isExpanded: Boolean,
    onTogglePreview: () -> Unit,
    onPlay: () -> Unit,
    onPlayLongPress: () -> Unit = {}
) {
    // Skip navigation searches the complete set of useful timeline targets.
    // A selected layer contributes its keys and edges, but never hides beat markers
    // or the composition boundaries.
    val selectedLayer = editor.selected
    val selectedKeyframes = selectedLayer?.let { layer ->
        layer.props.flatMap { (id, prop) -> prop.keys.map { id to it } }
    }.orEmpty().sortedBy { it.second.t }
    val selectedEffectKeyTimes = selectedLayer?.effectStack
        ?.flatMap { effect -> effect.parameterKeys.values.flatten().map { it.t } }
        .orEmpty()
    val tolerance = editor.frame / 2f
    val navigationTargets = buildList {
        add(0f)
        add(editor.duration)
        selectedLayer?.let { add(it.start); add(it.end) }
        addAll(selectedKeyframes.map { it.second.t })
        addAll(selectedEffectKeyTimes)
        addAll(editor.beatMarkers)
    }.filter { it.isFinite() && it >= 0f && it <= editor.duration }
        .distinct().sorted()
    val previousTarget = navigationTargets.lastOrNull { it < editor.time - tolerance }
    val nextTarget = navigationTargets.firstOrNull { it > editor.time + tolerance }
    val canSkipPrevious = previousTarget != null
    val canSkipNext = nextTarget != null
    val canStepBack = editor.time > tolerance
    val canStepForward = editor.time < editor.duration - tolerance

    BoxWithConstraints(Modifier.fillMaxWidth().height(42.dp)) {
        val side = if (maxWidth < 420.dp) 30.dp else 34.dp
        val compWidth = ((maxWidth - side * 5) / 2 - side - 8.dp).coerceIn(36.dp, 120.dp)
        Row(
            Modifier.align(Alignment.CenterStart).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            PreviewViewMenu(editor, previewView, side)
            PreviewTool(IconKind.UNDO, editor.canUndo, size = side) { editor.undo() }
            PreviewTool(IconKind.REDO, editor.canRedo, size = side) { editor.redo() }
        }
        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            PreviewTool(IconKind.SKIP_START, canSkipPrevious, size = side) {
                editor.playing = false
                val target = previousTarget ?: return@PreviewTool
                // Navigation changes only the playhead. Keep the user's active property
                // and selected key untouched while snapping to the nearest timeline target.
                editor.seek(target)
            }
            PreviewTool(IconKind.FRAME_BACK, canStepBack, size = side) {
                editor.playing = false
                editor.seek((editor.time - editor.frame).coerceAtLeast(0f))
            }
            PreviewTool(if (editor.playing) IconKind.PAUSE else IconKind.PLAY, onLongClick = onPlayLongPress, size = side, onClick = onPlay)
            PreviewTool(IconKind.FRAME_FORWARD, canStepForward, size = side) {
                editor.playing = false
                editor.seek((editor.time + editor.frame).coerceAtMost(editor.duration))
            }
            PreviewTool(IconKind.SKIP_END, canSkipNext, size = side) {
                editor.playing = false
                val target = nextTarget ?: return@PreviewTool
                // Navigation changes only the playhead. Keep the user's active property
                // and selected key untouched while snapping to the nearest timeline target.
                editor.seek(target)
            }
        }
        Row(
            Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CompDropdown(editor, compWidth)
            PreviewTool(if (isExpanded) IconKind.FIT else IconKind.FULLSCREEN, size = side, onClick = onTogglePreview)
        }
    }
}

@Composable
private fun PreviewDiagnosticsBadge(playing: Boolean, modifier: Modifier = Modifier) {
    var snapshot by remember { mutableStateOf(PreviewDiagnostics.snapshot()) }
    LaunchedEffect(playing) {
        if (!playing) {
            snapshot = PreviewDiagnostics.snapshot()
            return@LaunchedEffect
        }
        while (true) {
            snapshot = PreviewDiagnostics.snapshot()
            delay(500)
        }
    }
    if (playing) {
        val previewLabel = when {
            snapshot.surfaceActive -> {
                "SURFACE ${snapshot.surfaceFps.toInt()}fps · GL ${"%.1f".format(snapshot.glFrameMs)}ms"
            }
            snapshot.cpuDrawFps > 0f -> {
                "CPU ${snapshot.cpuDrawFps.toInt()}fps · draw ${"%.1f".format(snapshot.cpuDrawMs)}ms · dec ${"%.1f".format(snapshot.cpuDecodeMs)}ms · RAM ${snapshot.cpuRamHitPercent}%"
            }
            snapshot.glFps > 0f -> {
                "GL ${snapshot.glFps.toInt()}fps · frame ${"%.1f".format(snapshot.glFrameMs)}ms · upload ${"%.1f".format(snapshot.gpuTextureUploadMs)}ms"
            }
            else -> "Preview starting"
        }
        Text(
            "$previewLabel · tex ${"%.1f".format(snapshot.gpuTextureCacheMb)}MB · RAM ${"%.1f".format(snapshot.ramFrameCacheMb)}MB · dropped ${snapshot.droppedVideoFrames}",
            modifier = modifier.clip(RoundedCornerShape(7.dp))
                .background(KColors.Row.copy(alpha = 0.92f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            color = KColors.Muted,
            fontSize = 9.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun PreviewQualityControl(editor: EditorState, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier.size(54.dp, 30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(KColors.Row.copy(alpha = 0.92f))
                .border(1.dp, KColors.Line, RoundedCornerShape(8.dp))
                .clickable { expanded = true },
            contentAlignment = Alignment.Center
        ) {
            Text(
                AppSettings.PREVIEW_QUALITIES[editor.settings.previewQualityIndex].uppercase(),
                color = KColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold
            )
        }
        kmenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppSettings.PREVIEW_QUALITIES.forEachIndexed { index, label ->
                kitem(
                    text = { Text(label, color = if (index == editor.settings.previewQualityIndex) KColors.Accent else KColors.Text) },
                    onClick = { expanded = false; editor.settings.updatePreviewQuality(index) }
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun PreviewTool(icon: IconKind, enabled: Boolean = true, onLongClick: (() -> Unit)? = null, size: androidx.compose.ui.unit.Dp = 34.dp, onClick: () -> Unit) {
    Box(Modifier.size(size, 34.dp).alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(10.dp)).combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick), contentAlignment = Alignment.Center) {
        KIcon(icon, KColors.Text, Modifier.size(20.dp))
    }
}

@Composable
private fun EditPanel(
    editor: EditorState, layer: Layer, tab: Int, onTab: (Int) -> Unit, onCollapse: () -> Unit,
    onRename: () -> Unit, onParent: () -> Unit, modifier: Modifier = Modifier
) {
    val displayTime = rememberEditorDisplayTime(editor)
    var menu by remember { mutableStateOf(false) }
    val activeProp = editor.selectedProp
    val hasLayerKeys = layer.props.values.any { it.keys.isNotEmpty() }
    val hasKey = activeProp?.let { prop ->
        layer.p(prop).keys.any { kotlin.math.abs(it.t - editor.time) <= editor.frame / 2f }
    } == true
    val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    Column(modifier.clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape)) {
        Row(Modifier.fillMaxWidth().height(38.dp).padding(start = 13.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(layer.name, color = KColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    KIcon(IconKind.MORE, KColors.Muted, Modifier.size(18.dp))
                }
                kmenu(expanded = menu, onDismissRequest = { menu = false }) {
                    kitem(text = { Text(if (layer.type == LayerType.TEXT) "Edit text" else "Rename", color = KColors.Text) },
                        onClick = { menu = false; onRename() })
                    kitem(text = { Text("Duplicate", color = KColors.Text) },
                        onClick = { menu = false; editor.duplicate(layer.id) })
                    if (displayTime > layer.start + editor.frame && displayTime < layer.end - editor.frame) {
                        kitem(text = { Text("Split at playhead", color = KColors.Text) },
                            onClick = { menu = false; editor.splitSelected() })
                    }
                    kitem(text = { Text("Parent", color = KColors.Text) },
                        onClick = { menu = false; onParent() })
                    kitem(text = { Text("Delete", color = KColors.Danger) },
                        onClick = { menu = false; editor.deleteLayer(layer.id) })
                }
            }
            Box(Modifier.size(32.dp).clickable(onClick = onCollapse), contentAlignment = Alignment.Center) {
                KIcon(IconKind.CLOSE, KColors.Muted, Modifier.size(16.dp))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.width(44.dp).fillMaxHeight().background(KColors.Bg)
                .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RailAction(IconKind.SLIDERS, tab == 0) { onTab(0) }
                if (hasLayerKeys) RailAction(IconKind.GRAPH, tab == 1) { onTab(1) }
                Box(Modifier.padding(vertical = 5.dp).width(24.dp).height(1.dp).background(KColors.Line))
                RailAction(if (hasKey) IconKind.DIAMOND_FILLED else IconKind.DIAMOND, hasKey, enabled = activeProp != null) {
                    activeProp?.let { editor.toggleKeyAtTime(layer.id, it) }
                }
                if (tab != 0 && hasLayerKeys) {
                    Spacer(Modifier.weight(1f))
                    GraphRailMenu(editor)
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (tab == 0 || !hasLayerKeys) PropertiesList(editor, layer, onParent) else GraphPanel(editor, layer)
            }
        }
    }
}

@Composable
private fun RailAction(icon: IconKind, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.padding(vertical = 2.dp).size(30.dp).alpha(if (enabled) 1f else 0.32f)
        .clip(RoundedCornerShape(7.dp))
        .background(if (selected) KColors.Accent else Color.Transparent)
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        KIcon(icon, if (selected && enabled) Color.White else KColors.Muted, Modifier.size(16.dp))
    }
}

@Composable
private fun BottomToolbar(
    onSelect: () -> Unit, onText: () -> Unit, onShapes: () -> Unit,
    onLayers: () -> Unit, onAdjust: () -> Unit, onAdd: () -> Unit
) {
    val shape = RoundedCornerShape(30.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ToolItem("Select", IconKind.SELECT, Modifier.weight(1f), onSelect)
        ToolItem("Text", IconKind.TEXT, Modifier.weight(1f), onText)
        ToolItem("Shapes", IconKind.SHAPES, Modifier.weight(1f), onShapes)
        ToolItem("Layers", IconKind.LAYERS, Modifier.weight(1f), onLayers)
        ToolItem("Adjust", IconKind.SLIDERS, Modifier.weight(1f), onAdjust)
        Box(Modifier.width(1.dp).height(36.dp).background(KColors.Line))
        Box(
            Modifier.padding(start = 8.dp, end = 2.dp).size(50.dp).clip(CircleShape).background(KColors.Fab).clickable(onClick = onAdd),
            contentAlignment = Alignment.Center
        ) { KIcon(IconKind.PLUS, KColors.Text, Modifier.size(26.dp)) }
    }
}

@Composable
private fun ToolItem(label: String, icon: IconKind, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        KIcon(icon, KColors.ClipText, Modifier.size(24.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = KColors.Muted, fontSize = 10.sp, maxLines = 1)
    }
}

private val LABEL_COLORS = listOf(
    0xFFE5483D, 0xFFF39C12, 0xFFA38A00, 0xFF22B14C, 0xFF3C7F99, 0xFF1E88FF, 0xFF6C63E6, 0xFFFF2D55, 0xFF666666
).map { it.toInt() }

@Composable
private fun LayerOverflowMenu(editor: EditorState, layer: Layer) {
    var open by remember { mutableStateOf(false) }
    val visual = layer.type != LayerType.AUDIO
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(width = 56.dp, height = 56.dp)) {
            KIcon(IconKind.MORE_V, KColors.Text, Modifier.size(23.dp))
        }
        kmenu(
            expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.width(300.dp)
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Label color", color = KColors.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LabelSwatch(null, layer.label == 0) { editor.setLayerLabel(layer.id, 0) }
                    LABEL_COLORS.forEach { value ->
                        LabelSwatch(Color(value), layer.label == value) { editor.setLayerLabel(layer.id, value) }
                    }
                }
            }
            if (layer.type == com.kinetic.app.model.LayerType.PARTICULAR) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Line))
                // Selecting again reopens the particle panel.
                LayerMenuRow(IconKind.EDIT, "Particle settings") {
                    open = false
                    editor.particlePanelRequest++
                }
            }
            if (layer.type == com.kinetic.app.model.LayerType.PRECOMP) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Line))
                LayerMenuRow(IconKind.UNCOMP, "Uncomp") { open = false; editor.unprecompose(layer.id) }
            }
            if (visual) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Line))
                LayerMenuRow(IconKind.FULLSCREEN, "Fill Canvas") { open = false; editor.fitLayerToCanvas(layer.id, true) }
                LayerMenuRow(IconKind.FIT, "Fit to Canvas") { open = false; editor.fitLayerToCanvas(layer.id, false) }
                LayerMenuRow(IconKind.FLIP, "Flip Horizontal") { open = false; editor.flipLayer(layer.id, true) }
                LayerMenuRow(IconKind.FLIP, "Flip Vertical", 90f) { open = false; editor.flipLayer(layer.id, false) }
            }
        }
    }
}

@Composable
private fun LabelSwatch(color: Color?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier.size(20.dp).clip(shape).background(color ?: KColors.Bg)
            .border(if (selected) 2.dp else 1.dp, if (selected) Color.White else KColors.Line, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (color == null) Text("A", color = KColors.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LayerMenuRow(icon: IconKind, label: String, rotation: Float = 0f, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        KIcon(icon, KColors.Muted, Modifier.size(18.dp).rotate(rotation))
        Spacer(Modifier.width(16.dp))
        Text(label, color = KColors.Text, fontSize = 14.sp)
    }
}


private val CAMERA_LENSES = listOf(15f, 20f, 24f, 35f, 50f, 80f, 135f, 200f)

@Composable
private fun CameraSettingsDialog(onDismiss: () -> Unit, onCreate: (Boolean, Float) -> Unit) {
    var twoNode by remember { mutableStateOf(true) }
    var lens by remember { mutableFloatStateOf(50f) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KColors.Surface,
        title = { Text("Camera Settings", color = KColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("TYPE", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                ChoiceStringUnitRow(listOf("Two-Node" to "2", "One-Node" to "1"), if (twoNode) "2" else "1") { twoNode = it == "2" }
                Text("PRESET (LENS)", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CAMERA_LENSES.forEach { mm ->
                        val selected = lens == mm
                        Box(Modifier.height(32.dp).widthIn(min = 52.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (selected) KColors.Accent else KColors.Row)
                            .clickable { lens = mm }, contentAlignment = Alignment.Center) {
                            Text("${mm.toInt()}mm", color = if (selected) KColors.Accent else KColors.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                val angle = Math.toDegrees(2.0 * Math.atan(18.0 / lens)).toFloat()
                Text(fmt("Zoom %.1f px  ·  Angle of view %.1f\u00B0", cameraZoomForLens(lens), angle), color = KColors.Muted, fontSize = 10.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(twoNode, cameraZoomForLens(lens)) }) { Text("OK", color = KColors.Accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = KColors.Muted) } }
    )
}

@Composable
private fun CameraControls(editor: EditorState, layer: Layer) {
    val time = rememberEditorDisplayTime(editor)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("CAMERA TYPE", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        ChoiceStringUnitRow(listOf("Two-Node" to "2", "One-Node" to "1"), if (layer.cameraTwoNode) "2" else "1") {
            editor.setCameraType(layer.id, it == "2")
        }
        Text("LENS PRESET", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val zoom = layer.p(PropId.CAM_ZOOM).valueAt(time)
            CAMERA_LENSES.forEach { mm ->
                val z = cameraZoomForLens(mm)
                val selected = kotlin.math.abs(zoom - z) < 0.5f
                Box(Modifier.height(30.dp).widthIn(min = 50.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (selected) KColors.Accent else KColors.Row)
                    .clickable { editor.setCameraLens(layer.id, z) }, contentAlignment = Alignment.Center) {
                    Text("${mm.toInt()}mm", color = if (selected) Color.White else KColors.Text, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val angle = Math.toDegrees(2.0 * Math.atan((COMP_W / 2.0) / layer.p(PropId.CAM_ZOOM).valueAt(time).coerceAtLeast(1f))).toFloat()
        Text(fmt("Angle of view %.1f\u00B0", angle), color = KColors.Muted, fontSize = 9.sp)
        Text("CAMERA OPTIONS", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        PropertyLine("Zoom", editor, layer, listOf(PropId.CAM_ZOOM))
        Text("TRANSFORM", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        if (layer.cameraTwoNode) PropertyLine("Point of Interest", editor, layer, listOf(PropId.CAM_POI_X, PropId.CAM_POI_Y, PropId.CAM_POI_Z))
        PropertyLine("Position", editor, layer, listOf(PropId.POS_X, PropId.POS_Y, PropId.POS_Z))
        if (layer.cameraTwoNode) PropertyLine("Roll", editor, layer, listOf(PropId.ROTATION))
        else PropertyLine("Rotation", editor, layer, listOf(PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION))
        Text("DEPTH OF FIELD (stored, not rendered yet)", color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        PropertyLine("Focus Distance", editor, layer, listOf(PropId.CAM_FOCUS))
        PropertyLine("Aperture", editor, layer, listOf(PropId.CAM_APERTURE))
        PropertyLine("Blur Level", editor, layer, listOf(PropId.CAM_BLUR))
    }
}
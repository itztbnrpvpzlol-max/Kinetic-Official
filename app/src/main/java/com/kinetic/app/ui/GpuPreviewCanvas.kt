package com.kinetic.app.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import android.view.Surface
import android.opengl.GLES11Ext
import java.util.concurrent.ConcurrentHashMap
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.PrefetchTarget
import com.kinetic.app.data.SmartFrameCache
import com.kinetic.app.engine.NativeRenderEngine
import com.kinetic.app.engine.NativePlaybackEngine
import com.kinetic.app.data.MediaWorkers
import com.kinetic.app.data.PreviewDiagnostics
import com.kinetic.app.model.COMP_H
import com.kinetic.app.model.maskClips
import com.kinetic.app.model.textIsAnimated
import com.kinetic.app.model.textPropsHash
import com.kinetic.app.model.COMP_W
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.PropId
import com.kinetic.app.model.sourceElapsedAt
import com.kinetic.app.model.sourceTimeAt
import com.kinetic.app.model.speedAt
import com.kinetic.app.model.layerMatrix
import com.kinetic.app.model.EffectInstance
import com.kinetic.app.engine.EffectStackRunner
import com.kinetic.app.engine.GpuEffects
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import android.net.Uri

private data class GpuLayer(
    val id: String,
    val bitmap: Bitmap?,
    val matrix: Matrix,
    val width: Float,
    val height: Float,
    val opacity: Float,
    val mask: Boolean,
    val grayscale: Boolean,
    val blend: String,
    val isVideo: Boolean = false,
    val effectStack: List<EffectInstance> = emptyList(),
    val videoOutputId: String? = null,
    val start: Float = 0f
)

private data class VideoClockAnchor(
    val timelineUs: Long,
    val sourceUs: Long,
    val clipSpeed: Float,
    val transportGeneration: Long
)

private data class GpuScene(
    val layers: List<GpuLayer>,
    val selected: GpuLayer?,
    val background: Int = 0xFF000000.toInt(),
    val cacheAllowed: Boolean = true,
    val time: Float = 0f
)

private fun supportsGles3(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    manager.deviceConfigurationInfo.reqGlEsVersion >= 0x30000
}.getOrDefault(false)

/**
 * Prefer SurfaceTexture video decoding whenever GLES3 is available. The
 * renderer reports real initialization/draw failures and falls back to Canvas;
 * low RAM alone must not force every decoded frame through CPU YUV conversion.
 */

@Composable
fun PreviewCanvas(
    editor: EditorState,
    modifier: Modifier = Modifier,
    qualityIndex: Int = 0,
    onVideoReady: (Boolean) -> Unit = {},
    playback: NativePlaybackEngine? = null
) {
    val context = LocalContext.current

    // Importing or splitting a clip prepares its segment-start frame once.
    // Samples persist in filesDir and are shared by source URI/time across split clips.
    LaunchedEffect(
        editor.previewLayers.filter { it.type == LayerType.VIDEO && it.uri != null }
            .map { Triple(it.id, it.uri, it.srcOffset) },
        editor.playing
    ) {
        if (!editor.playing) {
            val clipsToWarm = editor.previewLayers
                .filter { it.visible && it.type == LayerType.VIDEO && it.uri != null }
                .sortedBy { it.start }
            for (clip in clipsToWarm) {
                val source = clip.uri ?: continue
                val sourceUri = Uri.parse(source)
                val sampleFps = if (
                    MediaWorkers.isConstrainedDevice && EffectStackRunner.hasPictureEffects(clip.effectStack)
                ) 12 else MediaLoader.CPU_PREVIEW_SAMPLE_FPS
                // Playback paths use 320px frames. A 448px paused/direct preview
                // sample is also retained on larger devices, without extra RAM use.
                val edgeVariants = if (MediaWorkers.isConstrainedDevice || EffectStackRunner.hasPictureEffects(clip.effectStack)) {
                    listOf(320)
                } else {
                    listOf(320, 448)
                }
                for (maxEdge in edgeVariants) {
                    if (MediaLoader.hasPersistentVideoFrame(
                            context, sourceUri, clip.srcOffset, sampleFps, maxEdge
                        )
                    ) continue
                    val frame = MediaLoader.bitmapFor(
                        context, sourceUri, LayerType.VIDEO, clip.srcOffset,
                        sampleFps = sampleFps,
                        maxEdge = maxEdge,
                        persistToDisk = true,
                        lowPriorityRequest = true
                    )
                    if (frame != null && !frame.isRecycled) frame.recycle()
                }
            }
        }
    }

    LaunchedEffect(editor.previewLayers.map { it.id }, editor.playing) {
        onVideoReady(true)
    }

    // A single video with completely static default transforms can bypass
    // Bitmap/YUV conversion through TextureView. Any animated transform,
    // effect, or multi-layer video composition uses the synchronized GLES
    // compositor and SurfaceTexture external-OES texture path.
    // Only the set of active layers matters here. Deriving the ids keeps this
    // composable from recomposing on every playhead tick; it recomposes only
    // when a clip starts or ends, or when the layers themselves change.
    val activeIds by remember(editor) {
        derivedStateOf(structuralEqualityPolicy()) {
            editor.previewLayers.filter {
                it.visible && it.activeAt(editor.time) &&
                    it.type != LayerType.AUDIO && it.type != LayerType.NULL &&
                    it.type != LayerType.CAMERA && it.type != LayerType.ADJUSTMENT
            }.map { it.id }
        }
    }
    val activeVisualLayers = remember(activeIds, editor.previewLayers) { editor.previewLayers.filter { it.id in activeIds } }
    val videoLayers = activeVisualLayers.filter { it.type == LayerType.VIDEO && it.uri != null }
    // TextureView is a bottom-layer surface. Keep it only when the one active
    // video is the lowest visual layer; Canvas then draws stills/text/shapes
    // above it without ever copying the decoded video frame into a Bitmap.
    // Effects on an adjustment layer act on the flattened composition, which the Canvas
    // compositor builds; the GLES and direct-surface paths do not.
    val hasAdjustmentFx by remember(editor) {
        derivedStateOf {
            editor.previewLayers.any {
                it.type == LayerType.ADJUSTMENT && it.visible && it.activeAt(editor.time) &&
                    EffectStackRunner.hasPictureEffects(it.effectStack)
            }
        }
    }
    val hasEffects = activeVisualLayers.any { layer -> EffectStackRunner.hasPictureEffects(layer.effectStack) }
    // Raster kernels produce CPU bitmaps; keep them on the CPU compositor so their output is drawn.
    val hasRasterEffects = activeVisualLayers.any { layer -> EffectStackRunner.rasterEffects(layer.effectStack).isNotEmpty() }
    val hasComplexMasks = activeVisualLayers.any { it.maskClips && it.maskPath != null }
    val hasMotionBlur = editor.compSettings.shutterAngle > 0f && activeVisualLayers.any { it.motionBlur }
    val visibleVideos = editor.previewLayers.filter {
        it.visible && it.type == LayerType.VIDEO && it.uri != null
    }
    val visibleVideoCount = visibleVideos.size
    val directVideo = videoLayers.singleOrNull()
        ?.takeIf {
            // TextureView is composited by Android outside the layer renderer, so
            // it cannot apply layer opacity. Route opacity-edited clips through
            // the GLES/Canvas compositor, which applies the animated alpha.
            val opacity = it.p(PropId.OPACITY)
            opacity.base >= 99.99f && opacity.keys.isEmpty() &&
                !it.reverse && isDirectSequence(visibleVideos) &&
                activeVisualLayers.lastOrNull()?.id == it.id && !it.maskClips &&
                !hasEffects && !hasMotionBlur && canUseDirectSurfaceVideo(it)
        }

    val hasCanvasBlend = activeVisualLayers.any { it.blendMode !in GlBlendModes }

    val hasParticles = activeVisualLayers.any { it.type == LayerType.PARTICULAR }
    if (hasAdjustmentFx || hasRasterEffects || hasCanvasBlend || hasParticles || activeVisualLayers.any { it.smooth }) {
        CpuPreviewCanvas(editor, modifier)
    } else if (directVideo != null) {
        Box(modifier.fillMaxSize()) {
            val upcoming by remember(editor, directVideo, visibleVideos) {
                derivedStateOf {
                    visibleVideos
                        .filter { it.start >= directVideo.end - CUT_TOLERANCE_SEC }
                        .minByOrNull { it.start }
                        ?.takeIf {
                            editor.playing && it.uri != directVideo.uri &&
                                it.start - editor.time < WARM_AHEAD_SEC &&
                                MediaWorkers.maxConcurrentVideoDecoders > 1
                        }
                }
            }
            listOfNotNull(directVideo, upcoming).forEach { clip ->
                key(clip.uri) {
                    DirectSurfaceVideoPreview(
                        editor, clip, Modifier.fillMaxSize(), playback,
                        active = clip.id == directVideo.id
                    )
                }
            }
            CpuPreviewCanvas(editor, Modifier.fillMaxSize(), directVideoLayerId = directVideo.id)
        }
    } else if ((videoLayers.isNotEmpty() || visibleVideoCount > 1 || hasEffects || hasMotionBlur) && supportsGles3(context) && !hasComplexMasks) {
        // The GLES compositor handles layer composition. Untouched clips stay
        // on external-OES textures; effect-bearing clips arrive as CPU-processed
        // bitmap textures before the final composition draw.
        val qualityScale = resolvePreviewScale(context, qualityIndex, activeVisualLayers.size)
        GpuCompositionPreviewCanvas(editor, modifier, qualityScale, playback)
    } else if (videoLayers.isNotEmpty() || hasComplexMasks || !supportsGles3(context)) {
        // Complex masks and devices without GLES3 retain the bounded CPU
        // compatibility renderer. Normal GLES3 video compositions never take
        // this bitmap path, including clips with transform keyframes.
        CpuPreviewCanvas(editor, modifier)
    } else {
        // Still images, text and shapes use the established Canvas renderer.
        // Keep the GLES compositor for video compositions so transformed and
        // animated clips remain on the SurfaceTexture path above.
        CpuPreviewCanvas(editor, modifier)
    }
}

private const val CUT_TOLERANCE_SEC = 0.001f
private const val WARM_AHEAD_SEC = 1f

private fun overlaps(a: com.kinetic.app.model.Layer, b: com.kinetic.app.model.Layer): Boolean =
    b.start < a.end - CUT_TOLERANCE_SEC && a.start < b.end - CUT_TOLERANCE_SEC

private fun isDirectSequence(videos: List<com.kinetic.app.model.Layer>): Boolean =
    videos.all { a ->
        !a.reverse && !a.maskClips && canUseDirectSurfaceVideo(a) &&
            videos.none { b -> b.id != a.id && overlaps(a, b) }
    }

@Composable
private fun rememberPlaybackUri(uri: String?, playing: Boolean): Uri? =
    uri?.let(Uri::parse)

internal fun resolvePreviewScale(context: Context, qualityIndex: Int, activeLayers: Int): Float {
    // Explicit quality choices remain user-controlled.
    if (qualityIndex == 1) return 1f
    if (qualityIndex == 2) return 0.5f
    if (qualityIndex == 3) return 0.25f

    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memory = ActivityManager.MemoryInfo()
    manager?.getMemoryInfo(memory)
    val totalGb = memory.totalMem / (1024.0 * 1024.0 * 1024.0)
    val availableGb = memory.availMem / (1024.0 * 1024.0 * 1024.0)
    val lowRam = manager?.isLowRamDevice == true ||
        totalGb < 3.0 || MediaWorkers.isConstrainedDevice

    // Auto targets a 360p-class preview on 2 GB / low-RAM phones rather than
    // decoding full-resolution frames and scaling them down only at display time.
    val lowRamScale = minOf(360f / COMP_H.toFloat(), 640f / COMP_W.toFloat())
    val base = when {
        lowRam -> lowRamScale
        totalGb >= 10.0 && availableGb >= 2.0 -> 1f
        totalGb >= 8.0 && availableGb >= 1.5 -> 0.75f
        totalGb >= 6.0 && availableGb >= 1.0 -> 0.5f
        totalGb >= 3.0 && availableGb >= 0.5 -> 0.5f
        else -> lowRamScale
    }
    val pressureAdjusted = if (availableGb < 0.25) minOf(base, 0.25f) else base
    // More simultaneous layers should lower the preview scale, never raise
    // a 360p low-memory preview to 480p just to satisfy a minimum clamp.
    return if (activeLayers >= 3) (pressureAdjusted * 0.75f).coerceAtLeast(0.125f)
        else pressureAdjusted
}


@Composable
private fun GpuCompositionPreviewCanvas(
    editor: EditorState,
    modifier: Modifier = Modifier,
    qualityScale: Float,
    playback: NativePlaybackEngine?
) {
    val gpuFailed = remember { androidx.compose.runtime.mutableStateOf(false) }
    if (gpuFailed.value) {
        // Once a GPU failure is known, do not keep rebuilding the abandoned
        // GPU scene on every playback tick.
        CpuPreviewCanvas(editor, modifier)
        return
    }

    val context = LocalContext.current
    var adaptiveEffectFps by remember {
        androidx.compose.runtime.mutableIntStateOf(if (MediaWorkers.isConstrainedDevice) 12 else 20)
    }
    // Thermal and memory pressure only throttle expensive bitmap/effect sampling.
    // The SurfaceTexture decoder and native playback clock remain uninterrupted.
    LaunchedEffect(context) {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        while (true) {
            val memory = ActivityManager.MemoryInfo()
            activityManager?.getMemoryInfo(memory)
            val availableBytes = memory.availMem
            val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            } else PowerManager.THERMAL_STATUS_NONE
            adaptiveEffectFps = when {
                memory.lowMemory || availableBytes < 128L * 1024L * 1024L -> 6
                thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 6
                thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ->
                    if (MediaWorkers.isConstrainedDevice) 8 else 12
                MediaWorkers.isConstrainedDevice -> 12
                else -> 20
            }
            kotlinx.coroutines.delay(1500L)
        }
    }
    val frames = remember { mutableStateMapOf<String, Bitmap>() }
    // CPU effects are prepared off the GL thread. The renderer only uploads ready bitmaps.
    val effectedFrames = remember { mutableStateMapOf<String, Bitmap>() }
    val effectFrameKeys = remember { mutableMapOf<String, Long>() }
    // Timeline time each effected bitmap was made for, so a stale one is never shown as if it were current.
    val effectedTimes = remember { mutableMapOf<String, Float>() }
    // Room (layer units: left, top, right, bottom) that a layer's effects painted outside its bounds.
    val effectMargins = remember { mutableMapOf<String, FloatArray>() }
    // Preserve a recent decoded sample across adjacent split segments that share a source URI.
    val recentVideoFrames = remember { mutableStateMapOf<String, RecentVideoPreviewFrame>() }
    val textTextures = remember { mutableMapOf<String, Pair<Int, Bitmap>>() }
    val failedVideoSources = remember { mutableStateMapOf<String, String>() }
    // Native decoder instances are scarce system resources, not a thread pool.
    // Excess video layers use the existing bitmap preview path rather than
    // exhausting MediaCodec resources.
    val decoderLimit = com.kinetic.app.data.MediaWorkers.maxConcurrentVideoDecoders
    val activeVideoLayers = editor.previewLayers.filter {
        it.visible && it.activeAt(editor.time) && it.type == LayerType.VIDEO && it.uri != null
    }
    // Video layers without enabled effects use SurfaceTexture external textures.
    // Effect-bearing clips are intentionally excluded and decoded to bounded
    // bitmaps so the independent native CPU engine can process their pixels.
    val videoLayers = activeVideoLayers
        .filter { !it.reverse && failedVideoSources[it.id] != it.uri && canStayOnGpu(it) }
        .take(decoderLimit)
    val warmVideoLayers = if (editor.playing) {
        editor.previewLayers.filter {
            it.visible && it.type == LayerType.VIDEO && it.uri != null &&
                it.start > editor.time && it.start - editor.time < 0.6f &&
                !it.reverse && failedVideoSources[it.id] != it.uri && canStayOnGpu(it)
        }.take((decoderLimit - videoLayers.size).coerceAtLeast(0))
    } else emptyList()
    val textureVideoIds = (videoLayers + warmVideoLayers).mapTo(HashSet<String>()) { it.id }
    // Adjacent split segments from one source share a stable decoder/output key.
    // Whether a clip must own a private decoder is decided from the clip's whole
    // time range, never from the playhead: a key that flipped when an overlap
    // began or ended tore down the decoder that was mid-playback and froze it.
    val sourceKeysById = remember(editor.previewLayersHash) {
        editor.previewLayers.filter { it.type == LayerType.VIDEO && it.uri != null }
            .associate { it.id to MediaLoader.cacheIdentity(Uri.parse(it.uri!!)) }
    }
    val overlappingSourceIds = remember(editor.previewLayersHash) {
        val videos = editor.previewLayers.filter { it.type == LayerType.VIDEO && it.id in sourceKeysById }
        videos.filter { a ->
            videos.any { b ->
                b.id != a.id && sourceKeysById[b.id] == sourceKeysById[a.id] &&
                    overlaps(a, b)
            }
        }.mapTo(HashSet<String>()) { it.id }
    }
    fun videoSourceKey(layer: com.kinetic.app.model.Layer): String =
        sourceKeysById[layer.id] ?: "layer:${layer.id}"
    fun videoPlayerKey(layer: com.kinetic.app.model.Layer): String {
        val sourceKey = videoSourceKey(layer)
        return if (layer.id in overlappingSourceIds) "$sourceKey#${layer.id}" else sourceKey
    }
    fun videoOutputKey(layer: com.kinetic.app.model.Layer): String = "video:${videoPlayerKey(layer)}"

    LaunchedEffect(editor.previewLayers.map { it.id to it.uri }) {
        val currentIds = editor.previewLayers.mapTo(HashSet<String>()) { it.id }
        // Drop removed segment entries; the tiny recent-by-source cache may
        // still retain a shared frame for an adjacent split segment.
        frames.keys.filter { it !in currentIds }.toList().forEach { frames.remove(it) }
        effectedFrames.keys.filter { it !in currentIds }.toList().forEach { id ->
            val old = effectedFrames.remove(id)
            if (old != null && !old.isRecycled) old.recycle()
            effectFrameKeys.remove(id)
            effectMargins.remove(id)
        }
        val stale = textTextures.keys.filter { it !in currentIds }
        stale.forEach { textTextures.remove(it) }
        failedVideoSources.keys.filter { it !in currentIds }.toList()
            .forEach { failedVideoSources.remove(it) }
    }

    // Untouched video uses SurfaceTexture as a GPU source texture. Effect-bearing
    // video uses the bitmap path above so effects never depend on a GPU shader.
    val hasEffectVideo = activeVideoLayers.any { layer -> !canStayOnGpu(layer) }
    // Keep native CPU effects below the decoder's maximum sample rate on
    // constrained devices; the GL thread remains free to composite each frame.
    // Videos beyond the hardware-decoder limit are decoded to CPU bitmaps.
    // Their frame rate must scale with the number of simultaneous bitmap
    // layers, otherwise each extra clip competes with the GL compositor.
    val bitmapVideoCount = (activeVideoLayers.size - videoLayers.size).coerceAtLeast(0)
    val layeredBitmapFps = when {
        MediaWorkers.isConstrainedDevice && bitmapVideoCount >= 4 -> 8
        MediaWorkers.isConstrainedDevice && bitmapVideoCount >= 2 -> 10
        MediaWorkers.isConstrainedDevice && bitmapVideoCount >= 1 -> 12
        bitmapVideoCount >= 4 -> 12
        bitmapVideoCount >= 2 -> 16
        bitmapVideoCount >= 1 -> 18
        else -> editor.fps.coerceIn(1, 60)
    }
    val compositionFps = if (hasEffectVideo) {
        minOf(editor.fps, adaptiveEffectFps, layeredBitmapFps)
    } else layeredBitmapFps.coerceAtMost(editor.fps.coerceIn(1, 60))
    // Budget expensive sampling across every active visual layer, not just video.
    val activeLayerCount = editor.previewLayers.count {
        it.visible && it.activeAt(editor.time)
    }
    val layerLoadFps = when {
        MediaWorkers.isConstrainedDevice && activeLayerCount >= 6 -> 8
        MediaWorkers.isConstrainedDevice && activeLayerCount >= 4 -> 10
        MediaWorkers.isConstrainedDevice && activeLayerCount >= 2 -> 12
        activeLayerCount >= 6 -> 12
        activeLayerCount >= 4 -> 16
        activeLayerCount >= 2 -> 20
        else -> 24
    }
    val motionBlurSampleLimit = when {
        activeLayerCount >= 6 -> 4
        activeLayerCount >= 4 -> 6
        activeLayerCount >= 2 -> 8
        else -> com.kinetic.app.model.MotionBlur.PREVIEW_MAX_SAMPLES
    }
    val effectSampleFps = minOf(adaptiveEffectFps, layerLoadFps)
    val textureContext = androidx.compose.ui.platform.LocalContext.current
    com.kinetic.app.engine.TextureLayers.publish(textureContext, editor.rows, compositionFps.toInt())
    val latestTimelineTime = androidx.compose.runtime.rememberUpdatedState(editor.time)
    val latestTextureIds = androidx.compose.runtime.rememberUpdatedState(textureVideoIds)
    val latestPlaying = androidx.compose.runtime.rememberUpdatedState(editor.playing)

    // Bound the CPU-side fallback/still bitmap cache as well as the GL texture
    // cache. Keep frames for currently visible active layers; evict older
    // inactive frames first when a project has many clips.
    fun trimPreviewFrameCache(protectedId: String) {
        val budget = if (MediaWorkers.isConstrainedDevice) {
            3L * 1024L * 1024L
        } else {
            12L * 1024L * 1024L
        }
        var bytes = frames.values.sumOf { it.byteCount.toLong() }
        if (bytes <= budget) return
        val now = latestTimelineTime.value
        val activeIds = editor.previewLayers.asSequence()
            .filter { it.visible && it.activeAt(now) }
            .map { it.id }
            .toHashSet()
        for (id in frames.keys.toList()) {
            if (bytes <= budget) break
            if (id == protectedId || id in activeIds) continue
            val removed = frames.remove(id) ?: continue
            bytes = (bytes - removed.byteCount.toLong()).coerceAtLeast(0L)
        }
    }

    // Fixed for the whole timeline: a rate that followed the playhead restarted decoders at every cut.
    val decodeFps = minOf(editor.fps, if (MediaWorkers.isConstrainedDevice) 12 else 24).coerceAtLeast(1)

    for (layer in editor.previewLayers) {
        val uri = layer.uri
        val needsBitmap = layer.visible && (
            layer.type == LayerType.IMAGE ||
                (layer.type == LayerType.VIDEO && layer.id !in textureVideoIds)
        )
        if (uri != null && layer.type == LayerType.VIDEO &&
            layer.id in textureVideoIds && layer.visible &&
            (layer.activeAt(editor.time) || (layer.start > editor.time && layer.start - editor.time < 1.5f))
        ) {
            key("${layer.id}#warm-start") {
                LaunchedEffect(uri, layer.srcOffset, layer.visible, compositionFps, layer.activeAt(editor.time)) {
                    while (layer.visible) {
                        val nowT = latestTimelineTime.value
                        val isActiveNow = layer.activeAt(nowT)
                        if (!isActiveNow && (frames[layer.id] != null || layer.start < nowT)) break
                        val warmSourceTime = if (isActiveNow) (
                            layer.sourceElapsedAt(nowT) + layer.srcOffset
                        ).coerceAtLeast(0f) else layer.srcOffset.coerceAtLeast(0f)
                        val warmFrame = MediaLoader.bitmapFor(
                            context, Uri.parse(uri), LayerType.VIDEO, warmSourceTime,
                            sampleFps = MediaLoader.CPU_PREVIEW_SAMPLE_FPS,
                            maxEdge = if (MediaWorkers.isConstrainedDevice) 320 else 448,
                            persistToDisk = true
                        )
                        if (warmFrame != null) {
                            frames[layer.id] = warmFrame
                            trimPreviewFrameCache(layer.id)
                            break
                        }
                        kotlinx.coroutines.delay(80L)
                    }
                }
            }
        }
        if (uri != null && needsBitmap) {
            key(layer.id) {
                LaunchedEffect(
                    uri, layer.type, layer.start, layer.duration, layer.visible,
                    layer.srcOffset, layer.p(PropId.SPEED), layer.reverse, decodeFps
                ) {
                    val source = Uri.parse(uri)
                    if (layer.type == LayerType.IMAGE) {
                        // Don't decode hidden/future stills until they can appear
                        // in the composition. This avoids eagerly retaining every
                        // imported image in a large project.
                        while (true) {
                            if (layer.visible && layer.activeAt(latestTimelineTime.value)) {
                                val bitmap = MediaLoader.bitmapFor(
                                    context, source, LayerType.IMAGE, 0f,
                                    sampleFps = decodeFps,
                                    maxEdge = if (MediaWorkers.isConstrainedDevice) 320 else 448
                                )
                                if (bitmap != null && layer.visible &&
                                    layer.activeAt(latestTimelineTime.value)
                                ) {
                                    frames[layer.id] = bitmap
                                    trimPreviewFrameCache(layer.id)
                                    break
                                }
                                // The playhead may leave this still while its
                                // decode is running. Keep waiting so it can be
                                // decoded when the layer becomes active again.
                                kotlinx.coroutines.delay(if (bitmap == null) 300L else 80L)
                                continue
                            }
                            kotlinx.coroutines.delay(80L)
                        }
                    } else if (layer.reverse) {
                        // Reverse playback is sampled at descending source timestamps.
                        // It deliberately uses the bounded bitmap path instead of a forward-only SurfaceTexture clock.
                        frames.remove(layer.id)
                        var lastBucket = Int.MIN_VALUE
                        while (true) {
                            val timelineTime = latestTimelineTime.value
                            if (!layer.activeAt(timelineTime)) {
                                lastBucket = Int.MIN_VALUE
                                kotlinx.coroutines.delay(16L)
                                continue
                            }
                            val sourceTime = layer.sourceTimeAt(timelineTime, 1f / decodeFps)
                            val requestedBucket = (sourceTime * decodeFps).toInt()
                            if (requestedBucket != lastBucket) {
                                val frame = MediaLoader.bitmapFor(
                                    context, source, LayerType.VIDEO, sourceTime,
                                    sampleFps = decodeFps,
                                    maxEdge = if (MediaWorkers.isConstrainedDevice) 320 else 448,
                                    persistToDisk = true
                                )
                                if (frame != null && !frame.isRecycled) {
                                    frames[layer.id] = frame
                                    trimPreviewFrameCache(layer.id)
                                    lastBucket = requestedBucket
                                } else {
                                    kotlinx.coroutines.delay(60L)
                                }
                            }
                            kotlinx.coroutines.delay(maxOf(1L, 1000L / decodeFps))
                        }
                    } else {
                        SmartFrameCache.startPrefetch(
                            this, context, source, decodeFps,
                            edgeOf = { playing -> SmartFrameCache.edgeFor(playing, if (playing) 320 else 448) }
                        ) {
                            val now = latestTimelineTime.value
                            when {
                                !layer.visible -> null
                                layer.activeAt(now) -> PrefetchTarget(
                                    (((layer.sourceElapsedAt(now) + layer.srcOffset).coerceAtLeast(0f))
                                        * decodeFps).toInt(),
                                    latestPlaying.value, layer.speedAt(now), false
                                )
                                layer.start > now && layer.start - now < 1.5f -> PrefetchTarget(
                                    (layer.srcOffset.coerceAtLeast(0f) * decodeFps).toInt(),
                                    latestPlaying.value, layer.speedAt(layer.start), true
                                )
                                else -> null
                            }
                        }
                        var lastBucket = Int.MIN_VALUE
                        var wasActive = false
                        var warmed = false
                        while (true) {
                            val timelineTime = latestTimelineTime.value
                            if (!layer.activeAt(timelineTime)) {
                                // Preserve the latest frame for the next active
                                // interval; this avoids a blank/gray-looking
                                // handoff while the decoder catches up.
                                wasActive = false
                                lastBucket = Int.MIN_VALUE
                                // Have the first frame ready before the playhead reaches the clip.
                                val lead = layer.start - timelineTime
                                if (latestPlaying.value && lead > 0f && lead < 1.5f) {
                                    if (!warmed) SmartFrameCache.fetch(
                                        context, source, layer.srcOffset.coerceAtLeast(0f), decodeFps,
                                        SmartFrameCache.edgeFor(true, 320), true, false
                                    )?.let { frames[layer.id] = it; warmed = true }
                                } else warmed = false
                                kotlinx.coroutines.delay(16L)
                                continue
                            }
                            wasActive = true
                            val sourceTime = (
                                layer.sourceElapsedAt(timelineTime) + layer.srcOffset
                            ).coerceAtLeast(0f)
                            if (frames[layer.id] == null) {
                                val recent = recentVideoFrames[uri]
                                if (recent != null && kotlin.math.abs(recent.sourceTime - sourceTime) <= 0.75f) {
                                    frames[layer.id] = recent.bitmap
                                    trimPreviewFrameCache(layer.id)
                                }
                            }
                            val requestedBucket = (sourceTime * decodeFps).toInt()
                            if (requestedBucket != lastBucket) {
                                val playingNow = latestPlaying.value
                                val frame = SmartFrameCache.fetch(
                                    context, source, sourceTime, decodeFps,
                                    SmartFrameCache.edgeFor(playingNow, if (playingNow) 320 else 448),
                                    playingNow, !playingNow
                                )
                                val currentTime = latestTimelineTime.value
                                val currentSourceTime = (
                                    layer.sourceElapsedAt(currentTime) + layer.srcOffset
                                ).coerceAtLeast(0f)
                                val currentBucket = (currentSourceTime * decodeFps).toInt()
                                val acceptableLag = maxOf(3, decodeFps / 4)
                                // While playing, a late frame is still better than a black preview.
                                if (frame != null &&
                                    (playingNow || kotlin.math.abs(currentBucket - requestedBucket) <= acceptableLag)
                                ) {
                                    frames[layer.id] = frame
                                    trimPreviewFrameCache(layer.id)
                                    recentVideoFrames[uri] = RecentVideoPreviewFrame(sourceTime, frame)
                                    val recentFrameLimit = if (MediaWorkers.isConstrainedDevice) 3 else 8
                                    while (recentVideoFrames.size > recentFrameLimit) {
                                        val oldest = recentVideoFrames.keys.firstOrNull { it != uri } ?: break
                                        recentVideoFrames.remove(oldest)
                                    }
                                    // Mark a bucket complete only after a usable frame was
                                    // accepted. A transient null/stale decode must be retried
                                    // while paused, otherwise an effected clip can stay black
                                    // until the playhead moves to another frame.
                                    lastBucket = requestedBucket
                                } else {
                                    kotlinx.coroutines.delay(120L)
                                }
                            }
                            kotlinx.coroutines.delay(maxOf(1L, 1000L / decodeFps))
                        }
                    }
                }
            }
        }
    }

    // Effect processing can be substantially more expensive than texture upload.
    // Keep it on a latest-only worker so warps never stall the GL thread.
    LaunchedEffect(editor.previewLayers.map { it.id to it.effectStack.hashCode() }) {
        while (true) {
            val now = latestTimelineTime.value
            val playing = latestPlaying.value
            for (layer in editor.previewLayers) {
                // Clips about to start are processed at their first frame, so the effect is there on time.
                val soon = playing && layer.start > now && layer.start - now < 1.5f
                if (!layer.visible || (!layer.activeAt(now) && !soon) || layer.type == LayerType.AUDIO) {
                    effectMargins.remove(layer.id)
                    continue
                }
                if (layer.id in latestTextureIds.value && GpuEffects.isLive(layer.effectStack)) {
                    effectedFrames.remove(layer.id)
                    effectFrameKeys.remove(layer.id)
                    effectMargins.remove(layer.id)
                    continue
                }
                val source = frames[layer.id]
                    ?: textTextures[layer.id]?.second?.takeIf { !it.isRecycled && (layer.type == LayerType.TEXT || layer.type == LayerType.SHAPE) }
                    ?: continue
                val activeEffects = EffectStackRunner.visualEffects(layer.effectStack).take(12)
                if (activeEffects.isEmpty()) {
                    val old = effectedFrames.remove(layer.id)
                    if (old != null && old !== source && !old.isRecycled) old.recycle()
                    effectFrameKeys.remove(layer.id)
                    effectMargins.remove(layer.id)
                    continue
                }
                val timeDependent = EffectStackRunner.isTimeDependent(activeEffects)
                val at = if (soon) layer.start else now
                val timeBucket = if (timeDependent) (at * effectSampleFps).toInt() else 0
                var keyValue = System.identityHashCode(source).toLong()
                keyValue = keyValue * 31L + activeEffects.hashCode().toLong()
                keyValue = keyValue * 31L + timeBucket.toLong()
                keyValue = keyValue * 31L + com.kinetic.app.engine.TextureLayers.stamp(activeEffects, at)
                if (effectFrameKeys[layer.id] == keyValue) { effectedTimes[layer.id] = at; continue }

                val maxPixels = (com.kinetic.app.data.PerfPrefs.effectScale * if (latestPlaying.value) {
                    if (MediaWorkers.isConstrainedDevice) 500_000 else 1_200_000
                } else if (MediaWorkers.isConstrainedDevice) 1_500_000 else 4_000_000).toInt()
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    EffectStackRunner.processBitmapGrown(
                        source, activeEffects, at, at - layer.start, compositionFps.toFloat(),
                        layer.width, layer.height, maxPixels, historyScope = layer.id
                    )
                }
                // While playing, the decoder replaces the source frame faster than the effect finishes, so an
                // exact "is this still the current frame" test throws EVERY result away and the preview freezes
                // on an old effected frame. Accept the result instead (it is a few frames old at most, and the
                // draw step falls back to the raw frame if it ever gets too old).
                val playingNow = latestPlaying.value
                val stillCurrent = (frames[layer.id] != null || textTextures[layer.id] != null) &&
                    (playingNow || (
                        (frames[layer.id] === source || textTextures[layer.id]?.second === source) &&
                            (!timeDependent || (latestTimelineTime.value * effectSampleFps).toInt() == timeBucket)
                        ))
                if (stillCurrent) {
                    effectedTimes[layer.id] = at
                    val next = result?.bitmap ?: source
                    val previous = effectedFrames.put(layer.id, next)
                    if (previous != null && previous !== source && previous !== next && !previous.isRecycled) {
                        previous.recycle()
                    }
                    if (result != null && result.grown) {
                        effectMargins[layer.id] = floatArrayOf(result.left, result.top, result.right, result.bottom)
                    } else effectMargins.remove(layer.id)
                    effectFrameKeys[layer.id] = keyValue
                } else {
                    if (result != null && !result.bitmap.isRecycled) result.bitmap.recycle()
                }
            }
            kotlinx.coroutines.delay(if (playing) 16L else 50L)
        }
    }

    val byId = editor.previewLayers.associateBy { it.id }
    /** The effected bitmap for [id], only if it was made for (about) the current playhead. */
    fun freshEffected(id: String): Bitmap? {
        val bmp = effectedFrames[id]?.takeIf { !it.isRecycled } ?: return null
        val madeAt = effectedTimes[id] ?: return null
        // Hold the last effected frame while the next one renders. Falling back to the raw
        // frame after a short delay made the effects flicker on and off.
        val tolerance = 2f
        return if (kotlin.math.abs(editor.time - madeAt) <= tolerance) bmp else null
    }
    fun motionBlurSampleTimes(layer: com.kinetic.app.model.Layer): FloatArray =
        com.kinetic.app.model.MotionBlur.sampleTimes(
            layer, editor.time, editor.compSettings.shutterAngle, editor.compSettings.fps,
            byId, motionBlurSampleLimit
        )
    fun sampleOpacity(opacity: Float, index: Int, count: Int): Float =
        com.kinetic.app.model.MotionBlur.sampleAlpha(opacity, index, count)

    val renderLayers = ArrayList<GpuLayer>()
    val activeTextTextureIds = HashSet<String>()
    for (layer in editor.previewLayers.asReversed()) {
        if (!layer.visible || !layer.activeAt(editor.time) || layer.type == LayerType.AUDIO ||
            layer.type == LayerType.NULL || layer.type == LayerType.CAMERA || layer.type == LayerType.ADJUSTMENT) continue
        if (layer.type == LayerType.VIDEO && layer.id in textureVideoIds) {
            val opacity = (layer.p(PropId.OPACITY).valueAt(editor.time) / 100f).coerceIn(0f, 1f)
            val sampleTimes = motionBlurSampleTimes(layer)
            sampleTimes.forEachIndexed { sampleIndex, sampleTime ->
                val sampleAlpha = sampleOpacity(opacity, sampleIndex, sampleTimes.size)
                renderLayers += GpuLayer(
                    layer.id, frames[layer.id], Matrix(layerMatrix(layer, sampleTime, byId)),
                    layer.width, layer.height, sampleAlpha, layer.maskClips,
                    "Grayscale" in layer.effects, layer.blendMode, true, layer.effectStack,
                    videoOutputKey(layer), layer.start
                )
            }
            continue
        }
        val sourceBitmap = when (layer.type) {
            LayerType.IMAGE, LayerType.VIDEO -> freshEffected(layer.id) ?: frames[layer.id]
            else -> null
        }
        val bitmap = when (layer.type) {
            LayerType.IMAGE, LayerType.VIDEO -> sourceBitmap
            LayerType.TEXT, LayerType.SHAPE -> {
                activeTextTextureIds.add(layer.id)
                val logicalWidth = layer.width.toInt().coerceIn(1, 4096)
                val logicalHeight = layer.height.toInt().coerceIn(1, 4096)
                val signature = if (layer.type == LayerType.TEXT)
                    ((((layer.text.hashCode() * 31 + layer.color) * 31 +
                        logicalWidth * 7 + logicalHeight) * 31 + layer.textStyle.hashCode()) * 31 +
                        layer.textAnimators.hashCode() + layer.textPropsHash()) * 31 +
                        (if (layer.textStyle.pathOnMask) layer.masks.hashCode() else 0) * 7 +
                        (if (layer.textIsAnimated) (editor.time * 30f).toInt() else 0)
                else (((layer.color * 31 + logicalWidth * 7 + logicalHeight) * 31 +
                    layer.shapeKind.hashCode()) * 31 + layer.vectorPointsAt(editor.time).hashCode() * 31 +
                    layer.vectorSmooth.hashCode() * 7 + layer.vectorClosed.hashCode())
                val cached = textTextures[layer.id]
                if (cached == null || cached.first != signature || cached.second.isRecycled) {
                    // Text and vector layers are rasterized at preview scale.
                    // A 4096x4096 ARGB bitmap would otherwise consume 64 MiB
                    // for one layer, before its GPU copy is considered.
                    val maxTextureEdge = if (MediaWorkers.isConstrainedDevice) 320 else 768
                    val bitmapScale = minOf(
                        1f, maxTextureEdge.toFloat() / maxOf(logicalWidth, logicalHeight)
                    )
                    val w = (logicalWidth * bitmapScale).roundToInt().coerceAtLeast(1)
                    val h = (logicalHeight * bitmapScale).roundToInt().coerceAtLeast(1)
                    val generated = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val canvas = AndroidCanvas(generated)
                    canvas.scale(bitmapScale, bitmapScale)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = layer.color }
                    if (layer.type == LayerType.TEXT) {
                        com.kinetic.app.ui.TextEngine.draw(canvas, layer, editor.time, logicalWidth.toFloat(), logicalHeight.toFloat())
                    } else {
                        val points = if (layer.vectorPoints.isEmpty() && !layer.isVector) {
                            listOf(
                                com.kinetic.app.model.VectorPoint(0f, 0f),
                                com.kinetic.app.model.VectorPoint(1f, 0f),
                                com.kinetic.app.model.VectorPoint(1f, 1f),
                                com.kinetic.app.model.VectorPoint(0f, 1f)
                            )
                        } else layer.vectorPointsAt(editor.time)
                        if (points.size >= 2) {
                            val path = com.kinetic.app.model.buildVectorPath(
                                points, layer.vectorSmooth, layer.vectorClosed,
                                logicalWidth.toFloat(), logicalHeight.toFloat()
                            )
                            if (!layer.vectorClosed) {
                                paint.style = Paint.Style.STROKE
                                paint.strokeWidth = com.kinetic.app.model.VECTOR_STROKE
                                paint.strokeCap = Paint.Cap.ROUND
                                paint.strokeJoin = Paint.Join.ROUND
                            }
                            canvas.drawPath(path, paint)
                        }
                    }
                    textTextures[layer.id] = signature to generated
                    generated
                } else cached.second
            }
            else -> null
        } ?: continue
        val opacity = (layer.p(PropId.OPACITY).valueAt(editor.time) / 100f).coerceIn(0f, 1f)
        val effected = if (layer.type == LayerType.TEXT || layer.type == LayerType.SHAPE)
            freshEffected(layer.id)
                ?.takeIf { !it.isRecycled } else null
        val drawBitmap = effected ?: bitmap
        // Effects may paint beyond the layer (shadow, tiling): draw the enlarged result,
        // shifted so the original content stays where it was.
        // Only an effected bitmap carries the extra room; a raw fallback frame must keep the layer's own size.
        val margin = if (effected != null || ((layer.type == LayerType.IMAGE || layer.type == LayerType.VIDEO) && bitmap === effectedFrames[layer.id]))
            effectMargins[layer.id] else null
        val sampleTimes = motionBlurSampleTimes(layer)
        sampleTimes.forEachIndexed { sampleIndex, sampleTime ->
            val sampleAlpha = sampleOpacity(opacity, sampleIndex, sampleTimes.size)
            val quadMatrix = Matrix(layerMatrix(layer, sampleTime, byId))
            if (margin != null) quadMatrix.preTranslate(-margin[0], -margin[1])
            renderLayers += GpuLayer(
                layer.id, drawBitmap, quadMatrix,
                layer.width + (margin?.let { it[0] + it[2] } ?: 0f), layer.height + (margin?.let { it[1] + it[3] } ?: 0f),
                sampleAlpha, layer.maskClips,
                "Grayscale" in layer.effects, layer.blendMode, false, emptyList()
            )
        }
    }
    // Keep only a small warm set of inactive text/vector bitmaps. Active
    // textures are protected for this composition; old project layers are
    // discarded before they can accumulate without bound.
    val textTextureBudget = if (MediaWorkers.isConstrainedDevice) {
        2L * 1024L * 1024L
    } else {
        8L * 1024L * 1024L
    }
    var textTextureBytes = textTextures.values.sumOf { it.second.byteCount.toLong() }
    if (textTextureBytes > textTextureBudget) {
        val iterator = textTextures.entries.iterator()
        while (iterator.hasNext() && textTextureBytes > textTextureBudget) {
            val entry = iterator.next()
            if (entry.key in activeTextTextureIds) continue
            textTextureBytes -= entry.value.second.byteCount.toLong()
            iterator.remove()
        }
    }
    val selectedLayer = editor.previewLayers.firstOrNull {
        it.id == editor.selectedId && it.visible && it.activeAt(editor.time) && it.type != LayerType.AUDIO
    }?.let { layer ->
        GpuLayer(
            layer.id, null,
            Matrix(layerMatrix(layer, editor.time, byId)), layer.width, layer.height, 1f,
            false, false, "Normal"
        )
    }
    val scene = GpuScene(renderLayers, selectedLayer, background = editor.compSettings.background.toInt(), cacheAllowed = !editor.playing, time = editor.time)
    // FFmpeg's MediaCodec decoder renders into a SurfaceTexture buffer. Give
    // the producer and decoder the same explicit preview-sized output geometry.
    val videoOutputWidth = (COMP_W * qualityScale).roundToInt().coerceAtLeast(16)
    val videoOutputHeight = (COMP_H * qualityScale).roundToInt().coerceAtLeast(16)
    val view = remember(context, videoOutputWidth, videoOutputHeight) {
        GpuPreviewSurfaceView(context, videoOutputWidth, videoOutputHeight) { gpuFailed.value = true }
    }
        BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val fitScale = minOf(maxWidth.value / COMP_W, maxHeight.value / COMP_H)
            val compositionWidth = (COMP_W * fitScale).dp
            val compositionHeight = (COMP_H * fitScale).dp
            Box(
                Modifier.size(compositionWidth, compositionHeight)
                    .background(androidx.compose.ui.graphics.Color(editor.compSettings.background))
            ) {
                AndroidView(
                    factory = { view },
                    modifier = Modifier.fillMaxSize(),
                    update = { it.submit(scene) }
                )
                // Video decoders output directly into SurfaceTexture-backed
                // external GL textures and share the same ordered scene pass.
                val playerKeysSeen = HashSet<String>()
                (videoLayers + warmVideoLayers).forEach { layer ->
                    if (!playerKeysSeen.add(videoPlayerKey(layer))) return@forEach
                    key(videoPlayerKey(layer)) {
                        val uri = layer.uri
                        if (uri != null) {
                            val playbackUri = rememberPlaybackUri(uri, editor.playing)
                            val initialSourcePositionMs = (
                                (layer.sourceElapsedAt(editor.time) + layer.srcOffset)
                                    .coerceAtLeast(0f) * 1000f
                            ).toLong()
                            val outputId = videoOutputKey(layer)
                            val player = remember(playbackUri, qualityScale, videoPlayerKey(layer)) {
                                com.kinetic.app.engine.FfmpegVideoPlayer(
                                    context, playbackUri ?: Uri.parse(uri),
                                    videoOutputWidth, videoOutputHeight,
                                    initialSeekMs = initialSourcePositionMs
                                )
                            }
                            GpuVideoPlayerLayer(
                                editor, layer, player, view, playback, outputId,
                                layer.id !in activeVideoLayers.mapTo(HashSet<String>()) { it.id },
                                onDecoderFailed = { failedVideoSources[layer.id] = layer.uri.orEmpty() }
                            )
                        }
                    }
                }
            }
        }
    DisposableEffect(view) {
        onDispose { view.releaseRenderer() }
    }
}

private fun canStayOnGpu(layer: com.kinetic.app.model.Layer): Boolean =
    !EffectStackRunner.hasPictureEffects(layer.effectStack) || GpuEffects.isLive(layer.effectStack)

@Composable
private fun GpuVideoPlayerLayer(
    editor: EditorState,
    layer: com.kinetic.app.model.Layer,
    player: com.kinetic.app.engine.FfmpegVideoPlayer,
    surfaceView: GpuPreviewSurfaceView,
    playback: NativePlaybackEngine?,
    outputId: String,
    warm: Boolean,
    onDecoderFailed: (String) -> Unit
) {
    // Use the same integrated source-time mapping as the audio engine and
    // split/trim operations. This keeps video aligned when clip speed is
    // animated or a segment inherits a non-1x speed curve.
    // Retain mapping state while Compose swaps adjacent segments from this same
    // source. A continuous split must not flush/reseek the decoder at the cut.
    val lastClockAnchor = remember(player) { AtomicReference<VideoClockAnchor?>(null) }
    val seekRevision = remember(player) { AtomicLong(0L) }

    DisposableEffect(player, surfaceView, outputId) {
        surfaceView.attachVideo(outputId, player)
        onDispose {
            surfaceView.detachVideo(outputId, player)
            player.release()
        }
    }

    LaunchedEffect(player, layer.id, outputId, surfaceView) {
        // A new timeline clip must never inherit the previous clip's held OES
        // frame, even when adjacent segments intentionally share one decoder.
        surfaceView.invalidateVideoOutput(outputId)
        // A decoder being initialized is not proof that it produced a frame.
        // Wait for the SurfaceTexture callback; otherwise a stalled FFmpeg
        // surface/output failure can leave the preview black indefinitely.
        var waitedMs = 0
        while (waitedMs < 12_000 && !player.hasReceivedFrame()) {
            if (player.decoderState() == -1) {
                Log.e("KineticVideo", "FFmpeg decoder failed for layer ${layer.id}; using bitmap fallback")
                onDecoderFailed(layer.id)
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(50L)
            waitedMs += 50
        }
        if (!player.hasReceivedFrame()) {
            Log.w("KineticVideo", "No SurfaceTexture frame for layer ${layer.id} after ${waitedMs}ms; using bitmap fallback")
            onDecoderFailed(layer.id)
        }
    }

    LaunchedEffect(player, warm, layer.srcOffset) {
        if (warm) {
            player.pause()
            player.updatePositionHint((layer.srcOffset.coerceAtLeast(0f) * 1000f).toLong())
            player.seekTo((layer.srcOffset.coerceAtLeast(0f) * 1000f).toLong())
        }
    }

    LaunchedEffect(player, layer.id, playback, layer.start, layer.srcOffset, layer.p(PropId.SPEED), warm) {
        if (playback != null && !warm) {
            while (true) {
                val clock = playback.clockSnapshot()
                // Anchor the decoder at the clock snapshot's exact timeline time.
                // sourceElapsedAt integrates animated speed curves, matching AudioEngine.
                val anchorTime = (clock.positionUs / 1_000_000.0).toFloat()
                val mappedSourceOffsetUs = (
                    (layer.srcOffset + layer.sourceElapsedAt(anchorTime)) * 1_000_000.0
                ).toLong().coerceAtLeast(0L)
                val mappedClipSpeed = layer.speedAt(anchorTime)
                // Only force a decoder seek when transport explicitly seeks or
                // this segment's source mapping jumps. Adjacent split clips from
                // one source remain continuous and can play through without flush.
                val previousAnchor = lastClockAnchor.get()
                if (previousAnchor != null &&
                    previousAnchor.transportGeneration == clock.generation
                ) {
                    val timelineDeltaUs = clock.positionUs - previousAnchor.timelineUs
                    if (timelineDeltaUs >= 0L) {
                        val predictedSourceUs = previousAnchor.sourceUs +
                            (timelineDeltaUs * previousAnchor.clipSpeed).toLong()
                        if (kotlin.math.abs(mappedSourceOffsetUs - predictedSourceUs) > 250_000L) {
                            seekRevision.incrementAndGet()
                        }
                    }
                }
                lastClockAnchor.set(
                    VideoClockAnchor(clock.positionUs, mappedSourceOffsetUs, mappedClipSpeed, clock.generation)
                )
                val decoderGeneration = clock.generation xor (seekRevision.get() shl 32)
                player.syncMasterClock(
                    clock.positionUs, clock.monotonicNs, clock.speed, clock.playing,
                    clock.positionUs, mappedSourceOffsetUs, mappedClipSpeed, decoderGeneration
                )
                kotlinx.coroutines.delay(16L)
            }
        }
    }

    LaunchedEffect(editor.playing, layer.p(PropId.SPEED), player, warm) {
        if (warm) return@LaunchedEffect
        player.setSpeed(layer.speedAt(editor.time))
        if (editor.playing) player.play() else player.pause()
    }

    // Observe playhead updates inside one coroutine. Keying this effect by
    // editor.time recreated it on every frame for every video layer.
    LaunchedEffect(editor.playing, layer.id, player, layer.start, layer.srcOffset, layer.p(PropId.SPEED), warm) {
        if (warm) return@LaunchedEffect
        var previousTimelineTime = editor.time
        // Scrubbing can emit positions faster than a decoder can seek. Cancel
        // obsolete requests immediately and let FfmpegVideoPlayer coalesce to
        // the newest source timestamp instead of walking through stale positions.
        androidx.compose.runtime.snapshotFlow { editor.time }.collectLatest { time ->
            val positionMs = (
                (layer.sourceElapsedAt(time) + layer.srcOffset).coerceAtLeast(0f) * 1000f
            ).toLong()
            player.updatePositionHint(positionMs)
            if (editor.playing) {
                if (time + 0.05f < previousTimelineTime) player.seekTo(positionMs)
            } else {
                player.seekTo(positionMs)
            }
            previousTimelineTime = time
        }
    }
}

private class GpuPreviewSurfaceView(
    context: Context,
    videoOutputWidth: Int,
    videoOutputHeight: Int,
    onGpuFailure: () -> Unit
) : GLSurfaceView(context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val attachedPlayers = ConcurrentHashMap<String, com.kinetic.app.engine.FfmpegVideoPlayer>()
    private val frameNotifications = AtomicInteger(0)
    private val pendingSurfaceDetaches = AtomicInteger(0)
    // A new source can become active at the exact moment the previous clip's
    // native decoder is still shutting down. Queue its Surface until teardown
    // completes so low-end devices never have two MediaCodec sessions racing
    // for their single hardware decoder slot.
    private val pendingVideoSurfaces = ConcurrentHashMap<String, Surface>()
    @Volatile private var rendererReleaseRequested = false
    @Volatile private var videoLayerIds: Set<String> = emptySet()

    private fun attachPendingVideoSurfaces() {
        if (rendererReleaseRequested || pendingSurfaceDetaches.get() != 0) return
        pendingVideoSurfaces.entries.toList().forEach { (id, surface) ->
            val player = attachedPlayers[id] ?: return@forEach
            if (pendingVideoSurfaces.remove(id, surface)) player.attachSurface(surface)
        }
    }

    private val gpuRenderer = CompositionGlRenderer(
        videoOutputWidth = videoOutputWidth,
        videoOutputHeight = videoOutputHeight,
        onGpuFailure = onGpuFailure,
        onVideoSurfaceAvailable = { id, surface ->
            mainHandler.post {
                Log.i("KineticVideo", "GL output Surface ready for layer $id")
                if (pendingSurfaceDetaches.get() != 0) {
                    pendingVideoSurfaces[id] = surface
                } else {
                    attachedPlayers[id]?.attachSurface(surface)
                }
            }
        },
        onFrameAvailable = { id ->
            attachedPlayers[id]?.markFrameAvailable()
            val count = frameNotifications.incrementAndGet()
            if (count <= 5) Log.i("KineticVideo", "SurfaceTexture frame notification #$count layer=$id")
            requestRender()
        }
    )
    init {
        setEGLContextClientVersion(3)
        // Let Android reclaim GL resources when a constrained phone backgrounds
        // the editor; larger devices can retain the context for faster resume.
        setPreserveEGLContextOnPause(!MediaWorkers.isConstrainedDevice)
        setRenderer(gpuRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        com.kinetic.app.engine.TextureLayers.onReady = { requestRender() }
        setBackgroundColor(android.graphics.Color.BLACK)
    }
    fun submit(scene: GpuScene) {
        gpuRenderer.submit(scene)
        val nextVideoIds = scene.layers.filter { it.isVideo }
            .mapTo(HashSet()) { it.videoOutputId ?: it.id }
        if (nextVideoIds != videoLayerIds) {
            videoLayerIds = nextVideoIds
            queueEvent { gpuRenderer.updateVideoLayers(nextVideoIds) }
        }
        requestRender()
    }
    fun attachVideo(id: String, player: com.kinetic.app.engine.FfmpegVideoPlayer) {
        attachedPlayers[id] = player
        queueEvent { gpuRenderer.ensureVideoOutput(id) }
    }
    fun invalidateVideoOutput(id: String) {
        queueEvent { gpuRenderer.invalidateVideoOutput(id) }
        requestRender()
    }
    fun detachVideo(id: String, player: com.kinetic.app.engine.FfmpegVideoPlayer) {
        attachedPlayers.remove(id, player)
        pendingSurfaceDetaches.incrementAndGet()
        player.detachSurface {
            val remaining = pendingSurfaceDetaches.decrementAndGet()
            if (rendererReleaseRequested) {
                if (remaining == 0) {
                    pendingVideoSurfaces.clear()
                    queueEvent { gpuRenderer.release() }
                }
            } else {
                mainHandler.post {
                    if (remaining == 0) attachPendingVideoSurfaces()
                }
                queueEvent {
                    // A new player may already have claimed this layer ID.
                    if (attachedPlayers[id] == null) {
                        pendingVideoSurfaces.remove(id)
                        gpuRenderer.releaseVideoOutput(id)
                    }
                }
            }
        }
    }
    fun releaseRenderer() {
        if (rendererReleaseRequested) return
        rendererReleaseRequested = true
        val players = attachedPlayers.values.toList()
        attachedPlayers.clear()
        if (players.isEmpty()) {
            if (pendingSurfaceDetaches.get() == 0) queueEvent { gpuRenderer.release() }
            return
        }
        players.forEach { player ->
            pendingSurfaceDetaches.incrementAndGet()
            player.detachSurface {
                if (pendingSurfaceDetaches.decrementAndGet() == 0) {
                    pendingVideoSurfaces.clear()
                    queueEvent { gpuRenderer.release() }
                }
            }
        }
    }
}

private class CompositionGlRenderer(
    private val videoOutputWidth: Int,
    private val videoOutputHeight: Int,
    private val onGpuFailure: () -> Unit,
    private val onVideoSurfaceAvailable: (String, Surface) -> Unit,
    private val onFrameAvailable: (String) -> Unit
) : GLSurfaceView.Renderer {
    @Volatile private var scene = GpuScene(emptyList(), null)
    private var program = 0
    private var solidProgram = 0
    private var externalProgram = 0
    private val videoOutputs = HashMap<String, VideoOutput>()
    private val liveEffects = GpuEffects.Live()
    // GPU source-frame texture cache: access-ordered and byte-budgeted. Inactive
    // textures remain warm for quick timeline revisits, but active scene textures
    // are protected from eviction while a frame is being composed.
    private val textures = LinkedHashMap<String, TextureEntry>(16, 0.75f, true)
    private var gpuTextureCacheBytes = 0L
    private val gpuTextureCacheBudgetBytes = if (MediaWorkers.isConstrainedDevice) {
        4L * 1024L * 1024L
    } else {
        24L * 1024L * 1024L
    }
    // Reuse frame geometry arrays on the GL thread to avoid per-frame heap
    // churn and garbage-collection pauses during composition playback.
    private val pointScratch = FloatArray(8)
    private val selectionScratch = FloatArray(8)
    private val textureIdScratch = IntArray(1)
    private val deleteTextureScratch = IntArray(1)
    private val activeTextureIds = HashSet<String>()
    private val fingerprintMatrixScratch = FloatArray(9)
    // Keep the original per-layer quad path rather than batching scene draws.
    private val quadScratch = FloatArray(16)
    private var compositionCacheAllocated = false
    private var cachedCompositionFingerprint = Long.MIN_VALUE
    private var viewportWidth = 1
    private var viewportHeight = 1
    @Volatile private var gpuFailureReported = false
    private var consecutiveFrameFailures = 0

    private fun reportGpuFailure(error: Throwable) {
        if (gpuFailureReported) return
        gpuFailureReported = true
        Log.e("KineticGpu", "GPU composition failed; switching to Canvas preview", error)
        Handler(Looper.getMainLooper()).post { onGpuFailure() }
    }

    private fun checkGlErrors(stage: String) {
        var error = GLES20.glGetError()
        if (error == GLES20.GL_NO_ERROR) return
        val errors = ArrayList<String>(2)
        while (error != GLES20.GL_NO_ERROR && errors.size < 8) {
            errors += "0x${error.toString(16)}"
            error = GLES20.glGetError()
        }
        throw IllegalStateException("OpenGL error during $stage: ${errors.joinToString()}")
    }

    private data class TextureEntry(val id: Int, val bitmap: Bitmap, val bytes: Long, val effectSignature: Int)
    private data class VideoOutput(
        val textureId: Int,
        val texture: SurfaceTexture,
        val surface: Surface,
        val transform: FloatArray = FloatArray(16),
        @Volatile var hasFrame: Boolean = false,
        val framePending: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false),
        var tracedFrameCount: Long = 0L,
        var lastTracedTimestampNs: Long = -1L,
        var arrivedNs: Long = 0L
    )
    fun submit(next: GpuScene) { scene = next }
    fun updateVideoLayers(ids: Set<String>) {
        // Do not destroy outputs merely because the playhead left a clip.
        // GpuVideoPlayerLayer owns the decoder lifetime and releases its output
        // only after FFmpeg has detached from the Surface.
        ids.forEach(::ensureVideoOutput)
    }
    fun ensureVideoOutput(id: String) {
        val existing = videoOutputs[id]
        if (existing != null) {
            // A player can attach after EGL created the output; hand the existing
            // Surface to every newly attached player.
            onVideoSurfaceAvailable(id, existing.surface)
            return
        }
        if (program == 0 || externalProgram == 0) return
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        if (names[0] == 0) return
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val texture = SurfaceTexture(names[0]).apply {
            setDefaultBufferSize(videoOutputWidth, videoOutputHeight)
        }
        val surface = Surface(texture)
        val output = VideoOutput(names[0], texture, surface)
        videoOutputs[id] = output
        texture.setOnFrameAvailableListener {
            output.hasFrame = true
            output.framePending.set(true)
            onFrameAvailable(id)
        }
        Log.i("KineticVideo", "Created OES output for layer $id at ${videoOutputWidth}x${videoOutputHeight}")
        onVideoSurfaceAvailable(id, surface)
    }
    fun releaseVideoOutput(id: String) {
        val output = videoOutputs.remove(id) ?: return
        runCatching { output.surface.release() }
        runCatching { output.texture.setOnFrameAvailableListener(null) }
        runCatching { output.texture.release() }
        GLES20.glDeleteTextures(1, intArrayOf(output.textureId), 0)
    }
    fun invalidateVideoOutput(id: String) {
        val output = videoOutputs[id] ?: return
        output.hasFrame = output.framePending.get()
        output.lastTracedTimestampNs = -1L
    }
    private fun refreshVideoFrames(): Long {
        var signature = -3750763034362895579L
        videoOutputs.forEach { (id, output) ->
            if (output.framePending.getAndSet(false)) {
                try {
                    output.texture.updateTexImage()
                    output.texture.getTransformMatrix(output.transform)
                    output.hasFrame = true
                    val timestampNs = output.texture.timestamp
                    if (timestampNs != output.lastTracedTimestampNs) {
                        output.lastTracedTimestampNs = timestampNs
                        val arrived = System.nanoTime()
                        if (output.arrivedNs != 0L) com.kinetic.app.engine.PlaybackStats.videoFrame(arrived - output.arrivedNs)
                        output.arrivedNs = arrived
                        output.tracedFrameCount++
                        if (output.tracedFrameCount <= 8L || output.tracedFrameCount % 30L == 0L) {
                            Log.i(
                                "KineticFrameTrace",
                                "surfaceFrames=${output.tracedFrameCount} output=$id texture=${output.textureId} timestampNs=$timestampNs"
                            )
                        }
                    }
                } catch (error: Throwable) {
                    Log.e("KineticVideo", "updateTexImage failed for layer $id", error)
                }
            }
            signature = (signature xor output.texture.timestamp) * 1099511628211L
            signature = (signature xor id.hashCode().toLong()) * 1099511628211L
        }
        return signature
    }

    private fun mixFingerprint(hash: Long, value: Long): Long =
        (hash xor value) * 1099511628211L

    /** Fingerprints every input that can change the composed output. */
    private fun sceneFingerprint(current: GpuScene, videoSignature: Long): Long {
        var hash = mixFingerprint(-3750763034362895579L, videoSignature)
        hash = mixFingerprint(hash, viewportWidth.toLong())
        hash = mixFingerprint(hash, viewportHeight.toLong())
        hash = mixFingerprint(hash, current.background.toLong())
        hash = mixFingerprint(hash, if (current.cacheAllowed) 1L else 0L)
        for (layer in current.layers) {
            hash = mixFingerprint(hash, layer.id.hashCode().toLong())
            hash = mixFingerprint(hash, System.identityHashCode(layer.bitmap).toLong())
            hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(layer.opacity).toLong())
            hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(layer.width).toLong())
            hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(layer.height).toLong())
            hash = mixFingerprint(hash, if (layer.mask) 1L else 0L)
            hash = mixFingerprint(hash, if (layer.grayscale) 1L else 0L)
            hash = mixFingerprint(hash, layer.blend.hashCode().toLong())
            hash = mixFingerprint(hash, if (layer.isVideo) 1L else 0L)
            layer.matrix.getValues(fingerprintMatrixScratch)
            for (value in fingerprintMatrixScratch) {
                hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(value).toLong())
            }
        }
        current.selected?.let { selected ->
            hash = mixFingerprint(hash, selected.id.hashCode().toLong())
            hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(selected.width).toLong())
            hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(selected.height).toLong())
            selected.matrix.getValues(fingerprintMatrixScratch)
            for (value in fingerprintMatrixScratch) {
                hash = mixFingerprint(hash, java.lang.Float.floatToIntBits(value).toLong())
            }
        }
        return hash
    }

    /** The native engine owns one byte-budgeted composition framebuffer. */
    private fun ensureCompositeTarget(width: Int, height: Int): Boolean {
        val cacheBudgetBytes = if (MediaWorkers.isConstrainedDevice) {
            8L * 1024L * 1024L
        } else {
            16L * 1024L * 1024L
        }
        val ready = NativeRenderEngine.nativeGlEnsureCompositionCache(
            width, height, cacheBudgetBytes
        )
        compositionCacheAllocated = ready
        if (!ready) cachedCompositionFingerprint = Long.MIN_VALUE
        return ready
    }

    private fun releaseCompositeTarget() {
        if (compositionCacheAllocated) {
            NativeRenderEngine.nativeGlReleaseCompositionCache()
        }
        compositionCacheAllocated = false
        cachedCompositionFingerprint = Long.MIN_VALUE
    }

    private fun presentCompositeTarget(): Boolean =
        NativeRenderEngine.nativeGlPresentCompositionCache(viewportWidth, viewportHeight)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // A recreated EGL context invalidates every texture/program from the old context.
        textures.clear()
        gpuTextureCacheBytes = 0L
        PreviewDiagnostics.setGpuTextureCacheBytes(0L)
        // The previous EGL context is gone; its GL names must not be deleted in
        // the new context, only forgotten.
        compositionCacheAllocated = false
        cachedCompositionFingerprint = Long.MIN_VALUE
        videoOutputs.values.forEach { output -> runCatching { output.surface.release(); output.texture.release() } }
        videoOutputs.clear()
        program = 0
        solidProgram = 0
        externalProgram = 0
        liveEffects.reset()
        liveEffects.warmUp()
        try {
            check(NativeRenderEngine.available && NativeRenderEngine.nativeGlInit()) {
                "Native OpenGL renderer initialization failed"
            }
            checkGlErrors("renderer initialization")
            // Non-zero sentinels keep the existing lifecycle checks compact;
            // all shader programs and draw calls are owned by the C++ renderer.
            program = 1
            solidProgram = 1
            externalProgram = if (NativeRenderEngine.nativeGlHasExternalVideo()) 1 else 0
            if (externalProgram == 0) {
                Log.w("KineticGpu", "GLES3 core renderer active; external OES video unavailable, using cached video frames")
            }
        } catch (error: Throwable) {
            program = 0
            solidProgram = 0
            externalProgram = 0
            reportGpuFailure(error)
        }
        if (program != 0) scene.layers.filter { it.isVideo }.forEach { ensureVideoOutput(it.id) }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val began = System.nanoTime()
        renderFrame()
        com.kinetic.app.engine.PlaybackStats.draw(System.nanoTime() - began)
    }

    private fun renderFrame() {
        val startedNs = System.nanoTime()
        try {
            if (program == 0) return

            // SurfaceTexture/driver callbacks can leave a stale GL error from
            // outside this frame. Drain it before measuring our own commands so
            // one unrelated error cannot permanently disable effect rendering.
            var staleError = GLES20.glGetError()
            var staleCount = 0
            while (staleError != GLES20.GL_NO_ERROR && staleCount < 8) {
                Log.w("KineticGpu", "Ignoring pre-existing GL error 0x${staleError.toString(16)}")
                staleError = GLES20.glGetError()
                staleCount++
            }

            // Render directly to the GLSurfaceView window framebuffer.
            // The previous paused-preview FBO/blit cache could report a
            // successful present while leaving the device preview black on
            // some GLES drivers. Visual layers must not depend on that cache.
            if (compositionCacheAllocated) releaseCompositeTarget()
            cachedCompositionFingerprint = Long.MIN_VALUE

            val current = scene
            refreshVideoFrames()
            NativeRenderEngine.nativeGlBeginFrame(
                current.background, viewportWidth, viewportHeight, false
            )
            checkGlErrors("begin frame")

            activeTextureIds.clear()
            for (layer in current.layers) {
                if (!layer.isVideo && layer.bitmap != null) activeTextureIds.add(layer.id)
            }

            val scale = minOf(
                viewportWidth.toFloat() / COMP_W.toFloat(),
                viewportHeight.toFloat() / COMP_H.toFloat()
            )
            val offsetX = (viewportWidth - COMP_W * scale) / 2f
            val offsetY = (viewportHeight - COMP_H * scale) / 2f

            liveEffects.begin()
            sceneTime = current.time
            drawComposition(current.layers, scale, offsetX, offsetY)
            liveEffects.end()
            checkGlErrors("composition draw")
            trimGpuTextureCache(activeTextureIds)
            current.selected?.let { drawSelection(it, scale, offsetX, offsetY) }
            checkGlErrors("selection draw")
            // A single transient driver/texture error should skip one frame,
            // not permanently switch to the CPU renderer (which cannot apply
            // the full effect stack). Fall back only after repeated failures.
            consecutiveFrameFailures = 0
        } catch (error: Throwable) {
            consecutiveFrameFailures++
            if (consecutiveFrameFailures >= 3) {
                reportGpuFailure(error)
            } else {
                Log.w(
                    "KineticGpu",
                    "Transient composition frame failure " +
                        "$consecutiveFrameFailures/3; keeping GPU effects renderer alive",
                    error
                )
            }
        } finally {
            PreviewDiagnostics.recordGlFrame(System.nanoTime() - startedNs)
        }
    }

    /**
     * Draw the ordered scene using the established per-layer GLES calls.
     * This avoids the newer packed native batch/transform path.
     */
    private var sceneTime = 0f

    private fun drawLiveEffects(layer: GpuLayer, output: VideoOutput, scale: Float, ox: Float, oy: Float): Boolean {
        if (layer.effectStack.isEmpty() || !GpuEffects.isLive(layer.effectStack)) return false
        val maxEdge = if (MediaWorkers.isConstrainedDevice) 448f else 540f
        if (layer.width <= 0f || layer.height <= 0f) return false
        val edge = minOf(maxEdge, maxOf(videoOutputWidth, videoOutputHeight).toFloat())
        val shrink = edge / maxOf(layer.width, layer.height)
        val width = (layer.width * shrink).roundToInt().coerceAtLeast(16)
        val height = (layer.height * shrink).roundToInt().coerceAtLeast(16)
        val result = liveEffects.process(
            layer.videoOutputId ?: layer.id, layer.effectStack, sceneTime, width, height, layer.width, layer.height, sceneTime - layer.start
        ) {
            NativeRenderEngine.nativeGlDrawExternalTexture(
                output.textureId,
                floatArrayOf(-1f, -1f, 0f, 0f, -1f, 1f, 0f, 1f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 1f),
                1f, 0f, output.transform, 0
            )
        }
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        if (result == null) return false
        val left = if (layer.mask) 0f else -result.left
        val top = if (layer.mask) 0f else -result.top
        val right = if (layer.mask) layer.width * 0.8f else layer.width + result.left
        val bottom = if (layer.mask) layer.height * 0.8f else layer.height + result.top
        val uvMax = if (layer.mask) 0.8f else 1f
        val points = pointScratch
        points[0] = left; points[1] = top
        points[2] = left; points[3] = bottom
        points[4] = right; points[5] = top
        points[6] = right; points[7] = bottom
        layer.matrix.mapPoints(points)
        val data = quadScratch
        data[0] = ndcX(points[0], scale, ox); data[1] = ndcY(points[1], scale, oy); data[2] = 0f; data[3] = 0f
        data[4] = ndcX(points[2], scale, ox); data[5] = ndcY(points[3], scale, oy); data[6] = 0f; data[7] = uvMax
        data[8] = ndcX(points[4], scale, ox); data[9] = ndcY(points[5], scale, oy); data[10] = uvMax; data[11] = 0f
        data[12] = ndcX(points[6], scale, ox); data[13] = ndcY(points[7], scale, oy); data[14] = uvMax; data[15] = uvMax
        NativeRenderEngine.nativeGlDrawTexture(
            result.textureId, data, layer.opacity, if (layer.grayscale) 1f else 0f,
            blendModeCode(layer.blend)
        )
        return true
    }

    private fun drawComposition(layers: List<GpuLayer>, scale: Float, ox: Float, oy: Float) {
        for (layer in layers) {
            if (layer.isVideo) drawVideoLayer(layer, scale, ox, oy)
            else drawLayer(layer, scale, ox, oy)
        }
    }

    private fun drawLayer(layer: GpuLayer, scale: Float, ox: Float, oy: Float) {
        val bitmap = layer.bitmap ?: return
        drawBitmapLayer(layer, bitmap, scale, ox, oy)
    }

    private fun drawBitmapLayer(layer: GpuLayer, bitmap: Bitmap, scale: Float, ox: Float, oy: Float) {
        if (bitmap.isRecycled || layer.opacity <= 0f) return
        val texture = textureFor(layer.id, bitmap) ?: return
        val right = if (layer.mask) layer.width * 0.8f else layer.width
        val bottom = if (layer.mask) layer.height * 0.8f else layer.height
        val uvMax = if (layer.mask) 0.8f else 1f
        val points = pointScratch
        points[0] = 0f; points[1] = 0f
        points[2] = 0f; points[3] = bottom
        points[4] = right; points[5] = 0f
        points[6] = right; points[7] = bottom
        layer.matrix.mapPoints(points)
        val data = quadScratch
        data[0] = ndcX(points[0], scale, ox); data[1] = ndcY(points[1], scale, oy); data[2] = 0f; data[3] = 0f
        data[4] = ndcX(points[2], scale, ox); data[5] = ndcY(points[3], scale, oy); data[6] = 0f; data[7] = uvMax
        data[8] = ndcX(points[4], scale, ox); data[9] = ndcY(points[5], scale, oy); data[10] = uvMax; data[11] = 0f
        data[12] = ndcX(points[6], scale, ox); data[13] = ndcY(points[7], scale, oy); data[14] = uvMax; data[15] = uvMax
        NativeRenderEngine.nativeGlDrawTexture(
            texture, data, layer.opacity, if (layer.grayscale) 1f else 0f,
            blendModeCode(layer.blend)
        )
    }

    private fun drawVideoLayer(layer: GpuLayer, scale: Float, ox: Float, oy: Float) {
        val output = videoOutputs[layer.videoOutputId ?: layer.id]
        if (layer.opacity <= 0f) return
        if (output == null || !output.hasFrame || externalProgram == 0) {
            // Show the cached segment-start frame while FFmpeg opens the clip.
            if (layer.bitmap != null) drawBitmapLayer(layer, layer.bitmap, scale, ox, oy)
            return
        }
        if (drawLiveEffects(layer, output, scale, ox, oy)) return
        val right = if (layer.mask) layer.width * 0.8f else layer.width
        val bottom = if (layer.mask) layer.height * 0.8f else layer.height
        val uvMax = if (layer.mask) 0.8f else 1f
        val points = pointScratch
        points[0] = 0f; points[1] = 0f
        points[2] = 0f; points[3] = bottom
        points[4] = right; points[5] = 0f
        points[6] = right; points[7] = bottom
        layer.matrix.mapPoints(points)
        val data = quadScratch
        data[0] = ndcX(points[0], scale, ox); data[1] = ndcY(points[1], scale, oy); data[2] = 0f; data[3] = 0f
        data[4] = ndcX(points[2], scale, ox); data[5] = ndcY(points[3], scale, oy); data[6] = 0f; data[7] = uvMax
        data[8] = ndcX(points[4], scale, ox); data[9] = ndcY(points[5], scale, oy); data[10] = uvMax; data[11] = 0f
        data[12] = ndcX(points[6], scale, ox); data[13] = ndcY(points[7], scale, oy); data[14] = uvMax; data[15] = uvMax
        NativeRenderEngine.nativeGlDrawExternalTexture(
            output.textureId, data, layer.opacity, if (layer.grayscale) 1f else 0f,
            output.transform, blendModeCode(layer.blend)
        )
    }

    private fun textureFor(layerId: String, bitmap: Bitmap): Int? {
        // All CPU effects are completed before texture upload. Never process
        // pixels on the GL thread.
        val effectSignature = 0
        val old = textures[layerId]
        if (old != null && old.bitmap === bitmap && old.effectSignature == effectSignature && old.id != 0) return old.id
        if (old != null && old.id != 0 && old.bitmap.width == bitmap.width && old.bitmap.height == bitmap.height &&
            old.bitmap.config == bitmap.config && old.bytes == bitmap.byteCount.toLong()
        ) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, old.id)
            val startedNs = System.nanoTime()
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            PreviewDiagnostics.recordGpuTextureUpload(System.nanoTime() - startedNs)
            textures[layerId] = TextureEntry(old.id, bitmap, old.bytes, effectSignature)
            return old.id
        }
        if (old != null) {
            GLES20.glDeleteTextures(1, intArrayOf(old.id), 0)
            gpuTextureCacheBytes = (gpuTextureCacheBytes - old.bytes).coerceAtLeast(0L)
            textures.remove(layerId)
        }
        textureIdScratch[0] = 0
        GLES20.glGenTextures(1, textureIdScratch, 0)
        val textureId = textureIdScratch[0]
        if (textureId == 0) return null
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val uploadStartedNs = System.nanoTime()
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        PreviewDiagnostics.recordGpuTextureUpload(System.nanoTime() - uploadStartedNs)
        val bytes = bitmap.byteCount.toLong().coerceAtLeast(0L)
        textures[layerId] = TextureEntry(textureId, bitmap, bytes, effectSignature)
        gpuTextureCacheBytes += bytes
        PreviewDiagnostics.setGpuTextureCacheBytes(gpuTextureCacheBytes)
        return textureId
    }

    private fun trimGpuTextureCache(protectedIds: Set<String>) {
        if (gpuTextureCacheBytes <= gpuTextureCacheBudgetBytes) return
        val iterator = textures.entries.iterator()
        while (iterator.hasNext() && gpuTextureCacheBytes > gpuTextureCacheBudgetBytes) {
            val entry = iterator.next()
            if (entry.key in protectedIds) continue
            deleteTextureScratch[0] = entry.value.id
            GLES20.glDeleteTextures(1, deleteTextureScratch, 0)
            gpuTextureCacheBytes = (gpuTextureCacheBytes - entry.value.bytes).coerceAtLeast(0L)
            iterator.remove()
        }
        PreviewDiagnostics.setGpuTextureCacheBytes(gpuTextureCacheBytes)
    }

    private fun drawSelection(layer: GpuLayer, scale: Float, ox: Float, oy: Float) {
        val p = pointScratch
        p[0] = 0f; p[1] = 0f
        p[2] = layer.width; p[3] = 0f
        p[4] = layer.width; p[5] = layer.height
        p[6] = 0f; p[7] = layer.height
        layer.matrix.mapPoints(p)
        val data = selectionScratch
        data[0] = ndcX(p[0], scale, ox); data[1] = ndcY(p[1], scale, oy)
        data[2] = ndcX(p[2], scale, ox); data[3] = ndcY(p[3], scale, oy)
        data[4] = ndcX(p[4], scale, ox); data[5] = ndcY(p[5], scale, oy)
        data[6] = ndcX(p[6], scale, ox); data[7] = ndcY(p[7], scale, oy)
        NativeRenderEngine.nativeGlDrawSelection(data)
    }

    private fun blendModeCode(mode: String): Int = when (mode) {
        "Multiply" -> 1
        "Screen" -> 2
        "Add" -> 3
        else -> 0
    }

    private fun ndcX(x: Float, scale: Float, ox: Float) = ((ox + x * scale) / viewportWidth) * 2f - 1f
    private fun ndcY(y: Float, scale: Float, oy: Float) = 1f - ((oy + y * scale) / viewportHeight) * 2f

    fun release() {
        videoOutputs.keys.toList().forEach(::releaseVideoOutput)
        releaseCompositeTarget()
        if (textures.isNotEmpty()) {
            GLES20.glDeleteTextures(textures.size, textures.values.map { it.id }.toIntArray(), 0)
            textures.clear()
            gpuTextureCacheBytes = 0L
            PreviewDiagnostics.setGpuTextureCacheBytes(0L)
        }
        NativeRenderEngine.nativeGlRelease()
        program = 0; solidProgram = 0; externalProgram = 0
    }


}

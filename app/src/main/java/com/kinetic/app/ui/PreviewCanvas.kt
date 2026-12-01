package com.kinetic.app.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.DashPathEffect
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.PrefetchTarget
import com.kinetic.app.data.SmartFrameCache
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
import com.kinetic.app.model.VectorPoint
import com.kinetic.app.model.sourceElapsedAt
import com.kinetic.app.model.speedAt
import com.kinetic.app.model.layerMatrixInto
import com.kinetic.app.engine.EffectStackRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Path as AndroidPath

private class CpuPreviewClock {
    @Volatile var timeSec: Float = 0f
    @Volatile var playing: Boolean = false
}

@Composable
fun CpuPreviewCanvas(
    editor: EditorState,
    modifier: Modifier = Modifier,
    directVideoLayerId: String? = null
) {
    val ctx = LocalContext.current
    val bitmaps = remember { mutableStateMapOf<String, Bitmap>() }
    val effectedBitmaps = remember { mutableStateMapOf<String, Bitmap>() }
    // Room (layer units: left, top, right, bottom) that a clip's effects painted outside its bounds.
    val effectMargins = remember { mutableMapOf<String, FloatArray>() }
    // Effected rasters of text and shape layers, with their margins.
    val vectorEffected = remember { mutableStateMapOf<String, EffectStackRunner.Effected>() }
    val vectorKeys = remember { mutableMapOf<String, Long>() }
    // Processed composition snapshots of adjustment layers (what lies beneath, after their effects).
    val adjustmentFrames = remember { mutableStateMapOf<String, Bitmap>() }
    val adjustmentKeys = remember { mutableMapOf<String, Long>() }
    val previewClock = remember(editor) { CpuPreviewClock() }
    val mediaLayers = editor.previewLayers.filter {
        it.id != directVideoLayerId && it.uri != null && (it.type == LayerType.IMAGE || it.type == LayerType.VIDEO)
    }
    val mediaLayerSignature = mediaLayers.map {
        "${it.id}|${it.uri}|${it.type}|${it.start}|${it.duration}|${it.srcOffset}|${it.p(PropId.SPEED)}|${it.visible}|${it.effectStack.hashCode()}"
    }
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
    // CPU preview decodes every video layer to bitmaps. Reduce the sampling
    // workload before several decoders compete with the compositor for CPU.
    val videoLayerCount = mediaLayers.count { it.type == LayerType.VIDEO }
    val layeredPreviewFps = when {
        MediaWorkers.isConstrainedDevice && videoLayerCount >= 5 -> 8
        MediaWorkers.isConstrainedDevice && videoLayerCount >= 3 -> 10
        MediaWorkers.isConstrainedDevice && videoLayerCount >= 2 -> 12
        videoLayerCount >= 5 -> 12
        videoLayerCount >= 3 -> 16
        else -> MediaLoader.CPU_PREVIEW_SAMPLE_FPS
    }
    val layeredPreviewEdge = if (MediaWorkers.isConstrainedDevice && videoLayerCount >= 5) 240 else 320

    // Observe the master clock outside composition. Updating this volatile
    // holder does not invalidate the editor UI on every playback tick.
    LaunchedEffect(editor, previewClock) {
        snapshotFlow { editor.time to editor.playing }.collect { (time, playing) ->
            previewClock.timeSec = time
            previewClock.playing = playing
        }
    }

    // One latest-only decode loop serves all media layers. A single worker is
    // the safe limit on this device class; per-layer polling coroutines used
    // to queue obsolete frame requests behind blocking native decodes.
    LaunchedEffect(mediaLayerSignature) {
        for (videoLayer in mediaLayers) {
            if (videoLayer.type != LayerType.VIDEO) continue
            val videoUri = videoLayer.uri ?: continue
            val layerFps = if (EffectStackRunner.hasPictureEffects(videoLayer.effectStack) && MediaWorkers.isConstrainedDevice) {
                minOf(12, layeredPreviewFps)
            } else layeredPreviewFps
            val effected = EffectStackRunner.hasPictureEffects(videoLayer.effectStack)
            SmartFrameCache.startPrefetch(
                this, ctx, Uri.parse(videoUri), layerFps,
                edgeOf = { playing ->
                    if (effected || playing || MediaWorkers.isConstrainedDevice) {
                        if (playing && videoLayerCount >= 5 && MediaWorkers.isConstrainedDevice) 240 else layeredPreviewEdge
                    } else 640
                }
            ) {
                val now = previewClock.timeSec
                when {
                    !videoLayer.visible -> null
                    videoLayer.activeAt(now) -> PrefetchTarget(
                        ((videoLayer.sourceElapsedAt(now) + videoLayer.srcOffset).coerceAtLeast(0f) * layerFps).toInt(),
                        previewClock.playing, videoLayer.speedAt(now), false
                    )
                    videoLayer.start > now && videoLayer.start - now < 1.5f -> PrefetchTarget(
                        (videoLayer.srcOffset.coerceAtLeast(0f) * layerFps).toInt(),
                        previewClock.playing, videoLayer.speedAt(videoLayer.start), true
                    )
                    else -> null
                }
            }
        }
        val validIds = mediaLayers.map { it.id }.toSet()
        effectedBitmaps.keys.toList().filterNot { it in validIds }.forEach { id ->
            val source = bitmaps[id]
            val old = effectedBitmaps.remove(id)
            if (old != null && old !== source && !old.isRecycled) old.recycle()
        }
        bitmaps.keys.toList().filterNot { it in validIds }.forEach { bitmaps.remove(it) }
        effectMargins.keys.toList().filterNot { it in validIds }.forEach { effectMargins.remove(it) }
        val lastRequests = mutableMapOf<String, Pair<Int, Int>>()
        val retryAfterNs = mutableMapOf<String, Long>()

        while (true) {
            val timelineTime = previewClock.timeSec
            val playing = previewClock.playing
            var hadActiveMedia = false

            for (layer in mediaLayers) {
                val rawUri = layer.uri ?: continue
                if (!layer.visible || !layer.activeAt(timelineTime)) {
                    // Keep the most recently decoded frame warm while this clip
                    // is outside the playhead. On re-entry it can cover decoder
                    // startup latency instead of flashing the missing-frame fill.
                    lastRequests.remove(layer.id)
                    continue
                }
                hadActiveMedia = true

                val sourceTime = if (layer.type == LayerType.VIDEO) {
                    (layer.sourceElapsedAt(timelineTime) + layer.srcOffset).coerceAtLeast(0f)
                } else 0f
                // CPU effects are expensive on low-memory phones. Limit effect-bearing
                // preview frames to 12 fps instead of queuing 20 fps of native work.
                val sampleFps = if (EffectStackRunner.hasPictureEffects(layer.effectStack) && MediaWorkers.isConstrainedDevice) {
                    minOf(12, layeredPreviewFps)
                } else layeredPreviewFps
                val bucket = if (layer.type == LayerType.VIDEO) {
                    (sourceTime * sampleFps.toFloat()).toInt()
                } else 0
                val frameEdge = if (
                    EffectStackRunner.hasPictureEffects(layer.effectStack) ||
                    (layer.type == LayerType.VIDEO && (playing || MediaWorkers.isConstrainedDevice))
                ) {
                    if (layer.type == LayerType.VIDEO && playing && videoLayerCount >= 5 && MediaWorkers.isConstrainedDevice) 240
                    else layeredPreviewEdge
                } else 640
                val requestKey = bucket to frameEdge
                if (lastRequests[layer.id] == requestKey) {
                    val retryAt = retryAfterNs[layer.id]
                    if (retryAt == null || System.nanoTime() < retryAt) continue
                } else {
                    retryAfterNs.remove(layer.id)
                }
                lastRequests[layer.id] = requestKey

                val frame = if (layer.type == LayerType.VIDEO) {
                    SmartFrameCache.fetch(ctx, Uri.parse(rawUri), sourceTime, sampleFps, frameEdge, playing, !playing)
                } else MediaLoader.bitmapFor(
                    ctx,
                    Uri.parse(rawUri),
                    layer.type,
                    sourceTime,
                    sampleFps = sampleFps,
                    maxEdge = frameEdge,
                    persistToDisk = !playing
                )

                // The decode may finish after the playhead moved. Drop stale
                // output rather than publishing it over a newer frame.
                val currentTime = previewClock.timeSec
                val currentSourceTime = if (layer.type == LayerType.VIDEO) {
                    (layer.sourceElapsedAt(currentTime) + layer.srcOffset).coerceAtLeast(0f)
                } else 0f
                val currentBucket = if (layer.type == LayerType.VIDEO) {
                    (currentSourceTime * sampleFps.toFloat()).toInt()
                } else 0
                val currentEdge = if (
                    EffectStackRunner.hasPictureEffects(layer.effectStack) ||
                    (layer.type == LayerType.VIDEO &&
                        (previewClock.playing || MediaWorkers.isConstrainedDevice))
                ) {
                    if (layer.type == LayerType.VIDEO && previewClock.playing &&
                        videoLayerCount >= 5 && MediaWorkers.isConstrainedDevice) 240
                    else layeredPreviewEdge
                } else 640
                // A decode can finish long after its request became obsolete. Never
                // publish a frame for a clip that the playhead has already left, and
                // never let a frame several samples behind replace a newer preview.
                // One-bucket tolerance avoids rejecting every frame on slower devices.
                val stillActive = layer.visible && layer.activeAt(currentTime)
                val requestStillRelevant = currentBucket >= bucket &&
                    currentBucket - bucket <= 1
                if (frame == null) {
                    // A transient retriever miss must not permanently suppress this bucket.
                    retryAfterNs[layer.id] = System.nanoTime() + 80_000_000L
                } else {
                    retryAfterNs.remove(layer.id)
                }
                if (frame != null && stillActive && requestStillRelevant &&
                    currentEdge == frameEdge
                ) {
                    bitmaps[layer.id] = frame
                }
            }

            delay(if (hadActiveMedia) 16L else 40L)
        }
    }

    // No runtime warmup: imported video frames are read from the persistent disk cache.

    // Effect pixels are processed by the independent native CPU engine. This
    // worker is latest-only and samples animated effects at the preview rate;
    // no effect shader or Kotlin pixel-processing fallback is involved.
    LaunchedEffect(mediaLayerSignature) {
        if (mediaLayers.none { layer -> EffectStackRunner.hasPictureEffects(layer.effectStack) }) return@LaunchedEffect
        val lastProcessed = mutableMapOf<String, Long>()
        while (true) {
            val timelineTime = previewClock.timeSec
            val playing = previewClock.playing
            for (layer in mediaLayers) {
                if (!layer.visible || !layer.activeAt(timelineTime)) {
                    effectMargins.remove(layer.id)
                    continue
                }
                val source = bitmaps[layer.id] ?: continue
                val activeEffects = EffectStackRunner.pictureEffects(layer.effectStack).take(12)
                if (activeEffects.isEmpty()) {
                    val previous = effectedBitmaps.remove(layer.id)
                    if (previous != null && previous !== source && !previous.isRecycled) previous.recycle()
                    effectMargins.remove(layer.id)
                    lastProcessed.remove(layer.id)
                    continue
                }
                val timeDependent = EffectStackRunner.isTimeDependent(activeEffects)
                val effectSampleFps = minOf(layerLoadFps, if (MediaWorkers.isConstrainedDevice) 12 else MediaLoader.CPU_PREVIEW_SAMPLE_FPS)
                val timeBucket = if (timeDependent) (timelineTime * effectSampleFps).toInt() else 0
                var key = System.identityHashCode(source).toLong()
                key = (key * 31L) + activeEffects.hashCode().toLong()
                key = (key * 31L) + timeBucket.toLong()
                if (lastProcessed[layer.id] == key) continue
                val maxPixels = if (MediaWorkers.isConstrainedDevice) 1_500_000 else 4_000_000
                val result = withContext(Dispatchers.Default) {
                    EffectStackRunner.processBitmapGrown(
                        source, activeEffects, timelineTime, timelineTime - layer.start,
                        editor.compSettings.fps.toFloat(), layer.width, layer.height, maxPixels
                    )
                }
                if (bitmaps[layer.id] === source && previewClock.timeSec.let { !timeDependent || (it * effectSampleFps).toInt() == timeBucket }) {
                    val next = result?.bitmap ?: source
                    val previous = effectedBitmaps.put(layer.id, next)
                    if (previous != null && previous !== source && previous !== next && !previous.isRecycled) previous.recycle()
                    if (result != null && result.grown) effectMargins[layer.id] = floatArrayOf(result.left, result.top, result.right, result.bottom)
                    else effectMargins.remove(layer.id)
                    lastProcessed[layer.id] = key
                } else {
                    if (result != null && !result.bitmap.isRecycled) result.bitmap.recycle()
                }
            }
            delay(if (playing) 40L else 80L)
        }
    }

    // Text and shape layers take effects too: rasterize, process, and draw the result in place
    // of the plain vector drawing. Old results are left to the GC rather than recycled, because
    // the draw pass may still hold them.
    val vectorSignature = editor.previewLayers.filter {
        it.type == LayerType.TEXT || it.type == LayerType.SHAPE || it.type == LayerType.PARTICULAR
    }.map {
        "${it.id}|${it.text}|${it.textStyle.hashCode()}|${it.textAnimators.hashCode()}|${it.textPropsHash()}|${it.color}|${it.width}|${it.height}|${it.shapeKind}|${it.vectorClosed}|${it.vectorPoints.hashCode()}|${it.particles.hashCode()}|${it.props.filterKeys { id -> id.isParticleProp }.hashCode()}|${if (it.type == LayerType.PARTICULAR) (previewClock.timeSec * editor.fps).toInt() else 0}|${it.visible}|${it.start}|${it.duration}|${it.effectStack.hashCode()}"
    }
    LaunchedEffect(vectorSignature) {
        while (true) {
            val time = previewClock.timeSec
            val playing = previewClock.playing
            val effectById = editor.previewLayers.associateBy { it.id }
            for (layer in editor.previewLayers) {
                if (layer.type != LayerType.TEXT && layer.type != LayerType.SHAPE && layer.type != LayerType.PARTICULAR) continue
                val stack = EffectStackRunner.pictureEffects(layer.effectStack).take(12)
                if (stack.isEmpty() || !layer.visible || !layer.activeAt(time)) {
                    vectorEffected.remove(layer.id)
                    vectorKeys.remove(layer.id)
                    continue
                }
                val timeDependent = EffectStackRunner.isTimeDependent(stack)
                val bucketFps = minOf(layerLoadFps, if (MediaWorkers.isConstrainedDevice) 12 else 24)
                val bucket = if (layer.type == LayerType.PARTICULAR || timeDependent || layer.textIsAnimated) (time * bucketFps).toInt() else 0
                var key = layer.text.hashCode().toLong() * 31L + layer.textStyle.hashCode() * 17L + layer.textAnimators.hashCode() + layer.textPropsHash()
                if (layer.textStyle.pathOnMask) key = key * 31L + layer.maskPath.hashCode()
                key = key * 31L + layer.color + layer.width.hashCode() + layer.height.hashCode() + layer.shapeKind.hashCode()
                key = key * 31L + layer.vectorPointsAt(time).hashCode() + layer.vectorClosed.hashCode()
                key = key * 31L + layer.particles.hashCode() + layer.props.filterKeys { it.isParticleProp }.hashCode()
                key = key * 31L + effectById.hashCode()
                key = key * 31L + stack.hashCode() + bucket
                if (vectorKeys[layer.id] == key) continue
                val maxEdge = if (MediaWorkers.isConstrainedDevice) 320 else 768
                val maxPixels = if (MediaWorkers.isConstrainedDevice) 1_000_000 else 3_000_000
                val result = withContext(Dispatchers.Default) {
                    val raster = LayerRaster.render(layer, time, maxEdge, byId = effectById) ?: return@withContext null
                    try {
                        EffectStackRunner.processBitmapGrown(
                            raster, stack, time, time - layer.start, editor.compSettings.fps.toFloat(),
                            layer.width, layer.height, maxPixels
                        )
                    } finally { raster.recycle() }
                }
                if (result != null) vectorEffected[layer.id] = result else vectorEffected.remove(layer.id)
                vectorKeys[layer.id] = key
            }
            delay(if (playing) maxOf(40L, 1000L / layerLoadFps) else 80L)
        }
    }


    val shapePaths = remember { mutableMapOf<String, android.graphics.Path>() }
    val layerSnapshot = editor.previewLayers
    val layerLookup = remember(layerSnapshot) { layerSnapshot.associateBy { it.id } }
    val destinationRects = remember(layerSnapshot) {
        layerSnapshot.associate { it.id to RectF(0f, 0f, it.width, it.height) }
    }
    val layerMatrices = remember(layerSnapshot) { mutableMapOf<String, Matrix>() }
    val matrixScratch = remember(layerSnapshot) { mutableMapOf<Int, Matrix>() }
    val selectionPath = remember { AndroidPath() }
    val selectionPoints = remember { FloatArray(8) }
    val selectionAnchor = remember { FloatArray(2) }
    val grayscaleFilter = remember {
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
    val blendModes = remember {
        mapOf(
            "Multiply" to PorterDuffXfermode(PorterDuff.Mode.MULTIPLY),
            "Screen" to PorterDuffXfermode(PorterDuff.Mode.SCREEN),
            "Add" to PorterDuffXfermode(PorterDuff.Mode.ADD)
        )
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true } }
    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; textSize = 120f; typeface = Typeface.DEFAULT_BOLD
        }
    }
    val outline = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3F95F7.toInt() }
    }

    // Adjustment layers apply their effects to the whole composition beneath them: flatten those
    // layers (after their own effects), run the stack, and draw the result at the layer's position.
    val adjustmentSignature = editor.previewLayers.filter { it.type == LayerType.ADJUSTMENT }.map {
        "${it.id}|${it.visible}|${it.start}|${it.duration}|${it.effectStack.hashCode()}"
    }
    LaunchedEffect(adjustmentSignature) {
        while (true) {
            val time = previewClock.timeSec
            val playing = previewClock.playing
            for ((index, adj) in editor.previewLayers.withIndex()) {
                if (adj.type != LayerType.ADJUSTMENT) continue
                val stack = EffectStackRunner.pictureEffects(adj.effectStack).take(12)
                if (stack.isEmpty() || !adj.visible || !adj.activeAt(time)) {
                    adjustmentFrames.remove(adj.id)
                    adjustmentKeys.remove(adj.id)
                    continue
                }
                val below = editor.previewLayers.drop(index + 1).asReversed()
                val sampleFps = if (MediaWorkers.isConstrainedDevice) 12 else 24
                val animatedBelow = below.any { l ->
                    l.motionBlur || l.textIsAnimated || l.type == LayerType.PARTICULAR ||
                        l.props.values.any { it.keys.isNotEmpty() } ||
                        l.effectStack.any { effect -> effect.parameterKeys.values.any { it.isNotEmpty() } }
                }
                val timeDependent = EffectStackRunner.isTimeDependent(stack) || animatedBelow
                var key = editor.previewLayersHash.toLong()
                key = key * 31L + stack.hashCode() +
                    if (timeDependent) (time * sampleFps).toInt().toLong() else 0L
                below.forEach { l ->
                    key = key * 31L + System.identityHashCode(effectedBitmaps[l.id] ?: bitmaps[l.id] ?: vectorEffected[l.id]?.bitmap)
                }
                if (adjustmentKeys[adj.id] == key) continue
                val maxEdge = if (MediaWorkers.isConstrainedDevice) 480 else 960
                val result = withContext(Dispatchers.Default) {
                    val flat = CompositeSnapshot.render(below, time, editor.compSettings.background.toInt(), maxEdge) { l ->
                        when (l.type) {
                            LayerType.IMAGE, LayerType.VIDEO -> {
                                val bmp = effectedBitmaps[l.id] ?: bitmaps[l.id] ?: return@render null
                                val base = destinationRects[l.id] ?: RectF(0f, 0f, l.width, l.height)
                                val m = effectMargins[l.id]
                                SnapshotPiece(bmp, if (m != null && effectedBitmaps[l.id] === bmp)
                                    RectF(base.left - m[0], base.top - m[1], base.right + m[2], base.bottom + m[3]) else base)
                            }
                            LayerType.TEXT, LayerType.SHAPE -> {
                                val fx = vectorEffected[l.id]?.takeIf { !it.bitmap.isRecycled }
                                if (fx != null) SnapshotPiece(fx.bitmap, RectF(-fx.left, -fx.top, l.width + fx.right, l.height + fx.bottom))
                                else LayerRaster.render(l, time, 512)?.let { SnapshotPiece(it, RectF(0f, 0f, l.width, l.height), temporary = true) }
                            }
                            else -> null
                        }
                    } ?: return@withContext null
                    val processed = EffectStackRunner.processBitmap(
                        flat, stack, time, time - adj.start, editor.compSettings.fps.toFloat(), COMP_W, COMP_H, adjustment = true
                    )
                    if (processed != null) flat.recycle()
                    processed ?: flat
                }
                if (result != null) adjustmentFrames[adj.id] = result else adjustmentFrames.remove(adj.id)
                adjustmentKeys[adj.id] = key
            }
            delay(if (playing) 40L else 100L)
        }
    }

    Canvas(
        if (directVideoLayerId == null) modifier.background(Color(editor.compSettings.background)) else modifier
    ) {
        val drawStartedNs = System.nanoTime()
        val s = minOf(size.width / COMP_W, size.height / COMP_H)
        val ox = (size.width - COMP_W * s) / 2f
        val oy = (size.height - COMP_H * s) / 2f
        val time = editor.time
        val layers = layerSnapshot
        val byId = layerLookup
        val selId = editor.selectedId

        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            nc.save()
            nc.translate(ox, oy)
            nc.scale(s, s)
            nc.clipRect(0f, 0f, COMP_W, COMP_H)
            if (directVideoLayerId == null) nc.drawColor(editor.compSettings.background.toInt())

            // Use a pre-rendered composition frame when one is ready. The cache
            // was previously populated in the background but never consumed here,
            // so cached timelines still paid the full per-layer render cost.
            val cachedFrame = if (directVideoLayerId == null) {
                val cacheFps = editor.compSettings.fps.coerceIn(1, 60)
                editor.frameCache.lookup((time * cacheFps).toInt())
            } else null
            if (cachedFrame != null) {
                paint.alpha = 255
                paint.color = android.graphics.Color.WHITE
                paint.xfermode = null
                paint.colorFilter = null
                nc.drawBitmap(cachedFrame, null, RectF(0f, 0f, COMP_W, COMP_H), paint)
            } else {
            for (l in layers.asReversed()) {
                if (!l.visible || !l.activeAt(time) || l.type == LayerType.AUDIO || l.id == directVideoLayerId) continue
                val baseAlpha = (l.p(PropId.OPACITY).valueAt(time) * 2.55f).toInt().coerceIn(0, 255)
                if (l.type == LayerType.ADJUSTMENT) {
                    val alpha = baseAlpha
                    // The processed snapshot already contains everything beneath this layer.
                    val flat = adjustmentFrames[l.id]?.takeIf { !it.isRecycled }
                    if (flat != null) {
                        paint.alpha = alpha
                        paint.color = android.graphics.Color.WHITE
                        paint.xfermode = null
                        paint.colorFilter = null
                        nc.drawBitmap(flat, null, RectF(0f, 0f, COMP_W, COMP_H), paint)
                    }
                    continue
                }
                val blurTimes = com.kinetic.app.model.MotionBlur.sampleTimes(
                    l, time, editor.compSettings.shutterAngle, editor.compSettings.fps, byId,
                    motionBlurSampleLimit
                )
                for (sampleIndex in blurTimes.indices) {
                val sampleTime = blurTimes[sampleIndex]
                val alpha = if (blurTimes.size > 1) {
                    (com.kinetic.app.model.MotionBlur.sampleAlpha(baseAlpha / 255f, sampleIndex, blurTimes.size) * 255f)
                        .toInt().coerceIn(0, 255)
                } else baseAlpha
                nc.save()
                val layerMatrix = layerMatrices.getOrPut(l.id) { Matrix() }
                layerMatrixInto(l, sampleTime, byId, layerMatrix, matrixScratch)
                nc.concat(layerMatrix)
                val activeMask = l.maskAt(time).takeIf { l.maskClips }
                if (activeMask != null) nc.saveLayer(RectF(0f, 0f, l.width, l.height), null)
                paint.xfermode = blendModes[l.blendMode]
                paint.colorFilter = if ("Grayscale" in l.effects) grayscaleFilter else null
                when (l.type) {
                    LayerType.IMAGE, LayerType.VIDEO -> {
                        val bmp = effectedBitmaps[l.id] ?: bitmaps[l.id]
                        paint.alpha = alpha
                        if (bmp != null) {
                            paint.color = android.graphics.Color.WHITE
                            val base = destinationRects[l.id] ?: RectF(0f, 0f, l.width, l.height)
                            val m = effectMargins[l.id]
                            val dest = if (m != null && effectedBitmaps[l.id] === bmp)
                                RectF(base.left - m[0], base.top - m[1], base.right + m[2], base.bottom + m[3]) else base
                            nc.drawBitmap(bmp, null, dest, paint)
                        }
                        // A missing decode is transparent to the composition.
                        // Never paint a gray placeholder over the clip: it can
                        // persist through animated transforms and transitions.
                    }
                    LayerType.PARTICULAR -> {
                        val fx = vectorEffected[l.id]?.takeIf { !it.bitmap.isRecycled }
                        if (fx != null) {
                            paint.color = android.graphics.Color.WHITE
                            paint.alpha = alpha
                            nc.drawBitmap(fx.bitmap, null, RectF(-fx.left, -fx.top, l.width + fx.right, l.height + fx.bottom), paint)
                        } else {
                            val particles = LayerRaster.render(l, sampleTime, 768, byId = byId)
                            if (particles != null) {
                                paint.color = android.graphics.Color.WHITE
                                paint.alpha = alpha
                                nc.drawBitmap(particles, null, RectF(0f, 0f, l.width, l.height), paint)
                                particles.recycle()
                            }
                        }
                    }
                    LayerType.SHAPE, LayerType.TEXT -> {
                        val fx = vectorEffected[l.id]?.takeIf { !it.bitmap.isRecycled }
                        if (fx != null) {
                            paint.color = android.graphics.Color.WHITE; paint.alpha = alpha
                            nc.drawBitmap(fx.bitmap, null, RectF(-fx.left, -fx.top, l.width + fx.right, l.height + fx.bottom), paint)
                        } else if (l.type == LayerType.TEXT) {
                            com.kinetic.app.ui.TextEngine.draw(
                                nc, l, time, l.width, l.height, alpha,
                                blendModes[l.blendMode], if ("Grayscale" in l.effects) grayscaleFilter else null
                            )
                        } else {
                        paint.color = l.color; paint.alpha = alpha
                        val points = if (l.vectorPoints.isEmpty() && !l.isVector) listOf(VectorPoint(0f, 0f), VectorPoint(1f, 0f), VectorPoint(1f, 1f), VectorPoint(0f, 1f)) else l.vectorPointsAt(time)
                        if (points.size >= 2) {
                            val path = shapePaths.getOrPut(l.id) { android.graphics.Path() }
                            com.kinetic.app.model.buildVectorPath(points, l.vectorSmooth, l.vectorClosed, l.width, l.height, path)
                            if (l.vectorClosed) nc.drawPath(path, paint) else {
                                paint.style = Paint.Style.STROKE
                                paint.strokeWidth = com.kinetic.app.model.VECTOR_STROKE
                                paint.strokeCap = Paint.Cap.ROUND
                                paint.strokeJoin = Paint.Join.ROUND
                                nc.drawPath(path, paint)
                                paint.style = Paint.Style.FILL
                                paint.strokeCap = Paint.Cap.BUTT
                                paint.strokeJoin = Paint.Join.MITER
                            }
                        }
                        }
                    }
                    else -> Unit
                }
                if (activeMask != null) {
                    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE
                        setAlpha((activeMask.opacity * 2.55f).toInt().coerceIn(0, 255))
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                        if (activeMask.feather > 0f) {
                            maskFilter = BlurMaskFilter(activeMask.feather.coerceIn(0f, 100f), BlurMaskFilter.Blur.NORMAL)
                        }
                    }
                    val maskShape = buildMaskContour(activeMask.points, l.width, l.height, activeMask.closed)
                    if (activeMask.inverted || activeMask.mode == "Subtract") {
                        maskShape.fillType = AndroidPath.FillType.INVERSE_WINDING
                    }
                    if ((activeMask.kind == "Pen" || activeMask.kind == "Ellipse") && activeMask.points.size >= 3 && activeMask.closed) {
                        if (activeMask.expansion != 0f) {
                            maskPaint.style = Paint.Style.FILL_AND_STROKE
                            maskPaint.strokeWidth = activeMask.expansion.coerceIn(-100f, 100f) * 2f
                            maskPaint.strokeJoin = Paint.Join.ROUND
                        }
                        nc.drawPath(maskShape, maskPaint)
                    } else if ((activeMask.kind == "Draw" || activeMask.kind == "Roto Brush") && activeMask.strokes.isNotEmpty()) {
                        val foreground = AndroidPath()
                        val background = AndroidPath()
                        activeMask.strokes.forEach { stroke ->
                            if (stroke.points.size > 1) {
                                val target = if (stroke.foreground) foreground else background
                                stroke.points.forEachIndexed { index, point ->
                                    val x = point.x * l.width
                                    val y = point.y * l.height
                                    if (index == 0) target.moveTo(x, y) else target.lineTo(x, y)
                                }
                            }
                        }
                        val brushPaint = Paint(maskPaint).apply {
                            style = Paint.Style.STROKE
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                            strokeWidth = (activeMask.brushSize * minOf(l.width, l.height)).coerceAtLeast(2f)
                        }
                        if (!foreground.isEmpty) nc.drawPath(foreground, brushPaint)
                        if (!background.isEmpty) {
                            brushPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                            nc.drawPath(background, brushPaint)
                        }
                    }
                    nc.restore()
                }
                paint.xfermode = null
                paint.colorFilter = null
                textPaint.xfermode = null
                textPaint.colorFilter = null
                nc.restore()
                }
            }
            }
            nc.restore()

            // selection overlay (not clipped to the composition)
            val sel = selId?.let { byId[it] }
            if (sel != null && sel.visible && sel.activeAt(time) && sel.type != LayerType.AUDIO) {
                nc.save()
                nc.translate(ox, oy)
                nc.scale(s, s)
                val m = layerMatrices[sel.id] ?: Matrix().also { matrix ->
                    layerMatrixInto(sel, time, byId, matrix, matrixScratch)
                    layerMatrices[sel.id] = matrix
                }
                val pts = selectionPoints
                pts[0] = 0f; pts[1] = 0f
                pts[2] = sel.width; pts[3] = 0f
                pts[4] = sel.width; pts[5] = sel.height
                pts[6] = 0f; pts[7] = sel.height
                m.mapPoints(pts)
                outline.strokeWidth = 2f / s
                outline.pathEffect =
                    if (sel.type == LayerType.ADJUSTMENT) DashPathEffect(floatArrayOf(14f / s, 10f / s), 0f) else null
                selectionPath.reset()
                selectionPath.moveTo(pts[0], pts[1]); selectionPath.lineTo(pts[2], pts[3])
                selectionPath.lineTo(pts[4], pts[5]); selectionPath.lineTo(pts[6], pts[7]); selectionPath.close()
                nc.drawPath(selectionPath, outline)
                val a = selectionAnchor
                a[0] = sel.p(PropId.ANCHOR_X).valueAt(time)
                a[1] = sel.p(PropId.ANCHOR_Y).valueAt(time)
                m.mapPoints(a)
                outline.pathEffect = null
                nc.drawCircle(a[0], a[1], 7f / s, outline)
                nc.restore()
            }
        }
        PreviewDiagnostics.recordCpuDrawFrame(System.nanoTime() - drawStartedNs)
    }
}

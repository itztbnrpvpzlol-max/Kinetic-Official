package com.kinetic.app.ui

import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import android.graphics.Bitmap
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import androidx.compose.animation.core.spring
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.R
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.MediaWorkers
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.EffectInstance
import com.kinetic.app.model.fmt
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.sourceTimeAt
import com.kinetic.app.model.sourceElapsedAt
import com.kinetic.app.model.PropId
import com.kinetic.app.model.isDescendantOf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.sample
import kotlin.random.Random
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.runtime.DisposableEffect
import com.kinetic.app.model.KeyTrack
import androidx.compose.ui.layout.positionInParent

private val ROW_H = 34.dp

fun clipColor(t: LayerType): Color = when (t) {
    LayerType.TEXT -> Color(0xFF9C4A4A)
    LayerType.IMAGE -> Color(0xFF5A6FA8)
    LayerType.VIDEO -> Color(0xFF3A8A8F)
    LayerType.AUDIO -> Color(0xFF4E8B57)
    LayerType.SHAPE -> Color(0xFFB07A3A)
    LayerType.ADJUSTMENT -> Color(0xFF7D6CA8)
    LayerType.NULL -> Color(0xFF8C3E3E)
    LayerType.PRECOMP -> Color(0xFF7563B7)
    LayerType.CAMERA -> Color(0xFF3F7DB5)
    LayerType.PARTICULAR -> Color(0xFF239D69)
}

fun typeIcon(t: LayerType): IconKind = when (t) {
    LayerType.TEXT -> IconKind.TEXT
    LayerType.IMAGE -> IconKind.IMAGE
    LayerType.VIDEO -> IconKind.VIDEO
    LayerType.AUDIO -> IconKind.MUSIC
    LayerType.SHAPE -> IconKind.SHAPES
    LayerType.ADJUSTMENT -> IconKind.ADJ
    LayerType.NULL -> IconKind.NULL
    LayerType.PRECOMP -> IconKind.LAYERS
    LayerType.CAMERA -> IconKind.CAMERA
    LayerType.PARTICULAR -> IconKind.LAYERS
}

@OptIn(kotlinx.coroutines.FlowPreview::class, ExperimentalFoundationApi::class)
@Composable
fun TimelinePane(editor: EditorState, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val dens = density.density
    var pps by remember { mutableFloatStateOf(56f) } // dp per second
    val appContext = LocalContext.current
    val frameTypeface = remember(appContext) { ResourcesCompat.getFont(appContext, R.font.inter_variable) }
    val hScroll = rememberScrollState()
    val layerListState = rememberLazyListState()
    var paneW by remember { mutableIntStateOf(0) }
    var paneH by remember { mutableIntStateOf(0) }
    var paneRootY by remember { mutableFloatStateOf(0f) }
    var renamingBeat by remember { mutableStateOf<Float?>(null) }
    val overlay = remember { TimelineOverlay() }
    var leftWidth by remember { mutableFloatStateOf(108f) }
    // Never let the layer column cover the transport center; the playhead must remain visible there.
    val maxLeftWidth = (paneW / dens / 2f - 28f).coerceAtLeast(108f).coerceAtMost(320f)
    var railCollapsed by remember { mutableStateOf(false) }
    val expandedLeftW = leftWidth.coerceIn(108f, maxLeftWidth).dp
    val leftW by animateDpAsState(if (railCollapsed) 34.dp else expandedLeftW, tween(200), label = "rail")
    val leftPx = with(density) { leftW.toPx() }
    // The track viewport starts immediately after the resizable layer-controls column.
    // Time zero is anchored at that edge; the playhead follows the actual timeline time.
    val viewportW = ((paneW - leftPx).coerceAtLeast(0f) / dens).dp
    // Give time zero a real leading margin so the playhead can sit on the transport center from frame zero.
    // The trailing margin provides the same centered view at the end of the composition.
    val leadingPadPx = (paneW / 2f - leftPx).coerceAtLeast(0f)
    val leadingPad = (leadingPadPx / dens).dp
    // Scrolling stops exactly where the playhead reaches the end of the timeline.
    val endScrollPx = (leftPx + leadingPadPx + editor.duration * pps * dens - paneW / 2f).coerceAtLeast(0f)
    val contentW = (viewportW + (endScrollPx / dens).dp).coerceAtMost((240000f / dens).dp)

    // Center the playhead under the preview transport's play control.
    // During playback, sample auto-scroll at the composition frame cadence.
    // The native clock remains authoritative; the scroll is only a visual follow.
    val autoScrollIntervalMs = if (MediaWorkers.isConstrainedDevice) 100L else 50L
    LaunchedEffect(editor.playing, pps, paneW, leftPx) {
        snapshotFlow { editor.time }
            .let { times -> if (editor.playing) times.sample(autoScrollIntervalMs) else times }
            .collect { time ->
                if (paneW > leftPx) {
                    val playheadX = leftPx + leadingPadPx + time * pps * dens
                    val target = (playheadX - paneW / 2f).coerceAtLeast(0f)
                    val delta = target - hScroll.value.toFloat()
                    if (kotlin.math.abs(delta) > 0.5f) hScroll.dispatchRawDelta(delta)
                }
            }
    }

    // A finger drag on the timeline takes over from playback. Auto-follow scrolling is not a drag.
    LaunchedEffect(hScroll) {
        hScroll.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) editor.playing = false
        }
    }

    LaunchedEffect(hScroll, paneW, leftPx, leadingPadPx, pps, dens) {
        snapshotFlow { hScroll.isScrollInProgress to hScroll.value }
            .collect { (scrolling, scrollX) ->
                if (scrolling && !editor.playing && paneW > leftPx) {
                    val centreTime = (
                        (scrollX + paneW / 2f - leftPx - leadingPadPx) /
                            (pps * dens).coerceAtLeast(0.001f)
                        ).coerceAtLeast(0f)
                    if (kotlin.math.abs(editor.time - centreTime) > editor.frame / 2f) editor.seek(centreTime)
                }
            }
    }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { paneW = it.width; paneH = it.height }
            .onGloballyPositioned { paneRootY = it.positionInRoot().y; overlay.root = it.positionInRoot() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    overlay.link = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val link = overlay.link
                        val change = event.changes.firstOrNull()
                        if (link != null && change != null) {
                            change.consume()
                            link.at = change.position
                            if (!change.pressed) {
                                val target = parentTarget(editor, overlay, link)
                                val own = overlay.rows[link.childId]
                                if (target != null) editor.setParent(link.childId, target)
                                else if (own != null && link.at.y in own && link.at.x - link.start.x > 24.dp.toPx() &&
                                    editor.layers.firstOrNull { it.id == link.childId }?.parentId != null
                                ) editor.setParent(link.childId, null)
                                overlay.link = null
                            }
                        }
                        if (event.changes.none { it.pressed }) break
                    }
                    overlay.link = null
                }
            }
            .pointerInput(Unit) { detectPinch { z -> pps = (pps * z).coerceIn(18f, 400f) } }
    ) {
        // One horizontal scroll container owns the ruler, every layer row,
        // keyframe rows and blank track area. The left control rail counter-moves
        // by the scroll offset, so only the timeline canvas moves underneath it.
        Column(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            Column(Modifier.width(leftW + contentW).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(28.dp)) {
                    Box(
                        Modifier.width(leftW).fillMaxHeight()
                            .graphicsLayer { translationX = hScroll.value.toFloat() }
                            .zIndex(1f).clipToBounds()
                            .background(KColors.Bg),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(28.dp, 22.dp).clip(RoundedCornerShape(7.dp))
                                    .background(KColors.Surface2)
                                    .clickable { railCollapsed = !railCollapsed },
                                contentAlignment = Alignment.Center
                            ) {
                                KIcon(if (railCollapsed) IconKind.NEXT else IconKind.BACK, KColors.Text, Modifier.size(14.dp))
                            }
                            if (leftW >= RailMinW) Text(
                                "Layers", color = KColors.Muted, fontSize = 10.sp, maxLines = 1,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                    Ruler(editor, pps, contentW, leadingPad) { renamingBeat = it }
                }
                val railWidth = rememberUpdatedState(leftW)
                LazyColumn(
                Modifier.weight(1f).fillMaxWidth()
                    .railSelection(editor, layerListState, hScroll, railWidth, rememberUpdatedState(pps), rememberUpdatedState(leadingPad), rememberUpdatedState(paneW)),
                state = layerListState,
                contentPadding = PaddingValues(bottom = 4.dp),
                // Stable item keys let Compose retain only the visible layer rows.
                // Large projects no longer compose every layer and every property row.
            ) {
                if (editor.rows.isEmpty()) {
                    item(key = "empty-timeline") {
                        Box(Modifier.fillMaxWidth().padding(top = 28.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "Empty composition. Tap + to import media or add a layer.",
                                color = KColors.Dim, fontSize = 13.sp, textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                val entries = editor.rows.flatMap { top ->
                    listOf(top to false) + if (top.type == LayerType.PRECOMP && top.id in editor.expanded) top.precompLayers.map { it to true } else emptyList()
                }
                items(entries, key = { it.first.id }) { (layer, child) ->
                    LayerRow(editor, layer, child, pps, hScroll, contentW, leftW, leadingPad, paneW, paneH, paneRootY, leftPx, layerListState, overlay, Modifier.animateItemPlacement(animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f)))
                }
                item(key = "timeline-empty-scroll-space") {
                    Row(Modifier.fillMaxWidth().height(28.dp)) {
                        Spacer(
                            Modifier.width(leftW).fillMaxHeight()
                                .graphicsLayer { translationX = hScroll.value.toFloat() }.zIndex(1f)
                        )
                        Box(
                            Modifier.width(contentW).fillMaxHeight().clickable(
                                indication = null,
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            ) { if (editor.selectedId != null) editor.select(null) }
                        )
                    }
                }
                }
            }
        }
        val hitTime by remember { derivedStateOf { editor.beatMarkers.firstOrNull { kotlin.math.abs(it - editor.time) <= editor.frame / 2f } } }
        val pulse = remember { Animatable(0f) }
        var lastHit by remember { mutableStateOf<Float?>(null) }
        LaunchedEffect(Unit) {
            snapshotFlow { hitTime }.filterNotNull().collectLatest { hit ->
                lastHit = hit
                pulse.snapTo(1f)
                delay(220)
                pulse.animateTo(0f, tween(450))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            clipRect(left = leftPx) {
            val x = size.width / 2f
            val originX = leftPx + leadingPadPx
            val trackTop = 28.dp.toPx()
            val mix = if (hitTime != null) 1f else pulse.value
            val flashed = lastHit
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            editor.beatMarkers.forEach { marker ->
                val mx = originX + marker * pps * dens - hScroll.value
                if (mx >= leftPx && mx <= size.width) {
                    val m = if (flashed != null && kotlin.math.abs(marker - flashed) < 0.0001f) mix else 0f
                    drawLine(
                        beatColor(editor, marker).copy(alpha = lerp(0.5f, 1f, m)), Offset(mx, trackTop), Offset(mx, size.height),
                        lerp(2f, 5f, m).dp.toPx(), pathEffect = if (m > 0.05f) null else dash
                    )
                }
            }
            if (x >= leftPx - 1f && x <= size.width) {
                val c = lerp(PlayheadBlue, lastHit?.let { beatColor(editor, it) } ?: BeatYellow, mix)
                val label = hitTime?.let { editor.beatNames[it] } ?: (editor.time / editor.frame).roundToInt().coerceAtLeast(0).toString()
                val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (mix > 0.5f) 0xFF161100.toInt() else android.graphics.Color.WHITE
                    textSize = 11.sp.toPx()
                    typeface = frameTypeface ?: Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                }
                val pillH = lerp(20f, 23f, mix).dp.toPx()
                val pillW = (badgePaint.measureText(label) + lerp(18f, 26f, mix).dp.toPx()).coerceAtLeast(lerp(40f, 50f, mix).dp.toPx())
                val pillTop = 2.dp.toPx()
                val lineTop = pillTop + pillH / 2f
                val lineW = lerp(3f, 5f, mix).dp.toPx()
                drawLine(Color.Black.copy(alpha = 0.45f), Offset(x, lineTop), Offset(x, size.height), lineW + 2.dp.toPx(), StrokeCap.Round)
                drawLine(c, Offset(x, lineTop), Offset(x, size.height), lineW, StrokeCap.Round)
                drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(x - pillW / 2f - 1.dp.toPx(), pillTop - 1.dp.toPx()),
                    Size(pillW + 2.dp.toPx(), pillH + 2.dp.toPx()), CornerRadius(pillH / 2f + 1.dp.toPx()))
                drawRoundRect(c, Offset(x - pillW / 2f, pillTop), Size(pillW, pillH), CornerRadius(pillH / 2f))
                drawContext.canvas.nativeCanvas.drawText(label, x, pillTop + pillH / 2f + 4.dp.toPx(), badgePaint)
            }
            }
        }
        // Dedicated playhead grip: dragging this scrubs; dragging anywhere else
        // in the track viewport is left to horizontalScroll for normal timeline panning.
        Box(
            Modifier
                .offset(x = (paneW / dens / 2f - 26f).dp, y = 0.dp)
                .size(52.dp, 36.dp)
                .pointerInput(editor, pps) {
                    detectTapGestures(
                        onLongPress = {
                            editor.playing = false
                            renamingBeat = editor.beatMarkers.firstOrNull { kotlin.math.abs(it - editor.time) <= editor.frame / 2f }
                        },
                        onTap = { editor.toggleBeatMarkerAtPlayhead() }
                    )
                }
                .pointerInput(pps, dens) {
                    detectHorizontalDragGestures { change, drag ->
                        change.consume()
                        if (editor.playing) editor.playing = false
                        hScroll.dispatchRawDelta(drag)
                        val centreTime = (
                            (hScroll.value.toFloat() + paneW / 2f - leftPx - leadingPadPx) /
                                (pps * dens).coerceAtLeast(0.001f)
                            ).coerceAtLeast(0f)
                        editor.seek(centreTime)
                    }
                }
        )
        TimelineOverlayLayer(editor, overlay, layerListState, paneW, paneH)
    }
    renamingBeat?.let { marker ->
        BeatNameDialog(editor.beatNames[marker].orEmpty(), editor.beatColors[marker] ?: BeatColors.first(), onDismiss = { renamingBeat = null }) { name, color ->
            editor.renameBeatMarker(marker, name, color)
            renamingBeat = null
        }
    }
}

@Composable
private fun BeatNameDialog(current: String, currentColor: Long, onDismiss: () -> Unit, onSave: (String, Long) -> Unit) {
    var name by remember { mutableStateOf(current) }
    var color by remember { mutableStateOf(currentColor) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(KColors.Surface).padding(16.dp)) {
            Text("Beat marker", color = KColors.Text, fontSize = 15.sp)
            androidx.compose.foundation.text.BasicTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = KColors.Text, fontSize = 14.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(KColors.Accent),
                modifier = Modifier.padding(vertical = 14.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp))
                    .background(KColors.Surface2).padding(12.dp)
            )
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                BeatColors.forEach { option ->
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(Color(option))
                            .border(if (option == color) 3.dp else 0.dp, if (option == color) KColors.Text else Color.Transparent, RoundedCornerShape(14.dp))
                            .clickable { color = option }
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text("Cancel", color = KColors.Muted, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onDismiss).padding(10.dp))
                Text("Save", color = KColors.Accent, fontSize = 13.sp, modifier = Modifier.clickable { onSave(name, color) }.padding(10.dp))
            }
        }
    }
}


@Composable
private fun Ruler(editor: EditorState, pps: Float, contentW: Dp, leadingPad: Dp, onRenameBeat: (Float) -> Unit) {
    val dens = LocalDensity.current.density
    val appContext = LocalContext.current
    val frameTypeface = remember(appContext) { ResourcesCompat.getFont(appContext, R.font.inter_variable) }
    val fps = (1f / editor.frame).roundToInt().coerceAtLeast(1)
    val textPaint = remember(frameTypeface) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCBD0D8.toInt(); typeface = frameTypeface ?: Typeface.create("serif", Typeface.BOLD) }
    }
    Canvas(
        Modifier.width(contentW).fillMaxHeight()
            .pointerInput(pps, leadingPad) {
                detectTapGestures(
                    onLongPress = { o ->
                        val t = (o.x / dens - leadingPad.value) / pps
                        editor.beatMarkers.minByOrNull { kotlin.math.abs(it - t) }
                            ?.takeIf { kotlin.math.abs(it - t) * pps <= 18f }
                            ?.let { editor.playing = false; onRenameBeat(it) }
                    },
                    onTap = { o ->
                        editor.playing = false
                        editor.seek(((o.x / dens - leadingPad.value) / pps).coerceAtLeast(0f))
                    }
                )
            }
    ) {
        textPaint.textSize = 10.sp.toPx()
        val framePx = pps * dens / fps
        val frameCount = (editor.duration * fps).roundToInt().coerceAtLeast(0)
        val tickStep = when {
            framePx >= 2f -> 1
            framePx >= 0.8f -> 2
            else -> 5
        }
        val labelStep = when {
            framePx >= 8f -> 5
            framePx >= 3f -> fps
            framePx >= 1.2f -> fps
            else -> fps * 5
        }.coerceAtLeast(1)
        val tick = Color(0xFF414141)
        val originX = leadingPad.value * dens
        val endX = originX + editor.duration * pps * dens
        if (endX < size.width) drawRect(Color(0x55000000), Offset(endX, 0f), Size(size.width - endX, size.height))
        editor.beatMarkers.forEach { marker ->
            val tint = beatColor(editor, marker)
            val x = originX + marker * pps * dens
            if (x in 0f..size.width) {
                drawLine(tint, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                drawRoundRect(tint, Offset(x - 5.5.dp.toPx(), 0f), Size(11.dp.toPx(), 10.dp.toPx()), CornerRadius(3.dp.toPx()))
                val tip = Path().apply {
                    moveTo(x - 4.dp.toPx(), 9.dp.toPx())
                    lineTo(x + 4.dp.toPx(), 9.dp.toPx())
                    lineTo(x, 14.dp.toPx())
                    close()
                }
                drawPath(tip, tint)
            }
        }
        var frameIndex = 0
        while (frameIndex <= frameCount) {
            val x = originX + frameIndex * framePx
            if (x in 0f..size.width) {
                val major = frameIndex % fps == 0
                val medium = frameIndex % 5 == 0
                val tickHeight = when { major -> 12.dp.toPx(); medium -> 8.dp.toPx(); else -> 4.dp.toPx() }
                drawLine(tick, Offset(x, size.height - tickHeight), Offset(x, size.height), if (major) 1.2.dp.toPx() else 0.8.dp.toPx())
                if (frameIndex % labelStep == 0) {
                    val label = frameIndex.toString()
                    textPaint.textAlign = if (frameIndex == 0) Paint.Align.LEFT else Paint.Align.CENTER
                    drawIntoCanvas {
                        it.nativeCanvas.drawText(label, if (frameIndex == 0) x + 4.dp.toPx() else x, 14.dp.toPx(), textPaint)
                    }
                }
            }
            frameIndex += tickStep
        }
    }
}
private val RailMinW = 100.dp

@Composable
private fun Modifier.railSelection(
    editor: EditorState,
    list: androidx.compose.foundation.lazy.LazyListState,
    hScroll: androidx.compose.foundation.ScrollState,
    railWidth: State<Dp>,
    pps: State<Float>,
    leadingPad: State<Dp>,
    paneWidth: State<Int>
): Modifier {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    return pointerInput(editor) {
        fun layerAt(y: Float): String? {
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
            return (item?.key as? String)?.takeIf { key -> editor.rows.any { it.id == key } }
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val x = down.position.x - hScroll.value
            val rail = railWidth.value.toPx()
            if (x < 0f || x > paneWidth.value - 26.dp.toPx()) return@awaitEachGesture
            val sidePanel = x <= rail
            if (sidePanel && railWidth.value >= RailMinW && x < RailMinW.toPx()) return@awaitEachGesture
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { down.position.y >= it.offset && down.position.y < it.offset + it.size }
            if (item == null || down.position.y >= item.offset + ROW_H.toPx()) return@awaitEachGesture
            val anchor = layerAt(down.position.y) ?: return@awaitEachGesture
            val layer = editor.rows.firstOrNull { it.id == anchor } ?: return@awaitEachGesture
            val clipLeft = rail + leadingPad.value.toPx() + (layer.start * pps.value).dp.toPx()
            val clipRight = clipLeft + maxOf(layer.duration * pps.value, 6f).dp.toPx()
            val onClip = !sidePanel && down.position.x >= clipLeft && down.position.x <= clipRight
            if (!sidePanel && !onClip && anchor == editor.selectedId && editor.multiSelected.isEmpty() && (editor.canPasteKeys || layer.props.values.any { it.keys.isNotEmpty() } || layer.effectStack.any { effect -> effect.parameterKeys.values.any { it.isNotEmpty() } })) return@awaitEachGesture
            val before = editor.multiSelected
            var released: PointerInputChange? = null
            val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) { released = change; break }
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (moved != null) {
                val tap = released ?: return@awaitEachGesture
                if (editor.multiSelected.isNotEmpty()) {
                    tap.consume()
                    val now = editor.multiSelected
                    editor.selectMany(if (anchor in now) now - anchor else now + anchor)
                } else if (!onClip) {
                    tap.consume()
                    editor.select(if (editor.selectedId == anchor) null else anchor)
                }
                return@awaitEachGesture
            }
            if (onClip) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!change.pressed) return@awaitEachGesture
                    val delta = change.position - down.position
                    if (delta.getDistance() > viewConfiguration.touchSlop) {
                        if (kotlin.math.abs(delta.y) <= kotlin.math.abs(delta.x)) return@awaitEachGesture
                        change.consume()
                        break
                    }
                }
            }
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            // Starting on a selected layer makes the swipe remove instead of add.
            val removing = anchor in before
            fun apply(to: String) {
                val ids = editor.rows.map { it.id }
                val a = ids.indexOf(anchor)
                val b = ids.indexOf(to)
                if (a < 0 || b < 0) return
                val range = ids.subList(minOf(a, b), maxOf(a, b) + 1).toSet()
                editor.selectMany(if (removing) before - range else before + range)
            }
            apply(anchor)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val edge = 44.dp.toPx()
                if (change.position.y < edge) list.dispatchRawDelta(-14.dp.toPx())
                else if (change.position.y > size.height - edge) list.dispatchRawDelta(14.dp.toPx())
                layerAt(change.position.y.coerceIn(0f, size.height - 1f))?.let { apply(it) }
            }
        }
    }
}
private val BeatYellow = Color(0xFFFFC83D)
private val BeatColors = listOf(0xFFFFC83DL, 0xFFFF5A5FL, 0xFFFF8A3DL, 0xFF3DDC84L, 0xFF3DD6D0L, 0xFF438BFFL, 0xFFA66BFFL, 0xFFFF6FB5L)
private fun beatColor(editor: EditorState, marker: Float): Color = editor.beatColors[marker]?.let { Color(it) } ?: BeatYellow

@Composable
private fun KeyframeArea(
    editor: EditorState, layer: Layer, active: Boolean, pps: Float, hScroll: ScrollState, leftW: Dp, leadingPad: Dp,
    paneWidthPx: Int, overlay: TimelineOverlay, content: @Composable (MutableMap<KeyTrack, ClosedFloatingPointRange<Float>>) -> Unit
) {
    val bounds = remember(layer.id) { mutableMapOf<KeyTrack, ClosedFloatingPointRange<Float>>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val zero = with(density) { (leftW + leadingPad).toPx() }
    val rail = with(density) { leftW.toPx() }
    val second = pps * density.density
    val clip by rememberUpdatedState(layer.start to layer.duration)
    DisposableEffect(layer.id, active) { onDispose { if (overlay.keys?.layerId == layer.id) overlay.keys = null } }
    val gesture = if (!active) Modifier else Modifier.pointerInput(layer.id, zero, second, paneWidthPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val at = down.position
            overlay.keys = null
            val screen = at.x - hScroll.value
            if (screen <= rail || screen >= paneWidthPx - 26.dp.toPx()) return@awaitEachGesture
            val left = zero + clip.first * second
            val right = left + maxOf(clip.second * pps, 6f).dp.toPx()
            if (at.y < ROW_H.toPx() && at.x in left..right) return@awaitEachGesture
            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            editor.playing = false
            val box = KeyBox(layer.id, bounds, { x -> ((x - zero) / second).coerceAtLeast(0f) }, at)
            box.origin = origin
            overlay.keys = box
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                if (!change.pressed) break
                box.corner = change.position
            }
        }
    }
    Box(Modifier.fillMaxWidth().onGloballyPositioned {
        origin = it.positionInRoot() - overlay.root
        overlay.keys?.takeIf { box -> box.layerId == layer.id }?.origin = origin
    }.then(gesture)) {
        Column(Modifier.fillMaxWidth()) { content(bounds) }
    }
}

private class KeyBox(
    val layerId: String, val bounds: Map<KeyTrack, ClosedFloatingPointRange<Float>>, val time: (Float) -> Float, val anchor: Offset
) {
    var corner by mutableStateOf(anchor)
    var origin by mutableStateOf(Offset.Zero)
    var menu by mutableStateOf(false)
}

private class ParentLink(val childId: String, val start: Offset) {
    var at by mutableStateOf(start)
}

private class TimelineOverlay {
    var root = Offset.Zero
    var keys by mutableStateOf<KeyBox?>(null)
    var link by mutableStateOf<ParentLink?>(null)
    val rows = mutableMapOf<String, ClosedFloatingPointRange<Float>>()
}

private fun parentTarget(editor: EditorState, overlay: TimelineOverlay, link: ParentLink): String? {
    val byId = editor.layers.associateBy { it.id }
    return editor.layers.firstOrNull { other ->
        val range = overlay.rows[other.id]
        other.id != link.childId && range != null && link.at.y in range && !isDescendantOf(other, link.childId, byId)
    }?.id
}

@Composable
private fun TimelineOverlayLayer(
    editor: EditorState, overlay: TimelineOverlay, listState: androidx.compose.foundation.lazy.LazyListState, paneW: Int, paneH: Int
) {
    val density = LocalDensity.current
    val link = overlay.link
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        val edge = with(density) { 52.dp.toPx() }
        val step = with(density) { 5.dp.toPx() }
        while (true) {
            withFrameNanos { }
            if (link.at.y < edge) listState.dispatchRawDelta(-step)
            else if (link.at.y > paneH - edge) listState.dispatchRawDelta(step)
        }
    }
    Box(Modifier.fillMaxSize().zIndex(20f)) {
        if (link != null) {
            val target = parentTarget(editor, overlay, link)
            Canvas(Modifier.fillMaxSize()) {
                target?.let { overlay.rows[it] }?.let { range ->
                    val area = Size(size.width, range.endInclusive - range.start)
                    drawRect(KColors.Accent.copy(alpha = 0.3f), Offset(0f, range.start), area)
                    drawRect(KColors.Accent, Offset(0f, range.start), area, style = Stroke(2.dp.toPx()))
                }
                drawLine(KColors.Accent, link.start, link.at, 2.dp.toPx(), StrokeCap.Round)
                drawCircle(KColors.Accent, 7.dp.toPx(), link.at)
            }
            editor.layers.firstOrNull { it.id == target }?.let { layer ->
                Text(
                    layer.name, color = Color.White, fontSize = 11.sp, maxLines = 1,
                    modifier = Modifier.offset {
                        androidx.compose.ui.unit.IntOffset(
                            link.at.x.toInt().coerceIn(0, (paneW - 160.dp.roundToPx()).coerceAtLeast(0)),
                            (link.at.y - 38.dp.toPx()).toInt().coerceAtLeast(0)
                        )
                    }.widthIn(max = 160.dp).clip(RoundedCornerShape(8.dp)).background(KColors.Accent).padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        val box = overlay.keys ?: return@Box
        val a = box.origin + box.anchor
        val b = box.origin + box.corner
        val left = minOf(a.x, b.x)
        val right = maxOf(a.x, b.x)
        val top = minOf(a.y, b.y)
        val bottom = maxOf(a.y, b.y)
        Canvas(Modifier.fillMaxSize()) {
            drawRect(KColors.Accent.copy(alpha = 0.18f), Offset(left, top), Size(right - left, bottom - top))
            drawRect(KColors.Accent, Offset(left, top), Size(right - left, bottom - top), style = Stroke(1.dp.toPx()))
        }
        Box(Modifier.offset {
            val button = 30.dp.roundToPx()
            androidx.compose.ui.unit.IntOffset(
                right.toInt().coerceIn(0, (paneW - button).coerceAtLeast(0)),
                top.toInt().coerceIn(0, (paneH - button).coerceAtLeast(0))
            )
        }) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(KColors.Accent).clickable { box.menu = true },
                contentAlignment = Alignment.Center
            ) { Text("⋮", color = Color.White, fontSize = 15.sp) }
            androidx.compose.material3.DropdownMenu(box.menu, { box.menu = false }, Modifier.background(KColors.Surface2)) {
                Text("Copy", color = KColors.Text, fontSize = 13.sp, modifier = Modifier.width(110.dp).clickable {
                    val y0 = minOf(box.anchor.y, box.corner.y)
                    val y1 = maxOf(box.anchor.y, box.corner.y)
                    val tracks = box.bounds.filterValues { it.start <= y1 && it.endInclusive >= y0 }.keys
                    editor.copyKeys(box.layerId, tracks, box.time(minOf(box.anchor.x, box.corner.x)), box.time(maxOf(box.anchor.x, box.corner.x)))
                    box.menu = false
                }.padding(horizontal = 14.dp, vertical = 10.dp))
                Text("Paste", color = if (editor.canPasteKeys) KColors.Text else KColors.Dim, fontSize = 13.sp,
                    modifier = Modifier.width(110.dp).clickable(enabled = editor.canPasteKeys) {
                        editor.pasteKeys(box.layerId, box.time(minOf(box.anchor.x, box.corner.x)))
                        box.menu = false
                        overlay.keys = null
                    }.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
private fun KeyTrackBounds(
    bounds: MutableMap<KeyTrack, ClosedFloatingPointRange<Float>>, track: KeyTrack, content: @Composable () -> Unit
) {
    DisposableEffect(track) { onDispose { bounds.remove(track) } }
    Box(Modifier.onGloballyPositioned { bounds[track] = it.positionInParent().y..(it.positionInParent().y + it.size.height) }) { content() }
}
private val PlayheadBlue = Color(0xFF1E4FC2)

@Composable
private fun LayerRow(
    editor: EditorState, layer: Layer, child: Boolean, pps: Float, hScroll: ScrollState, contentW: Dp, leftW: Dp, leadingPad: Dp,
    paneWidthPx: Int, paneHeightPx: Int, paneRootY: Float, leftColumnPx: Float,
    listState: androidx.compose.foundation.lazy.LazyListState, overlay: TimelineOverlay, modifier: Modifier = Modifier
) {
    val selected = editor.selectedId == layer.id
    val highlighted = selected || layer.id in editor.multiSelected
    val positionPropId = when {
        layer.p(PropId.POS_X).keys.isNotEmpty() -> PropId.POS_X
        layer.p(PropId.POS_Y).keys.isNotEmpty() -> PropId.POS_Y
        else -> PropId.POS_Z
    }
    val hasPositionKeyframes = listOf(PropId.POS_X, PropId.POS_Y, PropId.POS_Z)
        .any { layer.p(it).keys.isNotEmpty() }
    val rotationAxes = listOf(PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION)
    val hasRotationKeyframes = rotationAxes.any { layer.p(it).keys.isNotEmpty() }
    val rotationPropId = editor.selectedProp?.takeIf { it in rotationAxes && layer.p(it).keys.isNotEmpty() }
        ?: rotationAxes.firstOrNull { layer.p(it).keys.isNotEmpty() } ?: PropId.ROTATION
    val scalePropId = if (layer.p(PropId.SCALE_X).keys.isNotEmpty()) PropId.SCALE_X else PropId.SCALE_Y
    val hasLinkedScaleKeyframes = layer.scaleLinked &&
        (layer.p(PropId.SCALE_X).keys.isNotEmpty() || layer.p(PropId.SCALE_Y).keys.isNotEmpty())
    val visibleKeyframeProps = layer.props.entries.filter { (id, prop) ->
        id !in setOf(PropId.POS_X, PropId.POS_Y, PropId.POS_Z, PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION) &&
            !(layer.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) &&
            prop.keys.isNotEmpty()
    }
    val effectKeyframeTracks = layer.effectStack.flatMap { effect ->
        effect.parameterKeys.entries.filter { it.value.isNotEmpty() }.map { entry ->
            Triple(effect, entry.key, entry.value)
        }
    }
    val hasLayerKeyframes = hasPositionKeyframes || hasRotationKeyframes || hasLinkedScaleKeyframes ||
        visibleKeyframeProps.isNotEmpty() || effectKeyframeTracks.isNotEmpty()
    val dens = LocalDensity.current.density
    var acc by remember { mutableFloatStateOf(0f) }
    var handleRootY by remember { mutableFloatStateOf(0f) }
    val paneHeightPxForDrag = paneRootY + paneHeightPx
    val reorderScope = rememberCoroutineScope()
    var linkOrigin by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(layer.id) { onDispose { overlay.rows.remove(layer.id) } }
    Column(modifier.zIndex(if (selected) 1f else 0f).fillMaxWidth()) {
        KeyframeArea(
            editor, layer, selected && (hasLayerKeyframes || editor.canPasteKeys),
            pps, hScroll, leftW, leadingPad, paneWidthPx, overlay
        ) { bounds ->
        Box(Modifier.fillMaxWidth().height(ROW_H).onGloballyPositioned {
            val top = it.positionInRoot().y - overlay.root.y
            overlay.rows[layer.id] = top..(top + it.size.height)
        }) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(vertical = 1.dp)
                .background(if (highlighted) KColors.RowSel else KColors.Row)
        ) {
            Row(
                Modifier.width(leftW).fillMaxHeight()
                    .graphicsLayer { translationX = hScroll.value.toFloat() }.zIndex(1f).clipToBounds()
                    .background(if (highlighted) KColors.RowSel else KColors.Row),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.width(18.dp).fillMaxHeight().then(
                        if (layer.type == LayerType.PRECOMP && !child) Modifier.clickable { editor.toggleExpanded(layer.id) } else Modifier
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    if (child) Box(Modifier.width(2.dp).fillMaxHeight().background(clipColor(LayerType.PRECOMP)))
                    else if (layer.type == LayerType.PRECOMP) KIcon(
                        if (layer.id in editor.expanded) IconKind.CHEVRON_DOWN else IconKind.NEXT,
                        KColors.Text, Modifier.size(15.dp)
                    )
                }
                if (leftW >= RailMinW) {
                Box(
                    Modifier.size(22.dp).clickable { editor.focusOn(layer.id); editor.toggleVisible(layer.id) },
                    contentAlignment = Alignment.Center
                ) {
                    KIcon(
                        if (layer.visible) IconKind.EYE else IconKind.EYE_OFF,
                        if (layer.visible) KColors.ClipText else KColors.Dim,
                        Modifier.size(15.dp)
                    )
                }
                Box(
                    Modifier.size(22.dp)
                        .onGloballyPositioned { linkOrigin = it.positionInRoot() - overlay.root + Offset(it.size.width / 2f, it.size.height / 2f) }
                        .pointerInput(layer.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                                editor.focusOn(layer.id)
                                editor.playing = false
                                overlay.keys = null
                                overlay.link = ParentLink(layer.id, linkOrigin)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    KIcon(IconKind.PARENT, if (layer.parentId != null) KColors.Accent else KColors.Dim, Modifier.size(15.dp))
                }
                Box(
                    Modifier.size(20.dp).clip(RoundedCornerShape(5.dp))
                        .background(if (layer.motionBlur) KColors.Accent else Color.Transparent)
                        .clickable { editor.focusOn(layer.id); editor.toggleMotionBlur(layer.id) },
                    contentAlignment = Alignment.Center
                ) {
                    KIcon(IconKind.MOTION_BLUR, if (layer.motionBlur) Color.White else KColors.Dim, Modifier.size(14.dp))
                }
                Box(
                    Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (layer.is3D) KColors.Accent else Color.Transparent)
                        .clickable { editor.focusOn(layer.id); editor.toggleLayer3D(layer.id) },
                    contentAlignment = Alignment.Center
                ) {
                    KIcon(IconKind.THREE_D, if (layer.is3D) Color.White else KColors.Dim, Modifier.size(13.dp))
                }
                }
            }
            Box(
                Modifier.width(contentW).fillMaxHeight().clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                ) { if (editor.selectedId != null) editor.select(null) }
            ) {
                Clip(editor, layer, pps, selected, leadingPad, hScroll, paneWidthPx, leftColumnPx)
            }
        }
                Box(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset(hScroll.value + paneWidthPx - 24.dp.roundToPx(), 0) }
                    .width(24.dp).fillMaxHeight().zIndex(2f)
                    .onGloballyPositioned { handleRootY = it.positionInRoot().y }
                        .pointerInput(layer.id, paneWidthPx) {
                            detectDragGestures(
                                onDragStart = { acc = 0f; editor.focusOn(layer.id); editor.beginEdit() },
                                onDragEnd = { acc = 0f },
                                onDragCancel = { acc = 0f }
                            ) { change, d ->
                                change.consume()
                                val pointerY = handleRootY + change.position.y
                                val edge = 40.dp.toPx()
                                if (pointerY < paneRootY + edge) listState.dispatchRawDelta(-22.dp.toPx())
                                else if (pointerY > paneHeightPxForDrag - edge) listState.dispatchRawDelta(22.dp.toPx())
                                acc += d.y
                                val step = ROW_H.toPx()
                                if (acc > step) {
                                    editor.moveLayer(layer.id, 1); acc -= step
                                    val target = editor.layers.indexOfFirst { it.id == layer.id }
                                    val visible = listState.layoutInfo.visibleItemsInfo
                                    if (target >= (visible.lastOrNull()?.index ?: target) - 1) {
                                        reorderScope.launch { listState.animateScrollToItem(target.coerceAtMost(editor.layers.lastIndex)) }
                                    }
                                } else if (acc < -step) {
                                    editor.moveLayer(layer.id, -1); acc += step
                                    val target = editor.layers.indexOfFirst { it.id == layer.id }
                                    val visible = listState.layoutInfo.visibleItemsInfo
                                    if (target <= (visible.firstOrNull()?.index ?: target) + 1) {
                                        reorderScope.launch { listState.animateScrollToItem(target.coerceAtLeast(0)) }
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) { KIcon(IconKind.HANDLE, KColors.Muted, Modifier.size(15.dp)) }
        }
        if (selected && hasLayerKeyframes) {
            if (hasPositionKeyframes) {
                KeyTrackBounds(bounds, KeyTrack(listOf(PropId.POS_X, PropId.POS_Y, PropId.POS_Z))) {
                    KeyframeTrackRow(editor, layer, positionPropId, layer.p(positionPropId).keys,
                        pps, hScroll, contentW, leftW, leadingPad, "Position")
                }
            }
            if (hasLinkedScaleKeyframes) {
                KeyTrackBounds(bounds, KeyTrack(listOf(PropId.SCALE_X, PropId.SCALE_Y))) {
                    KeyframeTrackRow(editor, layer, scalePropId, layer.p(scalePropId).keys,
                        pps, hScroll, contentW, leftW, leadingPad, "Scale")
                }
            }
            if (hasRotationKeyframes) {
                KeyTrackBounds(bounds, KeyTrack(rotationAxes)) {
                    KeyframeTrackRow(editor, layer, rotationPropId, layer.p(rotationPropId).keys,
                        pps, hScroll, contentW, leftW, leadingPad, "Rotation")
                }
            }
            visibleKeyframeProps.sortedBy { it.key.ordinal }
                .forEach { (propId, prop) ->
                    KeyTrackBounds(bounds, KeyTrack(listOf(propId))) {
                        KeyframeTrackRow(editor, layer, propId, prop.keys, pps, hScroll, contentW, leftW, leadingPad)
                    }
                }
            effectKeyframeTracks.forEach { (effect, parameter, keys) ->
                KeyTrackBounds(bounds, KeyTrack(emptyList(), effect.id, parameter)) {
                    EffectKeyframeTrackRow(
                        editor, layer, effect, parameter, keys,
                        pps, hScroll, contentW, leftW, leadingPad
                    )
                }
            }
        }
        }
        val parentName = layer.parentId?.let { id -> (editor.rows + editor.rows.flatMap { it.precompLayers }).firstOrNull { it.id == id }?.name }
        if (parentName != null) {
            Row(Modifier.fillMaxWidth().height(15.dp).background(KColors.Row), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(leftW).graphicsLayer { translationX = hScroll.value.toFloat() }.zIndex(1f))
                Text("╰── Parent: $parentName", color = KColors.Accent, fontSize = 10.sp, modifier = Modifier.padding(start = 14.dp))
            }
        }
    }
}

@Composable
private fun KeyframeTrackRow(
    editor: EditorState,
    layer: Layer,
    propId: PropId,
    keys: List<com.kinetic.app.model.Keyframe>,
    pps: Float,
    hScroll: ScrollState,
    contentW: Dp,
    leftW: Dp,
    leadingPad: Dp,
    trackLabel: String = propId.label
) {
    val dens = LocalDensity.current.density
    val latestKeys by rememberUpdatedState(keys)
    var dragPreviewIndex by remember(layer.id, propId) { mutableIntStateOf(-1) }
    var dragPreviewTime by remember(layer.id, propId) { mutableFloatStateOf(0f) }
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(KColors.Bg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(leftW).fillMaxHeight()
                .graphicsLayer { translationX = hScroll.value.toFloat() }.zIndex(1f).clipToBounds()
                .background(KColors.Bg).padding(start = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (leftW >= RailMinW) Text(
                trackLabel,
                color = KColors.Muted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.width(contentW).fillMaxHeight()) {
            Canvas(
                Modifier.width(contentW).fillMaxHeight()
                    .pointerInput(layer.id, propId, pps, leadingPad, layer.start, layer.duration) {
                        var draggingIndex = -1
                        detectDragGesturesAfterLongPress(
                            onDragStart = { point ->
                                val currentKeys = latestKeys
                                val time = ((point.x / dens - leadingPad.value) / pps).coerceAtLeast(0f)
                                val nearestIndex = currentKeys.indices.minByOrNull { abs(currentKeys[it].t - time) } ?: -1
                                val nearest = currentKeys.getOrNull(nearestIndex)
                                draggingIndex = if (nearest != null && abs(nearest.t - time) <= 18f / pps) nearestIndex else -1
                                if (draggingIndex >= 0) {
                                    editor.select(layer.id)
                                    editor.selectKey(propId, draggingIndex, null)
                                    editor.beginEdit()
                                    dragPreviewIndex = draggingIndex
                                    dragPreviewTime = currentKeys[draggingIndex].t
                                }
                            },
                            onDragEnd = {
                                if (draggingIndex >= 0) {
                                    editor.moveKeyTime(layer.id, propId, draggingIndex, dragPreviewTime)
                                }
                                draggingIndex = -1
                                dragPreviewIndex = -1
                            },
                            onDragCancel = {
                                draggingIndex = -1
                                dragPreviewIndex = -1
                            }
                        ) { change, _ ->
                            if (draggingIndex >= 0) {
                                change.consume()
                                val currentKeys = latestKeys
                                val rawTime = ((change.position.x / dens - leadingPad.value) / pps).coerceAtLeast(0f)
                                val minTime = if (draggingIndex > 0) currentKeys[draggingIndex - 1].t + editor.frame else 0f
                                val maxTime = if (draggingIndex < currentKeys.lastIndex) currentKeys[draggingIndex + 1].t - editor.frame else editor.duration
                                dragPreviewTime = rawTime.coerceIn(minTime, maxOf(minTime, maxTime))
                                    .coerceIn(layer.start, maxOf(layer.start, layer.end))
                            }
                        }
                    }
                    .pointerInput(layer.id, propId, pps, leadingPad) {
                        detectTapGestures { tap ->
                            val currentKeys = latestKeys
                            val time = ((tap.x / dens - leadingPad.value) / pps).coerceAtLeast(0f)
                            val nearestIndex = currentKeys.indices.minByOrNull { abs(currentKeys[it].t - time) } ?: -1
                            val nearest = currentKeys.getOrNull(nearestIndex)
                            if (nearest != null && abs(nearest.t - time) <= 18f / pps) {
                                editor.select(layer.id)
                                editor.selectKey(propId, nearestIndex, null)
                            }
                        }
                    }
            ) {
                val centerY = size.height / 2f
                keys.forEachIndexed { index, key ->
                    val keyTime = if (index == dragPreviewIndex) dragPreviewTime else key.t
                    val x = leadingPad.value * dens + keyTime * pps * dens
                    val r = 5.dp.toPx()
                    val diamond = Path().apply {
                        moveTo(x, centerY - r)
                        lineTo(x + r, centerY)
                        lineTo(x, centerY + r)
                        lineTo(x - r, centerY)
                        close()
                    }
                    drawPath(diamond, if (kotlin.math.abs(editor.time - key.t) <= editor.frame / 2f) KColors.Accent else KColors.ClipText)
                }
            }
        }
    }
}

@Composable
private fun EffectKeyframeTrackRow(
    editor: EditorState,
    layer: Layer,
    effect: EffectInstance,
    parameter: String,
    keys: List<com.kinetic.app.model.Keyframe>,
    pps: Float,
    hScroll: ScrollState,
    contentW: Dp,
    leftW: Dp,
    leadingPad: Dp
) {
    val dens = LocalDensity.current.density
    val latestKeys by rememberUpdatedState(keys)
    var dragPreviewIndex by remember(layer.id, effect.id, parameter) { mutableIntStateOf(-1) }
    var dragPreviewTime by remember(layer.id, effect.id, parameter) { mutableFloatStateOf(0f) }
    Row(
        Modifier.fillMaxWidth().height(22.dp).background(KColors.Bg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(leftW).fillMaxHeight()
                .graphicsLayer { translationX = hScroll.value.toFloat() }.zIndex(1f).clipToBounds()
                .background(KColors.Bg).padding(start = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (leftW >= RailMinW) Text(
                "${effect.name} · $parameter",
                color = KColors.Muted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.width(contentW).fillMaxHeight()) {
            Canvas(
                Modifier.width(contentW).fillMaxHeight()
                    .pointerInput(layer.id, effect.id, parameter, pps, leadingPad, layer.start, layer.duration) {
                        var draggingIndex = -1
                        detectDragGesturesAfterLongPress(
                            onDragStart = { point ->
                                val currentKeys = latestKeys
                                val time = ((point.x / dens - leadingPad.value) / pps).coerceAtLeast(0f)
                                val nearestIndex = currentKeys.indices.minByOrNull {
                                    abs(currentKeys[it].t - time)
                                } ?: -1
                                val nearest = currentKeys.getOrNull(nearestIndex)
                                draggingIndex = if (nearest != null &&
                                    abs(nearest.t - time) <= 18f / pps
                                ) nearestIndex else -1
                                if (draggingIndex >= 0) {
                                    editor.selectEffectParameter(layer.id, effect.id, parameter)
                                    editor.selectEffectKey(draggingIndex, seekTo = false)
                                    editor.beginEdit()
                                    dragPreviewIndex = draggingIndex
                                    dragPreviewTime = currentKeys[draggingIndex].t
                                }
                            },
                            onDragEnd = {
                                if (draggingIndex >= 0) {
                                    editor.moveEffectKeyTime(
                                        layer.id, effect.id, parameter, draggingIndex, dragPreviewTime
                                    )
                                }
                                draggingIndex = -1
                                dragPreviewIndex = -1
                            },
                            onDragCancel = {
                                draggingIndex = -1
                                dragPreviewIndex = -1
                            }
                        ) { change, _ ->
                            if (draggingIndex >= 0) {
                                change.consume()
                                val currentKeys = latestKeys
                                val rawTime = ((change.position.x / dens - leadingPad.value) / pps)
                                    .coerceAtLeast(0f)
                                val minTime = if (draggingIndex > 0)
                                    currentKeys[draggingIndex - 1].t + editor.frame else 0f
                                val maxTime = if (draggingIndex < currentKeys.lastIndex)
                                    currentKeys[draggingIndex + 1].t - editor.frame else editor.duration
                                dragPreviewTime = rawTime.coerceIn(minTime, maxOf(minTime, maxTime))
                                    .coerceIn(layer.start, maxOf(layer.start, layer.end))
                            }
                        }
                    }
                    .pointerInput(layer.id, effect.id, parameter, pps, leadingPad) {
                        detectTapGestures { tap ->
                            val currentKeys = latestKeys
                            val time = ((tap.x / dens - leadingPad.value) / pps).coerceAtLeast(0f)
                            val nearestIndex = currentKeys.indices.minByOrNull {
                                abs(currentKeys[it].t - time)
                            } ?: -1
                            val nearest = currentKeys.getOrNull(nearestIndex)
                            if (nearest != null && abs(nearest.t - time) <= 18f / pps) {
                                editor.selectEffectParameter(layer.id, effect.id, parameter)
                                editor.selectEffectKey(nearestIndex, seekTo = false)
                            }
                        }
                    }
            ) {
                val centerY = size.height / 2f
                val selectedIndex = if (editor.selectedEffectId == effect.id &&
                    editor.selectedEffectParameter == parameter
                ) editor.selectedEffectKey else -1
                keys.forEachIndexed { index, key ->
                    val keyTime = if (index == dragPreviewIndex) dragPreviewTime else key.t
                    val x = leadingPad.value * dens + keyTime * pps * dens
                    val radius = 5.dp.toPx()
                    val diamond = Path().apply {
                        moveTo(x, centerY - radius)
                        lineTo(x + radius, centerY)
                        lineTo(x, centerY + radius)
                        lineTo(x - radius, centerY)
                        close()
                    }
                    drawPath(
                        diamond,
                        if (index == selectedIndex) KColors.Accent else KColors.ClipText
                    )
                }
            }
        }
    }
}

@Composable
private fun Clip(editor: EditorState, layer: Layer, pps: Float, selected: Boolean, leadingPad: Dp,
    hScroll: ScrollState, paneWidthPx: Int, leftColumnPx: Float
) {
    val ctx = LocalContext.current
    val dens = LocalDensity.current.density
    val shape = RoundedCornerShape(8.dp)
    var previewStart by remember(layer.id, layer.start, layer.duration) { mutableFloatStateOf(layer.start) }
    var previewDuration by remember(layer.id, layer.start, layer.duration) { mutableFloatStateOf(layer.duration) }
    var clipRootX by remember(layer.id) { mutableFloatStateOf(0f) }
    var thumbnails by remember(
        layer.uri, layer.type, layer.duration, layer.srcOffset, layer.p(PropId.SPEED), layer.reverse
    ) { mutableStateOf<List<Bitmap>>(emptyList()) }
    LaunchedEffect(
        layer.uri, layer.type, layer.duration, layer.srcOffset, layer.p(PropId.SPEED), layer.reverse, editor.playing
    ) {
        // Keep the last strip visible while playing; defer only new thumbnail
        // work until pause instead of clearing the timeline artwork.
        if (editor.playing) return@LaunchedEffect
        val u = layer.uri
        thumbnails = if (u == null || (layer.type != LayerType.IMAGE && layer.type != LayerType.VIDEO)) {
            emptyList()
        } else if (layer.type == LayerType.IMAGE) {
            listOfNotNull(MediaLoader.bitmapFor(ctx, Uri.parse(u), LayerType.IMAGE, 0f, 1, 320, lowPriorityRequest = true, persistToDisk = false))
        } else {
            // Timeline thumbnails are background work. Keep the strip lighter
            // on constrained devices so a large layer stack doesn't flood the
            // shared cache worker with dozens of frame decodes.
            val fractions = if (MediaWorkers.isConstrainedDevice) {
                floatArrayOf(0f, 0.5f)
            } else floatArrayOf(0f, 0.25f, 0.5f, 0.75f)
            buildList {
                for (fraction in fractions) {
                    var sourceTime = layer.sourceTimeAt(layer.start + layer.duration * fraction, 1f / editor.fps)
                    if (layer.srcLength.isFinite()) {
                        sourceTime = sourceTime.coerceAtMost((layer.srcLength - 0.05f).coerceAtLeast(0f))
                    }
                    MediaLoader.bitmapFor(ctx, Uri.parse(u), LayerType.VIDEO, sourceTime, 2, 240, lowPriorityRequest = true, persistToDisk = false)?.let(::add)
                }
            }
        }
    }
    val dashed = layer.type == LayerType.ADJUSTMENT || layer.type == LayerType.NULL || layer.type == LayerType.CAMERA
    Box(
        Modifier
             .offset(x = leadingPad + (previewStart * pps).dp)
            .width(max(previewDuration * pps, 6f).coerceAtMost(240000f / dens).dp)
            .fillMaxHeight()
            .padding(vertical = 3.dp)
            .alpha(if (layer.visible) 1f else 0.4f)
            .clip(shape)
            .onGloballyPositioned { clipRootX = it.positionInRoot().x }
            .background(if (layer.label != 0) Color(layer.label) else clipColor(layer.type))
            .then(
                if (dashed) Modifier.drawBehind {
                    drawRoundRect(
                        KColors.Muted, cornerRadius = CornerRadius(8.dp.toPx()),
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                    )
                } else Modifier
            )
            .then(if (selected) Modifier.border(1.5.dp, KColors.Accent, shape) else Modifier)
            .pointerInput(layer.id, editor.selectedId) {
                detectTapGestures {
                    // Tapping the already-selected clip exits layer selection.
                    editor.select(if (editor.selectedId == layer.id) null else layer.id)
                }
            }
            .pointerInput(layer.id, pps) {
                var dragStart = layer.start
                var dragDelta = 0f
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragStart = layer.start
                        dragDelta = 0f
                        previewStart = dragStart
                        previewDuration = layer.duration
                        editor.select(layer.id)
                        editor.beginEdit()
                    },
                    onDragEnd = {
                        val totalDelta = previewStart - layer.start
                        if (totalDelta != 0f) editor.moveClip(layer.id, totalDelta)
                    },
                    onDragCancel = { previewStart = layer.start; previewDuration = layer.duration },
                    onDrag = { change, drag ->
                        change.consume()
                        dragDelta += drag.x / dens / pps
                        val pointerRootX = clipRootX + change.position.x
                        // Edge auto-scroll is deliberately gentle and proportional to how
                        // deeply the pointer enters the edge zone. A fixed 24dp per event
                        // caused the timeline to race far past the clip's original start.
                        val edge = 56.dp.toPx()
                        val maxStep = 5.dp.toPx()
                        val leftPenetration = ((leftColumnPx + edge - pointerRootX) / edge).coerceIn(0f, 1f)
                        val rightPenetration = ((pointerRootX - (paneWidthPx - edge)) / edge).coerceIn(0f, 1f)
                        when {
                            leftPenetration > 0f -> hScroll.dispatchRawDelta(-maxStep * leftPenetration * leftPenetration)
                            rightPenetration > 0f -> hScroll.dispatchRawDelta(maxStep * rightPenetration * rightPenetration)
                        }
                        previewStart = (dragStart + dragDelta).coerceAtLeast(0f)
                    }
                )
            }
    ) {
        if (thumbnails.isNotEmpty()) {
            Row(Modifier.fillMaxSize()) {
                thumbnails.forEach { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = 0.45f,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }
        }
        if (layer.type == LayerType.AUDIO) Waveform(layer.id, layer.uri, editor.playing)
        Row(
            Modifier.align(Alignment.CenterStart).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KIcon(if (layer.type == LayerType.SHAPE && layer.shapeKind == "Solid") IconKind.SOLID else typeIcon(layer.type), KColors.ClipText, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(layer.name, color = KColors.ClipText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Clip)
        }
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.CenterStart).width(16.dp).fillMaxHeight()
                    .background(KColors.Accent.copy(alpha = 0.35f))
                    .pointerInput(layer.id, pps) {
                        var totalDelta = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDelta = 0f; editor.beginEdit() },
                            onDragEnd = { if (totalDelta != 0f) editor.trimLeft(layer.id, totalDelta, push = false) },
                            onDragCancel = { previewStart = layer.start; previewDuration = layer.duration }
                        ) { change, dx ->
                            change.consume()
                            totalDelta += dx / dens / pps
                            val sourceBefore = if (layer.reverse && layer.srcLength.isFinite()) (layer.srcLength - layer.srcOffset - layer.sourceElapsedAt(layer.end)).coerceAtLeast(0f) else layer.srcOffset
                            val lo = max(-sourceBefore, -layer.start)
                            val hi = layer.duration - 0.1f
                            val delta = totalDelta.coerceIn(lo, max(lo, hi))
                            previewStart = layer.start + delta
                            previewDuration = layer.duration - delta
                        }
                    }
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd).width(16.dp).fillMaxHeight()
                    .background(KColors.Accent.copy(alpha = 0.35f))
                    .pointerInput(layer.id, pps) {
                        var totalDelta = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDelta = 0f; editor.beginEdit() },
                            onDragEnd = { if (totalDelta != 0f) editor.trimRight(layer.id, totalDelta) },
                            onDragCancel = { previewDuration = layer.duration }
                        ) { change, dx ->
                            change.consume()
                            totalDelta += dx / dens / pps
                            val maxDuration = if (layer.srcLength.isFinite())
                                (layer.srcLength - layer.srcOffset).coerceAtLeast(0.1f) else Float.POSITIVE_INFINITY
                            previewDuration = (layer.duration + totalDelta).coerceIn(0.1f, maxDuration)
                        }
                    }
            )
        }

    }
}

@Composable
private fun Waveform(seed: String, uri: String?, playing: Boolean) {
    val context = LocalContext.current
    var decodedPeaks by remember(seed, uri) { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(uri, playing) {
        // Audio waveform extraction is non-urgent and CPU intensive on long
        // tracks; defer first-time extraction until transport is paused.
        if (playing) return@LaunchedEffect
        decodedPeaks = if (uri == null) null else MediaLoader.waveform(context, Uri.parse(uri), 240)
    }
    // Keep drawing bounded while showing actual decoded PCM peaks when available.
    val fallbackPeaks = remember { FloatArray(240) { 0.06f } }
    val peaks = decodedPeaks ?: fallbackPeaks
    Canvas(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
        if (size.width <= 0f) return@Canvas
        val desiredGap = 5.dp.toPx()
        val count = kotlin.math.ceil(size.width / desiredGap).toInt().coerceIn(1, peaks.size)
        val step = size.width / count
        val stroke = 2.dp.toPx()
        repeat(count) { index ->
            val x = (index + 0.5f) * step
            val hh = size.height * peaks[index]
            drawLine(
                KColors.Accent,
                Offset(x, (size.height - hh) / 2f),
                Offset(x, (size.height + hh) / 2f),
                strokeWidth = stroke
            )
        }
    }
}

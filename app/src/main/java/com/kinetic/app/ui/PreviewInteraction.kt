package com.kinetic.app.ui

import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.model.COMP_H
import com.kinetic.app.model.COMP_W
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.Prop
import com.kinetic.app.model.PropId
import com.kinetic.app.model.layerMatrix
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val MIN_ZOOM = 0.25f
private const val MAX_ZOOM = 4f

class PreviewView {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)

    fun fit() {
        zoom = 1f
        pan = Offset.Zero
    }

    fun offset(w: Float, h: Float): Offset {
        val s = minOf(w * zoom / COMP_W, h * zoom / COMP_H)
        val x = maxOf(0f, (COMP_W * s - w) / 2f)
        val y = maxOf(0f, (COMP_H * s - h) / 2f)
        return Offset(pan.x.coerceIn(-x, x), pan.y.coerceIn(-y, y))
    }

    fun zoomTo(value: Float) {
        val next = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        pan *= next / zoom
        zoom = next
    }
}

private enum class Grab { NONE, MOVE, SCALE, SCALE_X, SCALE_Y, ROTATE }

private class CompMap(val scale: Float, val x: Float, val y: Float) {
    fun screen(cx: Float, cy: Float) = Offset(x + cx * scale, y + cy * scale)
}

private fun compMap(view: PreviewView, w: Float, h: Float): CompMap {
    val vw = w * view.zoom
    val vh = h * view.zoom
    val s = minOf(vw / COMP_W, vh / COMP_H)
    val pan = view.offset(w, h)
    return CompMap(
        s,
        (w - vw) / 2f + pan.x + (vw - COMP_W * s) / 2f,
        (h - vh) / 2f + pan.y + (vh - COMP_H * s) / 2f
    )
}

private class Target(
    val layer: Layer,
    val corners: List<Offset>,
    val anchor: Offset,
    val rotateHandle: Offset,
    val rightMid: Offset,
    val bottomMid: Offset
)

private fun selectedLayer(editor: EditorState): Layer? {
    val id = editor.selectedId ?: return null
    return editor.previewLayers.firstOrNull { it.id == id }?.takeIf {
        it.visible && it.activeAt(editor.time) && it.width > 0f && it.height > 0f &&
            it.type != LayerType.AUDIO && it.type != LayerType.CAMERA &&
            it.type != LayerType.ADJUSTMENT && it.type != LayerType.PARTICULAR
    }
}

private fun compPoint(matrix: Matrix, x: Float, y: Float): Offset {
    val p = floatArrayOf(x, y)
    matrix.mapPoints(p)
    return Offset(p[0], p[1])
}

private fun anchorIn(layer: Layer, t: Float, byId: Map<String, Layer>): Offset = compPoint(
    layerMatrix(layer, t, byId),
    layer.p(PropId.ANCHOR_X).valueAt(t),
    layer.p(PropId.ANCHOR_Y).valueAt(t)
)

private fun target(editor: EditorState, map: CompMap, handleGap: Float): Target? {
    val layer = selectedLayer(editor) ?: return null
    val byId = editor.previewLayers.associateBy { it.id }
    val t = editor.time
    val m = layerMatrix(layer, t, byId)
    fun at(x: Float, y: Float) = compPoint(m, x, y).let { map.screen(it.x, it.y) }
    val w = layer.width
    val h = layer.height
    val top = at(w / 2f, 0f)
    val bottom = at(w / 2f, h)
    val out = top - bottom
    val length = out.getDistance().coerceAtLeast(0.001f)
    val anchor = anchorIn(layer, t, byId)
    return Target(
        layer,
        listOf(at(0f, 0f), at(w, 0f), at(w, h), at(0f, h)),
        map.screen(anchor.x, anchor.y),
        top + out * (handleGap / length),
        at(w, h / 2f),
        bottom
    )
}

private fun inside(point: Offset, quad: List<Offset>): Boolean {
    var result = false
    var j = quad.lastIndex
    for (i in quad.indices) {
        val a = quad[i]
        val b = quad[j]
        if ((a.y > point.y) != (b.y > point.y) && point.x < (b.x - a.x) * (point.y - a.y) / (b.y - a.y) + a.x) result = !result
        j = i
    }
    return result
}

private class Drag(
    val grab: Grab,
    val start: Offset,
    val target: Target,
    editor: EditorState,
    map: CompMap
) {
    val id = target.layer.id
    private val t = editor.time
    private val posX = target.layer.p(PropId.POS_X).valueAt(t)
    private val posY = target.layer.p(PropId.POS_Y).valueAt(t)
    private val scaleX = target.layer.p(PropId.SCALE_X).valueAt(t)
    private val scaleY = target.layer.p(PropId.SCALE_Y).valueAt(t)
    private val rotation = target.layer.p(PropId.ROTATION).valueAt(t)
    private val columnX: Offset
    private val columnY: Offset
    private var lastAngle = angle(start)
    private var turned = 0f

    init {
        val byId = editor.previewLayers.associateBy { it.id }
        val base = anchorIn(target.layer, t, byId)
        fun moved(id: PropId, value: Float): Offset {
            val layer = target.layer.copy(props = target.layer.props + (id to Prop(value)))
            return (anchorIn(layer, t, byId + (layer.id to layer)) - base) * (map.scale / 10f)
        }
        columnX = moved(PropId.POS_X, posX + 10f)
        columnY = moved(PropId.POS_Y, posY + 10f)
    }

    private fun angle(point: Offset) = Math.toDegrees(
        atan2((point.y - target.anchor.y).toDouble(), (point.x - target.anchor.x).toDouble())
    ).toFloat()

    private fun ratio(point: Offset, edge: Offset): Float? {
        val axis = edge - target.anchor
        val from = start - target.anchor
        val to = point - target.anchor
        val base = from.x * axis.x + from.y * axis.y
        if (abs(base) < 1f) return null
        return (to.x * axis.x + to.y * axis.y) / base
    }

    fun values(point: Offset): Map<PropId, Float> {
        val det = columnX.x * columnY.y - columnY.x * columnX.y
        return when (grab) {
            Grab.MOVE -> {
                if (abs(det) < 0.000001f) emptyMap() else {
                    val d = point - start
                    mapOf(
                        PropId.POS_X to posX + (d.x * columnY.y - columnY.x * d.y) / det,
                        PropId.POS_Y to posY + (columnX.x * d.y - d.x * columnX.y) / det
                    )
                }
            }
            Grab.SCALE -> {
                val from = (start - target.anchor).getDistance()
                if (from < 1f) emptyMap() else {
                    val k = (point - target.anchor).getDistance() / from
                    mapOf(PropId.SCALE_X to scaleX * k, PropId.SCALE_Y to scaleY * k)
                }
            }
            Grab.SCALE_X -> ratio(point, target.rightMid)?.let { mapOf(PropId.SCALE_X to scaleX * it) } ?: emptyMap()
            Grab.SCALE_Y -> ratio(point, target.bottomMid)?.let { mapOf(PropId.SCALE_Y to scaleY * it) } ?: emptyMap()
            Grab.ROTATE -> {
                val now = angle(point)
                var step = now - lastAngle
                if (step > 180f) step -= 360f
                if (step < -180f) step += 360f
                lastAngle = now
                turned += step
                mapOf(PropId.ROTATION to rotation + if (det < 0f) -turned else turned)
            }
            Grab.NONE -> emptyMap()
        }
    }
}

private fun grabAt(point: Offset, target: Target, reach: Float): Grab = when {
    (point - target.rotateHandle).getDistance() <= reach -> Grab.ROTATE
    target.corners.any { (point - it).getDistance() <= reach } -> Grab.SCALE
    !target.layer.scaleLinked && (point - target.rightMid).getDistance() <= reach -> Grab.SCALE_X
    !target.layer.scaleLinked && (point - target.bottomMid).getDistance() <= reach -> Grab.SCALE_Y
    inside(point, target.corners) -> Grab.MOVE
    else -> Grab.NONE
}

@Composable
fun PreviewStage(
    editor: EditorState,
    view: PreviewView,
    transformEnabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val enabled by rememberUpdatedState(transformEnabled)
    Box(
        modifier.clipToBounds().pointerInput(editor, view) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                var drag: Drag? = null
                if (enabled && !editor.playing) {
                    val map = compMap(view, w, h)
                    val found = target(editor, map, 30.dp.toPx())
                    if (found != null) {
                        val grab = grabAt(down.position, found, 18.dp.toPx())
                        if (grab != Grab.NONE) {
                            drag = Drag(grab, down.position, found, editor, map)
                            down.consume()
                        }
                    }
                }
                var pinching = false
                var started = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        pinching = true
                        val a = pressed[0]
                        val b = pressed[1]
                        if (editor.settings.pinchZoom && a.previousPressed && b.previousPressed) {
                            val before = (a.previousPosition - b.previousPosition).getDistance()
                            val after = (a.position - b.position).getDistance()
                            val oldCentre = (a.previousPosition + b.previousPosition) / 2f
                            val newCentre = (a.position + b.position) / 2f
                            val zoom = view.zoom
                            val next = (zoom * if (before > 1f) after / before else 1f).coerceIn(MIN_ZOOM, MAX_ZOOM)
                            val middle = Offset(w / 2f, h / 2f)
                            val pan = newCentre - middle - (oldCentre - middle - view.offset(w, h)) * (next / zoom)
                            view.zoom = next
                            view.pan = pan
                            view.pan = view.offset(w, h)
                        }
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    if (pinching) {
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    val current = drag ?: continue
                    val change = pressed.firstOrNull { it.id == down.id } ?: continue
                    if (!started && (change.position - down.position).getDistance() <= viewConfiguration.touchSlop) continue
                    val values = current.values(change.position).filterValues { it.isFinite() }
                    if (values.isNotEmpty()) {
                        if (!started) {
                            editor.beginEdit()
                            started = true
                        }
                        editor.transformLayer(current.id, values)
                    }
                    change.consume()
                }
                if (pinching && abs(view.zoom - 1f) < 0.08f) view.fit()
            }
        }
    ) {
        Box(
            Modifier.fillMaxSize().layout { measurable, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val placeable = measurable.measure(
                    Constraints.fixed((w * view.zoom).roundToInt(), (h * view.zoom).roundToInt())
                )
                layout(w, h) {
                    val pan = view.offset(w.toFloat(), h.toFloat())
                    placeable.place(
                        ((w - placeable.width) / 2f + pan.x).roundToInt(),
                        ((h - placeable.height) / 2f + pan.y).roundToInt()
                    )
                }
            }
        ) {
            Box(Modifier.fillMaxSize(), content = content)
        }
        PreviewGuides(editor, view, transformEnabled)
    }
}

@Composable
private fun PreviewGuides(editor: EditorState, view: PreviewView, controls: Boolean) {
    val settings = editor.settings
    Canvas(Modifier.fillMaxSize()) {
        val map = compMap(view, size.width, size.height)
        val origin = map.screen(0f, 0f)
        val area = Size(COMP_W * map.scale, COMP_H * map.scale)
        val color = Color(settings.gridColor.toInt()).copy(alpha = settings.guideOpacity)
        val width = if (settings.gridThickness == 0) 1f else settings.gridThickness.dp.toPx()
        fun split(parts: Int) {
            for (i in 1 until parts) {
                val x = origin.x + area.width * i / parts
                val y = origin.y + area.height * i / parts
                drawLine(color, Offset(x, origin.y), Offset(x, origin.y + area.height), width)
                drawLine(color, Offset(origin.x, y), Offset(origin.x + area.width, y), width)
            }
        }
        if (settings.gridOn || settings.thirdsOn || settings.safeAreasOn || view.zoom != 1f) {
            drawRect(KColors.Dim, origin, area, style = Stroke(1.dp.toPx()))
        }
        if (settings.gridOn) split(settings.gridCells)
        if (settings.thirdsOn) split(3)
        if (settings.safeAreasOn) listOf(0.05f, 0.1f).forEach { inset ->
            drawRect(
                color,
                Offset(origin.x + area.width * inset, origin.y + area.height * inset),
                Size(area.width * (1f - inset * 2f), area.height * (1f - inset * 2f)),
                style = Stroke(width)
            )
        }
        val layer = selectedLayer(editor) ?: return@Canvas
        if (editor.playing) return@Canvas
        if (settings.motionPathOn) {
            val times = (layer.p(PropId.POS_X).keys + layer.p(PropId.POS_Y).keys).map { it.t }.distinct().sorted()
            if (times.size > 1) {
                val byId = editor.previewLayers.associateBy { it.id }
                fun at(t: Float) = anchorIn(layer, t, byId).let { map.screen(it.x, it.y) }
                val steps = 64
                var last = at(times.first())
                for (i in 1..steps) {
                    val next = at(times.first() + (times.last() - times.first()) * i / steps)
                    drawLine(KColors.Accent.copy(alpha = 0.8f), last, next, 1.5.dp.toPx())
                    last = next
                }
                times.forEach { drawCircle(KColors.Accent, 3.5.dp.toPx(), at(it)) }
            }
        }
        if (!controls) return@Canvas
        val found = target(editor, map, 30.dp.toPx()) ?: return@Canvas
        val corners = found.corners
        for (i in corners.indices) drawLine(KColors.Accent, corners[i], corners[(i + 1) % corners.size], 1.5.dp.toPx())
        val top = (corners[0] + corners[1]) / 2f
        drawLine(KColors.Accent, top, found.rotateHandle, 1.5.dp.toPx())
        val handles = corners + found.rotateHandle +
            if (layer.scaleLinked) emptyList() else listOf(found.rightMid, found.bottomMid)
        handles.forEach {
            drawCircle(KColors.Accent, 6.dp.toPx(), it)
            drawCircle(Color.White, 3.5.dp.toPx(), it)
        }
        drawCircle(Color.White, 5.dp.toPx(), found.anchor, style = Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun MenuToggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = KColors.Text, fontSize = 13.sp)
            if (subtitle != null) Text(subtitle, color = KColors.Dim, fontSize = 9.sp)
        }
        KSwitch(checked, onChange)
    }
}

@Composable
private fun MenuButton(label: String, color: Color = KColors.Text, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp, 30.dp).clip(RoundedCornerShape(8.dp)).background(KColors.Surface2).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MenuSlider(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, modifier: Modifier, onChange: (Float) -> Unit) {
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        steps = steps,
        modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = KColors.Accent,
            activeTrackColor = KColors.Accent,
            inactiveTrackColor = KColors.Surface2
        )
    )
}

@Composable
fun PreviewViewMenu(editor: EditorState, view: PreviewView, buttonWidth: Dp) {
    val settings = editor.settings
    var open by remember { mutableStateOf(false) }
    var colors by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(buttonWidth, 34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (open) KColors.Surface2 else Color.Transparent)
                .clickable { open = true },
            contentAlignment = Alignment.Center
        ) {
            KIcon(IconKind.GRID, if (open) KColors.Accent else KColors.Text, Modifier.size(20.dp))
        }
        kmenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(232.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MenuButton("−") { view.zoomTo(view.zoom / 1.25f) }
                    Text(
                        "${(view.zoom * 100f).roundToInt()}%", color = KColors.Text, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp)
                    )
                    MenuButton("+") { view.zoomTo(view.zoom * 1.25f) }
                    Spacer(Modifier.weight(1f))
                    MenuButton("Fit", KColors.Accent) { view.fit() }
                }
                Spacer(Modifier.height(6.dp))
                MenuToggle("Pinch to zoom", "Zoom and pan with two fingers", settings.pinchZoom) { settings.updatePinchZoom(it) }
                Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(KColors.Surface2))
                MenuToggle("Grid", null, settings.gridOn) { settings.updateGridOn(it) }
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Cells", color = KColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    MenuButton("−") { settings.updateGridCells(settings.gridCells - 1) }
                    Text("${settings.gridCells}", color = KColors.Text, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp))
                    MenuButton("+") { settings.updateGridCells(settings.gridCells + 1) }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable { colors = !colors },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Color", color = KColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(settings.gridColor.toInt()))
                            .border(1.dp, KColors.Dim, RoundedCornerShape(6.dp))
                    )
                    Spacer(Modifier.width(8.dp))
                    KIcon(IconKind.CHEVRON_DOWN, KColors.Text, Modifier.size(14.dp))
                }
                if (colors) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(0xFFFFFFFF, 0xFF000000, 0xFF347FF0, 0xFFFFC83D, 0xFFE5484D, 0xFF2EAD6B).forEach { c ->
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(Color(c.toInt()))
                                .border(
                                    if (c == settings.gridColor) 2.dp else 1.dp,
                                    if (c == settings.gridColor) KColors.Accent else KColors.Dim, CircleShape
                                )
                                .clickable { settings.updateGridColor(c); colors = false }
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Thickness", color = KColors.Muted, fontSize = 12.sp)
                    MenuSlider(settings.gridThickness.toFloat(), 0f..4f, 3, Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        settings.updateGridThickness(it.roundToInt())
                    }
                    Text(
                        if (settings.gridThickness == 0) "Hairline" else "${settings.gridThickness} px",
                        color = KColors.Muted, fontSize = 10.sp
                    )
                }
                MenuToggle("Rule of thirds", null, settings.thirdsOn) { settings.updateThirdsOn(it) }
                MenuToggle("Safe areas", "Title / Action safe", settings.safeAreasOn) { settings.updateSafeAreasOn(it) }
                MenuToggle("Motion path", "Position keyframes on the canvas", settings.motionPathOn) { settings.updateMotionPathOn(it) }
                Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(KColors.Surface2))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Opacity", color = KColors.Text, fontSize = 12.sp)
                    MenuSlider(settings.guideOpacity, 0.05f..1f, 0, Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        settings.updateGuideOpacity(it)
                    }
                    Text("${(settings.guideOpacity * 100f).roundToInt()}%", color = KColors.Muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
fun CompDropdown(editor: EditorState, maxWidth: Dp) {
    var open by remember { mutableStateOf(false) }
    val tabs = editor.timelineTabs
    val current = tabs.firstOrNull { it.path == editor.timelinePath } ?: tabs.first()
    Box {
        Row(
            Modifier.widthIn(max = maxWidth).height(28.dp).clip(RoundedCornerShape(8.dp))
                .background(KColors.Surface2).clickable { open = true }.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                current.name, color = KColors.Text, fontSize = 10.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(3.dp))
            KIcon(IconKind.CHEVRON_DOWN, KColors.Muted, Modifier.size(10.dp))
        }
        kmenu(expanded = open, onDismissRequest = { open = false }) {
            tabs.forEach { tab ->
                kitem(
                    text = {
                        Text(
                            tab.name, color = if (tab.path == editor.timelinePath) KColors.Accent else KColors.Text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = { open = false; editor.navigateTimeline(tab.path) }
                )
            }
        }
    }
}

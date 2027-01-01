package com.kinetic.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.engine.RotoEngine
import com.kinetic.app.model.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath

private val maskTools = listOf("Roto Brush", "Select", "Pen", "Rect", "Ellipse", "Star")

@Composable
fun MaskingPanel(
    editor: EditorState, layer: Layer, activeTool: String, onToolChange: (String) -> Unit,
    rotoForeground: Boolean, onRotoForegroundChange: (Boolean) -> Unit, modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val mask = MaskUi.active(layer)
    val t = layer.maskTime(editor.time)
    val eps = editor.frame / 2f
    var frames by remember { mutableFloatStateOf(30f) }
    fun edit(push: Boolean = true, f: (LayerMask) -> LayerMask) {
        val id = mask?.id ?: return
        editor.editMask(layer.id, id, push, f)
    }
    fun unlocked(f: (LayerMask) -> LayerMask) {
        if (mask?.locked != true) edit(true, f)
    }
    Column(modifier.fillMaxSize().background(KColors.Surface).verticalScroll(rememberScrollState()).padding(horizontal = 9.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Line {
            layer.masks.forEach { m ->
                MaskChip(m.name + if (m.locked) " 🔒" else "", m.id == mask?.id) { MaskUi.select(m.id) }
            }
            MaskChip("+ Mask", false) { MaskUi.select(editor.addMask(layer.id, LayerMask(kind = if (activeTool == "Roto Brush") "Roto Brush" else "Pen"))) }
        }
        Line {
            maskTools.forEach { tool ->
                MaskChip(tool, activeTool == tool) {
                    onToolChange(tool)
                    MaskUi.vertex = -1
                }
            }
        }
        if (mask == null) {
            Text("Pick a tool and draw on the preview, or tap + Mask.", color = KColors.Muted, fontSize = 10.sp)
            return@Column
        }
        Line {
            MASK_MODES.forEach { mode -> MaskChip(mode, mask.mode == mode) { unlocked { it.copy(mode = mode) } } }
        }
        Line {
            MaskChip("Invert", mask.inverted) { unlocked { it.copy(inverted = !it.inverted) } }
            MaskChip("Lock", mask.locked) { edit { it.copy(locked = !it.locked) } }
            MaskChip("Duplicate", false) {
                MaskUi.select(editor.addMask(layer.id, mask.copy(id = java.util.UUID.randomUUID().toString(), locked = false,
                    kind = if (mask.isRoto) "Pen" else mask.kind, strokes = if (mask.isRoto) emptyList() else mask.strokes)))
            }
            MaskChip("Move up", false) { editor.updateMasks(layer.id) { list -> shifted(list, mask.id, -1) } }
            MaskChip("Move down", false) { editor.updateMasks(layer.id) { list -> shifted(list, mask.id, 1) } }
            MaskChip("Delete", false) {
                if (mask.isRoto) RotoEngine.clear(mask.id)
                editor.updateMasks(layer.id) { list -> list.filterNot { it.id == mask.id } }
                MaskUi.select(null)
            }
        }
        if (mask.isRoto) {
            Label("ROTO BRUSH")
            Line {
                MaskChip("Foreground", rotoForeground) { onRotoForegroundChange(true) }
                MaskChip("Background", !rotoForeground) { onRotoForegroundChange(false) }
                MaskChip("Refine Edge", MaskUi.refine) { MaskUi.refine = !MaskUi.refine }
                MaskChip("Best quality", mask.best) { edit { it.copy(best = !it.best) } }
            }
            Line {
                if (MaskUi.busy) MaskChip("Stop", true) { MaskUi.cancel() }
                else {
                    MaskChip("◀ Propagate", false) { MaskUi.roto(context, editor, layer.id, mask.id, -1, frames.toInt()) }
                    MaskChip("This frame", false) { MaskUi.roto(context, editor, layer.id, mask.id, 0, 0) }
                    MaskChip("Propagate ▶", false) { MaskUi.roto(context, editor, layer.id, mask.id, 1, frames.toInt()) }
                    MaskChip("Reset", false) {
                        RotoEngine.clear(mask.id)
                        edit { it.copy(strokes = emptyList(), rotoVersion = it.rotoVersion + 1) }
                    }
                }
            }
            if (MaskUi.status.isNotEmpty()) Text(MaskUi.status, color = KColors.Muted, fontSize = 10.sp)
            Value("Frames", frames, 1f) { frames = it.coerceAtLeast(1f) }
            Value("Brush %", mask.brushSize * 100f, 0.1f, editor::beginEdit) { v -> edit(false) { it.copy(brushSize = v.coerceAtLeast(0.1f) / 100f) } }
            Value("Search radius", mask.searchRadius, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(searchRadius = v) } }
            Value("Motion thresh.", mask.motionThreshold, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(motionThreshold = v) } }
            Value("Motion damping", mask.motionDamping, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(motionDamping = v) } }
            Value("Shift edge", mask.shiftEdge, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(shiftEdge = v) } }
            Value("Contrast", mask.contrast, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(contrast = v) } }
            Value("Refine radius", mask.refineRadius, 0.5f, editor::beginEdit) { v -> edit(false) { it.copy(refineRadius = v) } }
        } else {
            Label("PATH")
            val i = MaskUi.vertex
            val count = mask.pointsAt(t).size
            Line {
                MaskChip("Closed", mask.closed) { unlocked { it.copy(closed = !it.closed) } }
                MaskChip("◆ Path key", mask.hasPathKey(t, eps)) { unlocked { it.togglePathKey(t, eps) } }
                if (mask.hasPathKey(t, eps)) {
                    val ease = mask.shapeKeys.firstOrNull { abs(it.t - t) <= eps }?.ease ?: 0
                    MaskChip(listOf("Linear", "Smooth", "Hold")[ease], true) { unlocked { it.cyclePathEase(t, eps) } }
                }
                MaskChip("◀ Key", false) { jump(editor, layer, mask, -1) }
                MaskChip("Key ▶", false) { jump(editor, layer, mask, 1) }
            }
            if (i in 0 until count) Line {
                MaskChip("Smooth", false) { unlocked { m -> m.mapTopology(t) { p -> p.mapIndexed { n, v -> if (n == i) smoothVertex(p, n, m.closed) else v } } } }
                MaskChip("Corner", false) { unlocked { m -> m.mapTopology(t) { p -> p.mapIndexed { n, v -> if (n == i) MaskVertex(v.x, v.y) else v } } } }
                MaskChip("Add after", false) {
                    unlocked { m -> m.mapTopology(t) { p -> if (p.size > 1 && (m.closed || i < p.size - 1)) splitSegment(p, i, 0.5f) else p } }
                }
                MaskChip("Set first", false) {
                    unlocked { m -> m.mapTopology(t) { p -> if (i < p.size) p.drop(i) + p.take(i) else p } }
                    MaskUi.vertex = 0
                }
                MaskChip("Delete point", false) {
                    unlocked { m -> m.mapTopology(t) { p -> p.filterIndexed { n, _ -> n != i } } }
                    MaskUi.vertex = -1
                }
            }
            if (count > 0) {
                Line {
                    MaskChip("Smooth all", false) { unlocked { m -> m.mapTopology(t) { p -> p.indices.map { smoothVertex(p, it, m.closed) } } } }
                    MaskChip("Corner all", false) { unlocked { m -> m.mapTopology(t) { p -> p.map { MaskVertex(it.x, it.y) } } } }
                    MaskChip("Flip H", false) { unlocked { m -> m.withPoints(transform(m.pointsAt(t), layer, -1f, 1f, 0f), t, eps) } }
                    MaskChip("Flip V", false) { unlocked { m -> m.withPoints(transform(m.pointsAt(t), layer, 1f, -1f, 0f), t, eps) } }
                }
                val points = mask.pointsAt(t)
                val cx = (points.minOf { it.x } + points.maxOf { it.x }) / 2f
                val cy = (points.minOf { it.y } + points.maxOf { it.y }) / 2f
                Value("Path X", cx * layer.width, 1f, editor::beginEdit) { v ->
                    val d = v / layer.width - cx
                    editShape(edit = ::edit, mask = mask) { m -> m.withPoints(m.pointsAt(t).map { it.copy(x = it.x + d) }, t, eps) }
                }
                Value("Path Y", cy * layer.height, 1f, editor::beginEdit) { v ->
                    val d = v / layer.height - cy
                    editShape(edit = ::edit, mask = mask) { m -> m.withPoints(m.pointsAt(t).map { it.copy(y = it.y + d) }, t, eps) }
                }
                var scale by remember(mask.id) { mutableFloatStateOf(100f) }
                var angle by remember(mask.id) { mutableFloatStateOf(0f) }
                Value("Scale %", scale, 0.5f, editor::beginEdit) { v ->
                    if (abs(v) >= 0.01f) {
                        val f = v / scale
                        scale = v
                        editShape(edit = ::edit, mask = mask) { m -> m.withPoints(transform(m.pointsAt(t), layer, f, f, 0f), t, eps) }
                    }
                }
                Value("Rotate °", angle, 0.5f, editor::beginEdit) { v ->
                    val d = v - angle
                    angle = v
                    editShape(edit = ::edit, mask = mask) { m -> m.withPoints(transform(m.pointsAt(t), layer, 1f, 1f, d), t, eps) }
                }
            }
        }
        Label("MASK PROPERTIES")
        Line { MaskChip("Link feather", mask.featherLinked) { edit { it.copy(featherLinked = !it.featherLinked) } } }
        Channel(editor, layer, mask, "Opacity", "opacity")
        Channel(editor, layer, mask, if (mask.featherLinked) "Feather" else "Feather X", "featherX")
        if (!mask.featherLinked) Channel(editor, layer, mask, "Feather Y", "featherY")
        Channel(editor, layer, mask, "Expansion", "expansion")
    }
}

private fun editShape(edit: (Boolean, (LayerMask) -> LayerMask) -> Unit, mask: LayerMask, f: (LayerMask) -> LayerMask) {
    if (!mask.locked) edit(false, f)
}

private fun shifted(list: List<LayerMask>, id: String, dir: Int): List<LayerMask> {
    val i = list.indexOfFirst { it.id == id }
    val j = i + dir
    if (i < 0 || j !in list.indices) return list
    return list.toMutableList().also { it[i] = list[j]; it[j] = list[i] }
}

private fun jump(editor: EditorState, layer: Layer, mask: LayerMask, dir: Int) {
    val t = layer.maskTime(editor.time)
    val eps = editor.frame / 2f
    val keys = mask.keyTimes()
    val next = if (dir > 0) keys.firstOrNull { it > t + eps } else keys.lastOrNull { it < t - eps }
    if (next != null) editor.seek(next + layer.start - layer.srcOffset)
}

private fun transform(points: List<MaskVertex>, layer: Layer, sx: Float, sy: Float, degrees: Float): List<MaskVertex> {
    if (points.isEmpty()) return points
    val w = layer.width.coerceAtLeast(1f)
    val h = layer.height.coerceAtLeast(1f)
    val cx = (points.minOf { it.x } + points.maxOf { it.x }) / 2f
    val cy = (points.minOf { it.y } + points.maxOf { it.y }) / 2f
    val a = Math.toRadians(degrees.toDouble())
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    fun rx(x: Float, y: Float) = (x * w * sx * c - y * h * sy * s) / w
    fun ry(x: Float, y: Float) = (x * w * sx * s + y * h * sy * c) / h
    return points.map {
        MaskVertex(
            cx + rx(it.x - cx, it.y - cy), cy + ry(it.x - cx, it.y - cy),
            rx(it.inX, it.inY), ry(it.inX, it.inY), rx(it.outX, it.outY), ry(it.outX, it.outY)
        )
    }
}

@Composable
private fun Line(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

@Composable
private fun Label(text: String) {
    Text(text, color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Value(label: String, value: Float, step: Float, onStart: () -> Unit = {}, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = KColors.Text, fontSize = 10.sp, modifier = Modifier.width(86.dp))
        ScrubValueBar(label = "", value = value, modifier = Modifier.weight(1f), step = step, valueFormat = "%.1f", onScrubStart = onStart, onValueChange = onChange)
    }
}

@Composable
private fun Channel(editor: EditorState, layer: Layer, mask: LayerMask, label: String, channel: String) {
    val t = layer.maskTime(editor.time)
    val eps = editor.frame / 2f
    val channels = if (channel == "featherX" && mask.featherLinked) listOf("featherX", "featherY") else listOf(channel)
    val keyed = mask.hasKey(channel, t, eps)
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = KColors.Text, fontSize = 10.sp, modifier = Modifier.width(58.dp))
        Box(Modifier.size(28.dp).clickable {
            editor.editMask(layer.id, mask.id) { m -> channels.fold(m) { acc, c -> acc.toggleKey(c, t, eps) } }
        }, contentAlignment = Alignment.Center) {
            KIcon(if (keyed) IconKind.DIAMOND_FILLED else IconKind.DIAMOND, KColors.Accent, Modifier.size(16.dp))
        }
        ScrubValueBar(label = "", value = mask.valueAt(channel, t), modifier = Modifier.weight(1f), step = 0.5f, valueFormat = "%.1f", onScrubStart = editor::beginEdit) { v ->
            editor.editMask(layer.id, mask.id, push = false) { m -> channels.fold(m) { acc, c -> acc.withValue(c, t, v, eps) } }
        }
    }
}

@Composable
private fun MaskChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.height(28.dp).clip(RoundedCornerShape(6.dp))
        .background(if (selected) KColors.Accent else KColors.Bg)
        .border(1.dp, if (selected) KColors.Accent else KColors.Line, RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) Color.White else KColors.Text, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private class MaskSpace(val width: Float, val height: Float, val layer: Layer, editor: EditorState) {
    val scale = min(width / COMP_W, height / COMP_H).coerceAtLeast(0.0001f)
    val ox = (width - COMP_W * scale) / 2f
    val oy = (height - COMP_H * scale) / 2f
    val matrix: Matrix = layerMatrix(layer, editor.time, editor.layers.associateBy { it.id })

    fun toScreen(x: Float, y: Float): Offset {
        val p = floatArrayOf(x * layer.width, y * layer.height)
        matrix.mapPoints(p)
        return Offset(ox + p[0] * scale, oy + p[1] * scale)
    }

    fun toMask(o: Offset): VectorPoint {
        val p = floatArrayOf((o.x - ox) / scale, (o.y - oy) / scale)
        val inverse = Matrix()
        if (matrix.invert(inverse)) inverse.mapPoints(p)
        return VectorPoint(p[0] / layer.width.coerceAtLeast(1f), p[1] / layer.height.coerceAtLeast(1f))
    }
}

@Composable
fun MaskEditingOverlay(editor: EditorState, tool: String, rotoForeground: Boolean, modifier: Modifier = Modifier) {
    val selected = editor.selected ?: return
    if (tool.isBlank() || selected.type == LayerType.AUDIO) return
    val context = LocalContext.current
    val foreground by rememberUpdatedState(rotoForeground)
    var live by remember(selected.id, tool) { mutableStateOf<List<VectorPoint>>(emptyList()) }
    Canvas(modifier.pointerInput(selected.id, tool) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            val layer = editor.selected ?: return@awaitEachGesture
            val space = MaskSpace(size.width.toFloat(), size.height.toFloat(), layer, editor)
            val t = layer.maskTime(editor.time)
            val eps = editor.frame / 2f
            val reach = 22.dp.toPx()
            fun distance(a: Offset, b: Offset) = hypot(a.x - b.x, a.y - b.y)
            fun current(): LayerMask? = editor.selected?.let { MaskUi.active(it) }
            var mask = current()
            val start = space.toMask(down.position)
            var action = 0
            var index = -1
            var moved = false
            var original: List<MaskVertex> = emptyList()
            val stroke = mutableListOf<VectorPoint>()
            if (tool == "Roto Brush") {
                if (MaskUi.busy) return@awaitEachGesture
                if (mask == null || !mask.isRoto) {
                    val existing = layer.masks.firstOrNull { it.isRoto }
                    val id = existing?.id ?: editor.addMask(layer.id, LayerMask(kind = "Roto Brush"))
                    MaskUi.select(id)
                    mask = current()
                }
                if (mask?.locked == true) return@awaitEachGesture
                stroke.add(start)
                action = 9
            } else if (tool == "Rect" || tool == "Ellipse" || tool == "Star") {
                action = 5
            } else if (mask != null && !mask.isRoto && !mask.locked) {
                original = mask.pointsAt(t)
                val sel = MaskUi.vertex
                if (sel in original.indices) {
                    val v = original[sel]
                    if (v.curved && distance(space.toScreen(v.x + v.outX, v.y + v.outY), down.position) < reach) { action = 3; index = sel }
                    else if (v.curved && distance(space.toScreen(v.x + v.inX, v.y + v.inY), down.position) < reach) { action = 4; index = sel }
                }
                if (action == 0) {
                    val hit = original.indices.minByOrNull { distance(space.toScreen(original[it].x, original[it].y), down.position) }
                    if (hit != null && distance(space.toScreen(original[hit].x, original[hit].y), down.position) < reach) {
                        index = hit
                        action = if (tool == "Pen" && !mask.closed && hit == 0 && original.size > 2) 6 else 1
                    } else if (tool == "Pen") action = if (mask.closed) 7 else 8
                    else action = 2
                }
            } else if (tool == "Pen" && (mask == null || mask.isRoto)) action = 8
            if (action == 0) return@awaitEachGesture
            var segment = -1
            var segmentU = 0f
            if (action == 7) {
                var best = reach
                val n = original.size
                for (i in 0 until n) {
                    val a = original[i]
                    val b = original[(i + 1) % n]
                    for (s in 1 until 24) {
                        val u = s / 24f
                        val k = 1f - u
                        val x = k * k * k * a.x + 3f * k * k * u * (a.x + a.outX) + 3f * k * u * u * (b.x + b.inX) + u * u * u * b.x
                        val y = k * k * k * a.y + 3f * k * k * u * (a.y + a.outY) + 3f * k * u * u * (b.y + b.inY) + u * u * u * b.y
                        val d = distance(space.toScreen(x, y), down.position)
                        if (d < best) { best = d; segment = i; segmentU = u }
                    }
                }
                if (segment < 0) action = 8
            }
            if (action == 8) {
                var id = mask?.takeIf { !it.isRoto && !it.closed && !it.locked }?.id
                if (id == null) id = editor.addMask(layer.id, LayerMask(kind = "Pen"))
                else editor.beginEdit()
                MaskUi.select(id)
                editor.editMask(layer.id, id, push = false) { m -> m.mapTopology(t) { it + MaskVertex(start.x, start.y) } }
                MaskUi.vertex = (current()?.pointsAt(t)?.size ?: 1) - 1
            } else if (action == 5) {
                val reuse = mask?.takeIf { !it.isRoto && !it.locked && it.points.isEmpty() && it.shapeKeys.isEmpty() }?.id
                if (reuse != null) editor.beginEdit()
                MaskUi.select(reuse ?: editor.addMask(layer.id, LayerMask(kind = "Pen")))
            } else if (action == 1 || action == 2 || action == 3 || action == 4 || action == 6) {
                editor.beginEdit()
                if (index >= 0) MaskUi.vertex = index
            }
            var position = down.position
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (change.positionChange() == Offset.Zero) continue
                change.consume()
                position = change.position
                if (distance(position, down.position) > viewConfiguration.touchSlop) moved = true
                if (!moved && action != 9) continue
                val p = space.toMask(position)
                val dx = p.x - start.x
                val dy = p.y - start.y
                val id = current()?.id ?: continue
                if (action == 9) {
                    stroke.add(p)
                    live = stroke.toList()
                } else editor.editMask(layer.id, id, push = false) { m ->
                    val points = m.pointsAt(t)
                    val i = MaskUi.vertex
                    when (action) {
                        1 -> m.withPoints(original.mapIndexed { n, v -> if (n == index) v.copy(x = v.x + dx, y = v.y + dy) else v }, t, eps)
                        2 -> m.withPoints(original.map { it.copy(x = it.x + dx, y = it.y + dy) }, t, eps)
                        3, 4 -> m.withPoints(points.mapIndexed { n, v ->
                            if (n != index) v
                            else if (action == 3) v.copy(outX = p.x - v.x, outY = p.y - v.y, inX = v.x - p.x, inY = v.y - p.y)
                            else v.copy(inX = p.x - v.x, inY = p.y - v.y)
                        }, t, eps)
                        8 -> m.withPoints(points.mapIndexed { n, v ->
                            if (n != i) v else v.copy(outX = p.x - v.x, outY = p.y - v.y, inX = v.x - p.x, inY = v.y - p.y)
                        }, t, eps)
                        5 -> {
                            val cx = (start.x + p.x) / 2f
                            val cy = (start.y + p.y) / 2f
                            val rx = abs(dx) / 2f
                            val ry = abs(dy) / 2f
                            val next = when (tool) {
                                "Rect" -> rectVertices(cx, cy, rx, ry)
                                "Ellipse" -> ellipseVertices(cx, cy, rx, ry)
                                else -> starVertices(cx, cy, rx, ry)
                            }
                            m.withPoints(next, t, eps).copy(closed = true)
                        }
                        else -> m
                    }
                }
            }
            val id = current()?.id
            if (action == 6 && !moved && id != null) editor.editMask(layer.id, id, push = false) { it.copy(closed = true) }
            if (action == 2 && !moved) MaskUi.vertex = -1
            if (action == 7 && id != null && segment >= 0) {
                editor.editMask(layer.id, id) { m -> m.mapTopology(t) { splitSegment(it, segment, segmentU) } }
                MaskUi.vertex = segment + 1
            }
            if (action == 9 && id != null) {
                if (stroke.size == 1) stroke.add(VectorPoint(stroke[0].x + 0.001f, stroke[0].y))
                val frame = MaskUi.frameOf(layer, editor.time)
                editor.editMask(layer.id, id) { m ->
                    m.copy(strokes = m.strokes + MaskStroke(stroke.toList(), m.brushSize, foreground, frame, MaskUi.refine))
                }
                live = emptyList()
                MaskUi.roto(context, editor, layer.id, id, 0, 0)
            }
        }
    }) {
        val layer = editor.selected ?: return@Canvas
        val space = MaskSpace(size.width, size.height, layer, editor)
        val t = layer.maskTime(editor.time)
        val mask = MaskUi.active(layer)
        val frame = MaskUi.frameOf(layer, editor.time)
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(space.ox, space.oy)
            nc.scale(space.scale, space.scale)
            nc.concat(space.matrix)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f / space.scale
            }
            layer.masks.forEach { m ->
                if (!m.isRoto) {
                    line.color = if (m.id == mask?.id) android.graphics.Color.rgb(75, 160, 255) else android.graphics.Color.rgb(255, 196, 70)
                    nc.drawPath(buildMaskContour(m.pointsAt(t), layer.width, layer.height, m.closed), line)
                }
            }
            if (tool == "Roto Brush") {
                val brush = Paint(line).apply {
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                fun draw(points: List<VectorPoint>, width: Float, color: Int) {
                    if (points.size < 2) return
                    val path = AndroidPath()
                    points.forEachIndexed { i, p ->
                        if (i == 0) path.moveTo(p.x * layer.width, p.y * layer.height) else path.lineTo(p.x * layer.width, p.y * layer.height)
                    }
                    brush.color = color
                    brush.strokeWidth = width * min(layer.width, layer.height)
                    nc.drawPath(path, brush)
                }
                fun tint(fg: Boolean, refine: Boolean) =
                    if (refine) android.graphics.Color.argb(120, 190, 110, 255)
                    else if (fg) android.graphics.Color.argb(120, 60, 220, 110) else android.graphics.Color.argb(120, 255, 90, 90)
                mask?.strokes?.filter { it.frame == frame }?.forEach { draw(it.points, it.width, tint(it.foreground, it.refine)) }
                draw(live, mask?.brushSize ?: 0.045f, tint(foreground, MaskUi.refine))
            }
            nc.restore()
        }
        if (mask != null && !mask.isRoto) {
            val points = mask.pointsAt(t)
            points.forEachIndexed { i, v ->
                val at = space.toScreen(v.x, v.y)
                val chosen = i == MaskUi.vertex
                if (chosen && v.curved) {
                    val a = space.toScreen(v.x + v.inX, v.y + v.inY)
                    val b = space.toScreen(v.x + v.outX, v.y + v.outY)
                    drawLine(Color(0xFF4BA0FF), a, at, 1.dp.toPx())
                    drawLine(Color(0xFF4BA0FF), at, b, 1.dp.toPx())
                    drawCircle(Color(0xFF4BA0FF), 5.dp.toPx(), a)
                    drawCircle(Color(0xFF4BA0FF), 5.dp.toPx(), b)
                }
                drawCircle(Color.Black, 5.5.dp.toPx(), at)
                drawCircle(if (chosen) Color(0xFF1DE9B6) else if (i == 0) Color(0xFFFFC446) else Color.White, 4.dp.toPx(), at)
            }
        }
    }
}

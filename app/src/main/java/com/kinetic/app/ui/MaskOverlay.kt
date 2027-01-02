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
import androidx.compose.ui.graphics.drawscope.Stroke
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

private object RotoEdges {
    private var key = ""
    private var bitmap: android.graphics.Bitmap? = null

    fun of(mask: String, frame: Int, version: Int): android.graphics.Bitmap? {
        val next = "$mask/$frame/$version"
        if (next == key) return bitmap
        key = next
        bitmap = RotoEngine.matte(mask, frame)?.let { src ->
            val w = src.width
            val h = src.height
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)
            fun inside(i: Int) = (pixels[i] ushr 24) >= 128
            val out = IntArray(w * h)
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                if (inside(i) && (!inside(i - 1) || !inside(i + 1) || !inside(i - w) || !inside(i + w))) {
                    out[i] = 0xFFE040D0.toInt()
                    out[i - 1] = 0xFFE040D0.toInt()
                }
            }
            android.graphics.Bitmap.createBitmap(out, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        }
        return bitmap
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
    var cursor by remember(selected.id, tool) { mutableStateOf<Offset?>(null) }
    var live by remember(selected.id, tool) { mutableStateOf<List<VectorPoint>>(emptyList()) }
    Canvas(modifier.pointerInput(selected.id, tool) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            val layer = editor.selected ?: return@awaitEachGesture
            val space = MaskSpace(size.width.toFloat(), size.height.toFloat(), layer, editor)
            val t = editor.time
            val eps = editor.frame / 2f
            val reach = 22.dp.toPx()
            fun distance(a: Offset, b: Offset) = hypot(a.x - b.x, a.y - b.y)
            fun current(): LayerMask? = editor.selected?.let { MaskUi.active(it) }
            fun change(id: String, push: Boolean = false, f: Layer.(LayerMask) -> Layer) {
                editor.updateLayer(layer.id, push) { l -> l.masks.firstOrNull { it.id == id }?.let { l.f(it) } ?: l }
            }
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
                original = layer.maskPoints(mask, t)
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
                change(id) { m -> mapMaskTopology(m, t) { it + MaskVertex(start.x, start.y) } }
                MaskUi.vertex = (editor.selected?.let { l -> current()?.let { l.maskPoints(it, t).size } } ?: 1) - 1
            } else if (action == 5) {
                val reuse = mask?.takeIf { !it.isRoto && !it.locked && it.points.isEmpty() && it.shapes.isEmpty() }?.id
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
                    cursor = position
                } else change(id) { m ->
                    val points = maskPoints(m, t)
                    val i = MaskUi.vertex
                    fun put(next: List<MaskVertex>) = withMaskPoints(m, next, t, eps)
                    when (action) {
                        1 -> put(original.mapIndexed { n, v -> if (n == index) v.copy(x = v.x + dx, y = v.y + dy) else v })
                        2 -> put(original.map { it.copy(x = it.x + dx, y = it.y + dy) })
                        3, 4 -> put(points.mapIndexed { n, v ->
                            if (n != index) v
                            else if (action == 3) v.copy(outX = p.x - v.x, outY = p.y - v.y, inX = v.x - p.x, inY = v.y - p.y)
                            else v.copy(inX = p.x - v.x, inY = p.y - v.y)
                        })
                        8 -> put(points.mapIndexed { n, v ->
                            if (n != i) v else v.copy(outX = p.x - v.x, outY = p.y - v.y, inX = v.x - p.x, inY = v.y - p.y)
                        })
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
                            withMaskPoints(m.copy(closed = true), next, t, eps)
                        }
                        else -> this
                    }
                }
            }
            val id = current()?.id
            if (action == 6 && !moved && id != null) editor.editMask(layer.id, id, push = false) { it.copy(closed = true) }
            if (action == 2 && !moved) MaskUi.vertex = -1
            if (action == 7 && id != null && segment >= 0) {
                change(id, true) { m -> mapMaskTopology(m, t) { splitSegment(it, segment, segmentU) } }
                MaskUi.vertex = segment + 1
            }
            if (action == 9 && id != null) {
                if (stroke.size == 1) stroke.add(VectorPoint(stroke[0].x + 0.001f, stroke[0].y))
                val frame = MaskUi.frameOf(layer, editor.time)
                editor.editMask(layer.id, id) { m ->
                    m.copy(strokes = m.strokes + MaskStroke(stroke.toList(), m.brushSize, MaskUi.foreground, frame, MaskUi.refine))
                }
                live = emptyList()
                cursor = null
                MaskUi.stale = MaskUi.stale + id
                MaskUi.segment(context, editor, layer.id, id, frame)
            }
        }
    }) {
        val layer = editor.selected ?: return@Canvas
        val space = MaskSpace(size.width, size.height, layer, editor)
        val t = editor.time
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
                    nc.drawPath(buildMaskContour(layer.maskPoints(m, t), layer.width, layer.height, m.closed), line)
                }
            }
            if (tool == "Roto Brush" && MaskUi.overlay) {
                mask?.takeIf { it.isRoto && it.rotoVersion >= 0 }?.let { m ->
                    RotoEdges.of(m.id, frame, m.rotoVersion)?.let { edge ->
                        nc.drawBitmap(edge, null, android.graphics.RectF(0f, 0f, layer.width, layer.height), Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                }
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
                    else if (fg) android.graphics.Color.argb(120, 40, 220, 100) else android.graphics.Color.argb(120, 255, 60, 60)
                mask?.strokes?.filter { it.frame == frame }?.forEach { draw(it.points, it.width, tint(it.foreground, it.refine)) }
                draw(live, mask?.brushSize ?: 0.045f, tint(MaskUi.foreground, MaskUi.refine))
            }
            nc.restore()
        }
        cursor?.let { at ->
            val radius = (mask?.brushSize ?: 0.045f) * min(layer.width, layer.height) * space.scale / 2f
            drawCircle(if (MaskUi.foreground) Color(0x9928DC64) else Color(0x99FF3C3C), radius, at)
            drawCircle(Color.White, radius, at, style = Stroke(1.5.dp.toPx()))
        }
        if (tool != "Roto Brush" && mask != null && !mask.isRoto) {
            val points = layer.maskPoints(mask, t)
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

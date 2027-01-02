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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.engine.RotoEngine
import com.kinetic.app.model.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val MaskRed = Color(0xFFFF4A4A)
private val KeyGold = Color(0xFFFFC83D)
private val tabs = listOf("Masks", "Draw", "Feather", "Roto")

@Composable
fun MaskingPanel(
    editor: EditorState, layer: Layer, activeTool: String, onToolChange: (String) -> Unit,
    rotoForeground: Boolean, onRotoForegroundChange: (Boolean) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier
) {
    val mask = MaskUi.active(layer)
    val tab = MaskUi.tab
    val tool = when (tab) {
        "Roto" -> "Roto Brush"
        "Draw" -> MaskUi.drawTool
        else -> "Select"
    }
    LaunchedEffect(tool) { onToolChange(tool) }
    val preview = if (tab == "Roto" && MaskUi.overlay && mask?.isRoto == true) mask.id else null
    SideEffect { MaskUi.bypass = preview }
    DisposableEffect(Unit) { onDispose { MaskUi.bypass = null } }
    val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    Row(modifier.clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape)) {
        Column(Modifier.width(44.dp).fillMaxHeight().background(KColors.Bg), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(44.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                KIcon(IconKind.CHECK, KColors.Accent, Modifier.size(22.dp))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Surface2))
            if (tab == "Feather" || tab == "Draw") {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(if (MaskUi.graph) KColors.Accent else Color.Transparent)
                    .clickable { MaskUi.graph = !MaskUi.graph }, contentAlignment = Alignment.Center) {
                    KIcon(IconKind.GRAPH, if (MaskUi.graph) Color.White else KColors.Muted, Modifier.size(17.dp))
                }
                if (MaskUi.graph) {
                    Spacer(Modifier.weight(1f))
                    GraphRailMenu(editor)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().height(40.dp)) {
                tabs.forEach { name ->
                    val on = name == tab
                    Box(Modifier.weight(1f).fillMaxHeight().clickable { MaskUi.tab = name; MaskUi.graph = false; MaskUi.vertex = -1 }, contentAlignment = Alignment.Center) {
                        Text(name, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) KColors.Accent else KColors.Muted)
                        if (on) Box(Modifier.align(Alignment.BottomCenter).width(26.dp).height(2.dp).background(KColors.Accent))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Surface2))
            if (MaskUi.graph && (tab == "Feather" || tab == "Draw")) {
                GraphPanel(editor, layer, Modifier.fillMaxSize())
            } else key(tab) {
                Column(Modifier.entrance(tab).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (tab) {
                        "Masks" -> MasksTab(editor, layer, mask)
                        "Draw" -> DrawTab(editor, layer, mask)
                        "Feather" -> FeatherTab(editor, layer, mask)
                        else -> RotoTab(editor, layer, mask?.takeIf { it.isRoto } ?: layer.masks.firstOrNull { it.isRoto })
                    }
                }
            }
        }
    }
}

@Composable
private fun RotoTab(editor: EditorState, layer: Layer, mask: LayerMask?) {
    val context = LocalContext.current
    if (layer.type != LayerType.VIDEO && layer.type != LayerType.IMAGE) {
        Hint("Roto Brush works on video and image layers. Use the Draw tab for this one.")
        return
    }
    if (mask == null) {
        Hint("Paint over the object in green. Switch to Background and paint red to take areas away.")
        BigButton("Start Roto Brush", IconKind.EDIT) { MaskUi.select(editor.addMask(layer.id, LayerMask(kind = "Roto Brush"))) }
        return
    }
    LaunchedEffect(mask.id) { MaskUi.select(mask.id) }
    val frame = MaskUi.frameOf(layer, editor.time)
    val painted = mask.strokes.map { it.frame }.distinct().sorted()
    val mattes = remember(mask.id, mask.rotoVersion) { RotoEngine.frames(mask.id) }
    val span = MaskUi.span(editor, layer)
    fun edit(push: Boolean = false, f: (LayerMask) -> LayerMask) = editor.editMask(layer.id, mask.id, push, f)
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("Object", MaskUi.foreground) { MaskUi.foreground = true }
        Pill("Background", !MaskUi.foreground) { MaskUi.foreground = false }
        Taper(mask.brushSize * 100f, 1f, 40f, if (MaskUi.foreground) KColors.Accent else MaskRed, Modifier.weight(1f), editor::beginEdit) { v ->
            edit { it.copy(brushSize = v.coerceAtLeast(0.2f) / 100f) }
        }
        Number("Brush size", mask.brushSize * 100f, 0) { v -> edit(true) { it.copy(brushSize = v.coerceAtLeast(0.2f) / 100f) } }
    }
    Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (MaskUi.busy) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Text(MaskUi.status, color = KColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Square(IconKind.CLOSE) { MaskUi.cancel() }
        } else {
            val tracked = mattes.any { it !in painted }
            val ready = painted.isNotEmpty() && layer.type == LayerType.VIDEO
            Row(Modifier.weight(1f).fillMaxHeight().alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(9.dp))
                .background(if (ready) KColors.Accent else KColors.Surface2)
                .clickable(enabled = ready) { MaskUi.track(context, editor, layer.id, mask.id) },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                KIcon(IconKind.PLAY, Color.White, Modifier.size(13.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (tracked) "Update other frames" else "Track whole clip", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Square(IconKind.UNDO) {
                val last = mask.strokes.lastOrNull() ?: return@Square
                val rest = mask.strokes.dropLast(1)
                edit(true) { it.copy(strokes = rest, rotoVersion = it.rotoVersion + 1) }
                if (rest.any { it.frame == last.frame && it.foreground }) MaskUi.segment(context, editor, layer.id, mask.id, last.frame)
                else RotoEngine.drop(mask.id, last.frame)
            }
        }
    }
    Strip(span, mattes, painted, frame) { editor.seek(MaskUi.timeOf(editor, layer, it)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Square(IconKind.FRAME_BACK) { painted.lastOrNull { it < frame }?.let { editor.seek(MaskUi.timeOf(editor, layer, it)) } }
        Square(IconKind.DIAMOND_FILLED, if (frame in painted) KeyGold else KColors.Dim) {
            painted.firstOrNull()?.let { editor.seek(MaskUi.timeOf(editor, layer, it)) }
        }
        Square(IconKind.FRAME_FORWARD) { painted.firstOrNull { it > frame }?.let { editor.seek(MaskUi.timeOf(editor, layer, it)) } }
        Text(if (frame in painted) "Base frame" else if (frame in mattes) "Tracked" else "", color = KColors.Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Square(if (MaskUi.overlay) IconKind.EYE else IconKind.EYE_OFF) { MaskUi.overlay = !MaskUi.overlay }
    }
    val note = when {
        painted.isEmpty() -> "Paint over the object in green. Switch to Background and paint red to take areas away."
        mask.id in MaskUi.stale && mattes.any { it !in painted } -> "Strokes changed since tracking — update the other frames. · ${painted.size} painted frame(s)"
        else -> "${painted.size} painted frame(s) · ${mattes.size} tracked"
    }
    Hint(note)
    if (!MaskUi.busy && MaskUi.status.isNotEmpty()) Hint(MaskUi.status)
    Section("REFINE")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("Refine Edge brush", MaskUi.refine) { MaskUi.refine = !MaskUi.refine }
        Pill("Best quality", mask.best) { edit(true) { it.copy(best = !it.best) } }
        Pill("Reset", false) {
            RotoEngine.clear(mask.id)
            edit(true) { it.copy(strokes = emptyList(), rotoVersion = it.rotoVersion + 1) }
        }
    }
    Setting(editor, "Search radius", mask.searchRadius, 0f, 100f) { v -> edit { it.copy(searchRadius = v) } }
    Setting(editor, "Motion threshold", mask.motionThreshold, 0f, 100f) { v -> edit { it.copy(motionThreshold = v) } }
    Setting(editor, "Motion damping", mask.motionDamping, 0f, 100f) { v -> edit { it.copy(motionDamping = v) } }
    Setting(editor, "Shift edge", mask.shiftEdge, -100f, 100f) { v -> edit { it.copy(shiftEdge = v) } }
    Setting(editor, "Contrast", mask.contrast, 0f, 100f) { v -> edit { it.copy(contrast = v) } }
    Setting(editor, "Refine radius", mask.refineRadius, 0f, 60f) { v -> edit { it.copy(refineRadius = v) } }
}

@Composable
private fun MasksTab(editor: EditorState, layer: Layer, mask: LayerMask?) {
    layer.masks.forEach { m ->
        val on = m.id == mask?.id
        Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(9.dp)).background(if (on) KColors.RowSel else KColors.Surface2)
            .clickable { MaskUi.select(m.id) }.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(m.name + if (m.isRoto) "  ·  Roto" else "", color = if (on) KColors.Accent else KColors.Text, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(m.mode, color = KColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(end = 6.dp))
            Glyph(if (m.locked) IconKind.LOCK else IconKind.UNLOCK) { editor.editMask(layer.id, m.id) { it.copy(locked = !it.locked) } }
            Glyph(IconKind.DELETE) {
                if (m.isRoto) RotoEngine.clear(m.id)
                editor.removeMask(layer.id, m.id)
                MaskUi.select(null)
            }
        }
    }
    BigButton("New mask", IconKind.PLUS) {
        MaskUi.select(editor.addMask(layer.id, LayerMask()))
        MaskUi.tab = "Draw"
    }
    if (mask == null) return
    Section("MODE")
    Pills {
        MASK_MODES.forEach { mode -> Pill(mode, mask.mode == mode) { if (!mask.locked) editor.editMask(layer.id, mask.id) { it.copy(mode = mode) } } }
    }
    Pills {
        Pill("Invert", mask.inverted) { if (!mask.locked) editor.editMask(layer.id, mask.id) { it.copy(inverted = !it.inverted) } }
        if (!mask.isRoto) Pill("Duplicate", false) {
            MaskUi.select(editor.addMask(layer.id, mask.copy(id = java.util.UUID.randomUUID().toString(), locked = false), mask.slot))
        }
        Pill("Move up", false) { editor.updateMasks(layer.id) { list -> shifted(list, mask.id, -1) } }
        Pill("Move down", false) { editor.updateMasks(layer.id) { list -> shifted(list, mask.id, 1) } }
    }
}

@Composable
private fun DrawTab(editor: EditorState, layer: Layer, mask: LayerMask?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Select" to IconKind.SELECT, "Pen" to IconKind.EDIT, "Rect" to IconKind.SOLID, "Ellipse" to IconKind.NULL, "Star" to IconKind.STAR).forEach { (name, icon) ->
            val on = MaskUi.drawTool == name
            Column(Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(9.dp)).background(if (on) KColors.Accent else KColors.Surface2)
                .clickable { MaskUi.drawTool = name; MaskUi.vertex = -1 }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                KIcon(icon, if (on) Color.White else KColors.Muted, Modifier.size(18.dp))
                Text(name, color = if (on) Color.White else KColors.Muted, fontSize = 9.sp)
            }
        }
    }
    if (mask == null || mask.isRoto) {
        Hint("Draw on the preview. Pen: tap to add points, drag for curves, tap the gold first point to close.")
        return
    }
    val t = editor.time
    val eps = editor.frame / 2f
    val points = layer.maskPoints(mask, t)
    fun change(push: Boolean = true, f: Layer.(LayerMask) -> Layer) {
        if (mask.locked) return
        editor.updateLayer(layer.id, push) { l -> l.masks.firstOrNull { it.id == mask.id }?.let { l.f(it) } ?: l }
    }
    val path = PropId.mask(mask.slot, "PATH")
    if (path != null) KeyRow(editor, layer, "Mask path", path, layer.hasPathKey(mask, t, eps)) { change { toggleMaskPathKey(it, t, eps) }; editor.selectProp(path) }
    val i = MaskUi.vertex
    if (i in points.indices) {
        Section("POINT ${i + 1}")
        Pills {
            Pill("Smooth", false) { change { m -> mapMaskTopology(m, t) { p -> p.mapIndexed { n, v -> if (n == i) smoothVertex(p, n, m.closed) else v } } } }
            Pill("Corner", false) { change { m -> mapMaskTopology(m, t) { p -> p.mapIndexed { n, v -> if (n == i) MaskVertex(v.x, v.y) else v } } } }
            Pill("Add after", false) { change { m -> mapMaskTopology(m, t) { p -> if (p.size > 1 && (m.closed || i < p.size - 1)) splitSegment(p, i, 0.5f) else p } } }
            Pill("Set first", false) { change { m -> mapMaskTopology(m, t) { p -> if (i < p.size) p.drop(i) + p.take(i) else p } }; MaskUi.vertex = 0 }
            Pill("Delete", false) { change { m -> mapMaskTopology(m, t) { p -> p.filterIndexed { n, _ -> n != i } } }; MaskUi.vertex = -1 }
        }
    }
    if (points.isEmpty()) return
    Section("PATH")
    Pills {
        Pill("Closed", mask.closed) { change { withMask(it.copy(closed = !it.closed)) } }
        Pill("Smooth all", false) { change { m -> mapMaskTopology(m, t) { p -> p.indices.map { smoothVertex(p, it, m.closed) } } } }
        Pill("Corner all", false) { change { m -> mapMaskTopology(m, t) { p -> p.map { MaskVertex(it.x, it.y) } } } }
        Pill("Flip H", false) { change { withMaskPoints(it, transform(maskPoints(it, t), this, -1f, 1f, 0f), t, eps) } }
        Pill("Flip V", false) { change { withMaskPoints(it, transform(maskPoints(it, t), this, 1f, -1f, 0f), t, eps) } }
    }
    val cx = (points.minOf { it.x } + points.maxOf { it.x }) / 2f
    val cy = (points.minOf { it.y } + points.maxOf { it.y }) / 2f
    Setting(editor, "Position X", cx * layer.width, 0f, layer.width) { v ->
        val d = v / layer.width - cx
        change(false) { m -> withMaskPoints(m, maskPoints(m, t).map { it.copy(x = it.x + d) }, t, eps) }
    }
    Setting(editor, "Position Y", cy * layer.height, 0f, layer.height) { v ->
        val d = v / layer.height - cy
        change(false) { m -> withMaskPoints(m, maskPoints(m, t).map { it.copy(y = it.y + d) }, t, eps) }
    }
    var scale by remember(mask.id) { mutableFloatStateOf(100f) }
    var angle by remember(mask.id) { mutableFloatStateOf(0f) }
    Setting(editor, "Scale", scale, 10f, 200f) { v ->
        if (abs(v) >= 0.5f) {
            val f = v / scale
            scale = v
            change(false) { m -> withMaskPoints(m, transform(maskPoints(m, t), this, f, f, 0f), t, eps) }
        }
    }
    Setting(editor, "Rotation", angle, -180f, 180f) { v ->
        val d = v - angle
        angle = v
        change(false) { m -> withMaskPoints(m, transform(maskPoints(m, t), this, 1f, 1f, d), t, eps) }
    }
}

@Composable
private fun FeatherTab(editor: EditorState, layer: Layer, mask: LayerMask?) {
    if (mask == null) {
        Hint("Add a mask first.")
        return
    }
    Channel(editor, layer, mask, if (mask.featherLinked) "Feather" else "Feather X", "FEATHERX", 0f, 200f)
    if (!mask.featherLinked) Channel(editor, layer, mask, "Feather Y", "FEATHERY", 0f, 200f)
    Channel(editor, layer, mask, "Opacity", "OPACITY", 0f, 100f)
    Channel(editor, layer, mask, "Expansion", "EXPANSION", -100f, 100f)
    Pills { Pill("Link feather X / Y", mask.featherLinked) { editor.editMask(layer.id, mask.id) { it.copy(featherLinked = !it.featherLinked) } } }
}

@Composable
private fun Channel(editor: EditorState, layer: Layer, mask: LayerMask, label: String, channel: String, min: Float, max: Float) {
    val id = PropId.mask(mask.slot, channel) ?: return
    val linked = if (channel == "FEATHERX" && mask.featherLinked) PropId.mask(mask.slot, "FEATHERY") else null
    val t = editor.time
    val eps = editor.frame / 2f
    val value = layer.maskValue(mask, channel, t)
    val keyed = layer.p(id).keys.any { abs(it.t - t) <= eps }
    val set = { v: Float ->
        editor.setPropValue(layer.id, id, v)
        if (linked != null) editor.setPropValue(layer.id, linked, v)
    }
    KeyRow(editor, layer, label, id, keyed) {
        editor.selectProp(id)
        editor.toggleKeyAtTime(layer.id, id)
        if (linked != null) editor.toggleKeyAtTime(layer.id, linked)
    }
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Taper(value, min, max, KColors.Accent, Modifier.weight(1f), { editor.selectProp(id); editor.beginEdit() }, set)
        Number(label, value, 1) { editor.beginEdit(); set(it) }
    }
}

@Composable
private fun KeyRow(editor: EditorState, layer: Layer, label: String, id: PropId, keyed: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = if (editor.selectedProp == id) KColors.Accent else KColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).clickable { editor.selectProp(id) })
        Glyph(IconKind.FRAME_BACK) { editor.jumpKey(layer.id, id, -1) }
        Glyph(if (keyed) IconKind.DIAMOND_FILLED else IconKind.DIAMOND, if (keyed) KColors.Accent else KColors.Muted, onToggle)
        Glyph(IconKind.FRAME_FORWARD) { editor.jumpKey(layer.id, id, 1) }
    }
}

@Composable
private fun Setting(editor: EditorState, label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = KColors.Text, fontSize = 11.sp, maxLines = 1, modifier = Modifier.width(92.dp))
        Taper(value, min, max, KColors.Accent, Modifier.weight(1f), editor::beginEdit, onChange)
        Number(label, value, 0) { editor.beginEdit(); onChange(it) }
    }
}

@Composable
private fun Taper(value: Float, min: Float, max: Float, color: Color, modifier: Modifier, onStart: () -> Unit, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val begin by rememberUpdatedState(onStart)
    Canvas(modifier.height(30.dp).pointerInput(min, max) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            begin()
            val pad = 9.dp.toPx()
            fun set(x: Float) = change(min + (x - pad) / (size.width - pad * 2f).coerceAtLeast(1f) * (max - min))
            set(down.position.x)
            while (true) {
                val next = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!next.pressed) break
                next.consume()
                set(next.position.x)
            }
        }
    }) {
        val pad = 9.dp.toPx()
        val width = size.width - pad * 2f
        val mid = size.height / 2f
        val thin = 1.5.dp.toPx()
        val thick = 6.dp.toPx()
        val f = ((value - min) / (max - min).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        fun wedge(to: Float): Path = Path().apply {
            val h = thin + (thick - thin) * to
            moveTo(pad, mid - thin)
            lineTo(pad + width * to, mid - h)
            lineTo(pad + width * to, mid + h)
            lineTo(pad, mid + thin)
            close()
        }
        drawPath(wedge(1f), Color(0xFF4A4A4A))
        drawPath(wedge(f), color)
        val at = Offset(pad + width * f, mid)
        drawCircle(Color.White, 8.dp.toPx(), at)
        drawCircle(color, 8.dp.toPx(), at, style = Stroke(2.5.dp.toPx()))
    }
}

@Composable
private fun Number(title: String, value: Float, decimals: Int, onDone: (Float) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    Box(Modifier.width(46.dp).height(28.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(8.dp))
        .clickable { typing = true }, contentAlignment = Alignment.Center) {
        Text(if (decimals == 0) value.roundToInt().toString() else fmt("%.1f", value), color = KColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
    if (typing) TextInputDialog(title = title, initial = fmt("%.2f", value), onDone = { input ->
        input.trim().toFloatOrNull()?.takeIf { it.isFinite() }?.let(onDone)
        typing = false
    }, onDismiss = { typing = false })
}

@Composable
private fun Strip(span: IntRange, mattes: Set<Int>, painted: List<Int>, frame: Int, onSeek: (Int) -> Unit) {
    val seek by rememberUpdatedState(onSeek)
    val accent = KColors.Accent
    Canvas(Modifier.fillMaxWidth().height(18.dp).pointerInput(span) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            seek(span.first + (down.position.x / size.width * (span.last - span.first)).roundToInt())
        }
    }) {
        val count = (span.last - span.first + 1).coerceAtLeast(1)
        val bar = 8.dp.toPx()
        val top = (size.height - bar) / 2f
        fun x(f: Int) = (f - span.first).toFloat() / count * size.width
        drawRoundRect(Color(0xFF4A4A4A), Offset(0f, top), Size(size.width, bar), CornerRadius(2.dp.toPx()))
        mattes.filter { it in span }.forEach { drawRect(accent, Offset(x(it), top), Size(size.width / count + 1f, bar)) }
        drawRect(Color.White, Offset(x(frame), 0f), Size(2.dp.toPx(), size.height))
        painted.forEach {
            val cx = x(it) + 5.dp.toPx()
            val r = 5.dp.toPx()
            val mid = size.height / 2f
            drawPath(Path().apply { moveTo(cx, mid - r); lineTo(cx + r, mid); lineTo(cx, mid + r); lineTo(cx - r, mid); close() }, KeyGold)
        }
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.height(32.dp).clip(RoundedCornerShape(9.dp)).background(if (on) KColors.Accent else KColors.Surface2)
        .clickable(onClick = onClick).padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (on) Color.White else KColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Pills(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
private fun BigButton(label: String, icon: IconKind, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(9.dp)).background(KColors.Accent).clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        KIcon(icon, Color.White, Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Square(icon: IconKind, tint: Color = KColors.Text, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(KColors.Surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        KIcon(icon, tint, Modifier.size(16.dp))
    }
}

@Composable
private fun Glyph(icon: IconKind, tint: Color = KColors.Muted, onClick: () -> Unit) {
    Box(Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        KIcon(icon, tint, Modifier.size(15.dp))
    }
}

@Composable
private fun Section(text: String) {
    Text(text, color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
}

@Composable
private fun Hint(text: String) {
    Text(text, color = KColors.Dim, fontSize = 11.sp, lineHeight = 17.sp)
}

private fun shifted(list: List<LayerMask>, id: String, dir: Int): List<LayerMask> {
    val i = list.indexOfFirst { it.id == id }
    val j = i + dir
    if (i < 0 || j !in list.indices) return list
    return list.toMutableList().also { it[i] = list[j]; it[j] = list[i] }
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

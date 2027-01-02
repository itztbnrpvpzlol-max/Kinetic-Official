package com.kinetic.app.model

import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

data class MaskVertex(
    val x: Float, val y: Float,
    val inX: Float = 0f, val inY: Float = 0f,
    val outX: Float = 0f, val outY: Float = 0f
) {
    val curved: Boolean get() = inX != 0f || inY != 0f || outX != 0f || outY != 0f
}

data class MaskStroke(
    val points: List<VectorPoint>,
    val width: Float = 0.045f,
    val foreground: Boolean = true,
    val frame: Int = 0,
    val refine: Boolean = false
)

val MASK_MODES = listOf("None", "Add", "Subtract", "Intersect", "Lighten", "Darken", "Difference")

data class LayerMask(
    val kind: String = "Pen",
    val points: List<MaskVertex> = emptyList(),
    val closed: Boolean = false,
    val inverted: Boolean = false,
    val mode: String = "Add",
    val opacity: Float = 100f,
    val featherX: Float = 0f,
    val featherY: Float = 0f,
    val featherLinked: Boolean = true,
    val expansion: Float = 0f,
    val brushSize: Float = 0.045f,
    val strokes: List<MaskStroke> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Mask 1",
    val locked: Boolean = false,
    val slot: Int = 0,
    val shapes: List<List<MaskVertex>> = emptyList(),
    val searchRadius: Float = 15f,
    val motionThreshold: Float = 10f,
    val motionDamping: Float = 20f,
    val shiftEdge: Float = 0f,
    val contrast: Float = 0f,
    val refineRadius: Float = 0f,
    val best: Boolean = false,
    val rotoVersion: Int = 0
) {
    val isRoto: Boolean get() = kind == "Roto Brush"

    fun base(channel: String): Float = when (channel) {
        "OPACITY" -> opacity
        "FEATHERX" -> featherX
        "FEATHERY" -> featherY
        "EXPANSION" -> expansion
        else -> 0f
    }
}

val MASK_CHANNELS = listOf("PATH", "OPACITY", "FEATHERX", "FEATHERY", "EXPANSION")

fun Layer.maskDefault(id: PropId): Float? =
    if (id.maskSlot < 0) null else masks.firstOrNull { it.slot == id.maskSlot }?.base(id.maskChannel) ?: 0f

private fun Layer.pathKeys(m: LayerMask): List<Keyframe> = PropId.mask(m.slot, "PATH")?.let { props[it]?.keys }.orEmpty()

fun Layer.maskValue(m: LayerMask, channel: String, t: Float): Float =
    PropId.mask(m.slot, channel)?.let { props[it]?.valueAt(t) } ?: m.base(channel)

fun Layer.maskPoints(m: LayerMask, t: Float): List<MaskVertex> {
    val keys = pathKeys(m)
    if (keys.isEmpty() || m.shapes.isEmpty()) return m.points
    fun shape(v: Float) = m.shapes[v.toInt().coerceIn(0, m.shapes.lastIndex)]
    if (t <= keys.first().t) return shape(keys.first().v)
    if (t >= keys.last().t) return shape(keys.last().v)
    var i = 0
    while (i < keys.size - 2 && keys[i + 1].t <= t) i++
    val a = keys[i]
    val b = keys[i + 1]
    val from = shape(a.v)
    val to = shape(b.v)
    if (from.size != to.size || a.v == b.v) return from
    val u = (p(PropId.mask(m.slot, "PATH")!!).valueAt(t) - a.v) / (b.v - a.v)
    fun l(x: Float, y: Float) = x + (y - x) * u
    return from.indices.map {
        val x = from[it]
        val y = to[it]
        MaskVertex(l(x.x, y.x), l(x.y, y.y), l(x.inX, y.inX), l(x.inY, y.inY), l(x.outX, y.outX), l(x.outY, y.outY))
    }
}

fun Layer.resolvedMask(m: LayerMask, t: Float): LayerMask = m.copy(
    points = maskPoints(m, t), opacity = maskValue(m, "OPACITY", t), featherX = maskValue(m, "FEATHERX", t),
    featherY = maskValue(m, "FEATHERY", t), expansion = maskValue(m, "EXPANSION", t)
)

fun Layer.withMask(m: LayerMask): Layer = copy(maskEnabled = true, masks = masks.map { if (it.id == m.id) m else it })

fun Layer.hasPathKey(m: LayerMask, t: Float, eps: Float): Boolean = pathKeys(m).any { kotlin.math.abs(it.t - t) <= eps }

private fun Layer.addPathKey(m: LayerMask, shape: List<MaskVertex>, t: Float): Layer {
    val id = PropId.mask(m.slot, "PATH") ?: return withMask(m.copy(points = shape))
    val prop = props[id] ?: Prop(0f)
    val index = m.shapes.size
    val keys = (prop.keys + Keyframe(t, index.toFloat())).sortedBy { it.t }
    return withMask(m.copy(points = shape, shapes = m.shapes + listOf(shape))).let { it.copy(props = it.props + (id to prop.copy(keys = keys))) }
}

fun Layer.withMaskPoints(m: LayerMask, next: List<MaskVertex>, t: Float, eps: Float): Layer {
    val keys = pathKeys(m)
    if (keys.isEmpty()) return withMask(m.copy(points = next))
    val key = keys.firstOrNull { kotlin.math.abs(it.t - t) <= eps } ?: return addPathKey(m, next, t)
    val index = key.v.toInt()
    if (index !in m.shapes.indices) return this
    return withMask(m.copy(points = next, shapes = m.shapes.toMutableList().also { it[index] = next }))
}

fun Layer.toggleMaskPathKey(m: LayerMask, t: Float, eps: Float): Layer {
    val id = PropId.mask(m.slot, "PATH") ?: return this
    val current = maskPoints(m, t)
    if (!hasPathKey(m, t, eps)) return addPathKey(m, current, t)
    val prop = props[id] ?: return this
    val left = prop.keys.filterNot { kotlin.math.abs(it.t - t) <= eps }
    val next = withMask(m.copy(points = current))
    return next.copy(props = if (left.isEmpty()) next.props - id else next.props + (id to prop.copy(keys = left)))
}

fun Layer.mapMaskTopology(m: LayerMask, t: Float, f: (List<MaskVertex>) -> List<MaskVertex>): Layer =
    withMask(m.copy(points = f(maskPoints(m, t)), shapes = m.shapes.map(f)))

fun Layer.maskProps(slot: Int): List<PropId> = MASK_CHANNELS.mapNotNull { PropId.mask(slot, it) }

private const val KAPPA = 0.5522848f

fun ellipseVertices(cx: Float, cy: Float, rx: Float, ry: Float): List<MaskVertex> {
    val kx = rx * KAPPA
    val ky = ry * KAPPA
    return listOf(
        MaskVertex(cx, cy - ry, -kx, 0f, kx, 0f),
        MaskVertex(cx + rx, cy, 0f, -ky, 0f, ky),
        MaskVertex(cx, cy + ry, kx, 0f, -kx, 0f),
        MaskVertex(cx - rx, cy, 0f, ky, 0f, -ky)
    )
}

fun rectVertices(cx: Float, cy: Float, rx: Float, ry: Float): List<MaskVertex> = listOf(
    MaskVertex(cx - rx, cy - ry), MaskVertex(cx + rx, cy - ry), MaskVertex(cx + rx, cy + ry), MaskVertex(cx - rx, cy + ry)
)

fun starVertices(cx: Float, cy: Float, rx: Float, ry: Float): List<MaskVertex> = (0 until 10).map {
    val a = (it * Math.PI / 5.0 - Math.PI / 2.0).toFloat()
    val r = if (it % 2 == 0) 1f else 0.45f
    MaskVertex(cx + cos(a) * rx * r, cy + sin(a) * ry * r)
}

fun smoothVertex(points: List<MaskVertex>, i: Int, closed: Boolean): MaskVertex {
    val n = points.size
    if (n < 2) return points[i]
    val prev = points[if (i > 0) i - 1 else if (closed) n - 1 else 0]
    val next = points[if (i < n - 1) i + 1 else if (closed) 0 else n - 1]
    val dx = (next.x - prev.x) / 6f
    val dy = (next.y - prev.y) / 6f
    return points[i].copy(inX = -dx, inY = -dy, outX = dx, outY = dy)
}

fun splitSegment(points: List<MaskVertex>, i: Int, u: Float): List<MaskVertex> {
    val j = (i + 1) % points.size
    val a = points[i]
    val b = points[j]
    fun l(p: Float, q: Float) = p + (q - p) * u
    val p1x = a.x + a.outX
    val p1y = a.y + a.outY
    val p2x = b.x + b.inX
    val p2y = b.y + b.inY
    val q0x = l(a.x, p1x)
    val q0y = l(a.y, p1y)
    val q1x = l(p1x, p2x)
    val q1y = l(p1y, p2y)
    val q2x = l(p2x, b.x)
    val q2y = l(p2y, b.y)
    val r0x = l(q0x, q1x)
    val r0y = l(q0y, q1y)
    val r1x = l(q1x, q2x)
    val r1y = l(q1y, q2y)
    val sx = l(r0x, r1x)
    val sy = l(r0y, r1y)
    val straight = a.outX == 0f && a.outY == 0f && b.inX == 0f && b.inY == 0f
    val mid = if (straight) MaskVertex(l(a.x, b.x), l(a.y, b.y)) else MaskVertex(sx, sy, r0x - sx, r0y - sy, r1x - sx, r1y - sy)
    val out = points.toMutableList()
    if (!straight) {
        out[i] = a.copy(outX = q0x - a.x, outY = q0y - a.y)
        out[j] = b.copy(inX = q2x - b.x, inY = q2y - b.y)
    }
    out.add(i + 1, mid)
    return out
}

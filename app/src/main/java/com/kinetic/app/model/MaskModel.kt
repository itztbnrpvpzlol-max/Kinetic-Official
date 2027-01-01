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

data class MaskShapeKey(val t: Float, val points: List<MaskVertex>, val ease: Int = 0)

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
    val shapeKeys: List<MaskShapeKey> = emptyList(),
    val tracks: Map<String, Prop> = emptyMap(),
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
        "opacity" -> opacity
        "featherX" -> featherX
        "featherY" -> featherY
        else -> expansion
    }

    fun valueAt(channel: String, t: Float): Float = tracks[channel]?.valueAt(t) ?: base(channel)

    fun pointsAt(t: Float): List<MaskVertex> {
        if (shapeKeys.isEmpty()) return points
        if (t <= shapeKeys.first().t) return shapeKeys.first().points
        if (t >= shapeKeys.last().t) return shapeKeys.last().points
        var i = 0
        while (i < shapeKeys.size - 2 && shapeKeys[i + 1].t <= t) i++
        val a = shapeKeys[i]
        val b = shapeKeys[i + 1]
        if (a.ease == 2 || a.points.size != b.points.size) return a.points
        var u = (t - a.t) / maxOf(b.t - a.t, 0.000001f)
        if (a.ease == 1) u = u * u * (3f - 2f * u)
        fun l(p: Float, q: Float) = p + (q - p) * u
        return a.points.indices.map {
            val p = a.points[it]
            val q = b.points[it]
            MaskVertex(l(p.x, q.x), l(p.y, q.y), l(p.inX, q.inX), l(p.inY, q.inY), l(p.outX, q.outX), l(p.outY, q.outY))
        }
    }

    fun resolved(t: Float): LayerMask = copy(
        points = pointsAt(t), opacity = valueAt("opacity", t), featherX = valueAt("featherX", t),
        featherY = valueAt("featherY", t), expansion = valueAt("expansion", t)
    )

    fun withValue(channel: String, t: Float, v: Float, eps: Float): LayerMask {
        val track = tracks[channel]
        if (track != null && track.keys.isNotEmpty()) return copy(tracks = tracks + (channel to track.withValueAt(t, v, eps)))
        return when (channel) {
            "opacity" -> copy(opacity = v)
            "featherX" -> copy(featherX = v)
            "featherY" -> copy(featherY = v)
            else -> copy(expansion = v)
        }
    }

    fun hasKey(channel: String, t: Float, eps: Float): Boolean =
        tracks[channel]?.keys?.any { kotlin.math.abs(it.t - t) <= eps } == true

    fun toggleKey(channel: String, t: Float, eps: Float): LayerMask {
        val current = valueAt(channel, t)
        val track = tracks[channel] ?: Prop(current)
        return if (hasKey(channel, t, eps)) {
            val left = track.keys.filterNot { kotlin.math.abs(it.t - t) <= eps }
            val next = withBase(channel, current)
            if (left.isEmpty()) next.copy(tracks = tracks - channel)
            else next.copy(tracks = tracks + (channel to track.copy(keys = left)))
        } else copy(tracks = tracks + (channel to track.copy(keys = (track.keys + Keyframe(t, current)).sortedBy { it.t })))
    }

    private fun withBase(channel: String, v: Float): LayerMask = when (channel) {
        "opacity" -> copy(opacity = v)
        "featherX" -> copy(featherX = v)
        "featherY" -> copy(featherY = v)
        else -> copy(expansion = v)
    }

    fun withPoints(next: List<MaskVertex>, t: Float, eps: Float): LayerMask {
        if (shapeKeys.isEmpty()) return copy(points = next)
        val i = shapeKeys.indexOfFirst { kotlin.math.abs(it.t - t) <= eps }
        val keys = if (i >= 0) shapeKeys.toMutableList().also { it[i] = it[i].copy(points = next) }
        else (shapeKeys + MaskShapeKey(t, next)).sortedBy { it.t }
        return copy(points = next, shapeKeys = keys)
    }

    fun mapTopology(t: Float, f: (List<MaskVertex>) -> List<MaskVertex>): LayerMask =
        copy(points = f(pointsAt(t)), shapeKeys = shapeKeys.map { it.copy(points = f(it.points)) })

    fun hasPathKey(t: Float, eps: Float): Boolean = shapeKeys.any { kotlin.math.abs(it.t - t) <= eps }

    fun togglePathKey(t: Float, eps: Float): LayerMask {
        val current = pointsAt(t)
        return if (hasPathKey(t, eps)) copy(points = current, shapeKeys = shapeKeys.filterNot { kotlin.math.abs(it.t - t) <= eps })
        else copy(points = current, shapeKeys = (shapeKeys + MaskShapeKey(t, current)).sortedBy { it.t })
    }

    fun cyclePathEase(t: Float, eps: Float): LayerMask = copy(shapeKeys = shapeKeys.map {
        if (kotlin.math.abs(it.t - t) <= eps) it.copy(ease = (it.ease + 1) % 3) else it
    })

    fun keyTimes(): List<Float> = (shapeKeys.map { it.t } + tracks.values.flatMap { p -> p.keys.map { it.t } }).distinct().sorted()
}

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

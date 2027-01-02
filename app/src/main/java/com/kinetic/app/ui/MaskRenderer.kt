package com.kinetic.app.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.kinetic.app.engine.RotoEngine
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerMask
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.MaskVertex
import com.kinetic.app.model.resolvedMask
import com.kinetic.app.model.sourceTimeAt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal fun buildMaskContour(points: List<MaskVertex>, width: Float, height: Float, closed: Boolean): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x * width, points[0].y * height)
    val count = if (closed && points.size > 2) points.size else points.size - 1
    for (i in 0 until count) {
        val a = points[i]
        val b = points[(i + 1) % points.size]
        path.cubicTo(
            (a.x + a.outX) * width, (a.y + a.outY) * height,
            (b.x + b.inX) * width, (b.y + b.inY) * height,
            b.x * width, b.y * height
        )
    }
    if (closed && points.size > 2) path.close()
    return path
}

internal object MaskRenderer {
    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 12
    }

    private fun legacy(m: LayerMask): Boolean = m.strokes.isNotEmpty() && (m.kind == "Draw" || (m.isRoto && m.rotoVersion == 0))

    private fun usable(m: LayerMask, frame: Int): Boolean = m.mode != "None" &&
        (legacy(m) || if (m.isRoto) RotoEngine.hasMatte(m.id, frame) else m.points.size >= 3 && m.closed)

    fun apply(canvas: Canvas, layer: Layer, time: Float, maxEdge: Int = 1024, skip: String? = null) {
        val bitmap = matte(layer, time, maxEdge, skip) ?: return
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        val save = canvas.save()
        canvas.clipRect(-layer.width * 4f, -layer.height * 4f, layer.width * 5f, layer.height * 5f)
        canvas.saveLayer(RectF(-layer.width * 4f, -layer.height * 4f, layer.width * 5f, layer.height * 5f), paint)
        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, layer.width, layer.height), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        canvas.restoreToCount(save)
    }

    @Synchronized
    fun matte(layer: Layer, time: Float, maxEdge: Int, skip: String?): Bitmap? {
        if (layer.width < 1f || layer.height < 1f) return null
        val frame = if (layer.type == LayerType.VIDEO) RotoEngine.frameOf(layer.sourceTimeAt(time)) else 0
        val masks = layer.masks.filter { it.id != skip }.map { layer.resolvedMask(it, time) }.filter { usable(it, frame) }
        if (masks.isEmpty()) return null
        val fit = min(1f, maxEdge / max(layer.width, layer.height))
        val w = max(1, (layer.width * fit).toInt())
        val h = max(1, (layer.height * fit).toInt())
        val key = buildString {
            append(w).append('x').append(h)
            masks.forEach { m ->
                append('|').append(m.id).append(m.mode).append(m.inverted).append(m.points.hashCode())
                append(',').append(m.opacity).append(',').append(m.featherX).append(',').append(m.featherY).append(',').append(m.expansion)
                if (m.isRoto) append(',').append(frame).append(',').append(m.rotoVersion)
            }
        }
        cache[key]?.let { return it }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val first = masks.first().mode
        if (first == "Subtract" || first == "Intersect" || first == "Darken") canvas.drawColor(Color.WHITE)
        masks.forEach { m ->
            val single = single(layer, m, frame, w, h)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (m.opacity * 2.55f).toInt().coerceIn(0, 255)
                xfermode = when (m.mode) {
                    "Subtract" -> PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                    "Intersect" -> PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    "Lighten" -> PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
                    "Darken" -> PorterDuffXfermode(PorterDuff.Mode.DARKEN)
                    "Difference" -> PorterDuffXfermode(PorterDuff.Mode.XOR)
                    else -> null
                }
            }
            canvas.drawBitmap(single, 0f, 0f, paint)
            single.recycle()
        }
        cache[key] = out
        return out
    }

    private fun single(layer: Layer, m: LayerMask, frame: Int, w: Int, h: Int): Bitmap {
        val fx = abs(m.featherX) * w / layer.width
        val fy = abs(m.featherY) * h / layer.height
        val expand = m.expansion * w / layer.width
        val shrink = min(1f, 48f / max(max(fx, fy), 0.001f))
        val blur = max(fx, fy) * shrink
        val rx = if (blur > 0f) max(fx * shrink, 0.5f) / blur else 1f
        val ry = if (blur > 0f) max(fy * shrink, 0.5f) / blur else 1f
        val mw = max(1, (w * shrink / rx).toInt())
        val mh = max(1, (h * shrink / ry).toInt())
        val small = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(small)
        canvas.scale(mw / w.toFloat(), mh / h.toFloat())
        val filter = if (blur > 0.25f) BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) else null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = Color.WHITE
            maskFilter = filter
        }
        if (legacy(m)) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            m.strokes.forEach { stroke ->
                val path = Path()
                stroke.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x * w, p.y * h) else path.lineTo(p.x * w, p.y * h) }
                paint.strokeWidth = (stroke.width * min(w, h)).coerceAtLeast(2f)
                paint.xfermode = if (stroke.foreground) null else PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                canvas.drawPath(path, paint)
            }
        } else if (m.isRoto) {
            RotoEngine.matte(m.id, frame)?.let { src ->
                val grow = expand
                canvas.drawBitmap(src.extractAlpha(), null, RectF(-grow, -grow, w + grow, h + grow), paint)
            }
        } else {
            val path = buildMaskContour(m.points, w.toFloat(), h.toFloat(), true)
            if (expand > 0f) {
                paint.style = Paint.Style.FILL_AND_STROKE
                paint.strokeWidth = expand * 2f
                paint.strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(path, paint)
            if (expand < 0f) {
                val cut = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = -expand * 2f
                    strokeJoin = Paint.Join.ROUND
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                }
                canvas.drawPath(path, cut)
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val full = Canvas(out)
        if (m.inverted) full.drawColor(Color.WHITE)
        full.drawBitmap(small, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply {
            if (m.inverted) xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        })
        small.recycle()
        return out
    }
}

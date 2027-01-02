package com.kinetic.app.data

import com.kinetic.app.model.Keyframe
import com.kinetic.app.model.KeyType
import com.kinetic.app.model.LayerMask
import com.kinetic.app.model.MaskStroke
import com.kinetic.app.model.MaskVertex
import com.kinetic.app.model.Prop
import com.kinetic.app.model.PropId
import com.kinetic.app.model.VectorPoint
import com.kinetic.app.model.smoothVertex
import org.json.JSONArray
import org.json.JSONObject

internal object MaskStore {
    private fun array(items: List<Any>) = JSONArray().also { a -> items.forEach { a.put(it) } }
    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun JSONObject.f(key: String, fallback: Float = 0f) = optDouble(key, fallback.toDouble()).toFloat().let { if (it.isFinite()) it else fallback }

    private fun vertex(v: MaskVertex) = JSONObject().put("x", v.x.toDouble()).put("y", v.y.toDouble())
        .put("ix", v.inX.toDouble()).put("iy", v.inY.toDouble()).put("ox", v.outX.toDouble()).put("oy", v.outY.toDouble())

    private fun vertices(a: JSONArray?) = objects(a).map { MaskVertex(it.f("x"), it.f("y"), it.f("ix"), it.f("iy"), it.f("ox"), it.f("oy")) }

    private fun key(k: Keyframe) = JSONObject().put("t", k.t.toDouble()).put("v", k.v.toDouble()).put("type", k.type.name)

    fun write(masks: List<LayerMask>): JSONArray = array(masks.map { m ->
        JSONObject().put("id", m.id).put("name", m.name).put("kind", m.kind).put("closed", m.closed).put("inverted", m.inverted)
            .put("mode", m.mode).put("locked", m.locked).put("slot", m.slot).put("opacity", m.opacity.toDouble())
            .put("featherX", m.featherX.toDouble()).put("featherY", m.featherY.toDouble()).put("featherLinked", m.featherLinked)
            .put("expansion", m.expansion.toDouble()).put("brushSize", m.brushSize.toDouble())
            .put("searchRadius", m.searchRadius.toDouble()).put("motionThreshold", m.motionThreshold.toDouble())
            .put("motionDamping", m.motionDamping.toDouble()).put("shiftEdge", m.shiftEdge.toDouble())
            .put("contrast", m.contrast.toDouble()).put("refineRadius", m.refineRadius.toDouble())
            .put("best", m.best).put("rotoVersion", m.rotoVersion)
            .put("points", array(m.points.map { vertex(it) }))
            .put("shapes", array(m.shapes.map { s -> array(s.map { vertex(it) }) }))
            .put("strokes", array(m.strokes.map { s ->
                JSONObject().put("width", s.width.toDouble()).put("foreground", s.foreground).put("frame", s.frame).put("refine", s.refine)
                    .put("points", array(s.points.map { JSONObject().put("x", it.x.toDouble()).put("y", it.y.toDouble()) }))
            }))
    })

    private fun read(m: JSONObject, index: Int): LayerMask {
        val feather = m.f("feather")
        val d = LayerMask()
        val shapes = m.optJSONArray("shapes")
        return LayerMask(
            kind = m.optString("kind", "Pen"), points = vertices(m.optJSONArray("points")),
            closed = m.optBoolean("closed"), inverted = m.optBoolean("inverted"), mode = m.optString("mode", "Add"),
            opacity = m.f("opacity", 100f), featherX = m.f("featherX", feather), featherY = m.f("featherY", feather),
            featherLinked = m.optBoolean("featherLinked", true), expansion = m.f("expansion"), brushSize = m.f("brushSize", d.brushSize),
            strokes = objects(m.optJSONArray("strokes")).map { s ->
                MaskStroke(objects(s.optJSONArray("points")).map { VectorPoint(it.f("x"), it.f("y")) },
                    s.f("width", 0.045f), s.optBoolean("foreground", true), s.optInt("frame"), s.optBoolean("refine"))
            },
            id = m.optString("id").ifBlank { d.id }, name = m.optString("name").ifBlank { "Mask ${index + 1}" },
            locked = m.optBoolean("locked"), slot = m.optInt("slot", index),
            shapes = if (shapes == null) emptyList() else (0 until shapes.length()).map { vertices(shapes.optJSONArray(it)) },
            searchRadius = m.f("searchRadius", 15f), motionThreshold = m.f("motionThreshold", 10f),
            motionDamping = m.f("motionDamping", 20f), shiftEdge = m.f("shiftEdge"), contrast = m.f("contrast"),
            refineRadius = m.f("refineRadius"), best = m.optBoolean("best"), rotoVersion = m.optInt("rotoVersion")
        )
    }

    private fun keys(p: JSONObject, shift: Float) = objects(p.optJSONArray("keys")).map { k ->
        Keyframe(k.f("t") + shift, k.f("v"), runCatching { KeyType.valueOf(k.optString("type")) }.getOrDefault(KeyType.LINEAR))
    }

    fun read(layer: JSONObject): Pair<List<LayerMask>, Map<PropId, Prop>> {
        val props = LinkedHashMap<PropId, Prop>()
        val shift = layer.f("start") - layer.f("srcOffset")
        layer.optJSONArray("masks")?.let { a ->
            val masks = objects(a).mapIndexed { i, json ->
                var mask = read(json, i)
                json.optJSONObject("tracks")?.let { tracks ->
                    tracks.keys().forEach { name ->
                        val p = tracks.optJSONObject(name)
                        val id = PropId.mask(mask.slot, name.uppercase())
                        if (p != null && id != null) props[id] = Prop(p.f("base"), keys(p, shift))
                    }
                }
                val old = objects(json.optJSONArray("shapeKeys"))
                val path = PropId.mask(mask.slot, "PATH")
                if (old.isNotEmpty() && path != null) {
                    mask = mask.copy(shapes = old.map { vertices(it.optJSONArray("points")) })
                    props[path] = Prop(0f, old.mapIndexed { n, k -> Keyframe(k.f("t") + shift, n.toFloat()) })
                }
                mask
            }
            return masks to props
        }
        val old = layer.optJSONObject("maskPath") ?: return emptyList<LayerMask>() to props
        var mask = read(old, 0)
        if (mask.kind == "Pen" || mask.kind == "Ellipse") {
            val raw = mask.points
            mask = mask.copy(points = raw.indices.map { smoothVertex(raw, it, mask.closed) })
        }
        val saved = layer.optJSONObject("props")
        listOf(PropId.MASK_OPACITY to listOf("OPACITY"), PropId.MASK_FEATHER to listOf("FEATHERX", "FEATHERY"), PropId.MASK_EXPANSION to listOf("EXPANSION"))
            .forEach { (old, channels) ->
                val p = saved?.optJSONObject(old.name) ?: return@forEach
                channels.forEach { c -> PropId.mask(0, c)?.let { props[it] = Prop(p.f("base"), keys(p, 0f)) } }
            }
        return listOf(mask) to props
    }
}

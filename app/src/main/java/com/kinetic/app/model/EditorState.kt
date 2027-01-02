package com.kinetic.app.model

import android.graphics.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kinetic.app.data.AppSettings
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class TimelineTab(val path: List<String>, val name: String)

data class KeyTrack(val props: List<PropId>, val effect: String? = null, val parameter: String? = null)

private data class CopiedKeys(val prop: PropId?, val effect: EffectInstance?, val parameter: String?, val keys: List<Keyframe>)

private data class TimelineFrame(val precompId: String, val parentLayers: List<Layer>)

data class GraphTarget(
    val layerId: String, val segment: Int, val prop: PropId? = null,
    val effectId: String? = null, val parameter: String? = null
)

/** One open composition. A new instance is always empty. */
class EditorState(val settings: AppSettings, val projectId: String = UUID.randomUUID().toString(), var projectName: String = "Untitled") {
    var compSettings by mutableStateOf(settings.lastComp)
        private set
    var resolution by mutableIntStateOf(1)
    init {
        COMP_W = compSettings.width.toFloat()
        COMP_H = compSettings.height.toFloat()
    }
    /** Duration is always measured against the root composition, including while editing a nested pre-comp. */
    val duration: Float get() {
        // Read the open layers first so Compose re-measures when a pre-comp is entered or left.
        val open = openLayers
        val frame = timelineFrames.lastOrNull()
            ?: return maxOf(projectLayers.maxOfOrNull { it.end } ?: 0f, 0.001f)
        // Inside a pre-comp: stop at its last clip, or where the parent cuts the pre-comp off.
        val container = frame.parentLayers.firstOrNull { it.id == frame.precompId }
        val content = open.maxOfOrNull { it.end } ?: container?.end ?: 0f
        return maxOf(minOf(content, container?.end ?: content), 0.001f)
    }
    private var openLayers by mutableStateOf<List<Layer>>(emptyList())
    private var focus by mutableStateOf<String?>(null)
    var layers: List<Layer>
        get() {
            val open = openLayers
            val id = focus ?: return open
            return open.firstOrNull { it.id == id && it.type == LayerType.PRECOMP }?.precompLayers ?: open
        }
        private set(value) {
            val id = focus
            openLayers = if (id == null || openLayers.none { it.id == id && it.type == LayerType.PRECOMP }) value
            else openLayers.map { if (it.id == id) it.copy(precompLayers = value) else it }
        }
    val rows: List<Layer> get() = openLayers
    var expanded by mutableStateOf<Set<String>>(emptySet())
        private set
    fun toggleExpanded(id: String) {
        if (id in expanded) {
            if (focus == id) select(null)
            expanded = expanded - id
        } else expanded = expanded + id
    }
    fun focusOn(id: String) {
        val owner = ownerOf(id)
        if (owner != focus) {
            clearSelection()
            focus = owner
        }
    }
    private fun ownerOf(id: String): String? =
        if (openLayers.any { it.id == id }) null
        else openLayers.firstOrNull { comp -> comp.precompLayers.any { it.id == id } }?.id
    private val timelineFrames = mutableListOf<TimelineFrame>()
    var timelinePath by mutableStateOf<List<String>>(emptyList())
        private set
    // These derived lists are read dozens of times per frame by the preview and timeline. Rebuilding them
    // (copying layers, flattening pre-comps, deep-hashing) on every read was a major source of UI lag, so they
    // are memoized on the identity of the underlying layer list and only rebuilt when an edit replaces it.
    private val derivedLock = Any()
    private var derivedLayers: List<Layer>? = null
    private var derivedDepth = -1
    private var derivedParent: List<Layer>? = null
    private var cachedProject: List<Layer> = emptyList()
    private var cachedPreview: List<Layer> = emptyList()
    private var cachedProjectPreview: List<Layer> = emptyList()
    private var cachedPreviewHash = 0

    private fun refreshDerived() {
        val cur = openLayers
        val depth = timelineFrames.size
        val parent = timelineFrames.lastOrNull()?.parentLayers
        if (cur === derivedLayers && depth == derivedDepth && parent === derivedParent) return
        var current = cur
        timelineFrames.asReversed().forEach { frame ->
            current = frame.parentLayers.map { layer ->
                if (layer.id == frame.precompId) layer.copy(precompLayers = current) else layer
            }
        }
        cachedProject = current
        cachedPreview = flattenPrecomps(cur)
        cachedProjectPreview = if (depth == 0) cachedPreview else flattenPrecomps(current)
        cachedPreviewHash = cachedPreview.hashCode()
        derivedLayers = cur; derivedDepth = depth; derivedParent = parent
    }

    /** Root project layers, including edits made while nested pre-comps are open. */
    val projectLayers: List<Layer>
        get() = synchronized(derivedLock) { refreshDerived(); cachedProject }
    /** Flattened visual stack: pre-comp children render in the parent stack's position. */
    val previewLayers: List<Layer>
        get() = synchronized(derivedLock) { refreshDerived(); cachedPreview }
    val projectPreviewLayers: List<Layer>
        get() = synchronized(derivedLock) { refreshDerived(); cachedProjectPreview }
    /** Deep hash of [previewLayers], computed once per edit instead of once per layer per frame. */
    val previewLayersHash: Int
        get() = synchronized(derivedLock) { refreshDerived(); cachedPreviewHash }
    val timelineTabs: List<TimelineTab>
        get() {
            val result = mutableListOf(TimelineTab(emptyList(), projectName))
            fun collect(items: List<Layer>, parent: List<String>) {
                items.filter { it.type == LayerType.PRECOMP }.forEach { layer ->
                    val path = parent + layer.id
                    result.add(TimelineTab(path, layer.name))
                    collect(layer.precompLayers, path)
                }
            }
            collect(projectLayers, emptyList())
            return result
        }
    var time by mutableFloatStateOf(0f)
    var playing by mutableStateOf(false)
    var beatMarkers by mutableStateOf<List<Float>>(emptyList())
        private set
    var beatNames by mutableStateOf<Map<Float, String>>(emptyMap())
        private set
    var beatColors by mutableStateOf<Map<Float, Long>>(emptyMap())
        private set
    private var keyClipboard by mutableStateOf<List<CopiedKeys>>(emptyList())
    val canPasteKeys: Boolean get() = keyClipboard.isNotEmpty()
    fun copyKeys(layerId: String, tracks: Collection<KeyTrack>, from: Float, to: Float): Int {
        val layer = layers.firstOrNull { it.id == layerId } ?: return 0
        val range = (from - frame / 2f)..(to + frame / 2f)
        val picked = mutableListOf<CopiedKeys>()
        tracks.forEach { track ->
            if (track.effect == null) track.props.forEach { prop ->
                val keys = layer.p(prop).keys.filter { it.t in range }
                if (keys.isNotEmpty()) picked.add(CopiedKeys(prop, null, null, keys))
            } else {
                val effect = layer.effectStack.firstOrNull { it.id == track.effect } ?: return@forEach
                val parameter = track.parameter ?: return@forEach
                val keys = effect.parameterKeys[parameter].orEmpty().filter { it.t in range }
                if (keys.isNotEmpty()) picked.add(CopiedKeys(null, effect, parameter, keys))
            }
        }
        if (picked.isEmpty()) return 0
        val first = picked.minOf { copied -> copied.keys.minOf { it.t } }
        keyClipboard = picked.map { copied -> copied.copy(keys = copied.keys.map { it.copy(t = it.t - first) }) }
        return picked.sumOf { it.keys.size }
    }
    fun pasteKeys(layerId: String, at: Float) {
        if (keyClipboard.isEmpty()) return
        val start = (at / frame).roundToInt() * frame
        updateLayer(layerId) { layer ->
            var props = layer.props
            var stack = layer.effectStack
            fun merge(old: List<Keyframe>, added: List<Keyframe>): List<Keyframe> =
                (old.filterNot { key -> added.any { abs(it.t - key.t) <= frame / 2f } } + added).sortedBy { it.t }
            keyClipboard.forEach { copied ->
                val added = copied.keys.map { it.copy(t = start + it.t) }
                    .filter { it.t >= layer.start - frame / 2f && it.t <= layer.end + frame / 2f }
                if (added.isEmpty()) return@forEach
                val prop = copied.prop
                val source = copied.effect
                if (prop != null) {
                    val current = props[prop] ?: layer.p(prop)
                    props = props + (prop to current.copy(keys = merge(current.keys, added)))
                } else if (source != null && copied.parameter != null) {
                    var target = stack.firstOrNull { it.effectId == source.effectId }
                    if (target == null && effectFitsLayer(source.effectId, layer.type)) {
                        target = source.copy(id = UUID.randomUUID().toString(), parameterKeys = emptyMap())
                        stack = stack + target
                    }
                    val found = target ?: return@forEach
                    stack = stack.map {
                        if (it.id == found.id) it.copy(parameterKeys = it.parameterKeys + (copied.parameter to merge(it.parameterKeys[copied.parameter].orEmpty(), added))) else it
                    }
                }
            }
            layer.copy(props = props, effectStack = stack)
        }
    }
    var selectedId by mutableStateOf<String?>(null)
    var selectedProp by mutableStateOf<PropId?>(null)
    var selectedKey by mutableIntStateOf(-1)
    var selectedEffectId by mutableStateOf<String?>(null)
        private set
    var selectedEffectParameter by mutableStateOf<String?>(null)
        private set
    var selectedEffectKey by mutableIntStateOf(-1)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    private val undoStack = ArrayDeque<List<Layer>>()
    private val redoStack = ArrayDeque<List<Layer>>()

    val fps: Int get() = compSettings.fps
    val frame: Float get() = 1f / compSettings.fps
    val selected: Layer? get() = layers.firstOrNull { it.id == selectedId }
    fun applyComp(cs: CompSettings) {
        val c = cs.sanitized()
        compSettings = c
        projectName = c.name
        COMP_W = c.width.toFloat()
        COMP_H = c.height.toFloat()
        time = time.coerceIn(0f, duration)
    }

    fun restoreProject(
        savedDuration: Float,
        savedResolution: Int,
        savedLayers: List<Layer>,
        savedTime: Float = 0f,
        savedComp: CompSettings? = null,
        savedBeatMarkers: List<Float> = emptyList(),
        savedBeatNames: Map<Float, String> = emptyMap(),
        savedBeatColors: Map<Float, Long> = emptyMap()
    ) {
        if (savedComp != null) {
            val c = savedComp.sanitized()
            compSettings = c
            COMP_W = c.width.toFloat()
            COMP_H = c.height.toFloat()
        }
        resolution = savedResolution.coerceIn(0, 3)
        time = savedTime.coerceIn(0f, maxOf(savedLayers.maxOfOrNull { it.end } ?: 0f, 0.001f))
        timelineFrames.clear()
        timelinePath = emptyList()
        focus = null
        layers = savedLayers.map(::syncPositionKeyframes).map(::syncRotationKeyframes)
        beatMarkers = savedBeatMarkers.filter { it.isFinite() && it >= 0f }.distinct().sorted()
        beatNames = savedBeatNames.filterKeys { it in beatMarkers }
        beatColors = savedBeatColors.filterKeys { it in beatMarkers }
        selectedId = null; selectedProp = null; selectedKey = -1
        selectedEffectId = null; selectedEffectParameter = null; selectedEffectKey = -1
        undoStack.clear(); redoStack.clear(); sync()
    }

    // ---------- history ----------
    fun beginEdit() {
        undoStack.addLast(openLayers)
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        sync()
    }

    private fun sync() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(openLayers)
        openLayers = undoStack.removeLast()
        fixSelection()
        sync()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(openLayers)
        openLayers = redoStack.removeLast()
        fixSelection()
        sync()
    }

    private fun fixSelection() {
        if (openLayers.none { it.id == focus }) focus = null
        if (selectedId != null && layers.none { it.id == selectedId }) clearSelection()
        multiSelected = multiSelected.filterTo(HashSet()) { id -> layers.any { it.id == id } }
        val effectStillExists = selectedEffectId?.let { effectId ->
            layers.any { layer -> layer.effectStack.any { it.id == effectId } }
        } ?: true
        if (!effectStillExists) {
            selectedEffectId = null
            selectedEffectParameter = null
            selectedEffectKey = -1
        }
    }

    private fun clearSelection() {
        multiSelected = emptySet()
        focus = null
        selectedId = null; selectedProp = null; selectedKey = -1
        selectedEffectId = null; selectedEffectParameter = null; selectedEffectKey = -1
    }

    private fun commit(f: (List<Layer>) -> List<Layer>) { beginEdit(); layers = f(layers) }
    private fun live(f: (List<Layer>) -> List<Layer>) { layers = f(layers) }

    /** Position X/Y/Z retain independent values and easing but share keyframe times. */
    private val positionAxes = listOf(PropId.POS_X, PropId.POS_Y, PropId.POS_Z)
    private fun isPositionAxis(id: PropId): Boolean = id in positionAxes

    private fun syncPositionKeyframes(layer: Layer, template: Keyframe? = null): Layer {
        val axes = positionAxes.associateWith { layer.p(it) }
        val times = axes.values.flatMap { it.keys }.map { it.t }.sorted()
            .fold(mutableListOf<Float>()) { acc, t ->
                if (acc.none { abs(it - t) <= frame / 2f }) acc.add(t)
                acc
            }
        if (times.isEmpty()) return layer
        val aligned = axes.mapValues { (_, prop) ->
            prop.copy(keys = times.map { t ->
                prop.keys.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= frame / 2f }
                    ?: template?.copy(t = t, v = prop.valueAt(t))
                    ?: Keyframe(t, prop.valueAt(t))
            })
        }
        return layer.copy(props = layer.props + aligned)
    }

    /** Rotation X/Y/Z keep independent values and easing, but share one set of keyframe times. */
    private val rotationAxes = listOf(PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION)
    private fun isRotationAxis(id: PropId): Boolean = id in rotationAxes

    private fun syncRotationKeyframes(layer: Layer, template: Keyframe? = null): Layer {
        val axes = rotationAxes.associateWith { layer.p(it) }
        val times = axes.values.flatMap { it.keys }.map { it.t }.sorted()
            .fold(mutableListOf<Float>()) { acc, t ->
                if (acc.none { abs(it - t) <= frame / 2f }) acc.add(t)
                acc
            }
        if (times.isEmpty()) return layer
        val aligned = axes.mapValues { (_, prop) ->
            prop.copy(keys = times.map { t ->
                prop.keys.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= frame / 2f }
                    ?: template?.copy(t = t, v = prop.valueAt(t))
                    ?: Keyframe(t, prop.valueAt(t))
            })
        }
        return layer.copy(props = layer.props + aligned)
    }

    private fun updateRotationKeyGroup(
        layer: Layer,
        oldTime: Float,
        replacement: Keyframe?,
        activeAxis: PropId
    ): Layer {
        val eps = frame / 2f
        val next = rotationAxes.associate { id ->
            val prop = layer.p(id)
            val current = prop.keys.firstOrNull { abs(it.t - oldTime) <= eps }
            val keys = prop.keys.filterNot { abs(it.t - oldTime) <= eps }.toMutableList()
            if (replacement != null) {
                val updated = if (id == activeAxis) replacement
                    else (current ?: Keyframe(oldTime, prop.valueAt(oldTime))).copy(t = replacement.t)
                keys += updated
            }
            id to prop.copy(keys = keys.sortedBy { it.t })
        }
        return syncRotationKeyframes(layer.copy(props = layer.props + next), replacement)
    }

    private fun updatePositionKeyGroup(
        layer: Layer,
        oldTime: Float,
        replacement: Keyframe? = null,
        activeAxis: PropId = PropId.POS_X
    ): Layer {
        val eps = frame / 2f
        val next = positionAxes.associate { id ->
            val prop = layer.p(id)
            val index = prop.keys.indexOfFirst { abs(it.t - oldTime) <= eps }
            val keys = prop.keys.toMutableList()
            if (replacement == null) {
                if (index >= 0) keys.removeAt(index)
            } else {
                val current = if (index >= 0) keys.removeAt(index) else null
                val value = current?.v ?: prop.valueAt(replacement.t)
                keys.add(replacement.copy(v = if (id == activeAxis) replacement.v else value))
            }
            id to prop.copy(keys = keys.sortedBy { it.t })
        }
        return syncPositionKeyframes(layer.copy(props = layer.props + next), replacement)
    }


    fun updateLayer(id: String, push: Boolean = true, f: (Layer) -> Layer) {
        val fn: (List<Layer>) -> List<Layer> = { ls -> ls.map { if (it.id == id) f(it) else it } }
        if (push) commit(fn) else live(fn)
    }

    fun setLayerLabel(id: String, color: Int) {
        updateLayer(id) { it.copy(label = color) }
    }

    fun flipLayer(id: String, horizontal: Boolean) {
        val prop = if (horizontal) PropId.SCALE_X else PropId.SCALE_Y
        updateLayer(id) { l ->
            val p = l.p(prop)
            l.copy(props = l.props + (prop to p.copy(base = -p.base, keys = p.keys.map { it.copy(v = -it.v) })))
        }
    }

    fun fitLayerToCanvas(id: String, fill: Boolean) {
        val t = keyTime(id)
        val eps = frame / 2f
        updateLayer(id) { l ->
            if (l.width <= 0f || l.height <= 0f) return@updateLayer l
            val sw = COMP_W / l.width
            val sh = COMP_H / l.height
            val k = (if (fill) max(sw, sh) else minOf(sw, sh)) * 100f
            fun signed(prop: PropId) = if (l.p(prop).valueAt(t) < 0f) -k else k
            l.copy(props = l.props + mapOf(
                PropId.SCALE_X to l.p(PropId.SCALE_X).withValueAt(t, signed(PropId.SCALE_X), eps),
                PropId.SCALE_Y to l.p(PropId.SCALE_Y).withValueAt(t, signed(PropId.SCALE_Y), eps),
                PropId.POS_X to l.p(PropId.POS_X).withValueAt(t, COMP_W / 2f, eps),
                PropId.POS_Y to l.p(PropId.POS_Y).withValueAt(t, COMP_H / 2f, eps)
            ))
        }
    }

    fun toggleLayer3D(id: String) {
        updateLayer(id) { layer ->
            if (layer.type == LayerType.PARTICULAR || layer.type == LayerType.CAMERA) layer
            else layer.copy(is3D = !layer.is3D)
        }
    }

    fun toggleMotionBlur(id: String) {
        updateLayer(id) { it.copy(motionBlur = !it.motionBlur) }
    }

    /** Wrap the selected layer in a new pre-comp container without changing its visual timing. */
    fun precomposeSelected(): Boolean {
        val selectedLayer = selected ?: return false
        if (selectedLayer.type == LayerType.PRECOMP) return false

        // A precomp is a composition-space container. Bake any existing parent
        // transform into the child first so the nested preview matches the main comp.
        if (selectedLayer.parentId != null) setParent(selectedLayer.id, null)
        val child = layers.firstOrNull { it.id == selectedLayer.id } ?: return false

        // Keep the container transform as identity: nested children already use
        // composition-space coordinates, so a centered container anchor/position
        // would apply an extra half-composition translation in the main preview.
        val precomp = newLayer(
            LayerType.PRECOMP, child.name + " Pre-comp", child.start, child.duration,
            COMP_W, COMP_H
        ).copy(
            props = newLayer(LayerType.PRECOMP, child.name, child.start, child.duration, COMP_W, COMP_H).props +
                mapOf(PropId.ANCHOR_X to Prop(0f), PropId.ANCHOR_Y to Prop(0f),
                    PropId.POS_X to Prop(0f), PropId.POS_Y to Prop(0f)),
            precompLayers = listOf(child)
        )
        commit { current -> current.map { if (it.id == child.id) precomp else it } }
        select(precomp.id)
        return true
    }

    fun enterPrecomp(id: String): Boolean {
        focus = null
        val target = layers.firstOrNull { it.id == id && it.type == LayerType.PRECOMP } ?: return false
        timelineFrames.add(TimelineFrame(id, layers))
        layers = target.precompLayers
        timelinePath = timelinePath + id
        undoStack.clear(); redoStack.clear(); sync()
        clearSelection()
        time = time.coerceIn(0f, duration)
        return true
    }

    fun exitPrecomp(): Boolean {
        focus = null
        val frame = timelineFrames.removeLastOrNull() ?: return false
        layers = frame.parentLayers.map { layer ->
            if (layer.id == frame.precompId) layer.copy(precompLayers = layers) else layer
        }
        timelinePath = timelinePath.dropLast(1)
        undoStack.clear(); redoStack.clear(); sync()
        clearSelection()
        time = time.coerceIn(0f, duration)
        return true
    }

    fun navigateTimeline(path: List<String>) {
        while (timelineFrames.isNotEmpty()) exitPrecomp()
        path.forEach { id -> if (!enterPrecomp(id)) return }
    }

    /** Bumped to reopen the particle panel for the selected layer. */
    var particlePanelRequest by mutableStateOf(0)

    // ---------- multi selection ----------
    var multiSelected by mutableStateOf<Set<String>>(emptySet())
        private set

    fun selectMany(ids: Set<String>) {
        if (ids.isNotEmpty()) select(null)
        multiSelected = ids
    }

    /** Runs several edits that undo as a single step. */
    private fun asOneEdit(edit: () -> Unit) {
        val before = openLayers
        edit()
        val first = undoStack.indexOfFirst { it === before }
        if (first >= 0) while (undoStack.size > first + 1) undoStack.removeLast()
        sync()
    }

    fun deleteSelected() {
        val ids = multiSelected
        asOneEdit { ids.forEach { deleteLayer(it) } }
        multiSelected = emptySet()
    }

    fun duplicateSelected() {
        val ids = layers.map { it.id }.filter { it in multiSelected }
        val before = layers.map { it.id }.toSet()
        asOneEdit { ids.forEach { duplicate(it) } }
        selectMany(layers.map { it.id }.filterNot { it in before }.toSet())
    }

    /** Wraps every selected layer in one pre-comp, keeping their order and timing. */
    fun precomposeMany(): Boolean {
        val ids = multiSelected
        if (layers.none { it.id in ids }) return false
        val comps = layers.filter { it.id in ids && it.type == LayerType.PRECOMP }
        if (comps.size == 1 && ids.size > 1) return addToPrecomp(comps.first().id, ids - comps.first().id)
        asOneEdit {
            // Links that would cross the new pre-comp boundary are baked into the layer first.
            layers.filter { layer ->
                val parent = layer.parentId
                parent != null && (layer.id in ids) != (parent in ids)
            }.forEach { setParent(it.id, null) }
            val chosen = layers.filter { it.id in ids }
            val start = chosen.minOf { it.start }
            val length = chosen.maxOf { it.end } - start
            val base = newLayer(LayerType.PRECOMP, "Pre-comp", start, length, COMP_W, COMP_H)
            val precomp = base.copy(
                props = base.props + mapOf(PropId.ANCHOR_X to Prop(0f), PropId.ANCHOR_Y to Prop(0f),
                    PropId.POS_X to Prop(0f), PropId.POS_Y to Prop(0f)),
                precompLayers = chosen
            )
            commit { current ->
                val at = current.indexOfFirst { it.id in ids }
                current.filterNot { it.id in ids }.toMutableList().apply { add(at.coerceIn(0, size), precomp) }
            }
            select(precomp.id)
        }
        multiSelected = emptySet()
        return true
    }

    private fun addToPrecomp(compId: String, ids: Set<String>): Boolean {
        asOneEdit {
            layers.filter { layer ->
                val parent = layer.parentId
                parent != null && (layer.id in ids) != (parent in ids)
            }.forEach { setParent(it.id, null) }
            val at = layers.indexOfFirst { it.id == compId }
            val comp = layers[at]
            val above = layers.take(at).filter { it.id in ids }
            val below = layers.drop(at + 1).filter { it.id in ids }
            val moved = above + below
            val start = minOf(comp.start, moved.minOf { it.start })
            val end = maxOf(comp.end, moved.maxOf { it.end })
            commit { current ->
                current.filterNot { it.id in ids }.map {
                    if (it.id == compId) it.copy(start = start, duration = end - start, precompLayers = above + comp.precompLayers + below) else it
                }
            }
            select(compId)
        }
        expanded = expanded + compId
        multiSelected = emptySet()
        return true
    }

    /** Puts a pre-comp's layers back into this timeline, looking the same as before. */
    fun unprecompose(id: String): Boolean {
        val comp = layers.firstOrNull { it.id == id && it.type == LayerType.PRECOMP } ?: return false
        val plain = newLayer(LayerType.PRECOMP, comp.name, comp.start, comp.duration, COMP_W, COMP_H)
        val defaults = plain.copy(props = plain.props + mapOf(PropId.ANCHOR_X to Prop(0f),
            PropId.ANCHOR_Y to Prop(0f), PropId.POS_X to Prop(0f), PropId.POS_Y to Prop(0f)))
        val merged = setOf(PropId.OPACITY, PropId.SPEED, PropId.VOLUME)
        // A moved, scaled or animated pre-comp stays behind as a null that carries the transform.
        val keepTransform = comp.parentId != null || comp.is3D || PropId.values().any { prop ->
            prop !in merged && (comp.p(prop).keys.isNotEmpty() || comp.p(prop).base != defaults.p(prop).base)
        }
        val container = if (keepTransform) comp.id else null
        val opacity = multiplyOpacity(Prop(100f), comp.p(PropId.OPACITY))
        val speed = multiplySpeed(Prop(1f), comp.p(PropId.SPEED))
        val blend = comp.blendMode.takeIf { it != "Normal" }
        val children = comp.precompLayers.flatMap { child ->
            if (child.type != LayerType.PRECOMP) {
                flattenPrecomps(listOf(child), comp.visible, comp.start, comp.end, container, opacity,
                    comp.motionBlur, comp.effectStack, blend, speed)
            } else {
                val start = maxOf(child.start, comp.start)
                val end = minOf(child.end, comp.end)
                if (end <= start) emptyList() else listOf(child.copy(
                    start = start, duration = end - start, visible = child.visible && comp.visible,
                    parentId = child.parentId ?: container,
                    motionBlur = child.motionBlur || comp.motionBlur,
                    blendMode = child.blendMode.takeIf { it != "Normal" } ?: blend ?: child.blendMode,
                    effectStack = comp.effectStack + child.effectStack,
                    props = child.props + mapOf(
                        PropId.OPACITY to multiplyOpacity(opacity, child.p(PropId.OPACITY)),
                        PropId.SPEED to multiplySpeed(speed, child.p(PropId.SPEED))
                    )
                ))
            }
        }
        asOneEdit {
            if (!keepTransform) layers.filter { it.parentId == id }.forEach { setParent(it.id, null) }
            val carrier = if (!keepTransform) emptyList() else listOf(
                layers.first { it.id == id }.copy(type = LayerType.NULL, name = comp.name + " transform",
                    precompLayers = emptyList(), effectStack = emptyList())
            )
            commit { current -> current.flatMap { if (it.id == id) carrier + children else listOf(it) } }
        }
        selectMany(children.map { it.id }.toSet())
        return true
    }

    // ---------- selection / time ----------
    fun select(id: String?) {
        multiSelected = emptySet()
        if (id == null) focus = null
        else ownerOf(id).let { owner -> if (owner != null || openLayers.any { it.id == id }) focus = owner }
        selectedId = id; selectedProp = null; selectedKey = -1
        selectedEffectId = null; selectedEffectParameter = null; selectedEffectKey = -1
    }

    fun selectProp(id: PropId?) {
        selectedProp = id; selectedKey = -1
        selectedEffectId = null; selectedEffectParameter = null; selectedEffectKey = -1
    }

    fun selectEffectParameter(layerId: String, effectId: String, parameter: String) {
        if (layers.none { layer -> layer.id == layerId && layer.effectStack.any { it.id == effectId } }) return
        selectedId = layerId
        selectedProp = null
        selectedKey = -1
        selectedEffectId = effectId
        selectedEffectParameter = parameter
        selectedEffectKey = -1
    }

    fun clearEffectParameterSelection() {
        selectedEffectId = null
        selectedEffectParameter = null
        selectedEffectKey = -1
    }

    fun selectEffectKey(index: Int, seekTo: Boolean = true) {
        val effectId = selectedEffectId ?: return
        val parameter = selectedEffectParameter ?: return
        val keys = layers.firstOrNull { it.id == selectedId }
            ?.effectStack?.firstOrNull { it.id == effectId }
            ?.parameterKeys?.get(parameter).orEmpty()
        if (index < 0) {
            selectedEffectKey = -1
            return
        }
        if (index !in keys.indices) return
        selectedEffectKey = index
        if (seekTo) time = keys[index].t.coerceIn(0f, duration)
    }


    fun selectKey(prop: PropId, index: Int, seekTo: Float?) {
        selectedProp = prop; selectedKey = index
        selectedEffectId = null; selectedEffectParameter = null; selectedEffectKey = -1
        if (seekTo != null) time = seekTo.coerceIn(0f, duration)
    }

    fun seek(t: Float) { val target = t.coerceAtLeast(0f); time = target.coerceAtMost(duration) }

    /** Add or remove a beat marker at the current frame-quantized playhead position. */
    fun toggleBeatMarkerAtPlayhead(): Float {
        val marker = (time / frame).roundToInt() * frame
        val existing = beatMarkers.indexOfFirst { abs(it - marker) <= frame / 2f }
        beatMarkers = if (existing >= 0) beatMarkers.filterIndexed { index, _ -> index != existing }
            else (beatMarkers + marker).distinct().sorted()
        beatNames = beatNames.filterKeys { it in beatMarkers }
        beatColors = beatColors.filterKeys { it in beatMarkers }
        return marker
    }

    fun renameBeatMarker(marker: Float, name: String, color: Long) {
        if (marker !in beatMarkers) return
        beatColors = beatColors + (marker to color)
        val clean = name.trim().take(24)
        beatNames = if (clean.isEmpty()) beatNames - marker else beatNames + (marker to clean)
    }

    fun previousBeatMarker(): Float? = beatMarkers.lastOrNull { it < time - frame / 2f }
    fun nextBeatMarker(): Float? = beatMarkers.firstOrNull { it > time + frame / 2f }



    // ---------- layers ----------
    private fun remaining(): Float = 1f
    private fun nextName(base: String): String = "$base ${layers.count { it.name.startsWith(base) } + 1}"

    private fun addLayer(l: Layer) {
        commit { listOf(l) + it }
        select(l.id)
    }

    fun addNull() = addLayer(newLayer(LayerType.NULL, nextName("Null"), time, remaining(), 100f, 100f))
    fun addSolid(color: Int = 0xFFFFFFFF.toInt()) {
        val base = newLayer(LayerType.SHAPE, nextName("Solid"), time, remaining(), COMP_W, COMP_H, color = color)
        addLayer(base.copy(shapeKind = "Solid"))
    }
    fun addCamera(twoNode: Boolean, zoom: Float = CAMERA_DEFAULT_ZOOM): String {
        val cam = newCamera(nextName("Camera"), time, remaining(), twoNode, zoom)
        addLayer(cam)
        return cam.id
    }
    fun setCameraType(layerId: String, twoNode: Boolean) = updateLayer(layerId) { it.copy(cameraTwoNode = twoNode) }
    fun setCameraLens(layerId: String, zoom: Float) {
        beginEdit()
        setPropValue(layerId, PropId.CAM_ZOOM, zoom)
    }
    fun addParticles(preset: String = "Dust"): String {
        val layer = newParticular(nextName("Particles"), time, remaining()).withParticlePreset(preset)
        addLayer(layer)
        return layer.id
    }
    fun addAdjustment() =
        addLayer(newLayer(LayerType.ADJUSTMENT, nextName("Adjustment Layer"), time, remaining(), COMP_W, COMP_H))
    fun addText() {
        val base = newLayer(LayerType.TEXT, "Text", time, remaining(), 800f, 200f, text = "Text", color = 0xFFFFFFFF.toInt())
        val (w, h) = com.kinetic.app.ui.TextEngine.autoFit(base)
        addLayer(base.withBox(w, h))
    }
    fun addShape(
        shapeName: String = "Rectangle",
        points: List<VectorPoint> = listOf(VectorPoint(0f, 0f), VectorPoint(1f, 0f), VectorPoint(1f, 1f), VectorPoint(0f, 1f))
    ) {
        val base = newLayer(LayerType.SHAPE, nextName(shapeName), time, remaining(), 400f, 400f)
        val pointProps = mutableMapOf<PropId, Prop>()
        points.forEachIndexed { index, point ->
            PropId.vectorPoint(index, 'X')?.let { pointProps[it] = Prop(point.x) }
            PropId.vectorPoint(index, 'Y')?.let { pointProps[it] = Prop(point.y) }
        }
        val layer = base.copy(shapeKind = shapeName, vectorPoints = points, props = base.props + pointProps)
        addLayer(layer)
    }

    fun updateShapePoint(layerId: String, index: Int, x: Float? = null, y: Float? = null) {
        if (x != null) selectProp(PropId.vectorPoint(index, 'X'))
        if (y != null) selectProp(PropId.vectorPoint(index, 'Y'))
        val t = keyTime(layerId)
        val eps = frame / 2f
        updateLayer(layerId, push = false) { layer ->
            val currentPoints = layer.vectorPoints.ifEmpty {
                listOf(VectorPoint(0f, 0f), VectorPoint(1f, 0f), VectorPoint(1f, 1f), VectorPoint(0f, 1f))
            }
            if (layer.type != LayerType.SHAPE || index !in currentPoints.indices) layer
            else {
                val old = currentPoints[index]
                var nextProps = layer.props
                x?.let { value ->
                    val id = PropId.vectorPoint(index, 'X')
                    if (id != null) nextProps = nextProps + (id to (nextProps[id] ?: Prop(old.x)).withValueAt(t, value, eps))
                }
                y?.let { value ->
                    val id = PropId.vectorPoint(index, 'Y')
                    if (id != null) nextProps = nextProps + (id to (nextProps[id] ?: Prop(old.y)).withValueAt(t, value, eps))
                }
                val baseX = PropId.vectorPoint(index, 'X')?.let { nextProps[it]?.base } ?: old.x
                val baseY = PropId.vectorPoint(index, 'Y')?.let { nextProps[it]?.base } ?: old.y
                layer.copy(
                    props = nextProps,
                    vectorPoints = currentPoints.toMutableList().also { points ->
                        points[index] = VectorPoint(baseX, baseY)
                    }
                )
            }
        }
    }

    fun updateMasks(layerId: String, push: Boolean = true, f: (List<LayerMask>) -> List<LayerMask>) {
        updateLayer(layerId, push = push) { layer ->
            val next = f(layer.masks)
            layer.copy(maskEnabled = next.isNotEmpty(), masks = next)
        }
    }

    fun editMask(layerId: String, maskId: String, push: Boolean = true, f: (LayerMask) -> LayerMask) {
        updateLayer(layerId, push = push) { layer ->
            layer.copy(maskEnabled = true, masks = layer.masks.map { if (it.id == maskId) f(it) else it })
        }
    }

    fun addMask(layerId: String, mask: LayerMask): String {
        updateMasks(layerId) { list -> list + mask.copy(name = "Mask ${list.size + 1}") }
        return mask.id
    }

    fun addMedia(type: LayerType, name: String, uri: String, w: Int, h: Int, length: Float?) {
        val lw: Float
        val lh: Float
        if (type == LayerType.AUDIO) {
            lw = 0f; lh = 0f
        } else if (w <= 0 || h <= 0) {
            lw = COMP_W; lh = COMP_H
        } else {
            val s = minOf(COMP_W / w, COMP_H / h)
            lw = w * s; lh = h * s
        }
        val isTimed = type == LayerType.VIDEO || type == LayerType.AUDIO
        val dur = if (isTimed) (length ?: 5f).coerceAtLeast(0.1f) else remaining()
        val src = if (isTimed) dur else Float.POSITIVE_INFINITY
        addLayer(newLayer(type, name, time, dur, lw, lh, uri, src))
    }

    fun extractAudio(id: String) {
        val source = layers.firstOrNull { it.id == id } ?: return
        if (source.type != LayerType.VIDEO || source.uri == null) return
        val audio = newLayer(LayerType.AUDIO, nextName("Extracted Audio"), source.start,
            source.duration, 0f, 0f, source.uri, source.srcLength).let { layer ->
            layer.copy(
                srcOffset = source.srcOffset,
                linkedLayerId = source.id,
                speed = source.speed,
                props = layer.props + mapOf(
                    PropId.SPEED to source.p(PropId.SPEED),
                    PropId.VOLUME to source.p(PropId.VOLUME)
                )
            )
        }
        commit { layers ->
            listOf(audio) + layers.map { layer ->
                if (layer.id == source.id) layer.copy(
                    volume = 0f,
                    props = layer.props + (PropId.VOLUME to Prop(0f))
                ) else layer
            }
        }
        select(audio.id)
    }

    fun addMediaTrimmed(type: LayerType, name: String, uri: String, w: Int, h: Int, sourceLength: Float?, trimStart: Float, trimEnd: Float) {
        val startOffset = trimStart.coerceAtLeast(0f)
        val endOffset = trimEnd.coerceAtLeast(startOffset + 0.1f)
        val duration = (endOffset - startOffset).coerceAtLeast(0.1f)
        val layerWidth: Float
        val layerHeight: Float
        if (type == LayerType.AUDIO) {
            layerWidth = 0f; layerHeight = 0f
        } else if (w <= 0 || h <= 0) {
            layerWidth = COMP_W; layerHeight = COMP_H
        } else {
            val scale = minOf(COMP_W / w, COMP_H / h)
            layerWidth = w * scale; layerHeight = h * scale
        }
        val layer = newLayer(type, name, time, duration, layerWidth, layerHeight, uri,
            sourceLength ?: Float.POSITIVE_INFINITY).copy(srcOffset = if (type == LayerType.IMAGE) 0f else startOffset)
        addLayer(layer)
    }

    fun deleteLayer(id: String) {
        val children = layers.filter { it.parentId == id }.map { it.id }
        // Detach children through the same world-transform compensation used by
        // the parenting UI; simply clearing parentId makes them jump in preview.
        children.forEach { childId -> setParent(childId, null) }
        commit { ls -> ls.filter { it.id != id } }
        fixSelection()
    }

    fun duplicate(id: String) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val c = l.copy(id = UUID.randomUUID().toString(), name = l.name + " copy")
        commit { ls -> ls.flatMap { if (it.id == id) listOf(c, it) else listOf(it) } }
        select(c.id)
    }

    fun splitSelected() {
        val l = selected ?: return
        val t = time
        if (t <= l.start + frame || t >= l.end - frame) return
        val rightId = UUID.randomUUID().toString()
        val elapsedAtSplit = l.sourceElapsedAt(t)
        val totalSourceSpan = l.sourceElapsedAt(l.end)
        // Reverse clips split their source interval from the opposite end:
        // the left segment keeps the high source range; the right keeps the low range.
        val a = l.copy(
            duration = t - l.start,
            srcOffset = if (l.reverse) l.srcOffset + totalSourceSpan - elapsedAtSplit else l.srcOffset
        )
        val b = l.copy(
            id = rightId, start = t,
            duration = l.end - t,
            srcOffset = if (l.reverse) l.srcOffset else l.srcOffset + elapsedAtSplit
        )
        // Extracted audio is an independent timeline layer. Cutting its
        // originating video must never split or otherwise alter the audio.
        commit { ls ->
            ls.flatMap { item ->
                if (item.id == l.id) listOf(b, a) else listOf(item)
            }
        }
        select(b.id)
    }

    fun toggleVisible(id: String) = updateLayer(id) { it.copy(visible = !it.visible) }

    fun toggleScaleLink(id: String) = updateLayer(id) { layer ->
        val linked = !layer.scaleLinked
        if (linked) layer.copy(scaleLinked = true, props = layer.props + (PropId.SCALE_Y to layer.p(PropId.SCALE_X)))
        else layer.copy(scaleLinked = false)
    }

    fun renameLayer(id: String, name: String) = updateLayer(id) { it.copy(name = name) }

    fun setText(id: String, text: String) = updateLayer(id) { it.copy(text = text, name = text.ifBlank { "Text" }) }

    /** Reorder without snapshot (call beginEdit() at gesture start). dir = +1 moves down, -1 up. */
    fun moveLayer(id: String, dir: Int) {
        val i = layers.indexOfFirst { it.id == id }
        val j = i + dir
        if (i < 0 || j !in layers.indices) return
        val m = layers.toMutableList()
        val tmp = m[i]; m[i] = m[j]; m[j] = tmp
        layers = m
    }

    /**
     * Move a clip and its animation as one timeline object. Property and effect
     * keyframe times are composition-time values, so they must follow the clip
     * when its start position changes; otherwise the animation is left behind.
     */
    fun moveClip(id: String, dt: Float) {
        val original = layers.firstOrNull { it.id == id } ?: return
        val nextStart = max(0f, original.start + dt)
        val actualDelta = nextStart - original.start
        if (abs(actualDelta) < 0.0001f) return

        updateLayer(id, push = false) { it.movedBy(actualDelta) }
    }

    /**
     * The layer shifted in time with everything that belongs to it: property and effect
     * keyframes and pre-comp contents all use composition time.
     */
    private fun Layer.movedBy(delta: Float): Layer {
        if (delta == 0f) return this
        fun List<Keyframe>.shifted() = map { it.copy(t = it.t + delta) }
        return copy(
            start = start + delta,
            props = props.mapValues { (_, prop) -> if (prop.keys.isEmpty()) prop else prop.copy(keys = prop.keys.shifted()) },
            effectStack = effectStack.map { effect ->
                if (effect.parameterKeys.isEmpty()) effect
                else effect.copy(parameterKeys = effect.parameterKeys.mapValues { (_, keys) -> keys.shifted() })
            },
            precompLayers = precompLayers.map { it.movedBy(delta) }
        )
    }

    fun trimRight(id: String, dt: Float) = updateLayer(id, push = false) { l ->
        val maxSource = if (l.srcLength.isFinite()) {
            if (l.reverse) (l.srcOffset + l.sourceElapsedAt(l.end)).coerceAtLeast(0f)
            else (l.srcLength - l.srcOffset).coerceAtLeast(0f)
        } else Float.POSITIVE_INFINITY
        val maxDuration = if (maxSource.isFinite()) maxSource / l.speedAt(l.end).coerceAtLeast(0.1f) else Float.POSITIVE_INFINITY
        val nextDuration = (l.duration + dt).coerceIn(0.1f, max(0.1f, maxDuration))
        val sourceDelta = (nextDuration - l.duration) * l.speedAt(l.end)
        l.copy(duration = nextDuration, srcOffset = if (l.reverse) (l.srcOffset - sourceDelta).coerceAtLeast(0f) else l.srcOffset)
    }

    fun trimLeft(id: String, dt: Float, push: Boolean = true) = updateLayer(id, push) { l ->
        val sourceBefore = if (l.reverse && l.srcLength.isFinite())
            (l.srcLength - l.srcOffset - l.sourceElapsedAt(l.end)).coerceAtLeast(0f)
        else l.srcOffset
        val lo = max(-sourceBefore, -l.start)
        val hi = l.duration - 0.1f
        val d = dt.coerceIn(lo, max(lo, hi))
        val sourceDelta = if (d >= 0f) l.sourceElapsedAt(l.start + d) else d * l.speedAt(l.start)
        l.copy(
            start = l.start + d,
            duration = l.duration - d,
            srcOffset = if (l.reverse) l.srcOffset else (l.srcOffset + sourceDelta).coerceAtLeast(0f)
        )
    }

    /**
     * Move the selected clip so either its start or end aligns with the playhead.
     * When aligning the end before time zero, shorten only as much as needed to
     * keep the clip inside the composition.
     */
    fun bringLayerToPlayhead(id: String, alignEnd: Boolean) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val target = time.coerceIn(0f, duration)
        if (alignEnd && target < frame) return
        val nextDuration = if (alignEnd) minOf(l.duration, target) else l.duration
        val nextStart = if (alignEnd) target - nextDuration else target
        val sourceDelta = (nextDuration - l.duration) * l.speedAt(l.end)
        updateLayer(id) {
            it.movedBy(nextStart.coerceAtLeast(0f) - it.start).copy(
                duration = nextDuration,
                srcOffset = if (it.reverse) (it.srcOffset - sourceDelta).coerceAtLeast(0f) else it.srcOffset
            )
        }
    }

    fun moveLayerStartToPlayhead(id: String) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val target = time.coerceIn(0f, duration)
        if (target >= l.end - frame) return
        val delta = target - l.start
        val maxSource = if (l.srcLength.isFinite()) (l.srcLength - l.srcOffset).coerceAtLeast(frame) else Float.POSITIVE_INFINITY
        val nextDuration = minOf(l.duration - delta, maxSource).coerceAtLeast(frame)
        updateLayer(id) {
            val sourceDelta = if (delta >= 0f) it.sourceElapsedAt(target) else delta * it.speedAt(it.start)
            it.copy(
                start = target,
                duration = nextDuration,
                srcOffset = if (it.reverse) it.srcOffset else (it.srcOffset + sourceDelta).coerceAtLeast(0f)
            )
        }
    }

    fun moveLayerEndToPlayhead(id: String) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val target = time.coerceAtLeast(l.start + frame)
        val requested = target - l.start
        val maxSource = if (l.srcLength.isFinite()) {
            if (l.reverse) l.srcOffset + l.sourceElapsedAt(l.end) else l.srcLength - l.srcOffset
        } else Float.POSITIVE_INFINITY
        val maxDuration = if (maxSource.isFinite()) maxSource / l.speedAt(l.end).coerceAtLeast(0.1f) else Float.POSITIVE_INFINITY
        val nextDuration = requested.coerceIn(frame, maxDuration)
        val sourceDelta = (nextDuration - l.duration) * l.speedAt(l.end)
        updateLayer(id) {
            it.copy(
                duration = nextDuration,
                srcOffset = if (it.reverse) (it.srcOffset - sourceDelta).coerceAtLeast(0f) else it.srcOffset
            )
        }
    }

    fun extendLayerToPlayhead(id: String) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val target = time.coerceIn(0f, duration)
        when {
            target > l.end + frame -> {
                val maxDuration = if (l.srcLength.isFinite()) {
                    val maxSource = if (l.reverse) l.srcOffset + l.sourceElapsedAt(l.end) else l.srcLength - l.srcOffset
                    (maxSource / l.speedAt(l.end).coerceAtLeast(0.1f)).coerceAtLeast(l.duration)
                } else {
                    (duration - l.start).coerceAtLeast(l.duration)
                }
                val nextDuration = (target - l.start).coerceIn(l.duration, maxDuration)
                val sourceDelta = (nextDuration - l.duration) * l.speedAt(l.end)
                updateLayer(id) {
                    it.copy(
                        duration = nextDuration,
                        srcOffset = if (it.reverse) (it.srcOffset - sourceDelta).coerceAtLeast(0f) else it.srcOffset
                    )
                }
            }
            target < l.start - frame -> {
                // Extend left only through source media that exists before the current in-point.
                val availableBefore = if (l.srcLength.isFinite()) {
                    if (l.reverse) (l.srcLength - l.srcOffset - l.sourceElapsedAt(l.end)).coerceAtLeast(0f)
                    else l.srcOffset.coerceAtLeast(0f)
                } else l.start
                val extendBy = minOf(l.start - target, availableBefore, l.start)
                if (extendBy <= 0f) return
                updateLayer(id) {
                    it.copy(
                        start = it.start - extendBy,
                        duration = it.duration + extendBy,
                        srcOffset = if (!it.reverse && it.srcLength.isFinite()) (it.srcOffset - extendBy).coerceAtLeast(0f) else it.srcOffset
                    )
                }
            }
        }
    }

    /**
     * 3D reparent (cameras, 3D nulls, 3D layers): re-solves X/Y/Z position at every relevant key time so the
     * layer stays put in world space instead of jumping to the new parent's space.
     */
    private fun reparent3D(layer: Layer, parentId: String?, byId: Map<String, Layer>): Layer {
        val newParent = parentId?.let { byId[it] }
        val axes = positionAxes.associateWith { layer.p(it) }
        val poiAxes = if (layer.type == LayerType.CAMERA)
            listOf(PropId.CAM_POI_X, PropId.CAM_POI_Y, PropId.CAM_POI_Z) else emptyList()
        val times = mutableListOf<Float>()
        axes.values.forEach { prop -> times += prop.keys.map { it.t } }
        poiAxes.forEach { id -> times += layer.p(id).keys.map { it.t } }
        if (layer.type == LayerType.CAMERA) {
            listOf(PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION).forEach { id ->
                times += layer.p(id).keys.map { it.t }
            }
        }
        fun addAncestors(firstId: String?) {
            var cur = firstId; var depth = 0
            while (cur != null && depth++ < 16) {
                val a = byId[cur] ?: break
                a.props.filterKeys { it in positionAxes || it == PropId.SCALE_X || it == PropId.SCALE_Y ||
                    it == PropId.ROTATION || it == PropId.ROTATION_X || it == PropId.ROTATION_Y ||
                    it == PropId.ANCHOR_X || it == PropId.ANCHOR_Y ||
                    it == PropId.CAM_POI_X || it == PropId.CAM_POI_Y || it == PropId.CAM_POI_Z
                }.values.forEach { prop -> times += prop.keys.map { it.t } }
                cur = a.parentId
            }
        }
        addAncestors(layer.parentId); addAncestors(parentId)
        val keyTimes = times.filter { it.isFinite() && it >= 0f }.distinct().sorted()
        val sampleTimes = if (keyTimes.isEmpty()) listOf(time) else keyTimes
        val solved = sampleTimes.map { t -> t to localPositionUnderParent(layer, newParent, t, byId) }
        val updatedAxes = positionAxes.mapIndexed { index, id ->
            val prop = axes.getValue(id)
            if (keyTimes.isEmpty()) id to Prop(solved[0].second[index])
            else id to prop.copy(base = solved[0].second[index], keys = solved.map { (t, v) ->
                val template = prop.keys.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= frame / 2f }
                (template?.copy(t = t) ?: Keyframe(t, 0f)).copy(v = v[index])
            })
        }.toMap()
        val updatedPoiAxes = if (poiAxes.isEmpty()) emptyMap() else {
            val oldParent = layer.parentId?.let { byId[it] }
            poiAxes.mapIndexed { index, id ->
                val prop = layer.p(id)
                val solvedPoi = sampleTimes.map { t ->
                    val poi = poiAxes.map { layer.p(it).valueAt(t) }
                    val worldPoi = if (oldParent != null) {
                        val oldSpace = childSpaceWorld4(oldParent, t, byId)
                        transformPoint4(oldSpace, poi[0], poi[1], poi[2])
                    } else floatArrayOf(poi[0], poi[1], poi[2])
                    val inverse = newParent?.let { invert4(childSpaceWorld4(it, t, byId)) }
                    val localPoi = if (inverse != null)
                        transformPoint4(inverse, worldPoi[0], worldPoi[1], worldPoi[2]) else worldPoi
                    t to localPoi[index]
                }
                val updated = if (keyTimes.isEmpty()) Prop(solvedPoi.first().second) else prop.copy(
                    base = solvedPoi.first().second,
                    keys = solvedPoi.map { (t, value) ->
                        val template = prop.keys.minByOrNull { abs(it.t - t) }
                            ?.takeIf { abs(it.t - t) <= frame / 2f }
                        (template?.copy(t = t) ?: Keyframe(t, value)).copy(v = value)
                    }
                )
                id to updated
            }.toMap()
        }
        val updatedCameraRotation = if (layer.type != LayerType.CAMERA || layer.cameraTwoNode) emptyMap() else {
            fun rotationOnly(matrix: FloatArray): Array<FloatArray> {
                fun len(x: Float, y: Float, z: Float) =
                    kotlin.math.sqrt((x * x + y * y + z * z).toDouble()).toFloat().coerceAtLeast(1e-6f)
                val sx = len(matrix[0], matrix[4], matrix[8])
                val sy = len(matrix[1], matrix[5], matrix[9])
                val sz = len(matrix[2], matrix[6], matrix[10])
                return arrayOf(
                    floatArrayOf(matrix[0] / sx, matrix[1] / sy, matrix[2] / sz),
                    floatArrayOf(matrix[4] / sx, matrix[5] / sy, matrix[6] / sz),
                    floatArrayOf(matrix[8] / sx, matrix[9] / sy, matrix[10] / sz)
                )
            }
            val rotationIds = listOf(PropId.ROTATION_X, PropId.ROTATION_Y, PropId.ROTATION)
            val solvedRotations = sampleTimes.map { t ->
                val worldRotation = rotationOnly(layerWorld4(layer, t, byId))
                val parentRotation = newParent?.let { rotationOnly(childSpaceWorld4(it, t, byId)) }
                    ?: arrayOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f))
                val localRotation = Array(3) { row ->
                    FloatArray(3) { col ->
                        parentRotation[0][row] * worldRotation[0][col] +
                            parentRotation[1][row] * worldRotation[1][col] +
                            parentRotation[2][row] * worldRotation[2][col]
                    }
                }
                val yAngle = Math.asin((-localRotation[2][0]).coerceIn(-1f, 1f).toDouble()).toFloat()
                val cosY = Math.cos(yAngle.toDouble()).toFloat()
                val xAngle: Float
                val zAngle: Float
                if (kotlin.math.abs(cosY) > 1e-5f) {
                    xAngle = Math.atan2(localRotation[2][1].toDouble(), localRotation[2][2].toDouble()).toFloat()
                    zAngle = Math.atan2(localRotation[1][0].toDouble(), localRotation[0][0].toDouble()).toFloat()
                } else {
                    xAngle = 0f
                    zAngle = Math.atan2((-localRotation[0][1]).toDouble(), localRotation[1][1].toDouble()).toFloat()
                }
                floatArrayOf(
                    Math.toDegrees(xAngle.toDouble()).toFloat(),
                    Math.toDegrees(yAngle.toDouble()).toFloat(),
                    Math.toDegrees(zAngle.toDouble()).toFloat()
                )
            }
            rotationIds.mapIndexed { index, id ->
                val prop = layer.p(id)
                val updated = if (keyTimes.isEmpty()) Prop(solvedRotations.first()[index]) else prop.copy(
                    base = solvedRotations.first()[index],
                    keys = sampleTimes.mapIndexed { sampleIndex, t ->
                        val template = prop.keys.minByOrNull { abs(it.t - t) }
                            ?.takeIf { abs(it.t - t) <= frame / 2f }
                        (template?.copy(t = t) ?: Keyframe(t, solvedRotations[sampleIndex][index]))
                            .copy(v = solvedRotations[sampleIndex][index])
                    }
                )
                id to updated
            }.toMap()
        }
        return syncPositionKeyframes(layer.copy(
            parentId = parentId,
            props = layer.props + updatedAxes + updatedPoiAxes + updatedCameraRotation
        ))
    }

    /** Reparent without changing the child's current world-space position or keyed motion. */
    fun setParent(childId: String, parentId: String?) {
        val byId = layers.associateBy { it.id }
        if (parentId == childId || parentId?.let { byId[it]?.let { p -> isDescendantOf(p, childId, byId) } } == true) return
        commit { ls ->
            ls.map { layer ->
                if (layer.id != childId) layer else if (
                    layer.is3D || layer.type == LayerType.CAMERA || layer.type == LayerType.PARTICULAR
                ) reparent3D(layer, parentId, byId) else {
                    val px = layer.p(PropId.POS_X)
                    val py = layer.p(PropId.POS_Y)
                    val sampleTimes = mutableListOf<Float>()
                    sampleTimes += px.keys.map { it.t }
                    sampleTimes += py.keys.map { it.t }

                    fun collectAncestorTimes(firstId: String?) {
                        var currentId = firstId
                        var depth = 0
                        while (currentId != null && depth++ < 16) {
                            val ancestor = byId[currentId] ?: break
                            val transformIds = setOf(
                                PropId.POS_X, PropId.POS_Y, PropId.POS_Z,
                                PropId.ANCHOR_X, PropId.ANCHOR_Y,
                                PropId.SCALE_X, PropId.SCALE_Y,
                                PropId.ROTATION, PropId.ROTATION_X, PropId.ROTATION_Y
                            )
                            ancestor.props.filterKeys { it in transformIds }.values
                                .forEach { prop -> sampleTimes += prop.keys.map { it.t } }
                            currentId = ancestor.parentId
                        }
                    }
                    collectAncestorTimes(layer.parentId)
                    collectAncestorTimes(parentId)
                    val times = sampleTimes.filter { it.isFinite() && it >= 0f }.distinct().sorted()

                    fun mappedPositionAt(sampleTime: Float): FloatArray {
                        val point = floatArrayOf(
                            layer.p(PropId.ANCHOR_X).valueAt(sampleTime),
                            layer.p(PropId.ANCHOR_Y).valueAt(sampleTime)
                        )
                        layerMatrix(layer, sampleTime, byId).mapPoints(point)
                        val targetParent = parentId?.let { byId[it] }
                        if (targetParent != null) {
                            val parentMatrix = layerMatrix(targetParent, sampleTime, byId)
                            parentMatrix.preTranslate(
                                targetParent.p(PropId.ANCHOR_X).valueAt(sampleTime),
                                targetParent.p(PropId.ANCHOR_Y).valueAt(sampleTime)
                            )
                            val inverse = Matrix()
                            if (parentMatrix.invert(inverse)) inverse.mapPoints(point)
                        }
                        return point
                    }

                    val basePoint = mappedPositionAt(if (times.isEmpty()) time else 0f)
                    val xKeys = times.map { sampleTime ->
                        val template = px.keys.minByOrNull { abs(it.t - sampleTime) }
                            ?.takeIf { abs(it.t - sampleTime) <= frame / 2f }
                        (template?.copy(t = sampleTime) ?: Keyframe(sampleTime, 0f))
                            .copy(v = mappedPositionAt(sampleTime)[0])
                    }
                    val yKeys = times.map { sampleTime ->
                        val template = py.keys.minByOrNull { abs(it.t - sampleTime) }
                            ?.takeIf { abs(it.t - sampleTime) <= frame / 2f }
                        (template?.copy(t = sampleTime) ?: Keyframe(sampleTime, 0f))
                            .copy(v = mappedPositionAt(sampleTime)[1])
                    }
                    val props = layer.props + mapOf(
                        PropId.POS_X to px.copy(base = basePoint[0], keys = xKeys),
                        PropId.POS_Y to py.copy(base = basePoint[1], keys = yKeys)
                    )
                    val updated = layer.copy(parentId = parentId, props = props)
                    syncPositionKeyframes(updated)
                }
            }
        }
    }

    // ---------- properties / keyframes ----------
    /**
     * Retimes the selected layer as one timeline object. The source in-point stays
     * fixed; duration, property keys and EffectCraft keys move together so speeding
     * a trimmed segment cannot reveal footage that was cut away.
     */
    /** Speeds a clip up or down so the chosen edge lands on the playhead, keeping the same footage. */
    fun fitSpeedToPlayhead(id: String, fromStart: Boolean) {
        val l = layers.firstOrNull { it.id == id } ?: return
        val playhead = time
        val length = if (fromStart) l.end - playhead else playhead - l.start
        if (length < frame || abs(length - l.duration) < frame / 2f) return
        beginEdit()
        setLayerSpeed(id, l.speedAt(playhead) * l.duration / length)
        if (fromStart) bringLayerToPlayhead(id, alignEnd = false)
    }

    /** Swaps in footage that is [factor] times longer, stretching the clip and its keyframes to match. */
    fun applySlowMotion(id: String, uri: String, factor: Int) {
        val before = layers.firstOrNull { it.id == id } ?: return
        val k = factor.toFloat()
        beginEdit()
        // Retime as a slow-down, then give the speed back: the new file already carries the slow motion.
        setLayerSpeed(id, before.speedAt(before.start) / k)
        updateLayer(id, false) { l ->
            val speed = l.p(PropId.SPEED)
            l.copy(uri = uri, speed = before.speed, srcOffset = before.srcOffset * k, srcLength = before.srcLength * k,
                props = l.props + (PropId.SPEED to speed.copy(base = speed.base * k, keys = speed.keys.map { it.copy(v = it.v * k) })))
        }
    }

    private fun setLayerSpeed(layerId: String, requestedSpeed: Float) {
        val selectedLayer = layers.firstOrNull { it.id == layerId } ?: return
        // Extracted audio is explicitly linked to its video source, so either
        // layer can drive the same retime operation.
        val owner = selectedLayer.linkedLayerId?.let { sourceId ->
            layers.firstOrNull { it.id == sourceId }
        } ?: selectedLayer
        val targetSpeed = requestedSpeed.takeIf { it.isFinite() }?.coerceAtLeast(0.000001f) ?: return
        val oldSpeed = owner.speedAt(time)
        val requestedFactor = targetSpeed / oldSpeed
        if (!requestedFactor.isFinite() || requestedFactor <= 0f ||
            abs(requestedFactor - 1f) < 0.0001f
        ) return

        val byId = layers.associateBy { it.id }
        val relatedIds = layers.filter { candidate ->
            candidate.id == owner.id ||
                isDescendantOf(candidate, owner.id, byId) ||
                isDescendantOf(owner, candidate.id, byId)
        }.mapTo(mutableSetOf()) { it.id }
        // Include extracted audio attached to any member of the null/parent group.
        layers.filter { candidate -> candidate.linkedLayerId?.let(relatedIds::contains) == true }
            .forEach { relatedIds += it.id }
        layers.filter { it.id in relatedIds && it.linkedLayerId != null }
            .mapNotNull { it.linkedLayerId }.forEach { relatedIds += it }

        val anchor = owner.start
        val maxFactor = layers.filter { it.id in relatedIds }
            .minOfOrNull { (it.duration / frame).coerceAtLeast(1f) } ?: 1f
        val actualFactor = requestedFactor.coerceAtMost(maxFactor)
        if (!actualFactor.isFinite() || actualFactor <= 0f ||
            abs(actualFactor - 1f) < 0.0001f
        ) return

        fun retimeTime(keyTime: Float): Float = anchor + (keyTime - anchor) / actualFactor

        live { currentLayers ->
            currentLayers.map { current ->
                if (current.id !in relatedIds) current else {
                    val newStart = retimeTime(current.start).coerceAtLeast(0f)
                    val newEnd = retimeTime(current.end).coerceAtLeast(newStart + frame)
                    val nextProps = current.props.mapValues { (id, prop) ->
                        val isSpeed = id == PropId.SPEED
                        val isTextTiming = id.name.endsWith("_DELAY") || id.name.endsWith("_DURATION")
                        prop.copy(
                            base = when {
                                isSpeed -> prop.base * actualFactor
                                isTextTiming -> prop.base / actualFactor
                                else -> prop.base
                            },
                            keys = prop.keys.map { key ->
                                key.copy(
                                    t = retimeTime(key.t),
                                    v = when {
                                        isSpeed -> key.v * actualFactor
                                        isTextTiming -> key.v / actualFactor
                                        else -> key.v
                                    }
                                )
                            }.sortedBy { it.t }
                        )
                    }
                    val nextEffects = current.effectStack.map { effect ->
                        effect.copy(parameterKeys = effect.parameterKeys.mapValues { (_, keys) ->
                            keys.map { key -> key.copy(t = retimeTime(key.t)) }.sortedBy { it.t }
                        })
                    }
                    val nextLayer = current.copy(
                        start = newStart,
                        duration = (newEnd - newStart).coerceAtLeast(frame),
                        speed = current.speed * actualFactor,
                        props = nextProps,
                        effectStack = nextEffects
                    )
                    if (current.reverse) {
                        val originalHighSource = current.srcOffset + current.sourceElapsedAt(current.end)
                        val retimedSourceSpan = nextLayer.sourceElapsedAt(nextLayer.end)
                        nextLayer.copy(srcOffset = (originalHighSource - retimedSourceSpan).coerceAtLeast(0f))
                    } else nextLayer
                }
            }
        }
        // Keep the playhead attached to the same point in the retimed group.
        if (time in owner.start..owner.end) time = retimeTime(time).coerceAtLeast(0f)
    }

    /** Live change (no snapshot). Call beginEdit() once at the start of a scrub. */
    private fun keyTime(layer: Layer): Float = time.coerceIn(layer.start, max(layer.start, layer.end))

    private fun keyTime(layerId: String): Float = layers.firstOrNull { it.id == layerId }?.let { keyTime(it) } ?: time

    private fun clampKeyTime(layer: Layer, time: Float, previous: Float, next: Float): Float {
        val low = max(previous, layer.start)
        val high = minOf(next, layer.end)
        return time.coerceIn(low, max(low, high)).coerceIn(layer.start, max(layer.start, layer.end))
    }

    fun transformLayer(layerId: String, values: Map<PropId, Float>) {
        updateLayer(layerId, push = false) { l ->
            val t = keyTime(l)
            var next = l.props
            values.forEach { (id, v) -> next = next + (id to l.p(id).withValueAt(t, v, frame / 2f)) }
            var result = l.copy(props = next)
            if (values.keys.any { isPositionAxis(it) }) result = syncPositionKeyframes(result)
            if (values.keys.any { isRotationAxis(it) }) result = syncRotationKeyframes(result)
            result
        }
    }

    fun setPropValue(layerId: String, id: PropId, value: Float) {
        if (id == PropId.SPEED) {
            val selectedLayer = layers.firstOrNull { it.id == layerId } ?: return
            val owner = selectedLayer.linkedLayerId?.let { sourceId ->
                layers.firstOrNull { it.id == sourceId }
            } ?: selectedLayer
            val target = value.takeIf { it.isFinite() }?.coerceAtLeast(0.000001f) ?: return
            val speedProp = owner.p(PropId.SPEED)
            if (speedProp.keys.isNotEmpty()) {
                // Animated time-remap edits are keyframe value edits, not global
                // layer retimes. Preserve every other speed key exactly as authored.
                val editTime = keyTime(owner)
                val eps = frame / 2f
                updateLayer(owner.id, push = false) { current ->
                    val updated = current.p(PropId.SPEED).withValueAt(editTime, target, eps)
                    val nextLayer = current.copy(props = current.props + (PropId.SPEED to updated))
                    if (current.reverse) {
                        val originalHighSource = current.srcOffset + current.sourceElapsedAt(current.end)
                        val retimedSourceSpan = nextLayer.sourceElapsedAt(nextLayer.end)
                        nextLayer.copy(srcOffset = (originalHighSource - retimedSourceSpan).coerceAtLeast(0f))
                    } else nextLayer
                }
            } else {
                // A non-animated speed change remains a whole-layer retime.
                setLayerSpeed(layerId, target)
            }
            return
        }
        if (!value.isFinite()) return
        val v = when (id) {
            PropId.CAM_ZOOM -> value.coerceAtLeast(0.001f)
            PropId.PARTICLE_LIFETIME -> value.coerceAtLeast(0.001f)
            PropId.PARTICLE_TAIL_SEGMENTS -> value.coerceAtLeast(1f)
            PropId.PARTICLE_RATE, PropId.PARTICLE_PREROLL -> value.coerceAtLeast(0f)
            else -> value
        }
        val t = keyTime(layerId)
        val eps = frame / 2f
        updateLayer(layerId, push = false) { l ->
            var next = l.props + (id to l.p(id).withValueAt(t, v, eps))

            if (l.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                next = next + (other to l.p(other).withValueAt(t, v, eps))
            }
            val result = l.copy(props = next)
            if (id.isTextProp && l.type == LayerType.TEXT) {
                val (bw, bh) = com.kinetic.app.ui.TextEngine.autoFit(result)
                result.withBox(bw, bh)
            } else if (isPositionAxis(id)) syncPositionKeyframes(result) else if (isRotationAxis(id)) syncRotationKeyframes(result) else result
        }
    }

    fun toggleStopwatch(layerId: String, id: PropId) {
        val t = keyTime(layerId)
        updateLayer(layerId) { l ->
            if (isPositionAxis(id)) {
                val axes = positionAxes.associateWith { l.p(it) }
                val disable = axes.values.any { it.animated }
                val next = axes.mapValues { (_, prop) ->
                    if (disable) Prop(prop.valueAt(t))
                    else if (prop.keys.any { abs(it.t - t) <= frame / 2f }) prop
                    else prop.copy(keys = (prop.keys + Keyframe(t, prop.valueAt(t))).sortedBy { it.t })
                }
                syncPositionKeyframes(l.copy(props = l.props + next))
            } else if (isRotationAxis(id)) {
                val axes = rotationAxes.associateWith { l.p(it) }
                val disable = axes.values.any { it.animated }
                val next = axes.mapValues { (_, prop) ->
                    if (disable) Prop(prop.valueAt(t))
                    else if (prop.keys.any { abs(it.t - t) <= frame / 2f }) prop
                    else prop.copy(keys = (prop.keys + Keyframe(t, prop.valueAt(t))).sortedBy { it.t })
                }
                syncRotationKeyframes(l.copy(props = l.props + next))
            } else {
                val p = l.p(id)
                val np = if (p.animated) Prop(p.valueAt(t)) else Prop(p.base, listOf(Keyframe(t, p.base)))
                var next = l.props + (id to np)
                if (l.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                    val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                    next = next + (other to np)
                }
                l.copy(props = next)
            }
        }
        selectedKey = -1
    }

    fun toggleKeyAtTime(layerId: String, id: PropId) {
        val t = keyTime(layerId)
        val eps = frame / 2f
        updateLayer(layerId) { l ->
            fun toggleAt(prop: Prop): Prop {
                val idx = prop.keys.indexOfFirst { abs(it.t - t) <= eps }
                return if (idx >= 0) {
                    val remaining = prop.keys.filterIndexed { i, _ -> i != idx }
                    if (remaining.isEmpty()) Prop(prop.keys[idx].v) else prop.copy(keys = remaining)
                } else prop.copy(keys = (prop.keys + Keyframe(t, prop.valueAt(t))).sortedBy { it.t })
            }
            if (isPositionAxis(id)) {
                val axes = positionAxes.associateWith { l.p(it) }
                val exists = axes.values.any { prop -> prop.keys.any { abs(it.t - t) <= eps } }
                val next = axes.mapValues { (_, prop) ->
                    if (exists) {
                        val remaining = prop.keys.filterNot { abs(it.t - t) <= eps }
                        if (remaining.isEmpty()) Prop(prop.keys.firstOrNull()?.v ?: prop.base)
                        else prop.copy(keys = remaining)
                    } else toggleAt(prop)
                }
                syncPositionKeyframes(l.copy(props = l.props + next))
            } else if (isRotationAxis(id)) {
                val axes = rotationAxes.associateWith { l.p(it) }
                val exists = axes.values.any { prop -> prop.keys.any { abs(it.t - t) <= eps } }
                val next = axes.mapValues { (_, prop) ->
                    if (exists) {
                        val remaining = prop.keys.filterNot { abs(it.t - t) <= eps }
                        if (remaining.isEmpty()) Prop(prop.keys.firstOrNull()?.v ?: prop.base)
                        else prop.copy(keys = remaining)
                    } else toggleAt(prop)
                }
                syncRotationKeyframes(l.copy(props = l.props + next))
            } else {
                val np = toggleAt(l.p(id))
                var next = l.props + (id to np)
                if (l.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                    val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                    next = next + (other to np)
                }
                l.copy(props = next)
            }
        }
        selectedKey = -1
    }

    fun jumpKey(layerId: String, id: PropId, dir: Int) {
        val p = layers.firstOrNull { it.id == layerId }?.p(id) ?: return
        val eps = frame / 2f
        val target = if (dir > 0) p.keys.firstOrNull { it.t > time + eps } else p.keys.lastOrNull { it.t < time - eps }
        if (target != null) selectKey(id, p.keys.indexOf(target), target.t)
    }

    private fun replaceSpeedKey(layerId: String, index: Int, key: Keyframe, push: Boolean) {
        val selectedLayer = layers.firstOrNull { it.id == layerId } ?: return
        val owner = selectedLayer.linkedLayerId?.let { sourceId ->
            layers.firstOrNull { it.id == sourceId }
        } ?: selectedLayer
        val keys = selectedLayer.p(PropId.SPEED).keys
        if (index !in keys.indices) return
        val editedSpeed = selectedLayer.p(PropId.SPEED).copy(
            keys = keys.toMutableList().also { it[index] = key }.sortedBy { it.t }
        )
        val ownerEdited = owner.copy(props = owner.props + (PropId.SPEED to editedSpeed))
        val oldSourceSpan = owner.sourceElapsedAt(owner.end)
        val newSourceSpan = ownerEdited.sourceElapsedAt(owner.end)
        if (!oldSourceSpan.isFinite() || !newSourceSpan.isFinite() ||
            oldSourceSpan <= 0f || newSourceSpan <= 0f
        ) return
        val requestedTimeScale = oldSourceSpan / newSourceSpan
        val byId = layers.associateBy { it.id }
        val relatedIds = layers.filter { candidate ->
            candidate.id == owner.id ||
                isDescendantOf(candidate, owner.id, byId) ||
                isDescendantOf(owner, candidate.id, byId)
        }.mapTo(mutableSetOf()) { it.id }
        layers.filter { candidate -> candidate.linkedLayerId?.let(relatedIds::contains) == true }
            .forEach { relatedIds += it.id }
        val minTimeScale = layers.filter { it.id in relatedIds }
            .maxOfOrNull { frame / it.duration.coerceAtLeast(frame) } ?: 0.01f
        val timeScale = requestedTimeScale.coerceAtLeast(minTimeScale)
        if (!timeScale.isFinite() || timeScale <= 0f) return

        val anchor = owner.start
        fun mapTime(value: Float): Float = anchor + (value - anchor) * timeScale
        val remappedSpeed = editedSpeed.copy(keys = editedSpeed.keys.map { it.copy(t = mapTime(it.t)) }.sortedBy { it.t })
        live { currentLayers ->
            currentLayers.map { current ->
                if (current.id !in relatedIds) current else {
                    val isSpeedOwner = current.id == owner.id || current.linkedLayerId == owner.id
                    val nextProps = current.props.mapValues { (propId, prop) ->
                        val isSpeed = propId == PropId.SPEED
                        val isTextTiming = propId.name.endsWith("_DELAY") || propId.name.endsWith("_DURATION")
                        when {
                            isSpeed && isSpeedOwner -> remappedSpeed
                            else -> prop.copy(
                                base = when {
                                    isSpeed -> prop.base / timeScale
                                    isTextTiming -> prop.base * timeScale
                                    else -> prop.base
                                },
                                keys = prop.keys.map { item ->
                                    item.copy(
                                        t = mapTime(item.t),
                                        v = when {
                                            isSpeed -> item.v / timeScale
                                            isTextTiming -> item.v * timeScale
                                            else -> item.v
                                        }
                                    )
                                }.sortedBy { it.t }
                            )
                        }
                    }
                    val nextEffects = current.effectStack.map { effect ->
                        effect.copy(parameterKeys = effect.parameterKeys.mapValues { (_, effectKeys) ->
                            effectKeys.map { item -> item.copy(t = mapTime(item.t)) }.sortedBy { it.t }
                        })
                    }
                    val nextStart = mapTime(current.start).coerceAtLeast(0f)
                    val nextEnd = mapTime(current.end).coerceAtLeast(nextStart + frame)
                    current.copy(
                        start = nextStart,
                        duration = (nextEnd - nextStart).coerceAtLeast(frame),
                        speed = current.speed / timeScale,
                        props = nextProps,
                        effectStack = nextEffects
                    )
                }
            }
        }
        if (time in owner.start..owner.end) time = mapTime(time).coerceAtLeast(0f)
        selectedKey = remappedSpeed.keys.indexOfFirst { kotlin.math.abs(it.t - mapTime(key.t)) <= frame / 2f }
    }

    fun replaceKey(layerId: String, id: PropId, index: Int, key: Keyframe, push: Boolean) {
        if (id == PropId.SPEED) {
            replaceSpeedKey(layerId, index, key, push)
            return
        }
        updateLayer(layerId, push) { l ->
            val p = l.p(id)
            if (index !in p.keys.indices) l
            else {
                val oldKey = p.keys[index]
                val updated = p.copy(keys = p.keys.toMutableList().also { it[index] = key }.sortedBy { it.t })
                var next = l.props + (id to updated)

                if (l.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                    val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                    next = next + (other to updated)
                }
                if (isPositionAxis(id)) {
                    val grouped = updatePositionKeyGroup(l.copy(props = next), oldKey.t, key, id)
                    return@updateLayer grouped
                }
                if (isRotationAxis(id)) {
                    return@updateLayer updateRotationKeyGroup(l, oldKey.t, key, id)
                }
                val result = l.copy(props = next)
                if (id == PropId.POS_X || id == PropId.POS_Y) syncPositionKeyframes(result) else result
            }
        }
    }

    /** Move a keyframe in time only; linked Scale dimensions move their paired key too. */
    fun moveKeyTime(layerId: String, id: PropId, index: Int, time: Float) {
        if (id == PropId.SPEED) {
            val current = layers.firstOrNull { it.id == layerId } ?: return
            val keys = current.p(id).keys
            if (index !in keys.indices) return
            val previous = if (index > 0) keys[index - 1].t + frame else 0f
            val nextTime = if (index < keys.lastIndex) keys[index + 1].t - frame else duration
            replaceKey(layerId, id, index, keys[index].copy(t = clampKeyTime(current, time, previous, nextTime)), push = false)
            return
        }
        val l = layers.firstOrNull { it.id == layerId } ?: return
        val keys = l.p(id).keys
        if (index !in keys.indices) return
        val previous = if (index > 0) keys[index - 1].t + frame else 0f
        val nextTime = if (index < keys.lastIndex) keys[index + 1].t - frame else duration
        val original = keys[index]
        val moved = original.copy(t = clampKeyTime(l, time, previous, nextTime))
        val sorted = keys.toMutableList().also { it[index] = moved }.sortedBy { it.t }
        updateLayer(layerId, push = false) { layer ->
            val updated = layer.p(id).copy(keys = sorted)
            var next = layer.props + (id to updated)

            if (layer.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                next = next + (other to updated)
            }
            if (isPositionAxis(id)) {
                return@updateLayer updatePositionKeyGroup(layer, original.t, moved, id)
            }
            if (isRotationAxis(id)) {
                return@updateLayer updateRotationKeyGroup(layer, original.t, moved, id)
            }
            val result = layer.copy(props = next)
            if (id == PropId.POS_X || id == PropId.POS_Y) syncPositionKeyframes(result) else result
        }
        selectedKey = sorted.indexOf(moved)
    }

    fun addEffect(layerId: String, effectId: String): Boolean {
        val target = layers.firstOrNull { it.id == layerId } ?: return false
        if (!effectFitsLayer(effectId, target.type)) return false
        val effect = createEffect(effectId) ?: return false
        updateLayer(layerId) { layer -> layer.copy(effectStack = layer.effectStack + effect) }
        return layers.firstOrNull { it.id == layerId }?.effectStack?.any { it.id == effect.id } == true
    }

    var effectClipboard by mutableStateOf<List<EffectInstance>>(emptyList())
    var graphClipboard by mutableStateOf<Keyframe?>(null)
    var graphTarget by mutableStateOf<GraphTarget?>(null)

    private fun graphKeys(target: GraphTarget): List<Keyframe> {
        val layer = layers.firstOrNull { it.id == target.layerId } ?: return emptyList()
        return if (target.prop != null) layer.p(target.prop).keys
        else layer.effectStack.firstOrNull { it.id == target.effectId }?.parameterKeys?.get(target.parameter).orEmpty()
    }

    private fun setEasing(easing: Keyframe) {
        val target = graphTarget ?: return
        val key = graphKeys(target).getOrNull(target.segment) ?: return
        val next = key.copy(type = easing.type, x1 = easing.x1, y1 = easing.y1, x2 = easing.x2, y2 = easing.y2,
            p1 = easing.p1, p2 = easing.p2)
        if (next == key) return
        beginEdit()
        if (target.prop != null) replaceKey(target.layerId, target.prop, target.segment, next, push = false)
        else if (target.effectId != null && target.parameter != null)
            replaceEffectParameterKey(target.layerId, target.effectId, target.parameter, target.segment, next)
    }

    fun copyGraph() {
        val target = graphTarget ?: return
        graphClipboard = graphKeys(target).getOrNull(target.segment) ?: return
    }

    fun pasteGraph() {
        setEasing(graphClipboard ?: return)
    }

    fun clearGraph() {
        setEasing(Keyframe(0f, 0f, KeyType.LINEAR))
    }

    fun copyEffects(layerId: String, effectId: String? = null) {
        val stack = layers.firstOrNull { it.id == layerId }?.effectStack ?: return
        effectClipboard = if (effectId == null) stack else stack.filter { it.id == effectId }
    }

    fun pasteEffects(layerId: String, afterEffectId: String? = null): Boolean {
        val target = layers.firstOrNull { it.id == layerId } ?: return false
        val clip = effectClipboard.filter { effectFitsLayer(it.effectId, target.type) }
        if (clip.isEmpty()) return false
        val copies = clip.map { it.copy(id = java.util.UUID.randomUUID().toString()) }
        updateLayer(layerId) { l ->
            val at = afterEffectId?.let { id -> l.effectStack.indexOfFirst { it.id == id } + 1 }?.takeIf { it > 0 } ?: l.effectStack.size
            l.copy(effectStack = l.effectStack.take(at) + copies + l.effectStack.drop(at))
        }
        return true
    }

    fun duplicateEffect(layerId: String, effectId: String) {
        updateLayer(layerId) { l ->
            val i = l.effectStack.indexOfFirst { it.id == effectId }
            if (i < 0) l else l.copy(effectStack = l.effectStack.take(i + 1) +
                l.effectStack[i].copy(id = java.util.UUID.randomUUID().toString()) + l.effectStack.drop(i + 1))
        }
    }

    fun moveEffect(layerId: String, effectId: String, delta: Int) {
        updateLayer(layerId) { l ->
            val s = l.effectStack.toMutableList()
            val i = s.indexOfFirst { it.id == effectId }
            val j = i + delta
            if (i < 0 || j < 0 || j >= s.size) l else { s.add(j, s.removeAt(i)); l.copy(effectStack = s) }
        }
    }

    fun resetEffect(layerId: String, effectId: String) {
        updateLayer(layerId) { l ->
            l.copy(effectStack = l.effectStack.map { e ->
                if (e.id != effectId) e else createEffect(e.effectId)?.copy(id = e.id, enabled = e.enabled) ?: e
            })
        }
        clearEffectParameterSelection()
    }

    fun removeEffect(layerId: String, effectId: String) {
        updateLayer(layerId) { layer -> layer.copy(effectStack = layer.effectStack.filterNot { it.id == effectId }) }
        if (selectedEffectId == effectId) {
            selectedEffectId = null
            selectedEffectParameter = null
            selectedEffectKey = -1
        }
    }

    fun setEffectEnabled(layerId: String, effectId: String, enabled: Boolean) {
        updateLayer(layerId) { layer ->
            layer.copy(effectStack = layer.effectStack.map { if (it.id == effectId) it.copy(enabled = enabled) else it })
        }
    }

    fun setEffectText(layerId: String, effectId: String, key: String, value: String) {
        updateLayer(layerId) { layer ->
            layer.copy(effectStack = layer.effectStack.map {
                if (it.id == effectId) it.copy(texts = if (value.isEmpty()) it.texts - key else it.texts + (key to value)) else it
            })
        }
    }

    fun updateEffectParameter(layerId: String, effectId: String, parameter: String, value: Float) {
        val t = keyTime(layerId)
        updateLayer(layerId, push = false) { layer ->
            layer.copy(effectStack = layer.effectStack.map { effect ->
                if (effect.id != effectId) effect else {
                    val base = effect.parameters[parameter] ?: 0f
                    val prop = Prop(base, effect.parameterKeys[parameter].orEmpty())
                    val updated = prop.withValueAt(t, value, frame / 2f)
                    effect.copy(
                        parameters = effect.parameters + (parameter to updated.base),
                        parameterKeys = if (updated.keys.isEmpty()) effect.parameterKeys - parameter
                            else effect.parameterKeys + (parameter to updated.keys)
                    )
                }
            })
        }
    }

    fun toggleEffectParameterKey(layerId: String, effectId: String, parameter: String) {
        val t = keyTime(layerId)
        updateLayer(layerId) { layer ->
            layer.copy(effectStack = layer.effectStack.map { effect ->
                if (effect.id != effectId) effect else {
                    val base = effect.parameters[parameter] ?: 0f
                    val keys = effect.parameterKeys[parameter].orEmpty()
                    val index = keys.indexOfFirst { abs(it.t - t) <= frame / 2f }
                    if (index >= 0) {
                        val removed = keys[index]
                        val remaining = keys.filterIndexed { i, _ -> i != index }
                        effect.copy(
                            parameters = if (remaining.isEmpty()) effect.parameters + (parameter to removed.v) else effect.parameters,
                            parameterKeys = if (remaining.isEmpty()) effect.parameterKeys - parameter
                                else effect.parameterKeys + (parameter to remaining)
                        )
                    } else {
                        val current = Prop(base, keys).valueAt(t)
                        effect.copy(parameterKeys = effect.parameterKeys +
                            (parameter to (keys + Keyframe(t, current)).sortedBy { it.t }))
                    }
                }
            })
        }
    }

    fun replaceEffectParameterKey(
        layerId: String, effectId: String, parameter: String, index: Int, key: Keyframe
    ) {
        updateLayer(layerId, push = false) { layer ->
            layer.copy(effectStack = layer.effectStack.map { effect ->
                if (effect.id != effectId) effect else {
                    val keys = effect.parameterKeys[parameter].orEmpty()
                    if (index !in keys.indices) effect else effect.copy(
                        parameterKeys = effect.parameterKeys + (parameter to keys.toMutableList().also { it[index] = key }
                            .sortedBy { it.t })
                    )
                }
            })
        }
    }

    /** Move an effect-parameter keyframe in time using the same bounded drag rules as layer properties. */
    fun moveEffectKeyTime(layerId: String, effectId: String, parameter: String, index: Int, time: Float) {
        val layer = layers.firstOrNull { it.id == layerId } ?: return
        val effect = layer.effectStack.firstOrNull { it.id == effectId } ?: return
        val keys = effect.parameterKeys[parameter].orEmpty()
        if (index !in keys.indices) return
        val previous = if (index > 0) keys[index - 1].t + frame else 0f
        val nextTime = if (index < keys.lastIndex) keys[index + 1].t - frame else duration
        val moved = keys[index].copy(t = clampKeyTime(layer, time, previous, nextTime))
        val sorted = keys.toMutableList().also { it[index] = moved }.sortedBy { it.t }
        updateLayer(layerId, push = false) { current ->
            current.copy(effectStack = current.effectStack.map { item ->
                if (item.id == effectId) item.copy(
                    parameterKeys = item.parameterKeys + (parameter to sorted)
                ) else item
            })
        }
        selectedEffectKey = sorted.indexOf(moved)
    }

    fun setExpression(layerId: String, id: PropId, expression: String?) {
        updateLayer(layerId) { l -> l.copy(props = l.props + (id to l.p(id).copy(expression = expression))) }
    }

    fun deleteKey(layerId: String, id: PropId, index: Int) {
        updateLayer(layerId) { l ->
            val p = l.p(id)
            if (index !in p.keys.indices) l else {
                val removed = p.keys[index]
                val remaining = p.keys.filterIndexed { i, _ -> i != index }
                val np = if (remaining.isEmpty()) Prop(removed.v) else p.copy(keys = remaining)
                var next = l.props + (id to np)

                if (l.scaleLinked && (id == PropId.SCALE_X || id == PropId.SCALE_Y)) {
                    val other = if (id == PropId.SCALE_X) PropId.SCALE_Y else PropId.SCALE_X
                    next = next + (other to np)
                }
                if (isPositionAxis(id)) {
                    return@updateLayer updatePositionKeyGroup(l.copy(props = next), removed.t, null)
                }
                val result = l.copy(props = next)
                if (id == PropId.POS_X || id == PropId.POS_Y) syncPositionKeyframes(result) else result
            }
        }
        selectedKey = -1
    }
}

private fun multiplyOpacity(parent: Prop, child: Prop): Prop {
    val base = (parent.base * child.base / 100f).coerceAtLeast(0f)
    val times = (parent.keys.map { it.t } + child.keys.map { it.t }).distinct().sorted()
    if (times.isEmpty()) return Prop(base)
    return Prop(base, times.map { t ->
        Keyframe(t, (parent.valueAt(t) * child.valueAt(t) / 100f))
    })
}

/** Multiplies nested pre-comp playback rates while preserving animated speed keyframes. */
private fun multiplySpeed(parent: Prop, child: Prop): Prop {
    val base = (parent.base * child.base).coerceAtLeast(0.000001f)
    val times = (parent.keys.map { it.t } + child.keys.map { it.t }).distinct().sorted()
    if (times.isEmpty()) return Prop(base)
    return Prop(base, times.map { t ->
        Keyframe(t, (parent.valueAt(t) * child.valueAt(t)).coerceAtLeast(0.000001f))
    })
}

private fun flattenPrecomps(
    items: List<Layer>,
    parentVisible: Boolean = true,
    parentStart: Float = 0f,
    parentEnd: Float = Float.POSITIVE_INFINITY,
    parentId: String? = null,
    inheritedOpacity: Prop = Prop(100f),
    inheritedMotionBlur: Boolean = false,
    inheritedEffects: List<EffectInstance> = emptyList(),
    inheritedBlendMode: String? = null,
    inheritedSpeed: Prop = Prop(1f)
): List<Layer> = items.flatMap { layer ->
    val start = maxOf(layer.start, parentStart)
    val end = minOf(layer.end, parentEnd)
    if (end <= start) emptyList()
    else if (layer.type == LayerType.PRECOMP) {
        // Keep a non-rendering transform node in the flattened stack. Children
        // reference it as their parent so container transforms affect the entire pre-comp.
        val container = layer.copy(
            type = LayerType.NULL,
            start = start,
            duration = end - start,
            visible = layer.visible && parentVisible,
            parentId = layer.parentId ?: parentId,
            precompLayers = emptyList()
        )
        val opacity = multiplyOpacity(inheritedOpacity, layer.p(PropId.OPACITY))
        val speed = multiplySpeed(inheritedSpeed, layer.p(PropId.SPEED))
        val effects = inheritedEffects + layer.effectStack
        val blendMode = layer.blendMode.takeIf { it != "Normal" } ?: inheritedBlendMode
        listOf(container) + flattenPrecomps(
            layer.precompLayers,
            parentVisible && layer.visible,
            start,
            end,
            layer.id,
            opacity,
            inheritedMotionBlur || layer.motionBlur,
            effects,
            blendMode,
            speed
        )
    } else {
        val clippedElapsed = layer.sourceElapsedAt(start)
        val opacity = multiplyOpacity(inheritedOpacity, layer.p(PropId.OPACITY))
        val speed = multiplySpeed(inheritedSpeed, layer.p(PropId.SPEED))
        listOf(layer.copy(
            start = start,
            duration = end - start,
            srcOffset = layer.srcOffset + clippedElapsed,
            visible = layer.visible && parentVisible,
            parentId = layer.parentId ?: parentId,
            motionBlur = layer.motionBlur || inheritedMotionBlur,
            blendMode = layer.blendMode.takeIf { it != "Normal" } ?: inheritedBlendMode ?: layer.blendMode,
            effectStack = layer.effectStack + inheritedEffects.asReversed(),
            props = layer.props + (PropId.OPACITY to opacity) + (PropId.SPEED to speed)
        ))
    }
}

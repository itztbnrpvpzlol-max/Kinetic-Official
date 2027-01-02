package com.kinetic.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kinetic.app.engine.RotoEngine
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.Layer
import com.kinetic.app.model.LayerMask
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.sourceTimeAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object MaskUi {
    var maskId by mutableStateOf<String?>(null)
    var vertex by mutableIntStateOf(-1)
    var refine by mutableStateOf(false)
    var status by mutableStateOf("")
    var tab by mutableStateOf("Roto")
    var drawTool by mutableStateOf("Pen")
    var foreground by mutableStateOf(true)
    var overlay by mutableStateOf(true)
    var bypass by mutableStateOf<String?>(null)
    var graph by mutableStateOf(false)
    var stale by mutableStateOf(setOf<String>())
    var busy by mutableStateOf(false)
    private val scope = MainScope()
    private var job: Job? = null

    fun active(layer: Layer): LayerMask? = layer.masks.firstOrNull { it.id == maskId } ?: layer.masks.firstOrNull()

    fun select(id: String?) {
        maskId = id
        vertex = -1
    }

    fun frameOf(layer: Layer, time: Float): Int =
        if (layer.type == LayerType.VIDEO) RotoEngine.frameOf(layer.sourceTimeAt(time)) else 0

    fun cancel() {
        job?.cancel()
    }

    private fun range(editor: EditorState, layer: Layer): IntRange {
        val a = RotoEngine.frameOf(layer.sourceTimeAt(layer.start))
        val b = RotoEngine.frameOf(layer.sourceTimeAt((layer.end - editor.frame).coerceAtLeast(layer.start)))
        return if (layer.type == LayerType.VIDEO) minOf(a, b)..maxOf(a, b) else 0..0
    }

    fun span(editor: EditorState, layer: Layer): IntRange = range(editor, layer)

    fun timeOf(editor: EditorState, layer: Layer, frame: Int): Float {
        val a = RotoEngine.frameOf(layer.sourceTimeAt(layer.start))
        val b = RotoEngine.frameOf(layer.sourceTimeAt((layer.end - editor.frame).coerceAtLeast(layer.start)))
        if (a == b) return layer.start
        return layer.start + ((frame - a).toFloat() / (b - a)).coerceIn(0f, 1f) * (layer.duration - editor.frame)
    }

    fun segment(context: Context, editor: EditorState, layerId: String, id: String, frame: Int) =
        run(context, editor, layerId, id, frame, false)

    fun track(context: Context, editor: EditorState, layerId: String, id: String) {
        val layer = editor.layers.firstOrNull { it.id == layerId } ?: return
        val painted = layer.masks.firstOrNull { it.id == id }?.strokes?.map { it.frame }?.distinct().orEmpty()
        if (painted.isEmpty()) return
        run(context, editor, layerId, id, painted.minByOrNull { kotlin.math.abs(it - frameOf(layer, editor.time)) }!!, true)
    }

    private fun run(context: Context, editor: EditorState, layerId: String, id: String, base: Int, whole: Boolean) {
        if (busy) return
        val layer = editor.layers.firstOrNull { it.id == layerId } ?: return
        if (layer.type != LayerType.VIDEO && layer.type != LayerType.IMAGE) {
            status = "Roto Brush works on video and image layers"
            return
        }
        val app = context.applicationContext
        val frames = range(editor, layer)
        busy = true
        status = "Finding the object…"
        job = scope.launch {
            var done = 0
            try {
                val source = withContext(Dispatchers.Default) { RotoEngine.Source(app, layer) }
                try {
                    suspend fun step(frame: Int, from: Int?): Boolean {
                        val mask = editor.layers.firstOrNull { it.id == layerId }?.masks?.firstOrNull { it.id == id } ?: return false
                        val ok = withContext(Dispatchers.Default) { RotoEngine.segment(source, mask, frame, from) }
                        if (!ok) return false
                        done++
                        editor.editMask(layerId, id, push = false) { it.copy(rotoVersion = it.rotoVersion + 1) }
                        if (whole) status = "Tracking $done / ${frames.last - frames.first + 1}"
                        return true
                    }
                    val near = listOf(base - 1, base + 1).firstOrNull { RotoEngine.hasMatte(id, it) }
                    if (step(base, near) && whole) {
                        var frame = base + 1
                        while (isActive && frame <= frames.last && step(frame, frame - 1)) frame++
                        frame = base - 1
                        while (isActive && frame >= frames.first && step(frame, frame + 1)) frame--
                        stale = stale - id
                    }
                } finally {
                    source.close()
                }
                status = if (done == 0) "Paint the object in green first" else ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                status = "Stopped after $done frame(s)"
                throw e
            } catch (e: Throwable) {
                status = "Roto failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }
}

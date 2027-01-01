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

    fun roto(context: Context, editor: EditorState, layerId: String, id: String, direction: Int, count: Int) {
        if (busy) return
        val layer = editor.layers.firstOrNull { it.id == layerId } ?: return
        if (layer.type != LayerType.VIDEO && layer.type != LayerType.IMAGE) {
            status = "Roto Brush works on video and image layers"
            return
        }
        val app = context.applicationContext
        val start = frameOf(layer, editor.time)
        val first = RotoEngine.frameOf(layer.sourceTimeAt(layer.start))
        val last = RotoEngine.frameOf(layer.sourceTimeAt((layer.end - editor.frame).coerceAtLeast(layer.start)))
        val low = minOf(first, last)
        val high = maxOf(first, last)
        busy = true
        status = "Segmenting…"
        job = scope.launch {
            var done = 0
            try {
                val source = withContext(Dispatchers.Default) { RotoEngine.Source(app, layer) }
                try {
                    var step = if (direction == 0) 0 else 1
                    while (isActive && step <= (if (direction == 0) 0 else count)) {
                        val frame = start + step * direction
                        if (direction != 0 && (frame < low || frame > high)) break
                        val mask = editor.layers.firstOrNull { it.id == layerId }?.masks?.firstOrNull { it.id == id } ?: break
                        val from = if (direction != 0) frame - direction
                            else listOf(frame - 1, frame + 1).firstOrNull { RotoEngine.hasMatte(id, it) }
                        val ok = withContext(Dispatchers.Default) { RotoEngine.segment(source, mask, frame, from) }
                        if (!ok) break
                        done++
                        editor.editMask(layerId, id, push = false) { it.copy(rotoVersion = it.rotoVersion + 1) }
                        status = "Segmented $done frame(s)"
                        step++
                    }
                } finally {
                    source.close()
                }
                if (done == 0) status = "Nothing segmented: paint a foreground stroke first"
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

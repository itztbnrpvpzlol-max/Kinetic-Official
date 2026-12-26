package com.kinetic.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.ToolsApi
import com.kinetic.app.model.EditorState
import com.kinetic.app.model.Layer
import kotlinx.coroutines.*
import java.io.File

/** Lives outside the panel, so closing Speed doesn't throw away a running job. */
private object SlowMoJob {
    private val scope = MainScope()
    var layerId by mutableStateOf<String?>(null); private set
    var status by mutableStateOf(""); private set

    fun start(context: Context, editor: EditorState, layer: Layer, factor: Int) {
        val source = layer.uri ?: return
        if (layerId != null) return
        layerId = layer.id
        status = "Preparing\u2026"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val result = ToolsApi.run(context, "slowmo", Uri.parse(source), "${factor}x") { status = it }
                    // Projects keep pointing at this file, so it can't live in the cache.
                    File(context.filesDir, "slowmo/${result.name}").also { it.parentFile?.mkdirs(); result.copyTo(it, overwrite = true); result.delete() }
                }
            }.onSuccess { file ->
                // Only apply if the clip is still there with the same footage.
                if (editor.layers.any { it.id == layer.id && it.uri == source }) editor.applySlowMotion(layer.id, Uri.fromFile(file).toString(), factor)
            }.onFailure {
                android.widget.Toast.makeText(context, it.message ?: "Slow motion failed", android.widget.Toast.LENGTH_LONG).show()
            }
            layerId = null
        }
    }
}

@Composable
internal fun SmoothSlowMoRow(editor: EditorState, layer: Layer) {
    val context = LocalContext.current.applicationContext
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Smooth slow-mo", color = KColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        when {
            SlowMoJob.layerId == layer.id -> {
                CircularProgressIndicator(Modifier.size(18.dp), color = KColors.Accent, strokeWidth = 2.dp)
                Text(SlowMoJob.status, color = KColors.Muted, fontSize = 11.sp)
            }
            // The server only processes the first minute, so longer sources would lose footage.
            !layer.srcLength.isFinite() || layer.srcLength > 60f -> Text("Clips up to 1 min", color = KColors.Muted, fontSize = 11.sp)
            SlowMoJob.layerId != null -> Text("Another clip is processing", color = KColors.Muted, fontSize = 11.sp)
            else -> listOf(2, 4).forEach { factor ->
                Box(Modifier.width(56.dp).height(32.dp).clip(RoundedCornerShape(9.dp)).background(KColors.Row)
                    .clickable { SlowMoJob.start(context, editor, layer, factor) }, contentAlignment = Alignment.Center) {
                    Text("${factor}x", color = KColors.Text, fontSize = 12.sp)
                }
            }
        }
    }
}

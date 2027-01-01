package com.kinetic.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.engine.EffectStackRunner
import com.kinetic.app.model.COMP_H
import com.kinetic.app.model.COMP_W
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.PropId
import com.kinetic.app.model.layerMatrix
import com.kinetic.app.model.sourceTimeAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Builds a small, real composition composite for the home-screen project card. */
internal object ProjectThumbnailRenderer {
    private val renderMutex = Mutex()
    private const val THUMB_W = 320
    private const val THUMB_H = 180

    suspend fun render(context: Context, projectId: String, at: Float? = null, edge: Int? = null): Bitmap? {
        val saved = withContext(Dispatchers.IO) { ProjectStore(context).load(projectId) } ?: return null
        val comp = saved.comp
        val compWidth = (comp?.width ?: 1920).toFloat().coerceAtLeast(1f)
        val compHeight = (comp?.height ?: 1080).toFloat().coerceAtLeast(1f)
        val fps = (comp?.fps ?: 30).coerceAtLeast(1)
        com.kinetic.app.engine.TextureLayers.publish(context, saved.layers, fps)
        val visualLayers = saved.layers.filter { it.visible && it.type in setOf(
            LayerType.VIDEO, LayerType.IMAGE, LayerType.TEXT, LayerType.SHAPE, LayerType.PARTICULAR
        ) }
        val savedFrameTime = saved.time.coerceIn(0f, saved.duration)
        // A saved playhead may be parked in an empty gap. In that case show the
        // first real visual frame instead of generating a misleading black card.
        val frameTime = at?.coerceIn(0f, saved.duration) ?: if (visualLayers.any { it.activeAt(savedFrameTime) }) savedFrameTime
            else visualLayers.minOfOrNull { it.start.coerceAtLeast(0f) }?.let { (it + 1f / fps).coerceAtMost(saved.duration) }
                ?: savedFrameTime
        val long = maxOf(compWidth, compHeight)
        val outw = if (edge == null) THUMB_W else (edge * compWidth / long).toInt().coerceAtLeast(2)
        val outh = if (edge == null) THUMB_H else (edge * compHeight / long).toInt().coerceAtLeast(2)
        return renderMutex.withLock {
            val oldWidth = COMP_W
            val oldHeight = COMP_H
            COMP_W = compWidth
            COMP_H = compHeight
            try {
                withContext(Dispatchers.Default) {
                    val output = runCatching { Bitmap.createBitmap(outw, outh, Bitmap.Config.ARGB_8888) }.getOrNull()
                        ?: return@withContext null
                    val canvas = Canvas(output)
                    canvas.drawColor(comp?.background?.toInt() ?: Color.BLACK)
                    val fit = minOf(outw / compWidth, outh / compHeight)
                    val drawW = compWidth * fit
                    val drawH = compHeight * fit
                    canvas.save()
                    canvas.translate((outw - drawW) / 2f, (outh - drawH) / 2f)
                    canvas.scale(fit, fit)
                    val byId = saved.layers.associateBy { it.id }
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    for (layer in saved.layers.asReversed()) {
                        if (!layer.visible || !layer.activeAt(frameTime)) continue
                        var source: Bitmap? = when (layer.type) {
                            LayerType.VIDEO, LayerType.IMAGE -> {
                                val uri = layer.uri ?: continue
                                val sourceTime = layer.sourceTimeAt(frameTime, 1f / fps)
                                MediaLoader.bitmapFor(
                                    context, Uri.parse(uri), layer.type, sourceTime,
                                    2, 480, lowPriorityRequest = true, persistToDisk = false
                                )
                            }
                            LayerType.TEXT, LayerType.SHAPE, LayerType.PARTICULAR ->
                                LayerRaster.render(layer, frameTime, 480, byId = byId)
                            else -> null
                        }
                        val original = source ?: continue
                        val stack = EffectStackRunner.visualEffects(layer.effectStack).take(12)
                        val effected = if (stack.isNotEmpty()) EffectStackRunner.processBitmapGrown(
                            original, stack, frameTime, (frameTime - layer.start), fps.toFloat(),
                            layer.width, layer.height, 750_000, historyScope = "thumbnail:$projectId:${layer.id}"
                        ) else null
                        val bitmap = effected?.bitmap ?: original
                        paint.alpha = (layer.p(PropId.OPACITY).valueAt(frameTime) * 2.55f).toInt().coerceIn(0, 255)
                        canvas.save()
                        canvas.concat(layerMatrix(layer, frameTime, byId))
                        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, layer.width, layer.height), paint)
                        canvas.restore()
                        paint.alpha = 255
                        if (effected != null && !effected.bitmap.isRecycled) effected.bitmap.recycle()
                        if (layer.type == LayerType.TEXT || layer.type == LayerType.SHAPE || layer.type == LayerType.PARTICULAR) {
                            if (!original.isRecycled) original.recycle()
                        }
                    }
                    canvas.restore()
                    output
                }
            } finally {
                COMP_W = oldWidth
                COMP_H = oldHeight
            }
        }
    }
}

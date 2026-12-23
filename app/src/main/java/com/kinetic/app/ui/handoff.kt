package com.kinetic.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.dp
import com.kinetic.app.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

class brandfly {
    var leaving by mutableStateOf(false)
    var active by mutableStateOf(false)
    var start by mutableStateOf(Offset.Zero)
    var target by mutableStateOf<Rect?>(null)
}

val localfly = staticCompositionLocalOf { brandfly() }

@Composable
fun brandoverlay(fly: brandfly) {
    if (!fly.active) return
    val kimg = ImageBitmap.imageResource(R.drawable.kinetic_k)
    val rest = ImageBitmap.imageResource(R.drawable.kinetic_inetic)
    val move = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(Unit) {
        val found = withTimeoutOrNull(1500) { snapshotFlow { fly.target }.first { it != null } }
        if (found != null) {
            move.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
            spin.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
            open.animateTo(1f, tween(750, easing = FastOutSlowInEasing))
        }
        fly.active = false
    }

    fun place(): Pair<Offset, Float>? {
        val box = fly.target ?: return null
        val sc = min(box.width / 800f, box.height / 223f)
        return Offset(box.center.x - 400f * sc, box.center.y - 111.5f * sc) - origin to sc
    }

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black, alpha = 1f - move.value)
            val (at, sc) = place() ?: return@Canvas
            val shift = 217.5f * (1f - open.value)
            val cut = at.x + (572f - 292f * open.value) * sc
            if (open.value > 0f) {
                clipRect(left = cut) {
                    wordpart(rest, Offset(at.x - 510f * (1f - open.value) * sc, at.y), sc)
                }
            }
            if (spin.value > 0f && spin.value < 1f) {
                val mid = Offset(at.x + (182.5f + shift) * sc, at.y + 111f * sc)
                orbit(mid, sc, spin.value)
            }
        }
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val goal = place()
                if (goal != null) {
                    val (at, sc) = goal
                    val mid = Offset(at.x + (182.5f + 217.5f * (1f - open.value)) * sc, at.y + 111f * sc)
                    transformOrigin = TransformOrigin(mid.x / size.width, mid.y / size.height)
                    val turn = spin.value * 360f
                    rotationY = if (turn < 90f) turn else if (turn < 270f) turn - 180f else turn - 360f
                    cameraDistance = 16f * density
                }
            }
        ) {
            val goal = place()
            val from = fly.start - origin
            if (spin.value < 0.25f) {
                val end = goal?.let { (at, sc) -> Offset(at.x + 400f * sc, at.y + 111f * sc) } ?: from
                val wide = goal?.let { (_, sc) -> 250f * sc } ?: 104.dp.toPx()
                val t = move.value
                mark(Offset(lerp(from.x, end.x, t), lerp(from.y, end.y, t)), lerp(104.dp.toPx(), wide, t))
            } else if (goal != null) {
                val (at, sc) = goal
                wordpart(kimg, Offset(at.x + 217.5f * (1f - open.value) * sc, at.y), sc)
            }
        }
    }
}

private fun DrawScope.wordpart(image: ImageBitmap, at: Offset, sc: Float) {
    if (sc <= 0f) return
    withTransform({
        translate(at.x, at.y)
        scale(sc, sc, Offset.Zero)
    }) { drawImage(image) }
}

private fun DrawScope.mark(mid: Offset, wide: Float) {
    val s = wide / 552f
    fun shape(vararg v: Float) = Path().apply {
        for (i in v.indices step 2) {
            val x = mid.x + (v[i] - 532f) * s
            val y = mid.y + (v[i + 1] - 524f) * s
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    drawPath(shape(290f, 307f, 417f, 307f, 417f, 456f, 616f, 307f, 793f, 307f, 291f, 671f), Color.White)
    drawPath(shape(256f, 740f, 614f, 486f, 808f, 671f, 618f, 671f, 542f, 601f, 357f, 740f), Color.White)
}

private fun DrawScope.orbit(mid: Offset, sc: Float, p: Float) {
    val wide = 390f * sc
    val tall = 140f * sc
    val power = sin(p * PI.toFloat())
    val corner = Offset(mid.x - wide / 2f, mid.y - tall / 2f)
    val line = Stroke(width = 14f * sc * power, cap = StrokeCap.Round)
    rotate(-24f, mid) {
        drawArc(Color(0xFF006EF4), p * 720f, 190f * power, false, corner, Size(wide, tall), power, line)
        drawArc(Color.White, p * 720f + 180f, 120f * power, false, corner, Size(wide, tall), power, line)
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

package com.kinetic.app.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Shared HSV/alpha picker for text, shape/solid fills and EffectCraft colour parameters. */
@Composable
fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("kinetic_color_palette", android.content.Context.MODE_PRIVATE) }
    val initialHsv = remember(initial) { FloatArray(3).also { AndroidColor.colorToHSV(initial, it) } }
    var hue by remember(initial) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(initial) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(initial) { mutableFloatStateOf(initialHsv[2]) }
    var alpha by remember(initial) { mutableFloatStateOf(AndroidColor.alpha(initial) / 255f) }
    var hex by remember(initial) { mutableStateOf(String.format(Locale.US, "%06X", initial and 0xFFFFFF)) }
    var palette by remember { mutableStateOf(prefs.getString("colors", "").orEmpty().split(",").mapNotNull { it.toLongOrNull(16)?.toInt() }.distinct().take(8)) }
    val opaque = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
    val color = AndroidColor.argb((alpha * 255f).toInt().coerceIn(0,255), AndroidColor.red(opaque), AndroidColor.green(opaque), AndroidColor.blue(opaque))
    val swatch = Color(color)
    fun refreshHex() { val live = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)); hex = String.format(Locale.US, "%06X", live and 0xFFFFFF) }
    fun setHex(raw: String) {
        val clean = raw.removePrefix("#").filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6).uppercase(Locale.US)
        hex = clean
        if (clean.length == 6) clean.toLongOrNull(16)?.let { parsed ->
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV((0xFF000000L or parsed).toInt(), hsv)
            hue = hsv[0]; saturation = hsv[1]; value = hsv[2]
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KColors.Surface,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Color", color = KColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().height(176.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Canvas(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                            .pointerInput(hue) {
                                fun update(p: Offset) {
                                    saturation = (p.x / size.width).coerceIn(0f, 1f)
                                    value = (1f - p.y / size.height).coerceIn(0f, 1f)
                                    refreshHex()
                                }
                                detectTapGestures { update(it) }
                            }
                            .pointerInput(hue) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    saturation = (change.position.x / size.width).coerceIn(0f, 1f)
                                    value = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                                    refreshHex()
                                }
                            }
                    ) {
                        val pureHue = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                        drawRect(Brush.horizontalGradient(listOf(Color.White, pureHue)))
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                        val point = Offset(saturation * size.width, (1f - value) * size.height)
                        drawCircle(Color.Black.copy(alpha = .7f), 10.dp.toPx(), point, style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
                        drawCircle(Color.White, 9.dp.toPx(), point, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                    Canvas(
                        Modifier.width(25.dp).fillMaxHeight().clip(RoundedCornerShape(13.dp))
                            .pointerInput(Unit) {
                                detectTapGestures { hue = (360f * it.y / size.height).coerceIn(0f, 360f); refreshHex() }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume(); hue = (360f * change.position.y / size.height).coerceIn(0f, 360f); refreshHex()
                                }
                            }
                    ) {
                        drawRect(Brush.verticalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                        val y = hue / 360f * size.height
                        drawRoundRect(Color.White, Offset(-2.dp.toPx(), y - 5.dp.toPx()), androidx.compose.ui.geometry.Size(size.width + 4.dp.toPx(), 10.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                    Canvas(
                        Modifier.width(25.dp).fillMaxHeight().clip(RoundedCornerShape(13.dp))
                            .pointerInput(Unit) {
                                detectTapGestures { alpha = (1f - it.y / size.height).coerceIn(0f, 1f) }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ -> change.consume(); alpha = (1f - change.position.y / size.height).coerceIn(0f, 1f) }
                            }
                    ) {
                        val cell = 8.dp.toPx()
                        for (y in 0..(size.height / cell).toInt()) for (x in 0..(size.width / cell).toInt()) {
                            if ((x + y) % 2 == 0) drawRect(Color(0xFF666666), Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell, cell))
                        }
                        drawRect(Brush.verticalGradient(listOf(Color.White, Color.Transparent)))
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f))))
                        val y = (1f - alpha) * size.height
                        drawRoundRect(Color.White, Offset(-2.dp.toPx(), y - 5.dp.toPx()), androidx.compose.ui.geometry.Size(size.width + 4.dp.toPx(), 10.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                }
                Row(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(11.dp)).background(KColors.Surface2).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(swatch).border(1.dp, KColors.Dim, RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    BasicTextField(hex, ::setHex, singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = KColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(KColors.Accent), modifier = Modifier.weight(1f))
                    Text(String.format(Locale.US, "%.0f%%", alpha * 100f), color = KColors.Text, fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Opacity", color = KColors.Muted, fontSize = 12.sp, modifier = Modifier.width(60.dp))
                    Slider(value = alpha, onValueChange = { alpha = it }, modifier = Modifier.weight(1f))
                    Text(String.format(Locale.US, "%.0f%%", alpha * 100f), color = KColors.Text, fontSize = 11.sp, modifier = Modifier.width(42.dp), textAlign = TextAlign.End)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Saved Palette", color = KColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).background(KColors.Surface2).clickable {
                        palette = (listOf(color) + palette.filter { it != color }).take(8)
                        prefs.edit().putString("colors", palette.joinToString(",") { String.format(Locale.US, "%08X", it) }).apply()
                    }, contentAlignment = Alignment.Center) { Text("+", color = KColors.Text, fontSize = 22.sp) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    palette.forEach { saved ->
                        Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(8.dp)).background(Color(saved))
                            .border(1.dp, KColors.Dim, RoundedCornerShape(8.dp)).clickable {
                                val hsv = FloatArray(3); AndroidColor.colorToHSV(saved, hsv)
                                hue = hsv[0]; saturation = hsv[1]; value = hsv[2]; alpha = AndroidColor.alpha(saved) / 255f
                                refreshHex()
                            })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text("OK", color = KColors.Accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = KColors.Muted) } }
    )
}
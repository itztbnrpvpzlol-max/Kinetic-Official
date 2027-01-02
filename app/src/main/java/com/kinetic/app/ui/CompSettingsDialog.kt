package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.model.CompSettings
import com.kinetic.app.model.fmt
import kotlin.math.roundToInt

private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

private fun ratioText(w: Int, h: Int): String {
    if (w <= 0 || h <= 0) return ""
    val g = gcd(w, h)
    val rw = w / g
    val rh = h / g
    return if (rw <= 32 && rh <= 32) "$rw:$rh" else fmt("%.2f:1", w.toFloat() / h)
}

private fun hexOf(c: Long): String = fmt("%06X", c and 0xFFFFFFL)

private fun parseHex(s: String): Long? =
    if (s.length == 6 && s.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) 0xFF000000L or s.toLong(16) else null

private fun trimFloat(v: Float): String =
    if (v == v.toInt().toFloat()) v.toInt().toString() else fmt("%.2f", v).trimEnd('0').trimEnd('.')

@Composable
fun CompSettingsDialog(
    title: String,
    confirmLabel: String,
    initial: CompSettings,
    onConfirm: (CompSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var w by remember { mutableStateOf(initial.width.toString()) }
    var h by remember { mutableStateOf(initial.height.toString()) }
    var fps by remember { mutableIntStateOf(initial.fps.coerceIn(1, 120)) }
    var shutterAngle by remember { mutableStateOf(trimFloat(initial.shutterAngle)) }
    var bg by remember { mutableStateOf(initial.background) }
    var hex by remember { mutableStateOf(hexOf(initial.background)) }
    var advanced by remember { mutableStateOf(false) }

    val wi = w.toIntOrNull() ?: 0
    val hi = h.toIntOrNull() ?: 0
    val short = minOf(wi, hi)
    val shape = RoundedCornerShape(22.dp)
    val ratios = listOf(16 to 9, 9 to 16, 1 to 1, 4 to 5)
    fun size(a: Int, b: Int, side: Int) {
        w = (if (a >= b) (side.toFloat() * a / b).roundToInt() else side).toString()
        h = (if (a >= b) side else (side.toFloat() * b / a).roundToInt()).toString()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(14.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 640.dp)
                .clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = KColors.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).background(KColors.Surface2).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) { KIcon(IconKind.CLOSE, KColors.Muted, Modifier.size(15.dp)) }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                DialogField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), KeyboardType.Text)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ratios.forEach { (a, b) ->
                        val on = wi > 0 && hi > 0 && kotlin.math.abs(wi.toFloat() / hi - a.toFloat() / b) < 0.01f
                        val card = RoundedCornerShape(14.dp)
                        Column(
                            Modifier.weight(1f).height(72.dp).clip(card)
                                .background(if (on) KColors.Accent.copy(alpha = 0.18f) else KColors.Surface2)
                                .border(1.dp, if (on) KColors.Accent else KColors.Line, card)
                                .clickable { size(a, b, if (short > 0) short else 1080) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            val big = 30.dp
                            Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.size(if (a >= b) big else big * (a.toFloat() / b), if (b >= a) big else big * (b.toFloat() / a))
                                        .border(2.dp, if (on) KColors.Accent else KColors.Muted, RoundedCornerShape(4.dp))
                                )
                            }
                            Text("$a:$b", color = if (on) KColors.Text else KColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                Segments("Quality", listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K"), short) { side ->
                    if (wi > 0 && hi > 0) {
                        val scale = side.toFloat() / short
                        w = (wi * scale).roundToInt().toString()
                        h = (hi * scale).roundToInt().toString()
                    } else size(16, 9, side)
                }
                Segments("Frame rate", listOf(24, 25, 30, 48, 60, 90, 120).map { it to "$it" }, fps) { fps = it }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompSettings.BACKGROUNDS.forEach { c ->
                        Box(
                            Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(Color(c))
                                .border(if (c == bg) 2.dp else 1.dp, if (c == bg) KColors.Accent else KColors.Line, RoundedCornerShape(14.dp))
                                .clickable { bg = c; hex = hexOf(c) }
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { advanced = !advanced }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Custom size and more", color = KColors.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("$wi × $hi", color = KColors.Dim, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                    KIcon(if (advanced) IconKind.CHEVRON_UP else IconKind.CHEVRON_DOWN, KColors.Muted, Modifier.size(16.dp))
                }
                if (advanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        DialogField(w, { s -> w = s.filter { it.isDigit() }.take(4) }, Modifier.weight(1f), KeyboardType.Number)
                        Text("×", color = KColors.Dim, fontSize = 14.sp)
                        DialogField(h, { s -> h = s.filter { it.isDigit() }.take(4) }, Modifier.weight(1f), KeyboardType.Number)
                    }
                    FieldRow("Shutter") {
                        DialogField(shutterAngle, { s -> shutterAngle = s.filter { it.isDigit() || it == '.' }.take(6) }, Modifier.width(110.dp), KeyboardType.Decimal)
                        Text("°", color = KColors.Dim, fontSize = 12.sp)
                    }
                    FieldRow("Hex") {
                        DialogField(hex, { s ->
                            hex = s.uppercase().filter { it.isDigit() || it in 'A'..'F' }.take(6)
                            parseHex(hex)?.let { bg = it }
                        }, Modifier.width(110.dp), KeyboardType.Ascii)
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(KColors.Accent).clickable {
                    onConfirm(
                        CompSettings(
                            name = name,
                            width = w.toIntOrNull() ?: initial.width,
                            height = h.toIntOrNull() ?: initial.height,
                            fps = fps,
                            duration = initial.duration,
                            background = bg,
                            shutterAngle = shutterAngle.toFloatOrNull() ?: initial.shutterAngle
                        ).sanitized()
                    )
                },
                contentAlignment = Alignment.Center
            ) { Text(confirmLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun Segments(label: String, options: List<Pair<Int, String>>, selected: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = KColors.Muted, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(KColors.Surface2).padding(3.dp)) {
            options.forEach { (value, text) ->
                Box(
                    Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (value == selected) KColors.Accent else Color.Transparent)
                        .clickable { onPick(value) },
                    contentAlignment = Alignment.Center
                ) { Text(text, color = if (value == selected) Color.White else KColors.Muted, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = KColors.Muted, fontSize = 12.sp, modifier = Modifier.width(64.dp))
        content()
    }
}

@Composable
private fun DialogField(value: String, onChange: (String) -> Unit, modifier: Modifier, keyboard: KeyboardType) {
    val shape = RoundedCornerShape(6.dp)
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = TextStyle(color = KColors.Text, fontSize = 14.sp, fontFamily = KineticFonts.Family),
        cursorBrush = SolidColor(KColors.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier.clip(shape).background(KColors.Bg).border(1.dp, KColors.Line, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    )
}

package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.model.*
import com.kinetic.app.model.PropId.*
import kotlin.math.abs

private class Control(val id: PropId, val label: String, val min: Float, val max: Float)

private val SECTIONS = listOf(
    "Emitter" to listOf(Control(PARTICLE_RATE, "Particles / sec", 0f, 1000f), Control(PARTICLE_PREROLL, "Pre-roll (ms)", 0f, 10000f),
        Control(PARTICLE_POS_X, "Position X", -2000f, 2000f), Control(PARTICLE_POS_Y, "Position Y", -2000f, 2000f),
        Control(PARTICLE_POS_Z, "Position Z", -2000f, 2000f), Control(PARTICLE_EMITTER_SIZE_X, "Emitter Size X", 0f, 4000f),
        Control(PARTICLE_EMITTER_SIZE_Y, "Emitter Size Y", 0f, 4000f), Control(PARTICLE_EMITTER_SIZE_Z, "Emitter Size Z", 0f, 4000f)),
    "Velocity & Direction" to listOf(Control(PARTICLE_VELOCITY, "Velocity", 0f, 2000f),
        Control(PARTICLE_VELOCITY_RANDOM, "Velocity Random", 0f, 100f), Control(PARTICLE_DIRECTION_TILT, "Direction Tilt", -90f, 90f),
        Control(PARTICLE_DIRECTION_SPIN, "Direction Spin", -180f, 180f), Control(PARTICLE_SPREAD, "Spread", 0f, 360f)),
    "Physics" to listOf(Control(PARTICLE_GRAVITY, "Gravity", -1000f, 1000f), Control(PARTICLE_WIND_X, "Wind X", -1000f, 1000f),
        Control(PARTICLE_WIND_Y, "Wind Y", -1000f, 1000f), Control(PARTICLE_WIND_Z, "Wind Z", -1000f, 1000f),
        Control(PARTICLE_DRAG, "Air Drag", 0f, 100f), Control(PARTICLE_TURBULENCE, "Turbulence", 0f, 500f),
        Control(PARTICLE_TURBULENCE_SPEED, "Turbulence Speed", 0f, 20f)),
    "Particle" to listOf(Control(PARTICLE_LIFETIME, "Life (sec)", .05f, 30f), Control(PARTICLE_LIFE_RANDOM, "Life Random", 0f, 100f),
        Control(PARTICLE_SIZE, "Size", 0f, 200f), Control(PARTICLE_SIZE_RANDOM, "Size Random", 0f, 100f),
        Control(PARTICLE_END_SIZE, "End Size", 0f, 400f), Control(PARTICLE_OPACITY, "Opacity", 0f, 100f),
        Control(PARTICLE_FADE_IN, "Fade In", 0f, 100f), Control(PARTICLE_FADE_OUT, "Fade Out", 0f, 100f),
        Control(PARTICLE_FEATHER, "Feather", 0f, 100f), Control(PARTICLE_MOTION_STRETCH, "Motion Stretch", 0f, 200f),
        Control(PARTICLE_COLOR_RANDOM, "Color Random", 0f, 100f)),
    "Glow" to listOf(Control(PARTICLE_GLOW, "Glow", 0f, 200f), Control(PARTICLE_GLOW_SIZE, "Glow Size", 0f, 200f)),
    "Tail" to listOf(Control(PARTICLE_TAIL_LENGTH, "Tail Length (ms)", 0f, 2000f), Control(PARTICLE_TAIL_SEGMENTS, "Tail Segments", 1f, 32f),
        Control(PARTICLE_TAIL_WIDTH, "Tail Width", 0f, 300f), Control(PARTICLE_TAIL_TAPER, "Tail Taper", 0f, 100f),
        Control(PARTICLE_TAIL_OPACITY, "Tail Opacity", 0f, 100f)),
    "Render" to listOf(Control(PARTICLE_RANDOM_SEED, "Random Seed", 0f, 100f))
)

private val SWATCHES = longArrayOf(0xFFFFFFFF, 0xFFC8DCFF, 0xFF96DCFF, 0xFF3C78FF, 0xFFB45CFF, 0xFFFF5CA8,
    0xFFF02000, 0xFFFF7A18, 0xFFFFDC5A, 0xFF6EFF8C)

@Composable
fun ParticlePanel(editor: EditorState, layer: Layer, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val settings = layer.particles
    fun change(edit: (ParticleSettings) -> ParticleSettings) =
        editor.updateLayer(layer.id) { it.copy(particleSettings = edit(it.particles)) }

    Column(modifier.entrance().background(KColors.Surface).padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Particles", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                KIcon(IconKind.CLOSE, Color.White, Modifier.size(18.dp))
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PARTICLE_PRESETS.forEach { name ->
                    Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (settings.preset == name) KColors.Accent else KColors.Surface2)
                        .clickable { editor.updateLayer(layer.id) { it.withParticlePreset(name) } }
                        .padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            ColorRow("Particle Color", settings.color) { c -> change { it.copy(color = c) } }
            ColorRow("End Color", settings.endColor or (0xFF shl 24)) { c -> change { it.copy(endColor = c) } }
            SECTIONS.forEach { (title, controls) ->
                Text(title, color = KColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                controls.forEach { PropSlider(editor, layer, it) }
                if (title == "Emitter") {
                    Toggle("Sphere Emitter", settings.sphereEmitter) { on -> change { it.copy(sphereEmitter = on) } }
                    Toggle("Leave Trail", settings.emitterMotion == "Leave Trail") { on ->
                        change { it.copy(emitterMotion = if (on) "Leave Trail" else "Follow") }
                    }
                }
                if (title == "Render") Toggle("Add Mode", settings.additive) { on -> change { it.copy(additive = on) } }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PropSlider(editor: EditorState, layer: Layer, control: Control) {
    val prop = layer.p(control.id)
    val value = prop.valueAt(editor.time)
    val keyed = prop.keys.any { abs(it.t - editor.time) <= editor.frame / 2f }
    var dragging by remember(layer.id, control.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(control.label, color = if (prop.keys.isEmpty()) Color.White else KColors.Accent, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            Text(if (control.max <= 30f) "%.2f".format(value) else "%.0f".format(value), color = KColors.Muted, fontSize = 12.sp)
            Box(Modifier.size(30.dp).clickable { editor.toggleKeyAtTime(layer.id, control.id) }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(9.dp).rotate(45f)
                    .background(if (keyed) KColors.Accent else Color.Transparent)
                    .border(1.dp, if (prop.keys.isEmpty()) KColors.Muted else KColors.Accent))
            }
        }
        Slider(
            value = value.coerceIn(control.min, control.max), valueRange = control.min..control.max,
            onValueChange = {
                // One undo step per drag, however many updates it produces.
                if (!dragging) { dragging = true; editor.beginEdit() }
                editor.setPropValue(layer.id, control.id, it)
            },
            onValueChangeFinished = { dragging = false },
            colors = SliderDefaults.colors(thumbColor = KColors.Accent, activeTrackColor = KColors.Accent,
                inactiveTrackColor = KColors.Surface2),
            modifier = Modifier.height(26.dp)
        )
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
    }
}

@Composable
private fun ColorRow(label: String, color: Int, onPick: (Int) -> Unit) {
    var hex by remember(color) { mutableStateOf("%06X".format(color and 0xFFFFFF)) }
    Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(hex, { typed ->
            hex = typed.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
            if (hex.length == 6) onPick((0xFF000000L or hex.toLong(16)).toInt())
        }, singleLine = true, textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
            cursorBrush = SolidColor(KColors.Accent),
            modifier = Modifier.padding(end = 8.dp).width(70.dp).clip(RoundedCornerShape(8.dp)).background(KColors.Surface2).padding(7.dp))
        SWATCHES.forEach { swatch ->
            Box(Modifier.padding(end = 8.dp).size(28.dp).clip(CircleShape).background(Color(swatch))
                .border(2.dp, if (swatch.toInt() == color) KColors.Accent else Color.Transparent, CircleShape)
                .clickable { onPick(swatch.toInt()) })
        }
    }
}

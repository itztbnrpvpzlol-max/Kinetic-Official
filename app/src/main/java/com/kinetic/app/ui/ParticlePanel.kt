package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.model.*
import com.kinetic.app.model.PropId.*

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

/** Particle controls, shown inside the shared tool panel with its graph and keyframe rail. */
@Composable
fun ParticlePanel(editor: EditorState, layer: Layer) {
    val settings = layer.particles
    // Which colour the inline picker is editing: 0 start, 1 end, null when closed.
    var picking by remember(layer.id) { mutableStateOf<Int?>(null) }
    var opened by remember(layer.id) { mutableIntStateOf(0) }
    fun change(edit: (ParticleSettings) -> ParticleSettings) =
        editor.updateLayer(layer.id) { it.copy(particleSettings = edit(it.particles)) }

    val target = picking
    if (target != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { picking = null }, contentAlignment = Alignment.Center) {
                    KIcon(IconKind.BACK, KColors.Text, Modifier.size(16.dp))
                }
                Text(if (target == 0) "Particle Color" else "End Color", color = KColors.Text, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
            }
            key(target) {
                ColorPickerBody(opened, onColor = { picked ->
                    val solid = picked or (0xFF shl 24)
                    // Live preview; the undo step was recorded when the picker opened.
                    editor.updateLayer(layer.id, push = false) {
                        it.copy(particleSettings = if (target == 0) it.particles.copy(color = solid)
                            else it.particles.copy(endColor = solid))
                    }
                })
            }
        }
        return
    }
    fun open(which: Int, color: Int) {
        editor.beginEdit(); opened = color or (0xFF shl 24); picking = which
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PARTICLE_PRESETS.forEach { name ->
                Box(Modifier.height(28.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (settings.preset == name) KColors.Accent else KColors.Bg)
                    .clickable { editor.updateLayer(layer.id) { it.withParticlePreset(name) } }
                    .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(name, color = if (settings.preset == name) Color.White else KColors.Text,
                        fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        ColorRow("Particle Color", settings.color) { open(0, settings.color) }
        ColorRow("End Color", settings.endColor) { open(1, settings.endColor) }
        SECTIONS.forEach { (title, controls) ->
            Text(title, color = KColors.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp))
            controls.forEach { PropLine(editor, layer, it) }
            if (title == "Emitter") {
                Toggle("Sphere Emitter", settings.sphereEmitter) { on -> change { it.copy(sphereEmitter = on) } }
                Toggle("Leave Trail", settings.emitterMotion == "Leave Trail") { on ->
                    change { it.copy(emitterMotion = if (on) "Leave Trail" else "Follow") }
                }
            }
            if (title == "Render") Toggle("Add Mode", settings.additive) { on -> change { it.copy(additive = on) } }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** A scrubbable property. Selecting it points the rail's graph and keyframe buttons at it. */
@Composable
private fun PropLine(editor: EditorState, layer: Layer, control: Control) {
    val value = layer.p(control.id).valueAt(editor.time)
    val fine = control.max <= 30f
    ScrubValueBar(control.label, value, Modifier.fillMaxWidth(),
        step = if (fine) .05f else (control.max - control.min) / 600f, snapStep = if (fine) .05f else 1f,
        selected = editor.selectedProp == control.id, onSelect = { editor.selectProp(control.id) },
        minValue = control.min, maxValue = control.max, valueFormat = if (fine) "%.2f" else "%.0f",
        onScrubStart = { editor.selectProp(control.id); editor.beginEdit() }) { editor.setPropValue(layer.id, control.id, it) }
}

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(6.dp)).background(KColors.Bg)
        .border(1.dp, KColors.Line, RoundedCornerShape(6.dp))
        .clickable { onChange(!on) }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = KColors.Text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.size(width = 42.dp, height = 28.dp),
            colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
    }
}

@Composable
private fun ColorRow(label: String, color: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(6.dp)).background(KColors.Bg)
        .border(1.dp, KColors.Line, RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = KColors.Text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(Color(color or (0xFF shl 24)))
            .border(1.dp, KColors.Dim, RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(8.dp))
        Text("#%06X".format(color and 0xFFFFFF), color = KColors.Muted, fontSize = 10.sp)
    }
}

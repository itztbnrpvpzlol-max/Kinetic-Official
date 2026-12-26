package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AppSettings

private val CardColor = Color(0xFF141414)
private val ChipColor = Color(0xFF242424)
private val Muted = Color(0xFF8C8C8C)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onBackupProjects: () -> Unit,
    onRestoreBackup: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(CardColor).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
            }
            Text("Settings", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("Appearance") {
                Label("Accent color", AppSettings.ACCENTS[settings.accentIndex].first)
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    AppSettings.ACCENTS.forEachIndexed { i, (name, argb) ->
                        Box(Modifier.size(40.dp).clip(CircleShape)
                            .background(if (i == settings.accentIndex) Color.White else Color.Transparent)
                            .clickable(onClickLabel = name) { settings.updateAccent(i) }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(argb)))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Label("Interface size", "${(settings.interfaceScale * 100).toInt()}%")
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("XS" to 0.70f, "S" to 0.85f, "M" to 1f, "L" to 1.15f, "XL" to 1.30f).forEach { (label, scale) ->
                        val on = kotlin.math.abs(settings.interfaceScale - scale) < 0.01f
                        Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color.White else ChipColor)
                            .clickable { settings.updateInterfaceScale(scale) }, contentAlignment = Alignment.Center) {
                            Text(label, color = if (on) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            Section("Playback") {
                Row(Modifier.fillMaxWidth().clickable { settings.updateLoop(!settings.loop) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Loop playback", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = settings.loop, onCheckedChange = { settings.updateLoop(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
                }
            }
            Section("Backup") {
                Action("Back up projects", "Save all projects and media to a ZIP file", onBackupProjects)
                Action("Restore a backup", "Bring back projects from a Kinetic ZIP", onRestoreBackup)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardColor), content = content)
    Spacer(Modifier.height(18.dp))
}

@Composable
private fun Label(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(value, color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun Action(title: String, note: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp)
        Text(note, color = Muted, fontSize = 12.sp)
    }
}

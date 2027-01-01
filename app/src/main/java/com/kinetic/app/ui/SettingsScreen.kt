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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AppSettings

private val CardColor: Color get() = KColors.Surface
private val ChipColor = Color(0xFF242424)
private val Muted = Color(0xFF8C8C8C)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onBackupProjects: () -> Unit,
    onRestoreBackup: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(KColors.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(CardColor).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
            }
            Text(Tr("Settings"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("Appearance") {
                Label(Tr("Accent color"), if (settings.customAccent != 0L) "Custom" else AppSettings.ACCENTS[settings.accentIndex].first)
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    AppSettings.ACCENTS.forEachIndexed { i, (name, argb) ->
                        Box(Modifier.size(40.dp).clip(CircleShape)
                            .background(if (i == settings.accentIndex && settings.customAccent == 0L) Color.White else Color.Transparent)
                            .clickable(onClickLabel = name) { settings.updateAccent(i) }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(argb)))
                        }
                    }
                }
                CustomAccent(settings)
                Dropdown("Background", AppSettings.THEMES[settings.themeIndex][0] as String,
                    AppSettings.THEMES.map { it[0] as String }) { settings.updateTheme(it) }
                Toggle("Reduce motion", settings.reduceMotion) { settings.updateReduceMotion(it) }
                Dropdown(Tr("Interface size"), "${(settings.interfaceScale * 100).toInt()}%",
                    AppSettings.INTERFACE_SIZES.map { it.first }) { settings.updateInterfaceScale(AppSettings.INTERFACE_SIZES[it].second) }
                Dropdown(Tr("Language"), Tr.name(), Tr.languages.map { it.second }) { settings.updateLanguage(Tr.languages[it].first) }
            }
            Section("Playback") {
                Row(Modifier.fillMaxWidth().clickable { settings.updateLoop(!settings.loop) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Tr("Loop playback"), color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = settings.loop, onCheckedChange = { settings.updateLoop(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
                }
                Row(Modifier.fillMaxWidth().clickable { settings.updateAutoCloseMediaImport(!settings.autoCloseMediaImport) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-close downloaded clips", color = Color.White, fontSize = 15.sp)
                        Text("Close the media panel after a clip is added", color = Muted, fontSize = 12.sp)
                    }
                    Switch(checked = settings.autoCloseMediaImport, onCheckedChange = { settings.updateAutoCloseMediaImport(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
                }
            }
            Section("Export") {
                val choices = listOf("Full" to 1f, "Balanced" to 0.67f, "Fast" to 0.5f)
                Dropdown("Effect quality", choices.firstOrNull { it.second == settings.exportEffectScale }?.first ?: "Balanced",
                    choices.map { it.first }) { settings.updateExportEffectScale(choices[it].second) }
                Text("Lower settings render effects at a smaller size: faster, slightly softer.",
                    color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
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
    Text(Tr(title), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardColor), content = content)
    Spacer(Modifier.height(18.dp))
}

@Composable
private fun CustomAccent(settings: AppSettings) {
    var hex by remember {
        mutableStateOf(if (settings.customAccent == 0L) "" else "%06X".format(settings.customAccent and 0xFFFFFF))
    }
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Custom colour  #", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        androidx.compose.foundation.text.BasicTextField(
            value = hex,
            onValueChange = { typed ->
                hex = typed.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                if (hex.length == 6) settings.updateCustomAccent(0xFF000000L or hex.toLong(16))
            },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(KColors.Accent),
            modifier = Modifier.width(96.dp).clip(RoundedCornerShape(10.dp)).background(ChipColor).padding(10.dp)
        )
    }
}

@Composable
private fun Toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
    }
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

@Composable
private fun Dropdown(title: String, value: String, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Box {
            Text("$value  \u25BE", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(ChipColor).padding(horizontal = 12.dp, vertical = 8.dp))
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(ChipColor).heightIn(max = 340.dp)) {
                options.forEachIndexed { i, option ->
                    DropdownMenuItem(text = { Text(option, color = Color.White) }, onClick = { open = false; onPick(i) })
                }
            }
        }
    }
}

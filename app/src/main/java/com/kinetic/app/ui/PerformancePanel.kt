package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.data.AppSettings
import com.kinetic.app.data.PerfPrefs
import com.kinetic.app.data.SmartFrameCache
import kotlinx.coroutines.launch

private val CardColor = Color(0xFF141414)
private val Chip = Color(0xFF242424)
private val Muted = Color(0xFF8C8C8C)

@Composable
internal fun PerformancePanel(settings: AppSettings, onClose: () -> Unit) {
    val context = LocalContext.current
    remember { PerfPrefs.load(context); true }
    var cleared by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(CardColor).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
                }
                Text(Tr("Performance"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Card("Preview quality", "Lower plays smoother. Exports stay full quality.") {
                    Choices(AppSettings.PREVIEW_QUALITIES, settings.previewQualityIndex) { settings.updatePreviewQuality(it) }
                }
                Card("Effects preview", "Resolution used for effects while editing.") {
                    Choices(listOf("Faster", "Balanced", "Sharper"), PerfPrefs.effects) { PerfPrefs.updateEffects(it) }
                }
                Card("Video frame cache", "Larger scrubs more smoothly and uses more memory.") {
                    Choices(listOf("Small", "Normal", "Large"), PerfPrefs.cache) { PerfPrefs.updateCache(it) }
                    Spacer(Modifier.height(8.dp))
                    Choices(listOf(if (cleared) "Cache cleared \u2713" else "Clear cache"), -1) {
                        SmartFrameCache.clear()
                        scope.launch { com.kinetic.app.data.MediaLoader.clearPersistentPreviewCache(context); cleared = true }
                    }
                }
                Card("Preview diagnostics", "Show rendering details over the preview.") {
                    Switch(checked = settings.showPreviewDiagnostics, onCheckedChange = { settings.updateShowPreviewDiagnostics(it) })
                }
                val memory = android.app.ActivityManager.MemoryInfo().also {
                    (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it)
                }
                Card("Your device", "${Runtime.getRuntime().availableProcessors()} CPU cores \u00B7 " +
                        "${"%.1f".format(memory.totalMem / 1_073_741_824.0)} GB RAM \u00B7 " +
                        "${Runtime.getRuntime().maxMemory() / 1_048_576} MB app limit") {}
            }
        }
    }
}

@Composable
private fun Card(title: String, note: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(16.dp)).background(CardColor).padding(14.dp)) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(note, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        content()
    }
}

@Composable
private fun Choices(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (i == selected) Color.White else Chip)
                .clickable { onPick(i) }, contentAlignment = Alignment.Center) {
                Text(label, color = if (i == selected) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

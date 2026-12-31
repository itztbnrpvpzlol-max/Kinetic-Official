package com.kinetic.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetic.app.BuildConfig
import com.kinetic.app.R
import com.kinetic.app.engine.EffectCraftNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CardColor: Color get() = KColors.Surface
private val Muted = Color(0xFF8C8C8C)

@Composable
internal fun AboutPanel(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(KColors.Bg).entrance().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(CardColor).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp))
                }
                Text(Tr("About"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp))
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(28.dp))
                Image(painterResource(R.drawable.kinetic_wordmark), "Kinetic", Modifier.width(220.dp).height(62.dp))
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Version ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 13.sp)
                    betabadge(Modifier.padding(start = 8.dp))
                }
                Spacer(Modifier.height(32.dp))
                Section("Build info") {
                    Info("Version", BuildConfig.VERSION_NAME)
                    Info("Build number", BuildConfig.VERSION_CODE.toString())
                    Info("Build type", BuildConfig.BUILD_TYPE.replaceFirstChar { it.uppercase() })
                    Info("Package", BuildConfig.APPLICATION_ID)
                    Info("Android", "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                    Info("Device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                }
                Section("Effects GPU") { GpuCheck() }
                Section("Developer") { Person("SevenZero", "Lead developer", R.drawable.dev_sevenzero) }
                Section("Assisting developers") {
                    listOf("Rex" to R.drawable.dev_rex, "Robert Scianatico" to R.drawable.dev_robert, "Ali" to R.drawable.dev_ali)
                        .forEach { (name, photo) -> Person(name, "Assisting developer", photo) }
                }
                Spacer(Modifier.height(12.dp))
                Text("Made by Axeon Team", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun GpuCheck() {
    var report by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lines = report?.split("\n")
    Column(Modifier.fillMaxWidth().clickable(enabled = !busy) {
        busy = true
        scope.launch {
            report = withContext(Dispatchers.Default) {
                runCatching { EffectCraftNative.nativeGpuInfo() }.getOrNull() ?: "Check failed"
            }
            busy = false
        }
    }.padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(if (busy) "Checking..." else "Check GPU", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        lines?.forEachIndexed { i, line ->
            val label = listOf("Engine", "OpenGL path", "Effects run").getOrNull(i)
            Text(if (label == null || lines.size < 3) line else "$label: $line", color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardColor).padding(vertical = 4.dp), content = content)
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun Person(name: String, role: String, photo: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(photo), null, Modifier.size(44.dp).clip(CircleShape))
        Column(Modifier.padding(start = 12.dp)) {
            Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(role, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

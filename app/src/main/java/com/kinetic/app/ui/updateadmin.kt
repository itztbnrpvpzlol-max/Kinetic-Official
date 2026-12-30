package com.kinetic.app.ui

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.apkfile
import com.kinetic.app.data.appupdate
import com.kinetic.app.data.apprelease

private fun work(run: () -> Unit) {
    Thread(run).apply { name = "KineticPublish" }.start()
}

private fun main(run: () -> Unit) {
    Handler(Looper.getMainLooper()).post(run)
}

@Composable
internal fun updateadmin(token: String) {
    val context = LocalContext.current.applicationContext
    var apk by remember { mutableStateOf<apkfile?>(null) }
    var notes by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf<List<apprelease>>(emptyList()) }

    fun reload() = work {
        val result = runCatching { appupdate.releases(token) }
        main { result.fold({ list = it }, { status = it.message.orEmpty() }) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            busy = true
            status = "Reading APK..."
            work {
                val result = runCatching { appupdate.pick(context, uri) }
                main {
                    busy = false
                    result.fold({ apk = it; status = "" }, { apk = null; status = it.message.orEmpty() })
                }
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KColors.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Push an update", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            betabadge(Modifier.padding(start = 8.dp))
        }
        Button(enabled = !busy, onClick = { picker.launch("*/*") }) { Text("Choose APK") }
        apk?.let { Text("Version ${it.versionname} (build ${it.versioncode})", color = Color.White, fontSize = 13.sp) }
        OutlinedTextField(notes, { notes = it.take(4000) }, Modifier.fillMaxWidth(), label = { Text("What's new") }, minLines = 3)
        Button(enabled = !busy && apk != null && notes.isNotBlank(), onClick = {
            val chosen = apk ?: return@Button
            val text = notes.trim()
            busy = true
            work {
                val result = runCatching { appupdate.publish(token, chosen, text) { p -> main { status = "Uploading ${(p * 100).toInt()}%" } } }
                main {
                    busy = false
                    result.fold({ status = "Published."; apk = null; notes = ""; reload() }, { status = it.message.orEmpty() })
                }
            }
        }) { Text("Push to all users") }
        if (status.isNotBlank()) Text(status, color = Color.White, fontSize = 13.sp)
        list.forEach { release ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${release.versionname} (build ${release.versioncode})", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = {
                    work {
                        val result = runCatching { appupdate.withdraw(token, release.versioncode) }
                        main { status = result.fold({ "Withdrawn." }, { it.message.orEmpty() }); reload() }
                    }
                }) { Text("Withdraw") }
            }
        }
    }
}

package com.kinetic.app.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.io.File

object CrashReport {
    private var installed = false
    private fun file(context: Context) = File(context.filesDir, "last-crash.txt")

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText("Thread ${thread.name}\n" + error.stackTraceToString().take(12000)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pending(context: Context): String? {
        val saved = runCatching { file(context).takeIf { it.exists() }?.readText() }.getOrNull()
        val exit = if (Build.VERSION.SDK_INT >= 30) runCatching { exitText(context) }.getOrNull() else null
        return listOfNotNull(saved, exit).joinToString("\n\n").ifBlank { null }
    }

    private fun exitText(context: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = manager.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return null
        val prefs = context.getSharedPreferences("kinetic_prefs", Context.MODE_PRIVATE)
        if (info.timestamp <= prefs.getLong("seenExit", 0L)) return null
        val reason = when (info.reason) {
            ApplicationExitInfo.REASON_CRASH -> "Java crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            ApplicationExitInfo.REASON_ANR -> "Not responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Out of memory"
            ApplicationExitInfo.REASON_SIGNALED -> "Killed by system"
            else -> return null
        }
        val trace = runCatching {
            info.traceInputStream?.use { input ->
                String(input.readBytes(), Charsets.ISO_8859_1)
                    .split(Regex("[^\\x20-\\x7E]+")).filter { it.length > 5 }.joinToString("\n").take(6000)
            }
        }.getOrNull().orEmpty()
        return "$reason (status ${info.status})\n${info.description.orEmpty()}\n$trace"
    }

    fun dismiss(context: Context) {
        runCatching { file(context).delete() }
        context.getSharedPreferences("kinetic_prefs", Context.MODE_PRIVATE).edit().putLong("seenExit", System.currentTimeMillis()).apply()
    }
}

@Composable
fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashReport.pending(context)) }
    val text = report ?: return
    fun close() {
        CrashReport.dismiss(context)
        report = null
    }
    Dialog(onDismissRequest = { close() }) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(KColors.Surface).padding(16.dp)) {
            Text("Kinetic closed unexpectedly", color = KColors.Text, fontSize = 16.sp)
            Column(Modifier.padding(vertical = 10.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                Text(text, color = KColors.Muted, fontSize = 10.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text("Dismiss", color = KColors.Muted, fontSize = 13.sp, modifier = Modifier.clickable { close() }.padding(10.dp))
                Text("Copy", color = KColors.Accent, fontSize = 13.sp, modifier = Modifier.clickable {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Kinetic crash", text))
                    close()
                }.padding(10.dp))
            }
        }
    }
}

package com.kinetic.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AccountApi
import com.kinetic.app.data.AccountInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun AccountScreen(token: String, onUsernameChanged: (String) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<AccountInfo?>(null) }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        withContext(Dispatchers.IO) { AccountApi.load(token) }
            .onSuccess { account = it; username = it.username; email = it.email }
            .onFailure { message = it.message }
    }
    LaunchedEffect(token) { reload() }

    fun run(done: String, call: () -> Result<Unit>) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            withContext(Dispatchers.IO) { call() }
                .onSuccess {
                    message = done; newPassword = ""; confirm = ""; current = ""
                    reload()
                    account?.let { onUsernameChanged(it.username) }
                }
                .onFailure { message = it.message }
            busy = false
        }
    }
    androidx.activity.compose.BackHandler(onBack = onClose)

    val info = account
    val sensitive = info != null && (email.trim().lowercase() != info.email.lowercase() || newPassword.isNotEmpty())
    val changed = info != null && (sensitive || username.trim() != info.username)

    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}.statusBarsPadding().navigationBarsPadding()
        .imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(KColors.Surface).clickable(onClick = onClose),
                contentAlignment = Alignment.Center) { KIcon(IconKind.BACK, Color.White, Modifier.size(20.dp)) }
            Text(Tr("Account"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 14.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).animateContentSize()) {
            Card {
                Field("Username", username) { username = it.take(24) }
                Field("Email", email) { email = it.take(254) }
            }
            Card {
                Field("New password", newPassword, secret = true) { newPassword = it.take(72) }
                AnimatedVisibility(newPassword.isNotEmpty()) {
                    Field("Repeat new password", confirm, secret = true) { confirm = it.take(72) }
                }
                AnimatedVisibility(sensitive) {
                    Field("Current password", current, secret = true) { current = it.take(72) }
                }
            }
            if (info?.google == true) Note("Signed up with Google? Email and password changes need a Kinetic password.")
            Button(if (busy) "Saving\u2026" else "Save changes", enabled = changed && !busy) {
                if (newPassword != confirm && newPassword.isNotEmpty()) message = "The new passwords don't match."
                else run("Saved.") {
                    AccountApi.update(token, JSONObject().put("username", username.trim()).put("email", email.trim())
                        .put("newPassword", newPassword).put("currentPassword", current))
                }
            }
            message?.let { Note(it) }
            Spacer(Modifier.height(18.dp))
            Card {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Hide profile badges", color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = info?.hideBadges == true, enabled = info != null && !busy,
                        onCheckedChange = { hide -> run("Saved.") { AccountApi.update(token, JSONObject().put("hideBadges", hide)) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = KColors.Accent, checkedThumbColor = Color.White))
                }
                Text("Sign out other devices", color = Color.White, fontSize = 15.sp, modifier = Modifier.fillMaxWidth()
                    .clickable { run("Other devices have been signed out.") { AccountApi.signOutOthers(token) } }.padding(14.dp))
            }
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(KColors.Surface), content = content)
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun Note(text: String) = Text(text, color = KColors.Muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        Text(label, color = KColors.Dim, fontSize = 12.sp)
        BasicTextField(value, onChange, singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
            cursorBrush = SolidColor(KColors.Accent),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}

@Composable
private fun Button(text: String, enabled: Boolean, onClick: () -> Unit) {
    val color by androidx.compose.animation.animateColorAsState(if (enabled) KColors.Accent else KColors.Surface2, label = "save")
    Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(color)
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

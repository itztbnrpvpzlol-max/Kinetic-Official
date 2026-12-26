package com.kinetic.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.BuildConfig

private val Panel = Color(0xFF0E131F)
private val Card = Color(0xFF171E2D)
private val Muted = Color(0xFF8C96A8)

private class Entry(val id: String, val subtitle: String, val tint: Color, val icon: IconKind?)

/** Right-hand home menu. [onSelect] gets the same ids the old text list used. */
@Composable
internal fun HomeMenu(
    username: String, avatarUrl: String?, isAdmin: Boolean,
    onDismiss: () -> Unit, onSelect: (String) -> Unit
) {
    val slide = remember { Animatable(1f) }
    LaunchedEffect(Unit) { slide.animateTo(0f, tween(220)) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .6f)).clickable(onClick = onDismiss))
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(300.dp)
                .graphicsLayer { translationX = size.width * slide.value }
                .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                .background(Panel)
                .clickable(enabled = true, onClick = {}, indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() })
                .statusBarsPadding().navigationBarsPadding().padding(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RemoteAccountAvatar(avatarUrl, Modifier.size(48.dp).clip(CircleShape))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(username, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (isAdmin) "Administrator" else "Kinetic account", color = Muted, fontSize = 12.sp)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(Card).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center) {
                    KIcon(IconKind.CLOSE, Color.White, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Group("General", listOf(
                    Entry("Account", "Profile and sign-in", Color(0xFF4C8DFF), null),
                    Entry("Performance", "Speed and playback", Color(0xFFFFB14C), IconKind.MOTION),
                    Entry("Settings", "App preferences", Color(0xFFA78BFA), IconKind.SETTINGS)
                ), onSelect)
                Group("Support", listOf(Entry("About", "Version and info", Color(0xFF34D399), IconKind.INFO)), onSelect)
                if (isAdmin) Group("Admin", listOf(Entry("Admin panel", "Manage users and content", Color(0xFFFF6B7A), IconKind.LOCK)), onSelect)
            }
            Text("Kinetic ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
        }
    }
}

@Composable
private fun Group(title: String, entries: List<Entry>, onSelect: (String) -> Unit) {
    Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card)) {
        entries.forEach { e ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(e.id) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(e.tint.copy(alpha = .16f)),
                    contentAlignment = Alignment.Center) {
                    if (e.icon == null) Icon(Icons.Filled.Person, null, tint = e.tint, modifier = Modifier.size(21.dp))
                    else KIcon(e.icon, e.tint, Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(e.id, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(e.subtitle, color = Muted, fontSize = 11.sp)
                }
                Icon(Icons.Filled.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(20.dp))
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

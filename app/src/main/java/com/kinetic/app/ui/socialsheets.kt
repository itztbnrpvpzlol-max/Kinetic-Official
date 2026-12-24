package com.kinetic.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.CommunityAccount
import com.kinetic.app.data.notice
import com.kinetic.app.data.social
import com.kinetic.app.data.socialapi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun searchsheet(onclose: () -> Unit) {
    var term by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<CommunityAccount>?>(emptyList()) }
    LaunchedEffect(term) {
        if (term.isBlank()) found = emptyList()
        else {
            delay(300)
            found = null
            found = withContext(Dispatchers.IO) { socialapi.search(term.trim()) }
        }
    }
    ModalBottomSheet(onDismissRequest = onclose, containerColor = Color(0xFF141414)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp).heightIn(min = 320.dp)) {
            OutlinedTextField(term, { term = it.take(40) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search people") }, shape = RoundedCornerShape(24.dp))
            Spacer(Modifier.height(10.dp))
            if (term.isNotBlank()) accountlist(found)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun noticesheet(token: String, onclose: () -> Unit) {
    var items by remember { mutableStateOf<List<notice>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(token) {
        val result = withContext(Dispatchers.IO) { socialapi.notices(token) }
        failed = result == null
        items = result.orEmpty()
    }
    ModalBottomSheet(onDismissRequest = onclose, containerColor = Color(0xFF141414)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp).heightIn(min = 320.dp, max = 520.dp).verticalScroll(rememberScrollState())) {
            Text("Notifications", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            val list = items
            if (list == null) Text("Loading...", color = Color(0xFF8A909B), modifier = Modifier.padding(top = 12.dp))
            else if (failed) Text("Couldn't load notifications.", color = Color(0xFF8A909B), modifier = Modifier.padding(top = 12.dp))
            else if (list.isEmpty()) Text("Nothing yet.", color = Color(0xFF8A909B), modifier = Modifier.padding(top = 12.dp))
            else list.forEach { item ->
                val what = when (item.kind) {
                    "like" -> "liked your post"
                    "repost" -> "reposted your post"
                    "comment" -> "commented"
                    else -> "followed you"
                }
                Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1E1E1E))
                    .clickable { social.open(item.username) }.padding(12.dp)) {
                    Text("${item.displayname.ifBlank { item.username }} $what", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (item.preview.isNotBlank()) Text(item.preview, color = Color(0xFF8A909B), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun tabrow(tabs: List<String>, selected: String, onpick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF141414)).padding(4.dp)) {
        tabs.forEach { tab ->
            Box(Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(if (tab == selected) Color.White else Color.Transparent)
                .clickable { onpick(tab) }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                Text(tab, color = if (tab == selected) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

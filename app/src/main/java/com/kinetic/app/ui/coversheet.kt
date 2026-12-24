package com.kinetic.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.data.covers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun coversheet(project: ProjectStore.ProjectInfo, onclose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf<Bitmap?>(null) }
    var markers by remember { mutableStateOf<List<Float>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(project.id) {
        markers = withContext(Dispatchers.IO) { ProjectStore(context).load(project.id)?.beatMarkers.orEmpty() }
    }
    LaunchedEffect(project.id, covers.stamp) {
        current = withContext(Dispatchers.IO) { covers.load(context, project.id) }
            ?: ProjectThumbnailRenderer.render(context, project.id, edge = 640)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            withContext(Dispatchers.IO) { covers.pick(context, project.id, uri) }
            busy = false
        }
    }
    ModalBottomSheet(onDismissRequest = onclose, containerColor = Color(0xFF141414)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
            Text("Project thumbnail", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().padding(top = 14.dp).height(200.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                current?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                if (busy) CircularProgressIndicator(color = Color.White)
            }
            Text("Beat marker frames", color = Color(0xFF8A909B), fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            if (markers.isEmpty()) Text("Add beat markers in the editor to use a frame here.", color = Color.White, fontSize = 13.sp)
            else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(markers) { time ->
                    var frame by remember(time) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(time) { frame = ProjectThumbnailRenderer.render(context, project.id, at = time, edge = 240) }
                    Column(Modifier.clickable(enabled = !busy) {
                        scope.launch {
                            busy = true
                            ProjectThumbnailRenderer.render(context, project.id, at = time, edge = 1280)?.let { covers.save(context, project.id, it) }
                            busy = false
                        }
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(112.dp, 72.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                            frame?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        }
                        Text("%.2fs".format(time), color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { picker.launch("image/*") }, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Upload image") }
                OutlinedButton(onClick = { covers.clear(context, project.id) }, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp)) { Text("Use automatic", color = Color.White) }
            }
        }
    }
}

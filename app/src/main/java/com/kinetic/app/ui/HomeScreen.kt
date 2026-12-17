package com.kinetic.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kinetic.app.model.CompSettings
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.R
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.model.LayerType
import com.kinetic.app.model.sourceTimeAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(
    newCompDefaults: CompSettings,
    onNewComposition: (CompSettings) -> Unit,
    onImportProject: () -> Unit,
    onExportProject: (ProjectStore.ProjectInfo) -> Unit,
    onOpenSettings: () -> Unit,
    projects: List<ProjectStore.ProjectInfo>,
    onOpenProject: (ProjectStore.ProjectInfo) -> Unit,
    onDeleteProject: (ProjectStore.ProjectInfo) -> Unit
) {
    var showNewComp by remember { mutableStateOf(false) }
    if (showNewComp) CompSettingsDialog(
        "New Composition", "Create", newCompDefaults.copy(name = "Comp ${projects.size + 1}"),
        onConfirm = { showNewComp = false; onNewComposition(it) },
        onDismiss = { showNewComp = false }
    )
    Column(Modifier.fillMaxSize().background(KColors.Bg).statusBarsPadding().navigationBarsPadding()) {
        Header(onOpenSettings)
        Column(Modifier.widthIn(max = 900.dp).fillMaxSize().align(Alignment.CenterHorizontally).padding(horizontal = 18.dp)) {
            Spacer(Modifier.height(16.dp))
            NewCompositionCard { showNewComp = true }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Import Project", onImportProject, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Your projects", color = KColors.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("${projects.size}", color = KColors.Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            if (projects.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 34.dp)) {
                        Text("No projects yet", color = KColors.Muted, fontSize = 15.sp)
                        Spacer(Modifier.height(5.dp))
                        Text("Your autosaved compositions will appear here.", color = KColors.Muted, fontSize = 12.sp)
                    }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(projects, key = { it.id }) { project ->
                        ProjectCard(project, onClick = { onOpenProject(project) }, onDelete = { onDeleteProject(project) }, onExport = { onExportProject(project) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(onOpenSettings: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.kinetic_icon), "Kinetic", Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
            Text("Kinetic", color = KColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) { KIcon(IconKind.SETTINGS, KColors.Muted) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KColors.Line))
    }
}

@Composable
private fun NewCompositionCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().heightIn(min = 178.dp).clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape).clickable(onClick = onClick).padding(22.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TrackBar(0.46f, 0f, KColors.Clip)
            TrackBar(0.78f, 0.12f, Color(0xFF2B4A5E))
            TrackBar(0.92f, 0f, Color(0xFF2A2A2A))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(KColors.Clip), contentAlignment = Alignment.Center) {
                Text("+", color = KColors.ClipText, fontSize = 20.sp)
            }
            Text("New Composition", color = KColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ProjectCard(
    project: ProjectStore.ProjectInfo,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(KColors.Surface)
            .border(1.dp, KColors.Line, shape).clickable(onClick = onClick)
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProjectCardThumbnail(project, Modifier.width(100.dp).height(58.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(project.name, color = KColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text("${project.layerCount} layers  ·  ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.updatedAt))}",
                color = KColors.Muted, fontSize = 11.sp, maxLines = 1)
        }
        IconButton(onClick = onDelete) { KIcon(IconKind.DELETE, KColors.Muted) }
        var menuOpen by remember(project.id) { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menuOpen = true }) { KIcon(IconKind.MORE_V, KColors.Muted) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Export Project File", color = KColors.Text) }, onClick = {
                    menuOpen = false
                    onExport()
                })
            }
        }
    }
}

@Composable
private fun ProjectCardThumbnail(project: ProjectStore.ProjectInfo, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(project.id) { mutableStateOf<Bitmap?>(null) }
    var fallbackColor by remember(project.id) { mutableStateOf(0xFF26313D.toInt()) }
    var fallbackText by remember(project.id) { mutableStateOf("Kinetic") }
    LaunchedEffect(project.id, project.updatedAt) {
        bitmap = null
        val saved = withContext(Dispatchers.IO) { ProjectStore(context).load(project.id) }
        if (saved != null) {
            val firstShape = saved.layers.firstOrNull { it.visible && it.type == LayerType.SHAPE }
            fallbackColor = firstShape?.color ?: saved.comp?.background?.toInt() ?: 0xFF26313D.toInt()
            fallbackText = saved.layers.firstOrNull { it.visible && it.type == LayerType.TEXT }?.text
                ?.lineSequence()?.firstOrNull()?.take(18) ?: saved.name
            val media = saved.layers.firstOrNull {
                it.visible && it.uri != null && (it.type == LayerType.VIDEO || it.type == LayerType.IMAGE)
            }
            if (media != null) {
                bitmap = MediaLoader.bitmapFor(
                    context, Uri.parse(media.uri), media.type, media.sourceTimeAt(media.start, 1f / (saved.comp?.fps ?: 30)),
                    2, 360, lowPriorityRequest = true, persistToDisk = false
                )
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color(fallbackColor)), contentAlignment = Alignment.Center) {
        val frame = bitmap
        if (frame != null && !frame.isRecycled) {
            Image(frame.asImageBitmap(), contentDescription = "Composition thumbnail",
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(fallbackColor))
                drawRect(Color.Black.copy(alpha = .18f), size = androidx.compose.ui.geometry.Size(size.width, size.height * .32f))
            }
            Text(fallbackText, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(4.dp))
        }
    }
}

@Composable
private fun TrackBar(width: Float, offset: Float, color: Color) {
    Row(Modifier.fillMaxWidth()) {
        if (offset > 0f) Spacer(Modifier.weight(offset))
        Box(Modifier.weight(width).height(14.dp).clip(RoundedCornerShape(7.dp)).background(color))
        val rest = 1f - width - offset
        if (rest > 0f) Spacer(Modifier.weight(rest))
    }
}

@Composable
private fun ActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.clip(shape).background(KColors.Surface).border(1.dp, KColors.Line, shape).clickable(onClick = onClick).padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, color = KColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

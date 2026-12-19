package com.kinetic.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import com.kinetic.app.model.CompSettings
import java.text.DateFormat
import java.util.Date

private val HomeNavy = Color(0xFF111827)
private val HomeBorder = Color(0xFF596273)
private val HomeBlack = Color(0xFF000000)
private val HomeWhite = Color(0xFFF7F7F8)
private val HomeMuted = Color(0xFFCBD0D8)
private val HomeBlue = Color(0xFF347FF0)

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
    var showMenu by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf<String?>(null) }
    if (showNewComp) CompSettingsDialog(
        "New Composition", "Create",
        newCompDefaults.copy(name = "Comp ${projects.size + 1}"),
        onConfirm = { showNewComp = false; onNewComposition(it) },
        onDismiss = { showNewComp = false }
    )
    if (showMenu) BackHandler { showMenu = false }
    if (infoDialog != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { infoDialog = null },
        title = { Text(infoDialog!!, color = HomeWhite) },
        text = { Text("This section is coming soon.", color = HomeMuted) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { infoDialog = null }) { Text("OK") } },
        containerColor = HomeNavy
    )

    Box(Modifier.fillMaxSize().background(HomeBlack)) {
        Column(Modifier.fillMaxSize()) {
            HomeHeader(onMenu = { showMenu = true })
            Column(
                Modifier.fillMaxSize().padding(horizontal = 19.dp)
                    .padding(bottom = 88.dp)
            ) {
                Spacer(Modifier.height(38.dp))
                // Intentionally empty hero card: reserved for a future homepage feature.
                Box(
                    Modifier.fillMaxWidth().height(218.dp).clip(RoundedCornerShape(23.dp))
                        .background(HomeNavy).border(1.dp, HomeBorder, RoundedCornerShape(23.dp))
                )
                Spacer(Modifier.height(22.dp))
                Text("Compositions", color = HomeWhite, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(20.dp))
                if (projects.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                        Text("No compositions yet", color = HomeMuted, fontSize = 14.sp,
                            modifier = Modifier.padding(top = 28.dp))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(25.dp)
                    ) {
                        items(projects, key = { it.id }) { project ->
                            CompositionCard(
                                project = project,
                                onOpen = { onOpenProject(project) },
                                onDelete = { onDeleteProject(project) },
                                onExport = { onExportProject(project) }
                            )
                        }
                    }
                }
            }
        }

        HomeDock(
            modifier = Modifier.align(Alignment.BottomCenter),
            onNewComposition = { showNewComp = true },
            onSection = { infoDialog = it }
        )

        if (showMenu) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = .52f))
                    .clickable { showMenu = false }
            )
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(285.dp)
                    .background(HomeNavy).statusBarsPadding().navigationBarsPadding()
                    .border(width = 1.dp, color = HomeBorder)
                    .padding(horizontal = 22.dp, vertical = 24.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Menu", color = HomeWhite, fontSize = 23.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    KIcon(IconKind.CLOSE, HomeMuted, Modifier.size(23.dp).clickable { showMenu = false })
                }
                Spacer(Modifier.height(28.dp))
                listOf("Account", "Performance", "Settings", "About").forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showMenu = false
                                if (item == "Settings") onOpenSettings() else infoDialog = item
                            }.padding(horizontal = 12.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item, color = HomeWhite, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(80.dp).background(HomeNavy)
            .border(width = 1.dp, color = HomeBorder, shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
            .padding(start = 9.dp, end = 23.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.kinetic_icon),
            contentDescription = "Kinetic logo",
            modifier = Modifier.size(66.dp).clip(RoundedCornerShape(19.dp))
        )
        Spacer(Modifier.width(12.dp))
        Text("Kinetic", color = HomeWhite, fontSize = 37.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f))
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onMenu), contentAlignment = Alignment.Center) {
            KIcon(IconKind.MENU, HomeWhite, Modifier.size(31.dp))
        }
    }
}

@Composable
private fun CompositionCard(
    project: ProjectStore.ProjectInfo,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().height(137.dp).clip(shape).background(HomeNavy)
            .border(1.dp, HomeBorder, shape).clickable(onClick = onOpen)
            .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProjectCardThumbnail(project, Modifier.width(192.dp).fillMaxHeight())
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f).fillMaxHeight().padding(vertical = 10.dp),
            verticalArrangement = Arrangement.Center) {
            Text(project.name, color = HomeWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(7.dp))
            Text("${project.layerCount} layers", color = HomeMuted, fontSize = 12.sp)
            Spacer(Modifier.height(3.dp))
            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(project.updatedAt)), color = HomeMuted.copy(alpha = .78f),
                fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        var menuOpen by remember(project.id) { mutableStateOf(false) }
        Box {
            Box(Modifier.size(38.dp).clip(CircleShape).clickable { menuOpen = true },
                contentAlignment = Alignment.Center) {
                KIcon(IconKind.MORE_V, HomeMuted, Modifier.size(22.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Open composition") }, onClick = { menuOpen = false; onOpen() })
                DropdownMenuItem(text = { Text("Export composition") }, onClick = { menuOpen = false; onExport() })
                DropdownMenuItem(text = { Text("Delete composition") }, onClick = { menuOpen = false; onDelete() })
            }
        }
    }
}

@Composable
private fun ProjectCardThumbnail(project: ProjectStore.ProjectInfo, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(project.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(project.id, project.updatedAt) {
        bitmap = null
        bitmap = ProjectThumbnailRenderer.render(context, project.id)
    }
    Box(modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFF252B38)),
        contentAlignment = Alignment.Center) {
        val frame = bitmap
        if (frame != null && !frame.isRecycled) {
            Image(frame.asImageBitmap(), contentDescription = "Thumbnail for ${project.name}",
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(project.name, color = HomeWhite, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun HomeDock(
    modifier: Modifier = Modifier,
    onNewComposition: () -> Unit,
    onSection: (String) -> Unit
) {
    Box(modifier.fillMaxWidth().height(91.dp)) {
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(68.dp)
                .background(HomeNavy).border(width = 1.dp, color = HomeBorder)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            DockItem("Community", IconKind.SHARE) { onSection("Community") }
            DockItem("Tools", IconKind.SLIDERS) { onSection("Tools") }
            Spacer(Modifier.width(70.dp))
            DockItem("Templates", IconKind.GRID) { onSection("Templates") }
            DockItem("Profile", IconKind.INFO) { onSection("Profile") }
        }
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = 0.dp).size(69.dp)
                .clip(CircleShape).background(HomeBlue).border(1.dp, HomeBlue, CircleShape)
                .clickable(onClick = onNewComposition),
            contentAlignment = Alignment.Center
        ) {
            KIcon(IconKind.PLUS, Color.White, Modifier.size(48.dp))
        }
    }
}

@Composable
private fun DockItem(label: String, icon: IconKind, onClick: () -> Unit) {
    Column(
        Modifier.width(78.dp).fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        KIcon(icon, HomeMuted, Modifier.size(20.dp))
        Spacer(Modifier.height(5.dp))
        Text(label, color = HomeMuted, fontSize = 12.sp, maxLines = 1)
    }
}

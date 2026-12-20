package com.kinetic.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
private val HomeCard = Color(0xFF141414)
private val HomeChrome = Color(0xFF141414)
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
                Modifier.fillMaxSize().padding(horizontal = 16.dp)
                    .padding(bottom = 84.dp)
            ) {
                Spacer(Modifier.height(27.dp))
                // Intentionally empty hero card: reserved for a future homepage feature.
                Box(
                    Modifier.fillMaxWidth().height(168.dp).clip(RoundedCornerShape(21.dp))
                        .background(HomeCard)
                )
                Spacer(Modifier.height(20.dp))
                Text("Compositions", color = HomeWhite, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(17.dp))
                if (projects.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                        Text("No compositions yet", color = HomeMuted, fontSize = 14.sp,
                            modifier = Modifier.padding(top = 28.dp))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp)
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
        Modifier.fillMaxWidth().statusBarsPadding().height(84.dp).background(HomeChrome)
            .padding(start = 9.dp, end = 23.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.kinetic_icon),
            contentDescription = "Kinetic logo",
            modifier = Modifier.size(55.dp).clip(RoundedCornerShape(17.dp))
        )
        Spacer(Modifier.width(11.dp))
        Box(Modifier.weight(1f).offset(y = 5.dp)) {
            val kineticFont = androidx.compose.ui.text.font.FontFamily(
                androidx.compose.ui.text.font.Font(R.font.fredoka_variable, weight = FontWeight.Medium)
            )
            Text(
                "Kinetic",
                color = HomeWhite,
                fontSize = 29.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = kineticFont
            )
            // Add a subtle same-colour outline over the glyph fill to thicken it
            // without relying on a heavier font face.
            Text(
                "Kinetic",
                color = HomeWhite,
                fontSize = 29.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = kineticFont,
                style = androidx.compose.ui.text.TextStyle(
                    drawStyle = Stroke(width = 1.15f)
                )
            )
        }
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
        Modifier.fillMaxWidth().height(108.dp).clip(shape).background(HomeCard)
            .clickable(onClick = onOpen)
            .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProjectCardThumbnail(project, Modifier.width(160.dp).fillMaxHeight())
        Spacer(Modifier.width(11.dp))
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(project.name, color = HomeWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Text("${project.layerCount} layers", color = HomeMuted, fontSize = 12.sp,
                maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(project.updatedAt)),
                color = HomeMuted.copy(alpha = .82f), fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Box(modifier.fillMaxWidth().navigationBarsPadding().height(76.dp)) {
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(66.dp)
                .background(HomeChrome)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockItem("Community", DockIcon.COMMUNITY, Modifier.weight(1f)) { onSection("Community") }
            DockItem("Tools", DockIcon.TOOLS, Modifier.weight(1f)) { onSection("Tools") }
            Spacer(Modifier.width(66.dp))
            DockItem("Templates", DockIcon.TEMPLATES, Modifier.weight(1f)) { onSection("Templates") }
            DockItem("Profile", DockIcon.PROFILE, Modifier.weight(1f)) { onSection("Profile") }
        }
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = (-1).dp).size(66.dp)
                .clip(CircleShape).background(HomeBlue)
                .clickable(onClick = onNewComposition),
            contentAlignment = Alignment.Center
        ) {
            KIcon(IconKind.PLUS, Color.White, Modifier.size(43.dp))
        }
    }
}

private enum class DockIcon { PROFILE, COMMUNITY, TOOLS, TEMPLATES }

@Composable
private fun DockGlyph(icon: DockIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.105f, cap = StrokeCap.Round)
        val cx = size.width / 2f
        val cy = size.height / 2f
        when (icon) {
            DockIcon.PROFILE -> {
                drawCircle(tint, radius = size.minDimension * 0.43f, center = androidx.compose.ui.geometry.Offset(cx, cy), style = stroke)
                drawCircle(tint, radius = size.minDimension * 0.14f, center = androidx.compose.ui.geometry.Offset(cx, cy - size.height * 0.14f), style = stroke)
                val shoulders = Path().apply {
                    moveTo(cx - size.width * 0.27f, cy + size.height * 0.23f)
                    cubicTo(cx - size.width * 0.22f, cy - size.height * 0.02f, cx + size.width * 0.22f, cy - size.height * 0.02f, cx + size.width * 0.27f, cy + size.height * 0.23f)
                }
                drawPath(shoulders, tint, style = stroke)
            }
            DockIcon.COMMUNITY -> {
                drawCircle(tint, size.minDimension * 0.135f, androidx.compose.ui.geometry.Offset(cx, cy - size.height * 0.25f), style = stroke)
                drawCircle(tint, size.minDimension * 0.105f, androidx.compose.ui.geometry.Offset(cx - size.width * 0.31f, cy - size.height * 0.12f), style = stroke)
                drawCircle(tint, size.minDimension * 0.105f, androidx.compose.ui.geometry.Offset(cx + size.width * 0.31f, cy - size.height * 0.12f), style = stroke)
                val centerBody = Path().apply {
                    moveTo(cx - size.width * 0.28f, cy + size.height * 0.30f)
                    cubicTo(cx - size.width * 0.23f, cy - size.height * 0.02f, cx + size.width * 0.23f, cy - size.height * 0.02f, cx + size.width * 0.28f, cy + size.height * 0.30f)
                }
                drawPath(centerBody, tint, style = stroke)
                val leftBody = Path().apply {
                    moveTo(cx - size.width * 0.47f, cy + size.height * 0.22f)
                    cubicTo(cx - size.width * 0.48f, cy + size.height * 0.03f, cx - size.width * 0.39f, cy - size.height * 0.01f, cx - size.width * 0.29f, cy + size.height * 0.01f)
                }
                val rightBody = Path().apply {
                    moveTo(cx + size.width * 0.47f, cy + size.height * 0.22f)
                    cubicTo(cx + size.width * 0.48f, cy + size.height * 0.03f, cx + size.width * 0.39f, cy - size.height * 0.01f, cx + size.width * 0.29f, cy + size.height * 0.01f)
                }
                drawPath(leftBody, tint, style = stroke)
                drawPath(rightBody, tint, style = stroke)
            }
            DockIcon.TEMPLATES -> {
                val cell = size.minDimension * 0.13f
                val gap = size.minDimension * 0.09f
                val total = cell * 3f + gap * 2f
                val left = (size.width - total) / 2f
                val top = (size.height - total) / 2f
                for (row in 0 until 3) for (col in 0 until 3) {
                    drawRoundRect(
                        tint,
                        topLeft = androidx.compose.ui.geometry.Offset(left + col * (cell + gap), top + row * (cell + gap)),
                        size = androidx.compose.ui.geometry.Size(cell, cell),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cell * 0.18f)
                    )
                }
            }
            DockIcon.TOOLS -> {
                val radius = size.minDimension * 0.34f
                val dotRadius = size.minDimension * 0.075f
                for (i in 0 until 8) {
                    val angle = Math.toRadians((i * 45.0) - 90.0)
                    drawCircle(tint, dotRadius, androidx.compose.ui.geometry.Offset(cx + kotlin.math.cos(angle).toFloat() * radius, cy + kotlin.math.sin(angle).toFloat() * radius))
                }
            }
        }
    }
}

@Composable
private fun DockItem(
    label: String,
    icon: DockIcon,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.fillMaxHeight().clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(width = 22.dp, height = 20.dp), contentAlignment = Alignment.Center) {
                DockGlyph(icon, HomeMuted, Modifier.size(22.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                color = HomeMuted,
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

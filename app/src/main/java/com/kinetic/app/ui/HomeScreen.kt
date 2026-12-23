package com.kinetic.app.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import com.kinetic.app.data.KineticAuthApi
import com.kinetic.app.data.KineticBadge
import com.kinetic.app.data.CommunityApi
import com.kinetic.app.data.CommunityPost
import com.kinetic.app.data.CommunityAccount
import com.kinetic.app.data.KineticApiConfig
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
    onDeleteProject: (ProjectStore.ProjectInfo) -> Unit,
    username: String,
    authToken: String,
    onOpenCloudProject: (ProjectStore.ProjectInfo) -> Unit,
    onLogout: () -> Unit
) {
    var showNewComp by remember { mutableStateOf(false) }
    var profileOpen by remember { mutableStateOf(false) }
    var communityOpen by remember { mutableStateOf(false) }
    var adminOpen by remember { mutableStateOf(false) }
    var isAdmin by remember { mutableStateOf(false) }
    LaunchedEffect(authToken) { if (authToken.isNotBlank()) { Thread { val allowed = com.kinetic.app.data.AdminApi().isAdmin(authToken); android.os.Handler(android.os.Looper.getMainLooper()).post { isAdmin = allowed } }.apply { name = "KineticAdminCheck"; start() } } }
    var showMenu by remember { mutableStateOf(false) }
    var accountSettingsOpen by remember { mutableStateOf(false) }
    var accountAvatarUrl by remember { mutableStateOf<String?>(null) }
    var accountEmail by remember { mutableStateOf("") }
    LaunchedEffect(authToken) { if (authToken.isNotBlank()) { Thread { val user = KineticAuthApi().me(authToken).user; android.os.Handler(android.os.Looper.getMainLooper()).post { accountAvatarUrl = user?.avatarUrl; accountEmail = user?.email.orEmpty() } }.apply { name = "KineticHeaderAccount"; start() } } }
    var infoDialog by remember { mutableStateOf<String?>(null) }
    if (accountSettingsOpen) androidx.compose.material3.AlertDialog(
        onDismissRequest = { accountSettingsOpen = false },
        title = { Text("Account settings", color = HomeWhite) },
        text = {
            Column {
                Text("Username", color = HomeMuted, fontSize = 12.sp)
                Text(username, color = HomeWhite, fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                Text("Email", color = HomeMuted, fontSize = 12.sp)
                Text(accountEmail.ifBlank { "Not available" }, color = HomeWhite, fontSize = 15.sp)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { accountSettingsOpen = false }) {
                Text("Close")
            }
        },
        containerColor = HomeNavy
    )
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
            HomeHeader(
                avatarUrl = accountAvatarUrl,
                onAccountSettings = { accountSettingsOpen = true },
                onLogout = onLogout,
                onMenu = { showMenu = true }
            )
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

        AnimatedVisibility(visible = profileOpen, enter = slideInVertically(initialOffsetY = { it }), exit = slideOutVertically(targetOffsetY = { it })) {
            ProfileScreen(username, authToken, onMenu = { showMenu = true }, onCreatePost = { profileOpen = false; communityOpen = true })
        }

        AnimatedVisibility(visible = communityOpen, enter = slideInVertically(initialOffsetY = { it }), exit = slideOutVertically(targetOffsetY = { it })) {
            CommunityScreen(authToken, username, projects, onOpenCloudProject, onClose = { communityOpen = false })
        }

        AnimatedVisibility(visible = adminOpen, enter = slideInVertically(initialOffsetY = { it }), exit = slideOutVertically(targetOffsetY = { it })) {
            AdminPanelScreen(authToken, onClose = { adminOpen = false })
        }

        HomeDock(
            modifier = Modifier.align(Alignment.BottomCenter),
            profileOpen = profileOpen,
            onHome = { profileOpen = false; communityOpen = false },
            onNewComposition = { showNewComp = true },
            onSection = { when (it) { "Profile" -> { profileOpen = true; communityOpen = false }; "Community" -> { profileOpen = false; communityOpen = true }; else -> infoDialog = it } }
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
                (listOf("Account", "Performance", "Settings", "About") + if (isAdmin) listOf("Admin panel") else emptyList()).forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showMenu = false
                                if (item == "Settings") onOpenSettings() else if (item == "Admin panel") adminOpen = true else infoDialog = item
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
private fun HomeHeader(
    avatarUrl: String?,
    onAccountSettings: () -> Unit,
    onLogout: () -> Unit,
    onMenu: () -> Unit
) {
    var accountMenu by remember { mutableStateOf(false) }
    val fly = localfly.current
    Box(
        Modifier.fillMaxWidth().statusBarsPadding().height(84.dp).background(HomeChrome)
    ) {
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = 18.dp)
                .size(44.dp).clip(CircleShape).clickable { accountMenu = true },
            contentAlignment = Alignment.Center
        ) {
            RemoteAccountAvatar(avatarUrl, Modifier.fillMaxSize())
            DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                DropdownMenuItem(
                    text = { Text("Settings") },
                    onClick = { accountMenu = false; onAccountSettings() }
                )
                DropdownMenuItem(
                    text = { Text("Logout") },
                    onClick = { accountMenu = false; onLogout() }
                )
            }
        }
        Image(
            painter = painterResource(R.drawable.kinetic_wordmark),
            contentDescription = "Kinetic",
            contentScale = ContentScale.Fit,
            modifier = Modifier.align(Alignment.Center).width(190.dp).height(52.dp)
                .onGloballyPositioned { fly.target = it.boundsInRoot() }
                .graphicsLayer { alpha = if (fly.active) 0f else 1f }
        )
        Box(
            Modifier.align(Alignment.CenterEnd).offset(y = 3.6.dp).padding(end = 23.dp)
                .size(48.dp).clip(CircleShape).clickable(onClick = onMenu),
            contentAlignment = Alignment.Center
        ) {
            KIcon(IconKind.MENU, HomeWhite, Modifier.size(31.dp))
        }
    }
}

@Composable
private fun RemoteAccountAvatar(url: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = null
        if (!url.isNullOrBlank()) {
            bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val connection = java.net.URL(url).openConnection().apply { connectTimeout = 10000; readTimeout = 15000 }
                    connection.getInputStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
        }
    }
    Box(modifier.clip(CircleShape).background(Color(0xFF347FF0)), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null && !image.isRecycled) Image(image.asImageBitmap(), contentDescription = "Account profile picture",
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
        else Text("K", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
    profileOpen: Boolean,
    onHome: () -> Unit,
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
                .clickable(onClick = if (profileOpen) onHome else onNewComposition),
            contentAlignment = Alignment.Center
        ) {
            if (profileOpen) KIcon(IconKind.HOME, Color.White, Modifier.size(31.dp)) else KIcon(IconKind.PLUS, Color.White, Modifier.size(43.dp))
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


@Composable
private fun ProfileScreen(username: String, authToken: String, onMenu: () -> Unit, onCreatePost: () -> Unit) {
 val context = LocalContext.current
 var status by remember { mutableStateOf("") }
 var displayName by remember { mutableStateOf("") }
 var about by remember { mutableStateOf("") }
 var editedUsername by remember { mutableStateOf(username) }
 var uploading by remember { mutableStateOf(false) }
 var pickingBanner by remember { mutableStateOf(false) }
 var saving by remember { mutableStateOf(false) }
 var editing by remember { mutableStateOf(false) }
 var saveMessage by remember { mutableStateOf<String?>(null) }
 var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
 var bannerBitmap by remember { mutableStateOf<Bitmap?>(null) }
 var profileBadges by remember { mutableStateOf<List<KineticBadge>>(emptyList()) }
 var postsCount by remember { mutableIntStateOf(0) }
 var followersCount by remember { mutableIntStateOf(0) }
 var followingCount by remember { mutableIntStateOf(0) }
 var profilePosts by remember { mutableStateOf<List<CommunityPost>>(emptyList()) }
 var profileUserId by remember { mutableStateOf("") }
 var connectionTitle by remember { mutableStateOf<String?>(null) }
 var connections by remember { mutableStateOf<List<CommunityAccount>>(emptyList()) }
 val api = remember { KineticAuthApi() }
 val imagePicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
  if (uri != null && !uploading) {
   uploading = true
   val kind = if (pickingBanner) "banner" else "avatar"
   Thread {
    val result = api.uploadProfileImage(authToken, kind, context, uri)
    val uploadedBitmap = if (result.success && !result.message.isNullOrBlank()) loadProfileBitmap(result.message!!) else null
    android.os.Handler(android.os.Looper.getMainLooper()).post {
     uploading = false
     if (result.success && uploadedBitmap != null) {
      if (kind == "banner") bannerBitmap = uploadedBitmap else avatarBitmap = uploadedBitmap
      saveMessage = if (kind == "banner") "Banner uploaded." else "Profile picture uploaded."
     } else saveMessage = if (result.success) "Image uploaded, but it couldn't be displayed." else (result.message ?: "Image upload failed.")
    }
   }.apply { name = "KineticImageUpload"; start() }
  }
 }
 LaunchedEffect(authToken) {
  Thread {
   val result = api.me(authToken)
   val user = result.user
   val postResult = user?.let { CommunityApi().userPosts(it.username) }
   android.os.Handler(android.os.Looper.getMainLooper()).post {
    if (user != null) {
     status = user.statusMessage; displayName = user.displayName; about = user.aboutMe; editedUsername = user.username
      profileBadges = user.badges; postsCount = user.posts; followersCount = user.followers; followingCount = user.following
      profilePosts = postResult?.value.orEmpty()
     Thread {
      val loadedAvatar = user.avatarUrl?.let { loadProfileBitmap(it) }
      val loadedBanner = user.bannerUrl?.let { loadProfileBitmap(it) }
      android.os.Handler(android.os.Looper.getMainLooper()).post { avatarBitmap = loadedAvatar; bannerBitmap = loadedBanner }
     }.apply { name = "KineticProfileImages"; start() }
    } else saveMessage = result.message ?: "Couldn't load your profile."
   }
  }.apply { name = "KineticProfileLoad"; start() }
 }
 Column(Modifier.fillMaxSize().background(HomeBlack).statusBarsPadding().padding(bottom = 76.dp)) {
  Row(Modifier.fillMaxWidth().height(54.dp).background(Color(0xFF141414)).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
   if (editing) {
    Text("‹", color = HomeWhite, fontSize = 34.sp, modifier = Modifier.clickable { editing = false; saveMessage = null })
    Spacer(Modifier.width(14.dp))
    Text("Edit profile", color = HomeWhite, fontSize = 21.sp, fontWeight = FontWeight.Bold)
   } else {
    Text("Profile", color = HomeWhite, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    Box(Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onMenu), contentAlignment = Alignment.Center) { KIcon(IconKind.MENU, HomeWhite, Modifier.size(25.dp)) }
   }
  }
  if (!editing) {
   LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
    item {
     Box(Modifier.fillMaxWidth().height(128.dp).background(Color(0xFF172D50))) {
      if (bannerBitmap != null) Image(bannerBitmap!!.asImageBitmap(), contentDescription = "Profile banner", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
     }
     Box(Modifier.fillMaxWidth().background(Color(0xFF141414)).height(48.dp), contentAlignment = Alignment.TopStart) {
      Box(Modifier.padding(start = 24.dp).offset(y = (-39).dp).requiredSize(84.dp).clip(CircleShape).background(Color(0xFF292929)), contentAlignment = Alignment.Center) {
       if (avatarBitmap != null) Image(avatarBitmap!!.asImageBitmap(), contentDescription = "Profile picture", modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
       else Text(editedUsername.take(1).uppercase().ifBlank { "K" }, color = HomeWhite, fontSize = 34.sp, fontWeight = FontWeight.Bold)
      }
     }
     Column(Modifier.fillMaxWidth().background(Color(0xFF141414)).padding(horizontal = 24.dp).padding(bottom = 18.dp)) {
      Text(displayName.ifBlank { editedUsername }, color = HomeWhite, fontSize = 21.sp, fontWeight = FontWeight.Bold)
      Text("@$editedUsername", color = Color(0xFF9A9A9A), fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
      if (profileBadges.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { profileBadges.forEach { ProfileBadgeChip(it) } }
      Row(Modifier.fillMaxWidth().padding(top = 17.dp, bottom = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
       ProfileStat(postsCount.toString(), "Posts"); ProfileStat(followersCount.toString(), "Followers") { loadProfileConnections(profileUserId, "followers") { connectionTitle = "Followers"; connections = it } }; ProfileStat(followingCount.toString(), "Following") { loadProfileConnections(profileUserId, "following") { connectionTitle = "Following"; connections = it } }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
       androidx.compose.material3.OutlinedButton(onClick = { editing = true; saveMessage = null }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(30.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF303030)), colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = HomeWhite)) { Text("Edit profile", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
       androidx.compose.material3.Button(onClick = onCreatePost, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(30.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF087FF5))) { Text("Create post", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
      }
     }
     Column(Modifier.fillMaxWidth().background(HomeBlack).padding(horizontal = 24.dp).padding(top = 20.dp)) {
      Text("Posts", color = HomeWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
      if (profilePosts.isEmpty()) Text("No posts yet", color = Color(0xFF888888), fontSize = 14.sp, modifier = Modifier.padding(top = 22.dp, bottom = 28.dp)) else profilePosts.forEach { post -> ProfilePostPreview(post) }
      saveMessage?.let { Text(it, color = HomeBlue, fontSize = 12.sp, modifier = Modifier.padding(bottom = 12.dp)) }
     }
    }
   }
  } else {
   LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
    item {
     Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 18.dp).height(174.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF172D50))) {
      if (bannerBitmap != null) Image(bannerBitmap!!.asImageBitmap(), contentDescription = "Profile banner preview", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
     }
     Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp).offset(y = (-39).dp)) {
      Box(Modifier.size(82.dp).clip(CircleShape).background(Color(0xFF292929)), contentAlignment = Alignment.Center) {
       if (avatarBitmap != null) Image(avatarBitmap!!.asImageBitmap(), contentDescription = "Profile photo preview", modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
       else Text(editedUsername.take(1).uppercase().ifBlank { "K" }, color = HomeWhite, fontSize = 32.sp, fontWeight = FontWeight.Bold)
      }
     }
     Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).offset(y = (-18).dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
       androidx.compose.material3.OutlinedButton(onClick = { pickingBanner = true; imagePicker.launch("image/*") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(28.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF303030)), colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = HomeWhite)) { Text(if (uploading && pickingBanner) "Uploading..." else "Change banner", fontSize = 13.sp) }
       androidx.compose.material3.TextButton(onClick = { saveMessage = "Banner removal isn't available yet." }, modifier = Modifier.weight(1f)) { Text("Remove banner", color = Color(0xFFE04444), fontSize = 13.sp) }
      }
      Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
       androidx.compose.material3.OutlinedButton(onClick = { pickingBanner = false; imagePicker.launch("image/*") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(28.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF303030)), colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = HomeWhite)) { Text(if (uploading && !pickingBanner) "Uploading..." else "Change photo", fontSize = 13.sp) }
       androidx.compose.material3.TextButton(onClick = { saveMessage = "Photo removal isn't available yet." }, modifier = Modifier.weight(1f)) { Text("Remove photo", color = Color(0xFFE04444), fontSize = 13.sp) }
      }
      Text("Banner: a photo or animated GIF in 3:1. GIFs up to 5 MB, 15 seconds and 1280 × 720.", color = Color(0xFF9A9A9A), fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 14.dp, bottom = 20.dp))
      ProfileLabel("DISPLAY NAME")
      ProfileInput(displayName, { displayName = it }, "Display name")
      Spacer(Modifier.height(18.dp)); ProfileLabel("USERNAME")
      ProfileInput(editedUsername, { editedUsername = it }, "Username")
      Text("Username: 3–24 letters a–z, numbers or _.", color = Color(0xFFB0B0B0), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
      Spacer(Modifier.height(18.dp))
      ProfileInput(about, { about = it }, "Bio", true)
      Spacer(Modifier.height(28.dp))
      androidx.compose.material3.Button(onClick = {
       if (!saving) {
        saving = true; saveMessage = null
        Thread {
         val result = api.updateProfile(authToken, displayName, status, about)
         android.os.Handler(android.os.Looper.getMainLooper()).post {
          saving = false
          saveMessage = if (result.success) "Profile saved." else (result.message ?: "Couldn't save profile.")
          if (result.success) editing = false
         }
        }.apply { name = "KineticProfileSave"; start() }
       }
      }, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(30.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF087FF5))) { Text(if (saving) "Saving..." else "Save", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
      saveMessage?.let { Text(it, color = if (it == "Profile saved.") HomeBlue else Color(0xFFFF7777), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
     }
    }
   }
  }
 }
 if (connectionTitle != null) androidx.compose.material3.AlertDialog(
  onDismissRequest = { connectionTitle = null },
  title = { Text(connectionTitle!!, color = HomeWhite) },
  text = { Column { if (connections.isEmpty()) Text("No accounts to show.", color = Color.LightGray) else connections.forEach { account -> Text("@"+account.username, color = HomeWhite, modifier = Modifier.padding(vertical = 5.dp)) } } },
  confirmButton = { androidx.compose.material3.TextButton(onClick = { connectionTitle = null }) { Text("Close") } },
  containerColor = Color(0xFF1E1E1E)
 )

}

@Composable
private fun ProfilePostPreview(post: CommunityPost) {
 var media by remember(post.id) { mutableStateOf<Bitmap?>(null) }
 LaunchedEffect(post.mediaUrl) {
  val raw = post.mediaUrl
  media = if (raw.isNullOrBlank()) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
   loadProfileBitmap(if (raw.startsWith("http")) raw else KineticApiConfig.BASE_URL + raw)
  }
 }
 Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1C1C)).padding(12.dp)) {
  if (post.body.isNotBlank()) Text(post.body, color = HomeWhite, fontSize = 14.sp)
  if (media != null) Image(media!!.asImageBitmap(), contentDescription = "Post media", modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).padding(top = 8.dp), contentScale = ContentScale.Fit)
  Text(post.type.uppercase() + "  ·  " + post.likes + " likes  ·  " + post.comments + " comments", color = Color(0xFF929292), fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
 }
}

@Composable
private fun ProfileBadgeChip(badge: KineticBadge) {
 val bitmap by androidx.compose.runtime.produceState<Bitmap?>(null, badge.assetUrl) {
  value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
   runCatching { java.net.URL(badge.assetUrl).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
  }
 }
 Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF242424)).padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
  if (bitmap != null) Image(bitmap!!.asImageBitmap(), contentDescription = badge.name, modifier = Modifier.size(16.dp), contentScale = ContentScale.Fit)
  Text(badge.name, color = HomeWhite, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
 }
}

private fun loadProfileConnections(userId: String, kind: String, onResult: (List<CommunityAccount>) -> Unit) {
 Thread {
  val result = CommunityApi().connections(userId, kind)
  android.os.Handler(android.os.Looper.getMainLooper()).post { onResult(result.value.orEmpty()) }
 }.apply { name = "KineticProfileConnections"; start() }
}

@Composable
private fun ProfileStat(value: String, label: String, onClick: () -> Unit = {}) {
 Column(Modifier.clickable(onClick = onClick)) {
  Text(value, color = HomeWhite, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
  Text(label, color = Color(0xFF9A9A9A), fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
 }
}

@Composable
private fun ProfileLabel(value: String) {
 Text(value, color = HomeBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
}

@Composable
private fun ProfileInput(value: String, onChange: (String) -> Unit, hint: String, multi: Boolean = false) {
 androidx.compose.material3.OutlinedTextField(value = value, onValueChange = onChange, modifier = Modifier.fillMaxWidth().padding(top = 7.dp).then(if (multi) Modifier.height(126.dp) else Modifier), placeholder = { Text(hint) }, singleLine = !multi, minLines = if (multi) 3 else 1, maxLines = if (multi) 5 else 1, colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedTextColor = HomeWhite, unfocusedTextColor = HomeWhite, focusedBorderColor = HomeBlue, unfocusedBorderColor = Color(0xFF303030), cursorColor = HomeBlue))
}


private fun loadProfileBitmap(url: String): Bitmap? {
 return try {
  val connection = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
   connectTimeout = 15000
   readTimeout = 20000
   instanceFollowRedirects = true
   useCaches = false
  }
  try {
   if (connection.responseCode in 200..299) connection.inputStream.use { BitmapFactory.decodeStream(it) } else null
  } finally { connection.disconnect() }
 } catch (_: Exception) { null }
}

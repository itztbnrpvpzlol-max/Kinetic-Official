package com.kinetic.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import com.kinetic.app.data.imagecache
import com.kinetic.app.data.social
import android.content.ComponentCallbacks2
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.kinetic.app.data.AppSettings
import com.kinetic.app.data.AuthSessionStore
import com.kinetic.app.data.KineticAuthApi
import com.kinetic.app.data.MediaLoader
import com.kinetic.app.data.ProjectStore
import com.kinetic.app.model.EditorState
import com.kinetic.app.ui.AuthScreen
import com.kinetic.app.ui.EditorScreen
import com.kinetic.app.ui.HomeScreen
import com.kinetic.app.ui.KColors
import com.kinetic.app.ui.KineticTheme
import com.kinetic.app.ui.SettingsScreen
import com.kinetic.app.ui.TextEngine
import com.kinetic.app.ui.brandfly
import com.kinetic.app.ui.brandoverlay
import com.kinetic.app.ui.localfly
import kotlinx.coroutines.delay

private enum class Screen { HOME, EDITOR, SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MediaLoader.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        MediaLoader.trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.kinetic.app.ui.CrashReport.install(this)
        TextEngine.installBrandTypeface(this)
        com.kinetic.app.engine.RotoEngine.attach(this)
        imagecache.init(this)
        social.init(this)
        Thread { runCatching { com.kinetic.app.engine.EffectCatalog.effects } }
            .apply { name = "EffectCatalogLoad"; start() }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.rgb(20, 20, 20)),
            navigationBarStyle = SystemBarStyle.dark(Color.rgb(20, 20, 20))
        )
        val settings = AppSettings(applicationContext)
        com.kinetic.app.data.PerfPrefs.load(applicationContext)
        val store = ProjectStore(applicationContext)
        val sessionStore = AuthSessionStore(applicationContext)
        val authApi = KineticAuthApi()

        setContent {
            KineticTheme {
                com.kinetic.app.ui.CrashReportDialog()
                val deviceDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = deviceDensity.density * settings.interfaceScale,
                        fontScale = deviceDensity.fontScale * settings.interfaceScale
                    )
                ) {
                    var screen by remember { mutableStateOf(Screen.HOME) }
                    var settingsFrom by remember { mutableStateOf(Screen.HOME) }
                    var editor by remember { mutableStateOf<EditorState?>(null) }
                    var projects by remember { mutableStateOf(store.list()) }
                    var projectExportId by remember { mutableStateOf<String?>(null) }
                    var authChecked by remember { mutableStateOf(false) }
                    var signedIn by remember { mutableStateOf(false) }
                    var authLoading by remember { mutableStateOf(false) }
                    var authError by remember { mutableStateOf<String?>(null) }
                    var accountUsername by remember { mutableStateOf("user") }
                    var accountToken by remember { mutableStateOf<String?>(null) }

                    LaunchedEffect(Unit) {
                        val token = sessionStore.read()
                        if (token == null) {
                            authChecked = true
                        } else {
                            Thread {
                                val result = authApi.me(token)
                                runOnUiThread {
                                    signedIn = result.success && result.user != null || !result.unauthorized
                                    result.user?.let { accountUsername = it.username }
                                    accountToken = token
                                    if (result.unauthorized) sessionStore.clear()
                                    authChecked = true
                                    if (result.success && result.user != null) syncCloudProjects(token, store) { projects = store.list() }
                                }
                            }.apply { name = "KineticSessionCheck"; start() }
                        }
                    }

                    val backupExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                        if (uri != null) Thread {
                            val result = runCatching {
                                contentResolver.openOutputStream(uri)?.use { store.exportBackup(it) }
                                    ?: error("Unable to create backup file")
                            }
                            runOnUiThread {
                                val message = result.fold(
                                    { "Backed up ${it} projects and their imported media." },
                                    { "Backup failed: ${it.message ?: "unknown error"}" }
                                )
                                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                            }
                        }.apply { name = "KineticBackupExport"; start() }
                    }
                    val projectExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                        val id = projectExportId
                        projectExportId = null
                        if (uri != null && id != null) Thread {
                            val result = runCatching {
                                contentResolver.openOutputStream(uri)?.use { store.exportProjectFile(id, it) }
                                    ?: error("Unable to create project file")
                            }
                            runOnUiThread {
                                Toast.makeText(
                                    this@MainActivity,
                                    result.fold({ "Project exported." }, { "Project export failed: ${it.message ?: "unknown error"}" }),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }.apply { name = "KineticProjectExport"; start() }
                    }
                    val backupImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                        if (uri != null) Thread {
                            val result = runCatching {
                                contentResolver.openInputStream(uri)?.use { store.importBackup(it) }
                                    ?: error("Unable to open backup file")
                            }
                            runOnUiThread {
                                projects = store.list()
                                val message = result.fold(
                                    { "Restored ${it} projects and their imported media." },
                                    { "Restore failed: ${it.message ?: "unknown error"}" }
                                )
                                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                            }
                        }.apply { name = "KineticBackupImport"; start() }
                    }

                    val fly = remember { brandfly() }
                    LaunchedEffect(fly.leaving) {
                        if (fly.leaving) {
                            delay(260)
                            signedIn = true
                            fly.active = true
                            fly.leaving = false
                        }
                    }

                    Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(localfly provides fly) {
                    if (!authChecked) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(KColors.Bg),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = KColors.Accent)
                        }
                    } else if (!signedIn) {
                        AuthScreen(
                            loading = authLoading,
                            error = authError,
                            onGoogleToken = { idToken, nonce ->
                                if (!authLoading && !fly.leaving) {
                                    authLoading = true
                                    authError = null
                                    Thread {
                                        val result = authApi.googleLogin(idToken, nonce)
                                        runOnUiThread {
                                            authLoading = false
                                            if (result.success && result.token != null && result.user != null) {
                                                sessionStore.save(result.token)
                                                accountUsername = result.user.username
                                                accountToken = result.token
                                                fly.target = null
                                                fly.leaving = true
                                                authError = null
                                                screen = Screen.HOME
                                                projects = store.list()
                                                syncCloudProjects(result.token, store) { projects = store.list() }
                                            } else authError = result.message ?: "Unable to sign in with Google. Please try again."
                                        }
                                    }.apply { name = "KineticGoogleAccountRequest"; start() }
                                }
                            },
                            onSubmit = { register, email, username, password ->
                                if (!authLoading && !fly.leaving) {
                                    authLoading = true
                                    authError = null
                                    Thread {
                                        val result = if (register) authApi.register(email, username, password)
                                            else authApi.login(email, password)
                                        runOnUiThread {
                                            authLoading = false
                                            if (result.success && result.token != null && result.user != null) {
                                                sessionStore.save(result.token)
                                                accountUsername = result.user.username
                                                accountToken = result.token
                                                fly.target = null
                                                fly.leaving = true
                                                authError = null
                                                screen = Screen.HOME
                                                projects = store.list()
                                                syncCloudProjects(result.token, store) { projects = store.list() }
                                            } else {
                                                authError = result.message ?: "Unable to sign in. Please try again."
                                            }
                                        }
                                    }.apply { name = "KineticAccountRequest"; start() }
                                }
                            }
                        )
                    } else {
                        androidx.compose.animation.AnimatedContent(
                            targetState = screen to editor,
                            contentKey = { it.first },
                            transitionSpec = {
                                val time = if (settings.reduceMotion) 0 else 240
                                val forward = targetState.first != Screen.HOME
                                (slideInHorizontally(tween(time)) { if (forward) it / 6 else -it / 6 } + fadeIn(tween(time)))
                                    .togetherWith(fadeOut(tween(time / 2)))
                            },
                            label = "screen"
                        ) { (shown, shownEditor) ->
                        val rightToLeft = settings.language in listOf("ar", "he", "fa", "ur") && shown != Screen.EDITOR
                        CompositionLocalProvider(
                            androidx.compose.ui.platform.LocalLayoutDirection provides
                                if (rightToLeft) androidx.compose.ui.unit.LayoutDirection.Rtl
                                else androidx.compose.ui.unit.LayoutDirection.Ltr
                        ) {
                        when (shown) {
                            Screen.HOME -> HomeScreen(
                                onUsernameChanged = { accountUsername = it },
                                newCompDefaults = settings.lastComp,
                                onNewComposition = { cs ->
                                    settings.rememberComp(cs)
                                    editor = EditorState(settings, projectName = cs.name).also { it.applyComp(cs) }
                                    screen = Screen.EDITOR
                                },
                                onImportProject = { },
                                onExportProject = { info ->
                                    projectExportId = info.id
                                    val fileName = info.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Kinetic-Project" }
                                    projectExport.launch("$fileName.kinetic")
                                },
                                appSettings = settings,
                                onOpenSettings = { settingsFrom = Screen.HOME; screen = Screen.SETTINGS },
                                projects = projects,
                                onOpenProject = { info ->
                                    Thread {
                                        val access = accountToken?.let { authApi.projectAccess(it, info.id) }
                                        runOnUiThread {
                                            if (access == false) {
                                                Toast.makeText(this@MainActivity, "This project has been blocked by staff.", Toast.LENGTH_LONG).show()
                                            } else {
                                                val saved = store.load(info.id)
                                                if (saved != null) {
                                                    val e = EditorState(settings, saved.id, saved.name)
                                                    e.restoreProject(
                                                        saved.duration, saved.resolution, saved.layers, saved.time,
                                                        saved.comp ?: com.kinetic.app.model.CompSettings(
                                                            name = saved.name, duration = saved.duration, fps = settings.lastComp.fps
                                                        ),
                                                        saved.beatMarkers, saved.beatNames, saved.beatColors
                                                    )
                                                    editor = e
                                                    screen = Screen.EDITOR
                                                } else projects = store.list()
                                            }
                                        }
                                    }.apply { name = "KineticProjectAccess"; start() }
                                },
                                onDeleteProject = { info -> store.delete(info.id); projects = store.list() },
                                username = accountUsername,
                                authToken = accountToken.orEmpty(),
                                onLogout = { sessionStore.clear(); accountToken = null; signedIn = false; authChecked = true; accountUsername = "user" },
                                onOpenCloudProject = { info ->
                                    projects = store.list()
                                    val saved = store.load(info.id)
                                    if (saved != null) {
                                        val e = EditorState(settings, saved.id, saved.name)
                                        e.restoreProject(saved.duration, saved.resolution, saved.layers, saved.time,
                                            saved.comp ?: com.kinetic.app.model.CompSettings(name = saved.name, duration = saved.duration, fps = settings.lastComp.fps),
                                            saved.beatMarkers, saved.beatNames, saved.beatColors)
                                        editor = e
                                        screen = Screen.EDITOR
                                    }
                                }
                            )
                            Screen.EDITOR -> {
                                val e = shownEditor
                                if (e != null) EditorScreen(
                                    editor = e,
                                    onExit = {
                                        e.playing = false
                                        runCatching { store.save(e) }
                                        projects = store.list()
                                        editor = null
                                        screen = Screen.HOME
                                    },
                                    onOpenSettings = { settingsFrom = Screen.EDITOR; screen = Screen.SETTINGS },
                                    authToken = accountToken.orEmpty()
                                )
                            }
                            Screen.SETTINGS -> {
                                BackHandler { screen = settingsFrom }
                                SettingsScreen(
                                    settings,
                                    onBack = { screen = settingsFrom },
                                    onBackupProjects = { backupExport.launch("Kinetic-Projects-Backup.zip") },
                                    onRestoreBackup = {
                                        backupImport.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                    }
                                )
                            }
                        }
                        }
                        }
                    }
                    }
                    brandoverlay(fly)
                    }
                }
            }
        }
    }
    private fun syncCloudProjects(token: String, store: ProjectStore, onComplete: () -> Unit) {
        Thread {
            runCatching {
                val local = store.list().associateBy { it.id }
                val api = KineticAuthApi()
                api.cloudProjects(token).forEach { remote ->
                    val existing = local[remote.id]
                    if (existing == null || remote.updatedAt > existing.updatedAt) {
                        val file = java.io.File(cacheDir, "cloud-sync-" + remote.id + ".kpkg")
                        if (api.downloadCloudProject(token, remote.id, file)) {
                            runCatching { store.importCloudPackage(file.inputStream()) }
                            file.delete()
                        }
                    }
                }
            }.onFailure { android.util.Log.w("KineticCloud", "Cloud workspace sync failed", it) }
            runOnUiThread { onComplete() }
        }.apply { name = "KineticCloudWorkspaceSync"; start() }
    }

}
package com.example.torrentstream

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.torrentstream.ui.AddSheet
import com.example.torrentstream.ui.AppTheme
import com.example.torrentstream.ui.DetailsScreen
import com.example.torrentstream.ui.DiagnosticsScreen
import com.example.torrentstream.ui.LibraryMode
import com.example.torrentstream.ui.LibraryScreen
import com.example.torrentstream.ui.TabBar
import com.example.torrentstream.ui.TabBarHeight
import com.example.torrentstream.ui.Tabs
import androidx.navigation.compose.currentBackStackEntryAsState
import com.example.torrentstream.ui.LocalNavScope
import com.example.torrentstream.ui.LocalSharedScope
import com.example.torrentstream.ui.MatchScreen
import com.example.torrentstream.ui.Palette
import com.example.torrentstream.ui.SettingsHome
import com.example.torrentstream.ui.SettingsPage
import com.example.torrentstream.ui.SettingsSection
import com.example.torrentstream.ui.StorageScreen
import com.example.torrentstream.ui.ThemeState

class MainActivity : ComponentActivity() {

    private var crashReport by mutableStateOf<String?>(null)

    override fun onStart() {
        super.onStart()
        // Pick up anything watched on other devices.
        com.example.torrentstream.sync.SyncManager.requestSync(1_500)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Palette.Ink.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Palette.Ink.toArgb()),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            crashReport = CrashLog.takeReport(this)
            handleIntent(intent)
        }

        // Downloads you asked for carry on in the background after a restart.
        runCatching { if (DownloadPins.hashes().isNotEmpty() || Settings.current.passiveSeeding) SeedService.start(this) }
        com.example.torrentstream.ui.AppVersion.name = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        Updater.onLaunch(this)
        setContent {
            // Status/navigation bar icons follow the app theme, not the phone's.
            val light = ThemeState.isLight
            LaunchedEffect(light) {
                val bar = Palette.Ink.toArgb()
                enableEdgeToEdge(
                    statusBarStyle = if (light) SystemBarStyle.light(bar, bar) else SystemBarStyle.dark(bar),
                    navigationBarStyle = if (light) SystemBarStyle.light(bar, bar) else SystemBarStyle.dark(bar),
                )
            }
            AppTheme {
                val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    StreamApp()
                    com.example.torrentstream.ui.LaunchIntro()
                }
                crashReport?.let { report -> CrashDialog(report) { crashReport = null } }
                if (crashReport == null) com.example.torrentstream.ui.UpdatePrompt()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Recolour the launcher icon to the current theme while the app is out of sight.
        AppIcon.apply(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        when (data.scheme) {
            "magnet" -> AddController.addMagnet(data.toString())
            "content", "file" -> AddController.addFile(this, data)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun StreamApp() {
    val nav = rememberNavController()
    val tabRoutes = remember { Tabs.map { it.first }.toSet() }
    var showAdd by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        AddController.added.collect { id ->
            showAdd = false
            nav.navigate("media/$id") { launchSingleTop = true }
        }
    }
    LaunchedEffect(Unit) {
        AddController.state.collect { if (it !is AddController.State.Idle) showAdd = true }
    }
    LaunchedEffect(Unit) { Playback.errors.collect { snackbar.showSnackbar(it) } }
    // Turning on "Seed everything cached" starts sharing straight away.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        Settings.flow.collect { st ->
            if (st.passiveSeeding) runCatching { SeedService.start(appContext); TorrentEngine.seedCached() }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        SharedTransitionLayout {
            CompositionLocalProvider(LocalSharedScope provides this) {
                NavHost(
                    navController = nav,
                    startDestination = "library",
                    enterTransition = { fadeIn(tween(com.example.torrentstream.ui.motionMs(220))) + slideInHorizontally(tween(com.example.torrentstream.ui.motionMs(270))) { it / 6 } },
                    exitTransition = { fadeOut(tween(com.example.torrentstream.ui.motionMs(150))) + scaleOut(tween(com.example.torrentstream.ui.motionMs(210)), targetScale = 0.96f) },
                    popEnterTransition = { fadeIn(tween(com.example.torrentstream.ui.motionMs(220))) + scaleIn(tween(com.example.torrentstream.ui.motionMs(220)), initialScale = 0.96f) },
                    popExitTransition = { fadeOut(tween(com.example.torrentstream.ui.motionMs(150))) + slideOutHorizontally(tween(com.example.torrentstream.ui.motionMs(210))) { it / 6 } },
                ) {
                    // Bottom-tab pages: the library in four focuses, plus settings. They cross-fade.
                    listOf(
                        "library" to LibraryMode.HOME,
                        "search" to LibraryMode.SEARCH,
                        "shows" to LibraryMode.SHOWS,
                        "movies" to LibraryMode.MOVIES,
                    ).forEach { (route, mode) ->
                        composable(
                            route,
                            enterTransition = { if (initialState.destination.route in tabRoutes) fadeIn(tween(com.example.torrentstream.ui.motionMs(150))) else fadeIn(tween(com.example.torrentstream.ui.motionMs(220))) },
                            exitTransition = { if (targetState.destination.route in tabRoutes) fadeOut(tween(com.example.torrentstream.ui.motionMs(130))) else fadeOut(tween(com.example.torrentstream.ui.motionMs(150))) + scaleOut(tween(com.example.torrentstream.ui.motionMs(210)), targetScale = 0.96f) },
                            // Coming back from a show: no zoom, so the poster lands on a still grid.
                            popEnterTransition = {
                                if (initialState.destination.route?.startsWith("media/") == true) fadeIn(tween(com.example.torrentstream.ui.motionMs(110)))
                                else fadeIn(tween(com.example.torrentstream.ui.motionMs(220))) + scaleIn(tween(com.example.torrentstream.ui.motionMs(220)), initialScale = 0.96f)
                            },
                        ) {
                            CompositionLocalProvider(LocalNavScope provides this) {
                                LibraryScreen(
                                    onOpen = { nav.navigate("media/$it") },
                                    onAdd = { showAdd = true },
                                    onDiagnostics = { nav.navigate("diagnostics") },
                                    mode = mode,
                                    bottomInset = TabBarHeight,
                                    onFind = { q -> nav.navigate("find?q=" + android.net.Uri.encode(q)) },
                                )
                            }
                        }
                    }
                    composable(
                        "media/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                        enterTransition = { fadeIn(tween(com.example.torrentstream.ui.motionMs(210))) },
                        popExitTransition = { fadeOut(tween(com.example.torrentstream.ui.motionMs(110))) },
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: return@composable
                        CompositionLocalProvider(LocalNavScope provides this) {
                            DetailsScreen(
                                mediaId = id,
                                onBack = { nav.popBackStack() },
                                onFixMatch = { nav.navigate("match/$id") },
                                onOpenSettings = { nav.navigate("settings") },
                                onFind = { q -> nav.navigate("find?q=" + android.net.Uri.encode(q)) },
                            )
                        }
                    }
                    composable("match/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                        val id = entry.arguments?.getLong("id") ?: return@composable
                        MatchScreen(
                            mediaId = id,
                            onBack = { nav.popBackStack() },
                            onMatched = { newId ->
                                nav.navigate("media/$newId") { popUpTo("library") }
                            },
                            onOpenSettings = { nav.navigate("settings") },
                        )
                    }
                    composable(
                        "settings",
                        enterTransition = { if (initialState.destination.route in tabRoutes) fadeIn(tween(com.example.torrentstream.ui.motionMs(150))) else fadeIn(tween(com.example.torrentstream.ui.motionMs(220))) },
                        exitTransition = { if (targetState.destination.route in tabRoutes) fadeOut(tween(com.example.torrentstream.ui.motionMs(130))) else fadeOut(tween(com.example.torrentstream.ui.motionMs(150))) },
                    ) {
                        SettingsHome(
                            onBack = null,
                            onOpen = { if (it == SettingsSection.SYNC) nav.navigate("sync") else nav.navigate("settings/${it.key}") },
                            bottomInset = TabBarHeight,
                        )
                    }
                    composable("settings/{section}") { entry ->
                        SettingsPage(
                            section = SettingsSection.of(entry.arguments?.getString("section").orEmpty()),
                            onBack = { nav.popBackStack() },
                            onStorage = { nav.navigate("storage") },
                            onDiagnostics = { nav.navigate("diagnostics") },
                        )
                    }
                    composable("storage") { StorageScreen(onBack = { nav.popBackStack() }) }
                    composable("sync") { com.example.torrentstream.ui.SyncScreen(onBack = { nav.popBackStack() }) }
                    composable("diagnostics") { DiagnosticsScreen(onClose = { nav.popBackStack() }) }
                    composable("find?q={q}", arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" })) { entry ->
                        com.example.torrentstream.ui.TorrentSearchScreen(
                            initialQuery = entry.arguments?.getString("q").orEmpty(),
                            onBack = { nav.popBackStack() },
                            onOpenSettings = { nav.navigate("settings/search") },
                        )
                    }
                }
            }
        }

        val entry by nav.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        androidx.compose.animation.AnimatedVisibility(
            visible = route in tabRoutes,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 640f)) { it } + fadeIn(),
            exit = androidx.compose.animation.slideOutVertically(tween(com.example.torrentstream.ui.motionMs(150))) { it } + fadeOut(tween(com.example.torrentstream.ui.motionMs(130))),
        ) {
            TabBar(route) { target ->
                if (target != route) {
                    nav.navigate(target) {
                        popUpTo("library") { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)) {
            Snackbar(it, containerColor = Palette.Dusk, contentColor = Palette.Text)
        }
    }

    if (showAdd) AddSheet(onDismiss = { showAdd = false }, onFind = { showAdd = false; nav.navigate("find?q=") })
}

@Composable
private fun CrashDialog(report: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Dusk,
        title = { Text("The app crashed last time") },
        text = {
            Text(report, style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(report)); onDismiss() }) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

package io.github.aeradawn.riptide

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import io.github.aeradawn.riptide.ui.AddSheet
import io.github.aeradawn.riptide.ui.AppTheme
import io.github.aeradawn.riptide.ui.DetailsScreen
import io.github.aeradawn.riptide.ui.DiagnosticsScreen
import io.github.aeradawn.riptide.ui.LibraryMode
import io.github.aeradawn.riptide.ui.LibraryScreen
import io.github.aeradawn.riptide.ui.TabBar
import io.github.aeradawn.riptide.ui.TabBarHeight
import io.github.aeradawn.riptide.ui.Tabs
import io.github.aeradawn.riptide.ui.AllTabs
import androidx.navigation.compose.currentBackStackEntryAsState
import io.github.aeradawn.riptide.ui.LocalNavScope
import io.github.aeradawn.riptide.ui.LocalSharedScope
import io.github.aeradawn.riptide.ui.MatchScreen
import io.github.aeradawn.riptide.ui.Palette
import io.github.aeradawn.riptide.ui.SettingsHome
import io.github.aeradawn.riptide.ui.SettingsPage
import io.github.aeradawn.riptide.ui.SettingsSection
import io.github.aeradawn.riptide.ui.StorageScreen
import io.github.aeradawn.riptide.ui.ThemeState

class MainActivity : ComponentActivity() {

    private var crashReport by mutableStateOf<String?>(null)

    override fun onStart() {
        super.onStart()
        // Pick up anything watched on other devices.
        io.github.aeradawn.riptide.sync.SyncManager.requestSync(1_500)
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
        runCatching { if (DownloadPins.hashes().isNotEmpty() || Settings.current.sharesCache) SeedService.start(this) }
        io.github.aeradawn.riptide.ui.AppVersion.name = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        Updater.onLaunch()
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
                // Notifications and update installs are asked for in first-run setup.
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    StreamApp()
                    io.github.aeradawn.riptide.ui.FirstRunSetup()
                    io.github.aeradawn.riptide.ui.LaunchIntro()
                }
                crashReport?.let { report -> CrashDialog(report) { crashReport = null } }
                if (crashReport == null) io.github.aeradawn.riptide.ui.UpdatePrompt()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Android may end the app while it's out of sight: keep resume data and the DHT table.
        Thread { TorrentEngine.saveState() }.start()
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
    val tabRoutes = remember { AllTabs.map { it.first }.toSet() }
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
    // Beta self-test: open the screens it asks for.
    LaunchedEffect(Unit) {
        TestHooks.navigate.collect { r ->
            runCatching {
                when {
                    r == "back" -> nav.popBackStack()
                    r.startsWith("tab:") -> nav.navigate(r.removePrefix("tab:").lowercase().let { if (it == "home") "library" else it }) { launchSingleTop = true }
                    r == "settings" -> nav.navigate("settings") { launchSingleTop = true }
                    r.startsWith("settings:") -> nav.navigate("settings/" + r.removePrefix("settings:"))
                    r == "find" -> nav.navigate("find?q=")
                    else -> nav.navigate(r)
                }
            }.onFailure { TorrentEngine.note("SELFTEST", "Couldn't open $r: $it") }
        }
    }
    // Turning on "Seed everything cached" starts sharing straight away.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        Settings.flow.collect { st ->
            if (st.sharesCache) runCatching { SeedService.start(appContext); TorrentEngine.seedCached() }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        SharedTransitionLayout {
            CompositionLocalProvider(LocalSharedScope provides this) {
                NavHost(
                    navController = nav,
                    startDestination = "library",
                    // A page opens by unfolding from the top (owner: fold-outs, sleek), not sliding in sideways.
                    enterTransition = { fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(220))) + scaleIn(tween(io.github.aeradawn.riptide.ui.motionMs(280)), initialScale = 0.94f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)) },
                    exitTransition = { fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(150))) + scaleOut(tween(io.github.aeradawn.riptide.ui.motionMs(210)), targetScale = 0.96f) },
                    popEnterTransition = { fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(220))) + scaleIn(tween(io.github.aeradawn.riptide.ui.motionMs(220)), initialScale = 0.96f) },
                    popExitTransition = { fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(150))) + slideOutHorizontally(tween(io.github.aeradawn.riptide.ui.motionMs(210))) { it / 6 } },
                ) {
                    // Bottom-tab pages: the library in four focuses, plus settings. They cross-fade.
                    listOf(
                        "library" to LibraryMode.HOME,
                        "search" to LibraryMode.SEARCH,
                        "shows" to LibraryMode.SHOWS,
                        "movies" to LibraryMode.MOVIES,
                        "anime" to LibraryMode.ANIME,
                        "collection" to LibraryMode.LIBRARY,
                    ).forEach { (route, mode) ->
                        composable(
                            route,
                            enterTransition = { if (initialState.destination.route in tabRoutes) fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(150))) else fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(220))) },
                            exitTransition = { if (targetState.destination.route in tabRoutes) fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(130))) else fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(150))) + scaleOut(tween(io.github.aeradawn.riptide.ui.motionMs(210)), targetScale = 0.96f) },
                            // Coming back from a show: no zoom, so the poster lands on a still grid.
                            popEnterTransition = {
                                if (initialState.destination.route?.startsWith("media/") == true) fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(110)))
                                else fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(220))) + scaleIn(tween(io.github.aeradawn.riptide.ui.motionMs(220)), initialScale = 0.96f)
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
                        enterTransition = { fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(210))) },
                        popExitTransition = { fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(110))) },
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: return@composable
                        CompositionLocalProvider(LocalNavScope provides this) {
                            DetailsScreen(
                                mediaId = id,
                                onBack = { nav.popBackStack() },
                                onFixMatch = { mid -> nav.navigate("match/$mid") },
                                onOpenSettings = { nav.navigate("settings") },
                                onFind = { q -> nav.navigate("find?q=" + android.net.Uri.encode(q)) },
                                onOpenTitle = { tid -> nav.navigate("media/$tid") },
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
                        enterTransition = { if (initialState.destination.route in tabRoutes) fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(150))) else fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(220))) },
                        exitTransition = { if (targetState.destination.route in tabRoutes) fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(130))) else fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(150))) },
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
                    composable("sync") { io.github.aeradawn.riptide.ui.SyncScreen(onBack = { nav.popBackStack() }) }
                    composable("diagnostics") { DiagnosticsScreen(onClose = { nav.popBackStack() }) }
                    composable("find?q={q}", arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" })) { entry ->
                        io.github.aeradawn.riptide.ui.TorrentSearchScreen(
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
            exit = androidx.compose.animation.slideOutVertically(tween(io.github.aeradawn.riptide.ui.motionMs(150))) { it } + fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(130))),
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

    if (showAdd) AddSheet(onDismiss = { showAdd = false }, onFind = { showAdd = false; nav.navigate("find?q=") }, onOpenTitle = { id -> showAdd = false; nav.navigate("media/$id") { launchSingleTop = true } })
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

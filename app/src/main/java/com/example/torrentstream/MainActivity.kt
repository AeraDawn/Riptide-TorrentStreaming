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
import com.example.torrentstream.ui.LibraryScreen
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
                StreamApp()
                crashReport?.let { report -> CrashDialog(report) { crashReport = null } }
            }
        }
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

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        SharedTransitionLayout {
            CompositionLocalProvider(LocalSharedScope provides this) {
                NavHost(
                    navController = nav,
                    startDestination = "library",
                    enterTransition = { fadeIn(tween(320)) + slideInHorizontally(tween(380)) { it / 6 } },
                    exitTransition = { fadeOut(tween(220)) + scaleOut(tween(300), targetScale = 0.96f) },
                    popEnterTransition = { fadeIn(tween(320)) + scaleIn(tween(320), initialScale = 0.96f) },
                    popExitTransition = { fadeOut(tween(220)) + slideOutHorizontally(tween(300)) { it / 6 } },
                ) {
                    composable("library") {
                        CompositionLocalProvider(LocalNavScope provides this) {
                            LibraryScreen(
                                onOpen = { nav.navigate("media/$it") },
                                onAdd = { showAdd = true },
                                onSettings = { nav.navigate("settings") },
                                onDiagnostics = { nav.navigate("diagnostics") },
                            )
                        }
                    }
                    composable(
                        "media/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                        enterTransition = { fadeIn(tween(300)) },
                        popExitTransition = { fadeOut(tween(250)) },
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: return@composable
                        CompositionLocalProvider(LocalNavScope provides this) {
                            DetailsScreen(
                                mediaId = id,
                                onBack = { nav.popBackStack() },
                                onFixMatch = { nav.navigate("match/$id") },
                                onOpenSettings = { nav.navigate("settings") },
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
                    composable("settings") {
                        SettingsHome(
                            onBack = { nav.popBackStack() },
                            onOpen = { nav.navigate("settings/${it.key}") },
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
                    composable("diagnostics") { DiagnosticsScreen(onClose = { nav.popBackStack() }) }
                }
            }
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)) {
            Snackbar(it, containerColor = Palette.Dusk, contentColor = Palette.Text)
        }
    }

    if (showAdd) AddSheet(onDismiss = { showAdd = false })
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

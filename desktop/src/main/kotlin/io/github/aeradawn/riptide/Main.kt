package io.github.aeradawn.riptide

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.request.crossfade
import io.github.aeradawn.riptide.cast.CastManager
import io.github.aeradawn.riptide.ui.AddSheet
import io.github.aeradawn.riptide.ui.AppTheme
import io.github.aeradawn.riptide.ui.BackDispatcher
import io.github.aeradawn.riptide.ui.DetailsScreen
import io.github.aeradawn.riptide.ui.DiagnosticsScreen
import io.github.aeradawn.riptide.ui.LibraryMode
import io.github.aeradawn.riptide.ui.LibraryScreen
import io.github.aeradawn.riptide.ui.LocalNavScope
import io.github.aeradawn.riptide.ui.LocalSharedScope
import io.github.aeradawn.riptide.ui.MatchScreen
import io.github.aeradawn.riptide.ui.Palette
import io.github.aeradawn.riptide.ui.PlayerScreen
import io.github.aeradawn.riptide.ui.SettingsGuard
import io.github.aeradawn.riptide.ui.SettingsHome
import io.github.aeradawn.riptide.ui.SettingsPage
import io.github.aeradawn.riptide.ui.SettingsSection
import io.github.aeradawn.riptide.ui.Sidebar
import io.github.aeradawn.riptide.ui.StorageScreen
import io.github.aeradawn.riptide.ui.SyncScreen
import io.github.aeradawn.riptide.ui.ThemeState
import io.github.aeradawn.riptide.ui.ToastHost
import io.github.aeradawn.riptide.ui.WindowControl
import io.github.aeradawn.riptide.ui.playerKey
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import kotlin.system.exitProcess

/** Screens of the main window. */
sealed interface Screen {
    data class Tab(val mode: LibraryMode) : Screen
    data class Settings(val section: SettingsSection?) : Screen
    data class Media(val id: Long) : Screen
    data class Match(val id: Long) : Screen
    data object Storage : Screen
    data object Diagnostics : Screen
    data object Sync : Screen
    data class Find(val query: String) : Screen
}

/** A simple back stack. */
object Nav {
    val stack = mutableStateListOf<Screen>(Screen.Tab(LibraryMode.HOME))
    val current: Screen get() = stack.last()
    fun go(s: Screen) { if (stack.last() != s) stack.add(s) }
    /** Switch tab: the stack becomes just that tab. */
    fun tab(s: Screen) { stack.clear(); stack.add(s) }
    fun back(): Boolean { if (stack.size <= 1) return false; stack.removeAt(stack.lastIndex); return true }
    fun replaceTop(s: Screen) { stack[stack.lastIndex] = s }
}

fun main(args: Array<String>) {
    // jpackage tells the app its version; running from the IDE there is none.
    // Beta installers carry a plain 1.0.<build> (Windows needs numbers); show the dated version instead.
    io.github.aeradawn.riptide.ui.AppVersion.name =
        BuildChannel.VERSION_NAME.takeIf { BuildChannel.BETA && it.isNotBlank() } ?: System.getProperty("jpackage.app-version").orEmpty()
    if (SingleInstance.forwardToRunning(args)) exitProcess(0)
    CrashLog.install()
    NativeLibs.load()
    Settings.init()
    TorrentStore.init()
    Library.init()
    io.github.aeradawn.riptide.sync.SyncManager.init()
    if (Settings.current.autoMatch) Library.matchAllPending(onlyNew = true)
    TorrentEngine.init()
    // Start libVLC in the background so opening the first video doesn't freeze for ~6 s.
    if (!CrashLog.previousRunCrashed) io.github.aeradawn.riptide.player.Vlc.prepare(delayMs = 2_000)
    if (BuildChannel.BETA) TestHooks.cast = io.github.aeradawn.riptide.cast.CastManager.testControl
    Updater.onLaunch()
    TorrentEngine.note("APP", "Riptide ${io.github.aeradawn.riptide.ui.AppVersion.name.ifBlank { "dev" }} on ${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), Java ${System.getProperty("java.version")}, ${Runtime.getRuntime().availableProcessors()} CPUs${if (Settings.current.verboseLog) ", verbose log on" else ""}")
    VerboseLog.watchUiThread({ javax.swing.SwingUtilities.invokeLater(it) }) {
        Thread.getAllStackTraces().keys.firstOrNull { it.name.startsWith("AWT-EventQueue") }
    }
    if ((Settings.current.keepSeeding || Settings.current.sharesCache || runCatching { DownloadPins.hashes().isNotEmpty() }.getOrDefault(false)) && !CrashLog.previousRunCrashed) SeedService.start()
    SingleInstance.listen { handleArgs(it) }
    handleArgs(args.toList())

    application {
        val icon = remember { BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream(if (BuildChannel.BETA) "icon-beta.png" else "icon.png")!!.use { loadImageBitmap(it) }) }
        val state = rememberWindowState(size = DpSize(1360.dp, 880.dp), position = WindowPosition(Alignment.Center))
        val fullscreen by WindowControl.fullscreen
        Window(
            onCloseRequest = {
                Updater.applyOnExit() // a downloaded update goes in once the app has closed
                CrashLog.cleanExit()
                // Resume data arrives by alert: give libtorrent a moment to answer before halting.
                runCatching { TorrentEngine.saveState(); Thread.sleep(800) }
                runCatching { Prefs.flushAll() } // settings applied moments ago
                exitApplication()
                Runtime.getRuntime().halt(0) // libtorrent/VLC threads shouldn't hold the process open
            },
            state = state,
            title = BuildChannel.APP_NAME,
            icon = io.github.aeradawn.riptide.ui.themedAppIcon(),
            onPreviewKeyEvent = { e ->
                val playing = Playback.nowPlaying.value != null
                when {
                    playing -> PlayerHost.controller?.let { playerKey(it, e) { closePlayer() } } ?: false
                    e.type == KeyEventType.KeyDown && (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) -> BackDispatcher.back()
                    e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.O -> { io.github.aeradawn.riptide.ui.AddRequests.open(); true }
                    e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.F -> { Nav.tab(Screen.Tab(LibraryMode.SEARCH)); true }
                    else -> false
                }
            },
        ) {
            window.minimumSize = java.awt.Dimension(900, 600)
            LaunchedEffect(fullscreen) {
                // Windows: drop the frame and cover the monitor ourselves; elsewhere Compose's placement.
                if (!WindowsFullscreen.set(window, fullscreen)) {
                    state.placement = if (fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
                }
            }
            DisposableEffect(Unit) {
                // Drop .torrent files (or a magnet link) anywhere on the window.
                window.contentPane.dropTarget = object : DropTarget() {
                    override fun drop(evt: DropTargetDropEvent) {
                        runCatching {
                            evt.acceptDrop(DnDConstants.ACTION_COPY)
                            val t = evt.transferable
                            if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                @Suppress("UNCHECKED_CAST")
                                (t.getTransferData(DataFlavor.javaFileListFlavor) as List<File>)
                                    .filter { it.name.endsWith(".torrent", true) }
                                    .forEach { AddController.addFile(it) }
                            } else if (t.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                                val text = t.getTransferData(DataFlavor.stringFlavor) as String
                                if (text.trim().startsWith("magnet:")) AddController.addMagnet(text)
                            }
                            evt.dropComplete(true)
                        }
                    }
                }
                onDispose { }
            }
            // Title bar colours follow the app theme (Windows 10/11).
            val light = ThemeState.isLight
            val ink = Palette.Ink
            LaunchedEffect(light, ink) { WindowsTitleBar.style(window, dark = !light, color = ink) }

            AppTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { StreamApp(); io.github.aeradawn.riptide.ui.FirstRunSetup(); io.github.aeradawn.riptide.ui.LaunchIntro() } }
        }
    }
}

/** Opens files / magnet links passed on the command line (or from a second launch). */
private fun handleArgs(args: List<String>) {
    for (a in args) {
        when {
            a.startsWith("magnet:", true) -> AddController.addMagnet(a)
            a.endsWith(".torrent", true) && File(a).exists() -> AddController.addFile(File(a))
        }
    }
}

private fun closePlayer() {
    PlayerHost.close()
    WindowControl.fullscreen.value = false
}

/** Holds the player while it's open. */
object PlayerHost {
    var controller: PlayerController? = null
    fun close() {
        controller?.release()
        controller = null
        Playback.close()
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun StreamApp() {
    setSingletonImageLoaderFactory { ctx: PlatformContext ->
        ImageLoader.Builder(ctx)
            .diskCache {
                DiskCache.Builder()
                    .directory(okio.Path.Companion.run { java.io.File(Platform.cacheDir, "images").toOkioPath() })
                    .maxSizeBytes(300L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
    }
    var showAdd by remember { mutableStateOf(false) }
    val requests by io.github.aeradawn.riptide.ui.AddRequests.flow.collectAsState()
    LaunchedEffect(requests) { if (requests > 0) showAdd = true }
    LaunchedEffect(Unit) {
        AddController.added.collect { id ->
            showAdd = false
            Nav.go(Screen.Media(id))
        }
    }
    LaunchedEffect(Unit) { AddController.state.collect { if (it !is AddController.State.Idle) showAdd = true } }
    LaunchedEffect(Unit) { Playback.errors.collect { Toasts.show(it) } }
    LaunchedEffect(Unit) {
        BackDispatcher.fallback = { Nav.back() }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync(1_500)
    }
    val nowPlaying by Playback.nowPlaying.collectAsState()
    // Beta self-test: open the screens it asks for.
    LaunchedEffect(Unit) {
        TestHooks.navigate.collect { r ->
            when {
                r == "back" -> Nav.back()
                r.startsWith("tab:") -> Nav.tab(Screen.Tab(LibraryMode.valueOf(r.removePrefix("tab:"))))
                r == "settings" -> Nav.tab(Screen.Settings(null))
                r.startsWith("settings:") -> Nav.tab(Screen.Settings(io.github.aeradawn.riptide.ui.SettingsSection.of(r.removePrefix("settings:"))))
                r == "find" -> Nav.go(Screen.Find(""))
                r == "diagnostics" -> Nav.go(Screen.Diagnostics)
                r == "storage" -> Nav.go(Screen.Storage)
                r == "sync" -> Nav.go(Screen.Sync)
            }
        }
    }
    var crash by remember { mutableStateOf(CrashLog.lastCrash) }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Row(Modifier.fillMaxSize()) {
            val current = Nav.current
            Sidebar(
                current = current,
                onSelect = { target -> SettingsGuard.request { Nav.tab(target) } },
                onAdd = { showAdd = true },
            )
            Box(Modifier.weight(1f).fillMaxHeight()) {
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalSharedScope provides this) {
                        AnimatedContent(
                            targetState = current,
                            transitionSpec = {
                                val toTab = targetState is Screen.Tab && initialState is Screen.Tab
                                when {
                                    toTab -> fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(140))) togetherWith fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(110)))
                                    targetState is Screen.Media || initialState is Screen.Media -> fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(180))) togetherWith fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(130)))
                                    else -> (fadeIn(tween(io.github.aeradawn.riptide.ui.motionMs(180))) + androidx.compose.animation.scaleIn(tween(io.github.aeradawn.riptide.ui.motionMs(240)), initialScale = 0.96f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f))) togetherWith fadeOut(tween(io.github.aeradawn.riptide.ui.motionMs(130)))
                                }
                            },
                            contentKey = { it },
                            label = "nav",
                        ) { screen ->
                            CompositionLocalProvider(LocalNavScope provides this) {
                                ScreenContent(screen)
                            }
                        }
                    }
                }
            }
        }

        nowPlaying?.let { (hash, index) ->
            PlayerLayer(hash, index)
        }

        ToastHost(Modifier.align(Alignment.BottomCenter).padding(24.dp))

        if (showAdd) AddSheet(onDismiss = { showAdd = false }, onFind = { showAdd = false; Nav.go(Screen.Find("")) }, onOpenTitle = { id -> showAdd = false; Nav.go(Screen.Media(id)) })

        if (crash == null) io.github.aeradawn.riptide.ui.UpdatePrompt()
        crash?.let { report ->
            AlertDialog(
                onDismissRequest = { crash = null; CrashLog.clear() },
                containerColor = Palette.Dusk,
                title = { Text("The app crashed last time") },
                text = { Text(report, style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { Platform.copy(report); crash = null; CrashLog.clear() }) { Text("Copy") } },
                dismissButton = { TextButton(onClick = { crash = null; CrashLog.clear() }) { Text("Close") } },
            )
        }
    }
}

@Composable
private fun ScreenContent(screen: Screen) {
    when (screen) {
        is Screen.Tab -> LibraryScreen(
            onOpen = { Nav.go(Screen.Media(it)) },
            onAdd = { io.github.aeradawn.riptide.ui.AddRequests.open() },
            onDiagnostics = { Nav.go(Screen.Diagnostics) },
            mode = screen.mode,
            onFind = { Nav.go(Screen.Find(it)) },
        )
        is Screen.Media -> DetailsScreen(
            mediaId = screen.id,
            onBack = { Nav.back() },
            onFixMatch = { id -> Nav.go(Screen.Match(id)) },
            onOpenSettings = { Nav.tab(Screen.Settings(SettingsSection.LIBRARY)) },
            onFind = { Nav.go(Screen.Find(it)) },
            onOpenTitle = { Nav.go(Screen.Media(it)) },
        )
        is Screen.Match -> MatchScreen(
            mediaId = screen.id,
            onBack = { Nav.back() },
            onMatched = { id -> Nav.back(); if (id != screen.id) Nav.replaceTop(Screen.Media(id)) },
            onOpenSettings = { Nav.tab(Screen.Settings(SettingsSection.LIBRARY)) },
        )
        is Screen.Settings -> SettingsTwoPane(screen.section)
        Screen.Storage -> StorageScreen(onBack = { Nav.back() })
        Screen.Diagnostics -> DiagnosticsScreen(onClose = { Nav.back() })
        Screen.Sync -> SyncScreen(onBack = { Nav.back() })
        is Screen.Find -> io.github.aeradawn.riptide.ui.TorrentSearchScreen(
            initialQuery = screen.query,
            onBack = { Nav.back() },
            onOpenSettings = { Nav.tab(Screen.Settings(SettingsSection.SEARCH)) },
        )
    }
}

/** Settings: sections on the left, the chosen page on the right. */
@Composable
private fun SettingsTwoPane(section: SettingsSection?) {
    val selected = section ?: SettingsSection.entries.first()
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(380.dp).fillMaxHeight()) {
            SettingsHome(
                onBack = null,
                selected = selected,
                onOpen = { s ->
                    if (s == SettingsSection.SYNC) SettingsGuard.request { Nav.go(Screen.Sync) }
                    else if (s != selected) SettingsGuard.request { Nav.replaceTop(Screen.Settings(s)) }
                },
            )
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            androidx.compose.runtime.key(selected) {
                if (selected == SettingsSection.SYNC) SyncScreen(onBack = { Nav.replaceTop(Screen.Settings(SettingsSection.APPEARANCE)) })
                else SettingsPage(
                    section = selected,
                    onBack = { },
                    onStorage = { Nav.go(Screen.Storage) },
                    onDiagnostics = { Nav.go(Screen.Diagnostics) },
                )
            }
        }
    }
}

/** The full-window player. */
@Composable
private fun PlayerLayer(hash: String, index: Int) {
    val controller = remember(hash, index) {
        val c = PlayerHost.controller ?: runCatching { PlayerController() }.getOrElse {
            Toasts.show("The video player couldn't start: ${it.message}")
            Playback.close()
            null
        }
        PlayerHost.controller = c
        c
    } ?: return
    LaunchedEffect(hash, index) {
        val s = TorrentEngine.currentStream
        if (s != null && s.infoHash == hash && s.fileIndex == index) controller.open(s, hash, index)
        if (Settings.current.orientation == "LANDSCAPE") WindowControl.fullscreen.value = true
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().focusRequester(focus).focusable()) {
        PlayerScreen(controller) {
            if (CastManager.state.value is CastManager.State.Casting) CastManager.stop()
            closePlayer()
        }
    }
}

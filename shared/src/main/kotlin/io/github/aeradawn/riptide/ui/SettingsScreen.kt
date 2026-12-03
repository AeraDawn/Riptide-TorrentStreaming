package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Platform

import androidx.compose.material.icons.rounded.SwapVert

import androidx.compose.material.icons.rounded.Settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Palette as PaletteIcon
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.Settings

/** Settings categories, each with its own page. */
enum class SettingsSection(val key: String, val title: String) {
    APPEARANCE("appearance", "Appearance"),
    PLAYER("player", "Player"),
    SUBTITLES("subtitles", "Subtitles & audio"),
    STREAMING("streaming", "Streaming & downloads"),
    NETWORK("network", "Network & privacy"),
    TRANSFERS("transfers", "Transfers"),
    SEEDING("seeding", "Seeding"),
    LIBRARY("library", "Library & artwork"),
    SYNC("sync", "Sync"),
    SEARCH("search", "Torrent search"),
    STORAGE("storage", "Storage"),
    ADVANCED("advanced", "Advanced");

    val icon: ImageVector
        get() = when (this) {
            APPEARANCE -> Icons.Rounded.PaletteIcon
            PLAYER -> Icons.Rounded.PlayCircleFilled
            SUBTITLES -> Icons.Rounded.ClosedCaption
            STREAMING -> Icons.Rounded.Speed
            NETWORK -> Icons.Rounded.Security
            TRANSFERS -> Icons.Rounded.SwapVert
            SEEDING -> Icons.Rounded.CloudUpload
            LIBRARY -> Icons.Rounded.Image
            SYNC -> Icons.Rounded.Sync
            SEARCH -> Icons.Rounded.TravelExplore
            STORAGE -> Icons.Rounded.Storage
            ADVANCED -> Icons.Rounded.BugReport
        }

    fun summary(s: AppSettings): String = when (this) {
        APPEARANCE -> brightnessLabel(s.brightness) + " · " + when {
            s.barebones -> "barebones"
            Presets[s.themeMode]?.accent1 != null -> modeLabel(s.themeMode)
            else -> "${modeLabel(s.themeMode)} · ${s.accent.lowercase()} accent"
        }
        PLAYER -> "${s.skipSeconds}s skip · ${speedLabel(s.defaultSpeed)} · ${if (s.autoPlayNext) "auto-play next" else "no auto-play"}"
        SUBTITLES -> if (s.subtitlesOn) "Subtitles on${s.subtitleLanguage.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}" else "Subtitles off by default"
        STREAMING -> "${s.readaheadMb} MB read-ahead · ${limitLabel(s.downloadLimitKBps)} down${if (s.wifiOnly && !Platform.isDesktop) " · Wi-Fi only" else ""}"
        NETWORK -> listOfNotNull(
            if (s.privateOnlyMode) "Private-only" else null,
            "encryption ${s.encryption.name.lowercase()}",
            if (s.listenPort > 0) "port ${s.listenPort}" else "auto port",
        ).joinToString(" · ")
        TRANSFERS -> "Downloading and seeding, live"
        SEEDING -> if (!s.keepSeeding) "Off" else "Until ${if (s.seedRatio > 0) "ratio ${s.seedRatio}" else "stopped"}${if (s.seedHours > 0) " or ${s.seedHours}h" else ""}"
        LIBRARY -> listOfNotNull(if (s.autoMatch) "Auto-identify" else "Manual", if (s.omdbKey.isNotBlank()) "Rotten Tomatoes on" else null).joinToString(" · ")
        SEARCH -> io.github.aeradawn.riptide.search.SiteSearch.sites(s.searchSites).count { it.enabled }.let { n -> "$n site${if (n == 1) "" else "s"} on" } +
            if (s.searchUrl.isNotBlank()) " · + ${if (s.searchBackend == "PROWLARR") "Prowlarr" else "Jackett"}" else ""
        SYNC -> io.github.aeradawn.riptide.sync.Service.entries
            .filter { io.github.aeradawn.riptide.sync.SyncManager.isSignedIn(it) }
            .joinToString(" · ") { it.title }.ifEmpty { "Off · Simkl, Trakt or Google Drive" }
        STORAGE -> if (s.storageLimitGb == 0) "No limit" else "${s.storageLimitGb} GB limit"
        ADVANCED -> if (s.showDiagnostics) "Diagnostics shown" else "Diagnostics hidden"
    }

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: APPEARANCE
    }
}

internal fun modeLabel(m: String) = Presets[m]?.name ?: "Classic"

internal fun brightnessLabel(b: String) = when (b) { "LIGHT" -> "Light"; "BLACK" -> "Black"; else -> "Dark" }

internal fun speedLabel(v: Float) = if (v == 1f) "normal speed" else "${v}×"

internal fun limitLabel(kbps: Int) = when {
    kbps == 0 -> "unlimited"
    kbps >= 1024 -> "${kbps / 1024} MB/s"
    else -> "$kbps KB/s"
}

// ---------------- Main menu ----------------

@Composable
fun SettingsHome(onBack: (() -> Unit)?, onOpen: (SettingsSection) -> Unit, bottomInset: androidx.compose.ui.unit.Dp = 0.dp, selected: SettingsSection? = null) {
    val s by Settings.flow.collectAsState()
    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.backdropArea(280.dp), intensity = 0.6f)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    BackButton(onClick = onBack)
                    Spacer(Modifier.width(12.dp))
                }
                Text("Settings", style = MaterialTheme.typography.displaySmall)
            }
            SettingsSection.entries.forEachIndexed { i, section ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .entrance(i)
                        .clip(RoundedCornerShape(r(20)))
                        .background(if (section == selected) Palette.Coral.copy(alpha = 0.16f) else Palette.Night)
                        .aeroGloss(0.4f)
                        .border(1.dp, if (section == selected) Palette.Coral.copy(alpha = 0.6f) else Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(20)))
                        .bouncyClickable(pressedScale = 0.97f) { onOpen(section) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(42.dp).clip(RoundedCornerShape(r(13))).background(BrandGradient),
                        contentAlignment = Alignment.Center,
                    ) { Icon(section.icon, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(section.title, style = MaterialTheme.typography.titleMedium)
                        Text(section.summary(s), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextFaint)
                }
            }
            Spacer(Modifier.height(24.dp + bottomInset))
        }
    }
}

// ---------------- Section pages ----------------

@Composable
fun SettingsPage(section: SettingsSection, onBack: () -> Unit, onStorage: () -> Unit, onDiagnostics: () -> Unit) {
    val original = remember { Settings.current }
    val sState = remember { mutableStateOf(original) }
    var s by sState
    var saved by remember { mutableStateOf(original) }
    // Free-text fields keep raw text so half-typed values aren't rejected.
    val portState = remember { mutableStateOf(original.listenPort.takeIf { it > 0 }?.toString() ?: "") }
    var port by portState

    fun draft() = s.copy(listenPort = port.toIntOrNull()?.coerceIn(0, 65535) ?: 0)
    // Search sites save themselves as they change (see SiteList), so they never count as unsaved.
    val dirty = draft().copy(searchSites = saved.searchSites) != saved
    var pendingExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    val confirmResetState = remember { mutableStateOf(false) }
    var confirmReset by confirmResetState

    // Settings changed elsewhere while this page is open (the self-test turning the verbose log
    // and file details on and back off, a sync from another device): an unedited page follows
    // them, so it never shows — or saves — stale values.
    LaunchedEffect(Unit) {
        Settings.flow.collect { latest ->
            if (latest != saved && draft().copy(searchSites = saved.searchSites) == saved) {
                saved = latest; s = latest
                port = latest.listenPort.takeIf { it > 0 }?.toString() ?: ""
            }
        }
    }

    fun save() {
        // Only what was changed on this page is written, over the settings as they are now:
        // writing back the whole copy taken when the page opened undid changes made meanwhile
        // (the self-test's file details stayed on after a Save here).
        val base = org.json.JSONObject(saved.toJson())
        val mine = org.json.JSONObject(draft().toJson())
        val changed = mine.keys().asSequence().filter { k -> !base.has(k) || base.get(k).toString() != mine.get(k).toString() }.toList()
        // Applied to the latest settings under Settings' lock, so a change made meanwhile isn't lost.
        var next = Settings.current
        Settings.update { cur ->
            val now = org.json.JSONObject(cur.toJson())
            for (k in changed) now.put(k, mine.get(k))
            AppSettings.fromJson(now.toString()).copy(searchSites = cur.searchSites).also { next = it } // sites are saved as they change
        }
        if (next.omdbKey.isNotBlank() && next.omdbKey != saved.omdbKey) Library.refreshAll()
        saved = next
        s = next
    }
    fun discard() = Settings.applyTheme(saved) // undo live previews
    fun leave(action: () -> Unit) { if (dirty) pendingExit = action else action() }
    fun preview(next: AppSettings) { s = next; Settings.applyTheme(next) }
    val draft = SettingsDraft(
        state = sState, port = portState, confirmReset = confirmResetState,
        preview = ::preview, leave = ::leave, onStorage = onStorage, onDiagnostics = onDiagnostics,
    )

    BackHandler { leave(onBack) }
    // Lets the two-pane settings (Windows) ask before switching section with unsaved changes.
    androidx.compose.runtime.DisposableEffect(Unit) {
        SettingsGuard.leave = { action -> leave(action) }
        onDispose { SettingsGuard.leave = null }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.backdropArea(240.dp), intensity = 0.5f)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton { leave(onBack) }
                Spacer(Modifier.width(12.dp))
                Text(section.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1)
            }

            when (section) {
                SettingsSection.APPEARANCE -> AppearanceSettings(draft)
                SettingsSection.PLAYER -> PlayerSettings(draft)
                SettingsSection.SUBTITLES -> SubtitlesSettings(draft)
                SettingsSection.STREAMING -> StreamingSettings(draft)
                SettingsSection.NETWORK -> NetworkSettings(draft)
                SettingsSection.TRANSFERS -> TransfersPage()
                SettingsSection.SEEDING -> SeedingSettings(draft)
                SettingsSection.LIBRARY -> LibrarySettings(draft)
                SettingsSection.STORAGE -> StorageSettings(draft)
                SettingsSection.SYNC -> {} // has its own screen
                SettingsSection.SEARCH -> SearchSettings(draft)
                SettingsSection.ADVANCED -> AdvancedSettings(draft)
            }
            // While the Save button floats over the bottom, the page scrolls a little further so
            // the last setting can come up clear of it.
            val saveRoom by androidx.compose.animation.core.animateDpAsState(if (dirty) 88.dp else 0.dp, label = "saveRoom")
            Spacer(Modifier.height(24.dp + saveRoom))
        }
        // Save appears only once something has changed (bottom right).
        androidx.compose.animation.AnimatedVisibility(
            visible = dirty,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.8f) +
                androidx.compose.animation.slideInVertically { it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().imePadding().padding(20.dp),
        ) {
            GradientButton("Save") { save(); onBack() }
        }
    }

    pendingExit?.let { exit ->
        AlertDialog(
            onDismissRequest = { pendingExit = null },
            containerColor = Palette.Dusk,
            title = { Text("Save your changes?") },
            text = { Text("You changed some settings on this page. Save them before leaving?") },
            confirmButton = { TextButton(onClick = { pendingExit = null; save(); exit() }) { Text("Save", color = Palette.Coral) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingExit = null }) { Text("Keep editing", color = Palette.TextDim) }
                    TextButton(onClick = { pendingExit = null; discard(); exit() }) { Text("Discard", color = Palette.Text) }
                }
            },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = Palette.Dusk,
            title = { Text("Reset all settings?") },
            text = { Text("Every option goes back to its default. Your library and downloads aren't touched.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    Settings.reset()
                    s = Settings.current
                    saved = Settings.current
                    port = ""
                }) { Text("Reset", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

/** Grid of theme previews: each card shows the theme's background, a card and its accents. */
/** The open settings page's "leave" check (prompts to save unsaved changes). */
object SettingsGuard {
    var leave: ((() -> Unit) -> Unit)? = null
    fun request(action: () -> Unit) { leave?.invoke(action) ?: action() }
}

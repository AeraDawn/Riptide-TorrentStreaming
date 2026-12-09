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
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tune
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
    TORRENT("torrent", "Torrent options"),
    STREAMING("streaming", "Streaming & downloads"),
    NETWORK("network", "Network & privacy"),
    TRANSFERS("transfers", "Transfers"),
    SEEDING("seeding", "Seeding"),
    LIBRARY("library", "Library & artwork"),
    HISTORY("history", "Watch history"),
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
            TORRENT -> Icons.Rounded.Tune
            NETWORK -> Icons.Rounded.Security
            TRANSFERS -> Icons.Rounded.SwapVert
            SEEDING -> Icons.Rounded.CloudUpload
            LIBRARY -> Icons.Rounded.Image
            HISTORY -> Icons.Rounded.History
            SYNC -> Icons.Rounded.Sync
            SEARCH -> Icons.Rounded.TravelExplore
            STORAGE -> Icons.Rounded.Storage
            ADVANCED -> Icons.Rounded.BugReport
        }

    /** The page this one lives on now: Subtitles in Player; Library in Appearance; the torrent pages in Torrent options. */
    val parent: SettingsSection
        get() = when (this) { SUBTITLES -> PLAYER; STREAMING, SEEDING, SEARCH -> TORRENT; LIBRARY -> APPEARANCE; else -> this }
    /** Its submenu title on [parent], when it's one. */
    val asSub: String?
        get() = when (this) { SUBTITLES -> SUB_SUBTITLES; STREAMING -> SUB_STREAMING; SEEDING -> SUB_SEEDING; SEARCH -> SUB_SEARCH; LIBRARY -> SUB_LIBRARY; else -> null }
    /** Listed on the Settings home page. */
    val home: Boolean get() = parent == this

    fun summary(s: AppSettings): String = when (this) {
        APPEARANCE -> brightnessLabel(s.brightness) + " · " + when {
            s.barebones -> "barebones"
            Presets[s.themeMode]?.accent1 != null -> modeLabel(s.themeMode)
            else -> "${modeLabel(s.themeMode)} · ${s.accent.lowercase()} accent"
        }
        PLAYER -> "${s.skipSeconds}s skip · ${speedLabel(s.defaultSpeed)} · subtitles ${if (s.subtitlesOn) "on" else "off"}"
        SUBTITLES -> if (s.subtitlesOn) "Subtitles on${s.subtitleLanguage.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}" else "Subtitles off by default"
        TORRENT -> "Streaming, seeding and search"
        STREAMING -> "${s.readaheadMb} MB read-ahead · ${limitLabel(s.downloadLimitKBps)} down${if (s.wifiOnly && !Platform.isDesktop) " · Wi-Fi only" else ""}"
        NETWORK -> listOfNotNull(
            if (s.privateOnlyMode) "Private-only" else null,
            "encryption ${s.encryption.name.lowercase()}",
            if (s.listenPort > 0) "port ${s.listenPort}" else "auto port",
        ).joinToString(" · ")
        TRANSFERS -> "Downloading and seeding, live"
        SEEDING -> if (s.pureStream) "Off (pure stream)" else if (s.aggressiveSeeding) "Aggressive" else if (!s.keepSeeding) "Off" else "Until ${if (s.seedRatio > 0) "ratio ${s.seedRatio}" else "stopped"}${if (s.seedHours > 0) " or ${s.seedHours}h" else ""}"
        HISTORY -> "What you watched and when"
        LIBRARY -> listOfNotNull(if (s.autoMatch) "Auto-identify" else "Manual", if (s.omdbKey.isNotBlank()) "Rotten Tomatoes on" else null).joinToString(" · ")
        SEARCH -> io.github.aeradawn.riptide.search.SiteSearch.sites(s.searchSites).count { it.enabled }.let { n -> "$n site${if (n == 1) "" else "s"} on" } +
            if (s.searchUrl.isNotBlank()) " · + ${if (s.searchBackend == "PROWLARR") "Prowlarr" else "Jackett"}" else ""
        SYNC -> io.github.aeradawn.riptide.sync.Service.entries
            .filter { io.github.aeradawn.riptide.sync.SyncManager.isSignedIn(it) }
            .joinToString(" · ") { it.title }.ifEmpty { "Off · Simkl, Trakt or Google Drive" }
        STORAGE -> (if (s.storageLimitGb == 0) "No limit" else "${s.storageLimitGb} GB limit") + if (s.pureStream) " · pure stream" else ""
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
            var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            SearchField(query, focus, "Search settings") { query = it }
            if (query.isNotBlank()) {
                SettingsResults(query, onOpen)
                Spacer(Modifier.height(24.dp + bottomInset))
                return@Column
            }
            SettingsSection.entries.filter { it.home }.forEachIndexed { i, section ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .entrance(i)
                        .clip(RoundedCornerShape(r(20)))
                        .background(if (section == selected?.parent) Palette.Coral.copy(alpha = 0.16f) else Palette.Night)
                        .aeroGloss(0.4f)
                        .border(1.dp, if (section == selected?.parent) Palette.Coral.copy(alpha = 0.6f) else Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(20)))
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

/**
 * Settings search: every titled setting ([SettingsIndex], made by scripts/settings-index.py) whose
 * title or description has all the typed words, best (title starts with it) first. Tapping one opens
 * its page at the submenu it's in.
 */
@Composable
private fun SettingsResults(query: String, onOpen: (SettingsSection) -> Unit) {
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    val q = query.trim().lowercase()
    val hits = SettingsIndex.ALL
        .filter { e -> val text = (e.title + " " + e.detail + " " + (e.sub ?: "")).lowercase(); words.all { it in text } }
        .sortedBy { e -> val t = e.title.lowercase(); if (t.startsWith(q)) 0 else if (q in t) 1 else 2 }
        .distinctBy { it.title to it.sub }
        .take(60)
    if (hits.isEmpty()) {
        Text("No settings match “${query.trim()}”.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, modifier = Modifier.padding(8.dp))
        return
    }
    hits.forEach { e ->
        val section = SettingsSection.of(e.page)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(r(16)))
                .background(Palette.Night)
                .border(1.dp, Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(16)))
                .bouncyClickable(pressedScale = 0.98f) {
                    SettingsJump.target = section to e.sub
                    onOpen(section)
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(section.icon, null, tint = Palette.TextDim, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleSmall)
                Text(listOfNotNull(section.title, e.sub).joinToString(SUB_SEP), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1)
                if (e.detail.isNotBlank()) Text(e.detail, style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, maxLines = 2)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextFaint)
        }
    }
}

/** A search result to open: its page, and the submenu path on it (null: the page itself). */
object SettingsJump {
    var target by mutableStateOf<Pair<SettingsSection, String?>?>(null)
}

// ---------------- Section pages ----------------

@Composable
fun SettingsPage(section: SettingsSection, onBack: () -> Unit, onStorage: () -> Unit, onDiagnostics: () -> Unit) {
    // Pages that became submenus (U5, U10): old links open the submenu on its parent page.
    val page = section.parent
    val subState = remember { mutableStateOf(SettingsJump.target?.takeIf { it.first.parent == page }?.second ?: section.asSub) }
    var sub by subState
    // A search result for this page (also when it's already open, as on Windows): go to its submenu.
    val jump = SettingsJump.target
    LaunchedEffect(jump) {
        if (jump != null && jump.first.parent == page) { sub = jump.second; SettingsJump.target = null }
    }
    val original = remember { Settings.current }
    val sState = remember { mutableStateOf(original) }
    var s by sState
    var saved by remember { mutableStateOf(original) }
    // What Undo goes back to: the settings as they were when the page opened.
    var undoBase by remember { mutableStateOf(original) }
    // Free-text fields keep raw text so half-typed values aren't rejected.
    val portState = remember { mutableStateOf(original.listenPort.takeIf { it > 0 }?.toString() ?: "") }
    var port by portState

    fun draft() = s.copy(listenPort = port.toIntOrNull()?.coerceIn(0, 65535) ?: 0)
    // Search sites save themselves as they change (see SiteList), so they never count as unsaved.
    fun isDirty() = draft().copy(searchSites = saved.searchSites) != saved
    val confirmResetState = remember { mutableStateOf(false) }
    var confirmReset by confirmResetState

    // Settings changed elsewhere while this page is open (the self-test turning the verbose log
    // and file details on and back off, a sync from another device): an unedited page follows
    // them, so it never shows — or saves — stale values.
    LaunchedEffect(Unit) {
        Settings.flow.collect { latest ->
            if (latest != saved && !isDirty()) {
                saved = latest; s = latest
                port = latest.listenPort.takeIf { it > 0 }?.toString() ?: ""
            }
        }
    }

    // Keys changed on this page, so Undo puts back only those (not a sync or the self-test's).
    val touched = remember { mutableSetOf<String>() }
    /**
     * Writes [target]'s values over the latest settings, for [only] these keys or else every key
     * where it differs from [from]. Returns the new settings.
     */
    fun write(from: AppSettings, target: AppSettings, only: Set<String>? = null): AppSettings {
        // Only what was changed on this page is written, over the settings as they are now:
        // writing back the whole copy taken when the page opened undid changes made meanwhile
        // (the self-test's file details stayed on after a save here).
        val mine = org.json.JSONObject(target.toJson())
        val changed = only?.toList() ?: org.json.JSONObject(from.toJson()).let { base ->
            mine.keys().asSequence().filter { k -> !base.has(k) || base.get(k).toString() != mine.get(k).toString() }.toList()
        }
        touched += changed
        // Applied to the latest settings under Settings' lock, so a change made meanwhile isn't lost.
        var next = Settings.current
        Settings.update { cur ->
            val now = org.json.JSONObject(cur.toJson())
            for (k in changed) if (mine.has(k)) now.put(k, mine.get(k))
            AppSettings.fromJson(now.toString()).copy(searchSites = cur.searchSites).also { next = it } // sites are saved as they change
        }
        return next
    }
    var edited by remember { mutableStateOf(false) }
    // U1: changes save by themselves; Save became Undo.
    fun save() {
        if (!isDirty()) return
        val next = write(saved, draft())
        saved = next
        s = next
        edited = true
    }
    fun undo() {
        val next = write(saved, undoBase, only = touched.toSet())
        touched.clear()
        Settings.applyTheme(next) // previews go back too
        saved = next
        s = next
        port = next.listenPort.takeIf { it > 0 }?.toString() ?: ""
        edited = false
    }
    // Refreshing every title is slow, so a new OMDb key is acted on when leaving the page.
    var omdbDone by remember { mutableStateOf(original.omdbKey) }
    fun finish() {
        save()
        val key = Settings.current.omdbKey
        if (key.isNotBlank() && key != omdbDone) { omdbDone = key; Library.refreshAll() }
    }
    fun leave(action: () -> Unit) { finish(); action() }
    fun preview(next: AppSettings) { s = next; Settings.applyTheme(next) }
    val draft = SettingsDraft(
        state = sState, port = portState, confirmReset = confirmResetState,
        preview = ::preview, leave = ::leave, onStorage = onStorage, onDiagnostics = onDiagnostics,
        sub = subState,
    )
    // Saves a moment after the last change, so dragging a slider or typing a key isn't
    // written (and applied to the engine) at every step.
    val pending = draft()
    LaunchedEffect(pending) {
        kotlinx.coroutines.delay(600)
        save()
    }
    val canUndo = edited || isDirty()

    BackHandler { sub?.let { sub = subUp(it) } ?: leave(onBack) }
    // Lets the two-pane settings (Windows) save before switching section.
    androidx.compose.runtime.DisposableEffect(Unit) {
        SettingsGuard.leave = { action -> leave(action) }
        onDispose { SettingsGuard.leave = null; finish() }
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
                BackButton { sub?.let { sub = subUp(it) } ?: leave(onBack) }
                Spacer(Modifier.width(12.dp))
                Text(sub?.substringAfterLast(SUB_SEP) ?: page.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1)
            }

            when (page) {
                SettingsSection.APPEARANCE -> AppearanceSettings(draft)
                SettingsSection.PLAYER, SettingsSection.SUBTITLES -> PlayerSettings(draft)
                SettingsSection.STREAMING -> StreamingSettings(draft)
                SettingsSection.NETWORK -> NetworkSettings(draft)
                SettingsSection.TORRENT -> TorrentSettings(draft)
                SettingsSection.TRANSFERS -> TransfersPage()
                SettingsSection.SEEDING -> SeedingSettings(draft)
                SettingsSection.LIBRARY -> LibrarySettings(draft)
                SettingsSection.HISTORY -> WatchHistoryPage() // H2: every sitting, by show and episode
                SettingsSection.STORAGE -> StorageSettings(draft)
                SettingsSection.SYNC -> {} // has its own screen
                SettingsSection.SEARCH -> SearchSettings(draft)
                SettingsSection.ADVANCED -> AdvancedSettings(draft)
            }
            // While the Undo button floats over the bottom, the page scrolls a little further so
            // the last setting can come up clear of it.
            val undoRoom by androidx.compose.animation.core.animateDpAsState(if (canUndo) 88.dp else 0.dp, label = "undoRoom")
            Spacer(Modifier.height(24.dp + undoRoom))
        }
        // Undo appears once something on this page has changed (bottom right).
        androidx.compose.animation.AnimatedVisibility(
            visible = canUndo,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.8f) +
                androidx.compose.animation.slideInVertically { it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().imePadding().padding(20.dp),
        ) {
            GradientButton("Undo") { undo() }
        }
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
                    undoBase = Settings.current
                    touched.clear()
                    edited = false
                    port = ""
                }) { Text("Reset", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

/** The Player page's subtitles submenu (old links to Settings → Subtitles open it). */
internal const val SUB_SUBTITLES = "Subtitles"
internal const val SUB_STREAMING = "Streaming & downloads"
internal const val SUB_SEEDING = "Seeding"
internal const val SUB_SEARCH = "Torrent search"
internal const val SUB_LIBRARY = "Library & artwork"

/** The open settings page's "leave" step (saves what's still waiting to be saved). */
object SettingsGuard {
    var leave: ((() -> Unit) -> Unit)? = null
    fun request(action: () -> Unit) { leave?.invoke(action) ?: action() }
}

package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Settings

import io.github.aeradawn.riptide.Platform

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.material.icons.rounded.Add

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Encryption
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.formatBytes

/**
 * The settings a section page edits (saved a moment after each change), and what the page around
 * it offers ([SettingsPage] owns the state; each section is its own composable).
 */
internal class SettingsDraft(
    val state: MutableState<AppSettings>,
    val port: MutableState<String>,
    val confirmReset: MutableState<Boolean>,
    val preview: (AppSettings) -> Unit,
    val leave: (() -> Unit) -> Unit,
    val onStorage: () -> Unit,
    val onDiagnostics: () -> Unit,
    /** The open submenu's title, or null for the section's own page. */
    val sub: MutableState<String?>,
)

/**
 * One submenu of a section page (U2–U5): a row on the section's page; its settings on a page of
 * their own when opened. Back returns to the section.
 */
@Composable
internal fun Sub(d: SettingsDraft, title: String, summary: String, content: @Composable () -> Unit) {
    // Submenus can hold submenus (Appearance → Library & artwork → Watch history): the open one
    // is a path of titles; each level shows its rows only while nothing below it is open.
    val parent = LocalSubParent.current
    val path = subPath(parent, title)
    val open = d.sub.value
    when {
        open == parent -> NavRow(title, summary) { d.sub.value = path }
        open == path || open?.startsWith(path + SUB_SEP) == true ->
            androidx.compose.runtime.CompositionLocalProvider(LocalSubParent provides path) { content() }
        else -> {}
    }
}

private val LocalSubParent = androidx.compose.runtime.compositionLocalOf<String?> { null }
internal const val SUB_SEP = " › "
internal fun subPath(parent: String?, title: String) = if (parent == null) title else parent + SUB_SEP + title
/** One level up from submenu [path] (null: the section's own page). */
internal fun subUp(path: String): String? = path.substringBeforeLast(SUB_SEP, "").ifEmpty { null }

@Composable
internal fun AppearanceSettings(d: SettingsDraft) {
    var s by d.state
    fun preview(next: AppSettings) = d.preview(next)
    Sub(d, "Theme & colours", "${brightnessLabel(s.brightness)} · ${if (s.barebones) "barebones" else modeLabel(s.themeMode)}") {
        Group("Look") {
            Choice(listOf("LIGHT" to "Light", "DARK" to "Dark", "BLACK" to "Black"), s.brightness) { preview(s.copy(brightness = it)) }
            Hint("Every theme comes in light, dark and black. Black is true black (no glow), so OLED pixels switch off. The app ignores the system's light/dark setting; the player follows it too.")
            Toggle("Barebones", "No animations or effects, and just the plain theme in light, dark or black.", s.barebones) { preview(s.copy(barebones = it)) }
        }
        if (!s.barebones) Group("Theme") {
            ThemePicker(s.themeMode) { mode ->
                // Themes with their own background (Frutiger Aero, Vaporwave…) bring it along;
                // a background that came with the previous theme goes back to the default.
                val own = Presets[mode]?.backdrop?.takeIf { it != Backdrop.AURORA && it != Backdrop.NONE }?.name
                val previousOwn = Presets[s.themeMode]?.backdrop?.name
                val bg = when {
                    own != null -> own
                    s.backgroundStyle == previousOwn -> "AUTO"
                    else -> s.backgroundStyle
                }
                preview(s.copy(themeMode = mode, backgroundStyle = bg))
            }
            Hint("Frutiger Aero brings back glossy glass, sky and bubbles; Vaporwave is neon pink and cyan over a retro grid.")
        }
        Group("Accent colour") {
            val own = !s.barebones && Presets[s.themeMode]?.accent1 != null
            if (own) Hint("${Presets[s.themeMode]?.name} uses its own colours. Pick Classic or Midnight to choose an accent.")
            else {
                AccentPicker(s.accent) { preview(s.copy(accent = it)) }
                if (s.accent == "CUSTOM") {
                    Label("Custom colour")
                    HueSlider(s.customHue) { preview(s.copy(customHue = it)) }
                }
            }
        }
    }
    Sub(d, "Text & shapes", "Font, headings, text size, corners") {
        Group("Text & shapes") {
            Label("Font")
            Choice(listOf("DEFAULT" to "Default", "ROUNDED" to "Sans", "SERIF" to "Serif", "MONO" to "Mono"), s.fontStyle) { preview(s.copy(fontStyle = it)) }
            Label("Headings")
            Choice(listOf("BOLD" to "Bold", "LIGHT" to "Light & airy"), s.headingStyle) { preview(s.copy(headingStyle = it)) }
            Steps("Text size", listOf(0.85f, 0.9f, 1f, 1.1f, 1.2f, 1.3f), s.textScale, { "${(it * 100).toInt()}%" }) { preview(s.copy(textScale = it)) }
            Label("Corners")
            Choice(listOf("0.0" to "Square", "0.5" to "Subtle", "1.0" to "Rounded", "1.5" to "Extra round"), "%.1f".format(java.util.Locale.US, s.cornerScale)) {
                preview(s.copy(cornerScale = it.toFloat()))
            }
        }
    }
    if (!s.barebones) Sub(d, "Motion & effects", if (s.reduceMotion) "Reduced motion" else if (s.auroraGlow) "Animated background" else "Still background") {
        Group("Motion & effects") {
            Toggle("Reduce motion", "Turns off drifting backgrounds, slow zooms and fly-in animations.", s.reduceMotion) { preview(s.copy(reduceMotion = it)) }
            Toggle("Animated background", "Moving backdrop behind the screens, in the theme's colours.", s.auroraGlow) { preview(s.copy(auroraGlow = it)) }
            if (s.auroraGlow) {
                // The theme's own background shows as "Match theme" (and picking it stores AUTO, so
                // it follows the theme when the theme changes).
                val own = Presets[s.themeMode]?.backdrop?.name ?: "AURORA"
                Dropdown(
                    "Background",
                    listOf(
                        "AUTO" to "Match theme", "AURORA" to "Glow", "AERO" to "Aero sky", "VAPOR" to "Retro grid",
                        "BOREALIS" to "Northern lights", "ABYSS" to "Deep sea", "MONSOON" to "Rain", "LAVA" to "Lava lamp",
                        "TROPICAL" to "Tropical island", "GALAXY" to "Galaxy",
                    ),
                    if (s.backgroundStyle == own) "AUTO" else s.backgroundStyle,
                ) { preview(s.copy(backgroundStyle = if (it == own) "AUTO" else it)) }
            }
            if (!Platform.isDesktop) Toggle("App icon follows the theme", "The home-screen icon takes the theme's colours after you leave the app. Some launchers move or remove a home-screen shortcut when it changes.", s.iconFollowsTheme) { s = s.copy(iconFollowsTheme = it) }
            Toggle("Opaque buttons", "Solid backgrounds for buttons, chips and search bars, so busy or bright themes don't show through and clash.", s.opaqueButtons) { preview(s.copy(opaqueButtons = it)) }
            if (s.auroraGlow) {
                Steps("Effect strength", listOf(0.4f, 0.7f, 1f, 1.3f, 1.6f), s.glowLevel, {
                    when (it) { 0.4f -> "Faint"; 0.7f -> "Subtle"; 1f -> "Normal"; 1.3f -> "Strong"; else -> "Bold" }
                }) { preview(s.copy(glowLevel = it)) }
            }
        }
    }
    Sub(d, "Home screen", "Poster size, rows and details") { HomeLookSettings(s) { s = it } }
    Sub(d, "Library pages", "Rating badges, seasons, anime") {
        Group("Library") {
            Toggle("Show rating badges", "IMDb, Rotten Tomatoes and Metacritic on title pages.", s.showRatings) { s = s.copy(showRatings = it) }
            Label("Seasons on show pages")
            Choice(listOf("LIST" to "Season list", "TABS" to "Tabs above episodes"), s.seasonStyle) { s = s.copy(seasonStyle = it) }
            Toggle(
                "Anime in groups of episodes",
                "Long anime is numbered straight through, so its episodes are grouped by number (1–50, 51–100…) instead of by season.",
                s.animeEpisodeGroups,
            ) { s = s.copy(animeEpisodeGroups = it) }
            if (s.animeEpisodeGroups) Steps("Episodes per group", listOf(25, 50, 100, 200), s.animeGroupSize, { "$it" }) { s = s.copy(animeGroupSize = it) }
            Toggle("Show missing and upcoming episodes", "Episodes and seasons none of your torrents have, and ones still to air with their dates, appear greyed out on a show's page, with a button to find torrents for them.", s.showMissingEpisodes) { s = s.copy(showMissingEpisodes = it) }
            Toggle("One Library button", "Shows and movies (and anime, when it's its own category) in a single tab, in sections: swipe sideways between them.", s.combinedLibrary) { s = s.copy(combinedLibrary = it) }
            Toggle("Anime as its own category", "Anime gets its own tab and leaves Shows and Movies. Anime is recognised from AniList when a title is matched.", s.animeCategory) { s = s.copy(animeCategory = it) }
            Toggle("Japanese titles for anime", "In romaji, in italics under the English title on an anime's page.", s.animeJapaneseTitle) { s = s.copy(animeJapaneseTitle = it) }
        }
    }
    // Library & artwork was a page of its own (U10).
    Sub(d, SUB_LIBRARY, SettingsSection.LIBRARY.summary(s)) { LibrarySettings(d) }
}

@Composable
internal fun LibrarySettings(d: SettingsDraft) {
    var s by d.state
    fun openUrl(url: String) = Platform.openUrl(url)
    Group("Duplicates") {
        Hint("When several torrents have the same episode, the library shows one copy. Removing duplicates keeps season packs and the copies you've watched.")
        Toggle("Remove duplicates automatically", "When a torrent you add has episodes the library already has.", s.autoRemoveDuplicates) { s = s.copy(autoRemoveDuplicates = it) }
        val dupeScope = rememberCoroutineScope()
        var plan by remember { mutableStateOf<io.github.aeradawn.riptide.Duplicates.Plan?>(null) }
        var done by remember { mutableStateOf<String?>(null) }
        val p = plan
        if (p == null) {
            GhostButton("Find duplicates in the library") { done = null; dupeScope.launch { plan = io.github.aeradawn.riptide.Duplicates.plan(null) } }
            done?.let { Hint(it) }
        } else if (p.isEmpty) {
            Hint("No duplicates found.")
            LinkText("OK") { plan = null }
        } else {
            Text(io.github.aeradawn.riptide.Duplicates.describe(p), style = MaterialTheme.typography.bodyMedium)
            p.torrents.take(8).forEach { (_, name) -> Text("• $name", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton("Cancel", modifier = Modifier.weight(1f)) { plan = null }
                GhostButton("Remove duplicates", modifier = Modifier.weight(1f)) {
                    plan = null
                    dupeScope.launch { io.github.aeradawn.riptide.Duplicates.apply(p); done = "Done: ${io.github.aeradawn.riptide.Duplicates.describe(p).replace(" will be ", " ")}" }
                }
            }
        }
    }
    Group("Artwork & details") {
        Hint("Posters, summaries, episodes, IMDb ratings and trailers work automatically, with nothing to set up.")
        Toggle("Identify new torrents automatically", "Uses the torrent and file names.", s.autoMatch) { s = s.copy(autoMatch = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Identify unmatched", modifier = Modifier.weight(1f)) { Library.matchAllPending() }
            GhostButton("Refresh all", modifier = Modifier.weight(1f)) { Library.refreshAll() }
        }
    }
    Group("Rotten Tomatoes & Metacritic") {
        KeyField("OMDb key (optional)", s.omdbKey) { s = s.copy(omdbKey = it) }
        LinkText("Get a free OMDb key: just an email address") { openUrl("https://www.omdbapi.com/apikey.aspx") }
    }
}

@Composable
internal fun StorageSettings(d: SettingsDraft) {
    var s by d.state
    fun leave(action: () -> Unit) = d.leave(action)
    val onStorage = d.onStorage
    Group("Your downloads") {
        Toggle(
            "Keep downloads",
            "Episodes, seasons and films you download (Download buttons) don't count towards the storage limit, and are never deleted to make room or after seeding.",
            s.keepDownloads,
        ) { s = s.copy(keepDownloads = it) }
    }
    Group("Download size limit") {
        Steps("Limit", listOf(0, 2, 5, 10, 20, 30, 50, 75, 100, 200, 500), s.storageLimitGb, { if (it == 0) "No limit" else "$it GB" }) { s = s.copy(storageLimitGb = it) }
        Hint("When full, the least recently watched videos are deleted (with Keep downloads on, only what you streamed; your downloads stay). They stay in your library and download again when played.")
    }
    Group("Pure stream mode") {
        Toggle(
            "Pure stream mode",
            "Nothing is kept: what you watch is deleted when the player closes, and nothing is shared afterwards. Your downloads (Download buttons) still stay. Preparing ahead is off.",
            s.pureStream,
        ) { s = s.copy(pureStream = it) }
        if (s.pureStream) Hint(
            "Private trackers: leaving without seeding counts as hit-and-run and can get your account warned or banned." +
                if (s.seedPrivateForever) " Private torrents are kept and seeded (Seeding → Seed private torrents forever)." else " Turn on Seeding → Seed private torrents forever to keep seeding those.",
        )
    }
    Group("Downloads") {
        // Walking the downloads folder can take a while: off the UI thread.
        val used by androidx.compose.runtime.produceState(0L) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { TorrentEngine.diskUsage().values.sum() } }
        Hint("Currently using ${formatBytes(used)}.")
        // Settings → Streaming → Prepare episodes ahead.
        val preparedUsage by androidx.compose.runtime.produceState(0 to 0L) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.aeradawn.riptide.PrepareAhead.usage() } }
        val (prepared, preparedBytes) = preparedUsage
        if (prepared > 0 || s.prepareAhead != "OFF") Hint(
            "Prepared episodes: $prepared, using ${formatBytes(preparedBytes)} (included above)" +
                if (s.prepareAhead == "OFF") ". Preparing is off; these go as the cache is cleaned up." else "."
        )
        NavRow("Manage downloads", "See what's using space and delete downloads") { leave(onStorage) }
    }
}

@Composable
internal fun AdvancedSettings(d: SettingsDraft) {
    var s by d.state
    var confirmReset by d.confirmReset
    fun leave(action: () -> Unit) = d.leave(action)
    val onDiagnostics = d.onDiagnostics
    Group("Troubleshooting") {
        Toggle("Show diagnostics", "Adds a diagnostics button to the library.", s.showDiagnostics) { s = s.copy(showDiagnostics = it) }
        Toggle("Verbose log", "Logs everything for debugging: every torrent event, every read the player makes and the player's own messages, also saved to a log file (Diagnostics → Log file). Slower and uses some storage; turn it off when you're done. Applies to videos opened after the change.", s.verboseLog) { s = s.copy(verboseLog = it) }
        NavRow("Open diagnostics", "Live log of what the torrent engine is doing") { leave(onDiagnostics) }
    }
    io.github.aeradawn.riptide.selftest.SelfTestSettings()
    Group("Setup") {
        NavRow("Run first-time setup again", "Google Drive sync, torrent sites${if (Platform.isDesktop) "" else " and permissions"}") {
            leave { Settings.update(Settings.current.copy(setupDone = false)) }
        }
    }
    Group("Reset") {
        GhostButton("Reset all settings to defaults", modifier = Modifier.fillMaxWidth()) { confirmReset = true }
        Hint("Your library, downloads and OMDb key are kept.")
    }
    Group("Updates") { UpdateSettings(s.autoUpdate) { s = s.copy(autoUpdate = it) } }
    Group("About & licences") { LicensesInfo() }
}

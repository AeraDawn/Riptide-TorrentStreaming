package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.layout
import androidx.compose.material.icons.rounded.Close

import androidx.compose.material.icons.rounded.Login

import androidx.compose.material.icons.rounded.Public

import androidx.compose.material.icons.rounded.Settings

import androidx.compose.material.icons.rounded.Search

import androidx.compose.material.icons.rounded.Add

import androidx.compose.runtime.LaunchedEffect

import kotlinx.coroutines.launch

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Nightlight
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Encryption
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.formatBytes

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
        STREAMING -> "${s.readaheadMb} MB read-ahead · ${limitLabel(s.downloadLimitKBps)} down${if (s.wifiOnly) " · Wi-Fi only" else ""}"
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

private fun modeLabel(m: String) = Presets[m]?.name ?: "Classic"
private fun brightnessLabel(b: String) = when (b) { "LIGHT" -> "Light"; "BLACK" -> "Black"; else -> "Dark" }
private fun speedLabel(v: Float) = if (v == 1f) "normal speed" else "${v}×"
private fun limitLabel(kbps: Int) = when {
    kbps == 0 -> "unlimited"
    kbps >= 1024 -> "${kbps / 1024} MB/s"
    else -> "$kbps KB/s"
}

// ---------------- Main menu ----------------

@Composable
fun SettingsHome(onBack: (() -> Unit)?, onOpen: (SettingsSection) -> Unit, bottomInset: androidx.compose.ui.unit.Dp = 0.dp) {
    val s by Settings.flow.collectAsState()
    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.fillMaxWidth().height(280.dp), intensity = 0.6f)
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
                        .background(Palette.Night)
                        .border(1.dp, Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(20)))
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
    val context = LocalContext.current
    val original = remember { Settings.current }
    var s by remember { mutableStateOf(original) }
    var saved by remember { mutableStateOf(original) }
    // Free-text fields keep raw text so half-typed values aren't rejected.
    var port by remember { mutableStateOf(original.listenPort.takeIf { it > 0 }?.toString() ?: "") }

    fun draft() = s.copy(listenPort = port.toIntOrNull()?.coerceIn(0, 65535) ?: 0)
    val dirty = draft() != saved
    var pendingExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    fun save() {
        val next = draft()
        Settings.update(next)
        if (next.omdbKey.isNotBlank() && next.omdbKey != saved.omdbKey) Library.refreshAll()
        saved = next
    }
    fun discard() = Settings.applyTheme(saved) // undo live previews
    fun leave(action: () -> Unit) { if (dirty) pendingExit = action else action() }
    fun preview(next: AppSettings) { s = next; Settings.applyTheme(next) }
    fun openUrl(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    BackHandler { leave(onBack) }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.fillMaxWidth().height(240.dp), intensity = 0.5f)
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
                GradientButton("Save", enabled = dirty) { save(); onBack() }
            }

            when (section) {
                SettingsSection.APPEARANCE -> {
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
                    if (!s.barebones) Group("Motion & effects") {
                        Toggle("Reduce motion", "Turns off drifting backgrounds, slow zooms and fly-in animations.", s.reduceMotion) { preview(s.copy(reduceMotion = it)) }
                        Toggle("Animated background", "Moving backdrop behind the screens, in the theme's colours.", s.auroraGlow) { preview(s.copy(auroraGlow = it)) }
                        if (s.auroraGlow) {
                            Label("Background")
                            Choice(
                                listOf(
                                    "AUTO" to "Match theme", "AURORA" to "Glow", "AERO" to "Aero sky", "VAPOR" to "Retro grid",
                                    "BOREALIS" to "Northern lights", "ABYSS" to "Deep sea", "MONSOON" to "Rain", "LAVA" to "Lava lamp",
                                ),
                                s.backgroundStyle,
                            ) { preview(s.copy(backgroundStyle = it)) }
                        }
                        Toggle("App icon follows the theme", "The home-screen icon takes the theme's colours after you leave the app. Some launchers move or remove a home-screen shortcut when it changes.", s.iconFollowsTheme) { s = s.copy(iconFollowsTheme = it) }
                        Toggle("Opaque buttons", "Solid backgrounds for buttons, chips and search bars, so busy or bright themes don't show through and clash.", s.opaqueButtons) { preview(s.copy(opaqueButtons = it)) }
                        if (s.auroraGlow) {
                            Steps("Effect strength", listOf(0.4f, 0.7f, 1f, 1.3f, 1.6f), s.glowLevel, {
                                when (it) { 0.4f -> "Faint"; 0.7f -> "Subtle"; 1f -> "Normal"; 1.3f -> "Strong"; else -> "Bold" }
                            }) { preview(s.copy(glowLevel = it)) }
                        }
                    }
                    Group("Library") {
                        Label("Poster size")
                        Choice(listOf("SMALL" to "Small", "MEDIUM" to "Medium", "LARGE" to "Large"), s.gridSize) { s = s.copy(gridSize = it) }
                        Toggle("Continue watching row", "Shows what you were in the middle of at the top.", s.showContinueWatching) { s = s.copy(showContinueWatching = it) }
                        Toggle("Show rating badges", "IMDb, Rotten Tomatoes and Metacritic on title pages.", s.showRatings) { s = s.copy(showRatings = it) }
                        Label("Seasons on show pages")
                        Choice(listOf("LIST" to "Season list", "TABS" to "Tabs above episodes"), s.seasonStyle) { s = s.copy(seasonStyle = it) }
                    }
                }

                SettingsSection.PLAYER -> {
                    Group("Playback") {
                        Toggle("Resume where you left off", "Otherwise videos always start from the beginning.", s.resumeMode != "NEVER") {
                            s = s.copy(resumeMode = if (it) "ALWAYS" else "NEVER")
                        }
                        Toggle("Pause other audio", "Music and podcast apps pause when a video starts.", s.pauseOtherAudio) { s = s.copy(pauseOtherAudio = it) }
                        Toggle("Play next episode automatically", null, s.autoPlayNext) { s = s.copy(autoPlayNext = it) }
                        if (s.autoPlayNext) {
                            Toggle(
                                "Count down at the end credits",
                                "Shows “Playing next episode in 5” as soon as the credits start (times from TheIntroDB, when known), on the phone and when casting.",
                                s.upNextAtCredits,
                            ) { s = s.copy(upNextAtCredits = it) }
                            Steps("Countdown before next episode", listOf(3, 5, 8, 10, 15), s.upNextSeconds, { "${it}s" }) { s = s.copy(upNextSeconds = it) }
                        }
                        Steps("Default speed", listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), s.defaultSpeed, { if (it == 1f) "Normal" else "${it}×" }) { s = s.copy(defaultSpeed = it) }
                        Label("Default picture")
                        Choice(listOf("FIT" to "Fit", "ZOOM" to "Zoom to fill", "STRETCH" to "Stretch"), s.defaultResize) { s = s.copy(defaultResize = it) }
                        Label("Screen rotation")
                        Choice(listOf("LANDSCAPE" to "Landscape", "AUTO" to "Auto-rotate", "DEVICE" to "Follow phone"), s.orientation) { s = s.copy(orientation = it) }
                    }
                    Group("Controls & gestures") {
                        Label("Skip buttons and double-tap jump")
                        Choice(listOf("5" to "5 s", "10" to "10 s", "30" to "30 s"), s.skipSeconds.toString()) { s = s.copy(skipSeconds = it.toInt()) }
                        Toggle("Double-tap to skip", "Double-tap the left or right side of the video.", s.doubleTapSeek) { s = s.copy(doubleTapSeek = it) }
                        Toggle("Swipe for brightness", "Swipe up and down on the left side.", s.gestureBrightness) { s = s.copy(gestureBrightness = it) }
                        Toggle("Swipe for volume", "Swipe up and down on the right side.", s.gestureVolume) { s = s.copy(gestureVolume = it) }
                        Steps("Hide controls after", listOf(2, 3, 4, 6, 8, 12), s.controlsTimeoutSec, { "${it}s" }) { s = s.copy(controlsTimeoutSec = it) }
                        Toggle("Show download speed & peers", "The torrent info under the play button.", s.showPlayerStats) { s = s.copy(showPlayerStats = it) }
                        Label("Seek bar")
                        Choice(
                            listOf("CLASSIC" to "Classic", "WAVE" to "Wave", "SHIMMER" to "Shimmer", "NEON" to "Neon", "DOTS" to "Dots"),
                            s.seekBarStyle,
                        ) { s = s.copy(seekBarStyle = it) }
                        SeekBarPreview(s.seekBarStyle)
                    }
                    Group("Casting") {
                        Label("Convert for the TV")
                        Choice(listOf("AUTO" to "When needed", "ALWAYS" to "Always", "NEVER" to "Never"), s.castConvert) { s = s.copy(castConvert = it) }
                        Hint("Apple TVs and most Chromecasts can't play MKV, x265 or DTS. Converting re-encodes the video on your phone as it plays, so any file works, with a few seconds' delay.")
                        Steps("Dim screen while casting", listOf(0, 10, 15, 30, 60, 120, 300), s.castDimSeconds, { if (it == 0) "Never" else if (it >= 60) "${it / 60} min" else "${it}s" }) { s = s.copy(castDimSeconds = it) }
                        Hint("After this long without a touch, the phone fades to a black screen that saves battery. Tap to wake it.")
                        Label("Converted quality")
                        Choice(listOf("1080" to "1080p", "720" to "720p (cooler phone)"), s.castQuality) { s = s.copy(castQuality = it) }
                        Steps("Converted audio timing", listOf(-600, -400, -250, -150, -75, 0, 75, 150, 250, 400, 600), s.castAudioOffsetMs,
                            { when { it == 0 -> "In sync"; it < 0 -> "${-it} ms earlier"; else -> "$it ms later" } }) { s = s.copy(castAudioOffsetMs = it) }
                        Hint("If the TV's sound lags the picture (common with soundbars), move it earlier. Takes effect on the next cast.")
                    }
                    Group("Performance") {
                        Steps("Video buffer", listOf(15, 30, 60, 120, 300), s.bufferSeconds, { if (it >= 60) "${it / 60} min" else "${it}s" }) { s = s.copy(bufferSeconds = it) }
                        Hint("How far ahead the player tries to load. More smooths out slow torrents but uses more memory.")
                        Toggle("Always decode audio with FFmpeg", "Try this if a file's audio is silent or crackles.", s.preferFfmpegAudio) { s = s.copy(preferFfmpegAudio = it) }
                    }
                }

                SettingsSection.SUBTITLES -> {
                    Group("Subtitles") {
                        Toggle("Turn subtitles on by default", "Picks your language when the video has it.", s.subtitlesOn) { s = s.copy(subtitlesOn = it) }
                        Label("Subtitle language")
                        LanguagePicker(s.subtitleLanguage) { s = s.copy(subtitleLanguage = it) }
                        Steps("Text size", listOf(0.75f, 0.9f, 1f, 1.2f, 1.4f, 1.7f), s.subtitleScale, { "${(it * 100).toInt()}%" }) { s = s.copy(subtitleScale = it) }
                        SubtitlePreview(s)
                    }
                    Group("Subtitle colours") {
                        Label("Text colour")
                        ColorPicker(s.subtitleColor) { s = s.copy(subtitleColor = it) }
                        Label("Edge")
                        Choice(listOf("OUTLINE" to "Outline", "SHADOW" to "Drop shadow", "RAISED" to "Raised", "DEPRESSED" to "Depressed", "NONE" to "None"), s.subtitleEdge) { s = s.copy(subtitleEdge = it) }
                        if (s.subtitleEdge != "NONE") {
                            Label("Edge colour")
                            ColorPicker(s.subtitleEdgeColor) { s = s.copy(subtitleEdgeColor = it) }
                        }
                        Toggle("Box behind text", "Easier to read over bright scenes.", s.subtitleBackground) { s = s.copy(subtitleBackground = it) }
                        if (s.subtitleBackground) {
                            Label("Box colour")
                            ColorPicker(s.subtitleBackgroundColor) { s = s.copy(subtitleBackgroundColor = it) }
                            Steps("Box opacity", listOf(0.25f, 0.4f, 0.5f, 0.63f, 0.75f, 0.9f, 1f), s.subtitleBackgroundOpacity, { "${(it * 100).toInt()}%" }) { s = s.copy(subtitleBackgroundOpacity = it) }
                        }
                        SubtitlePreview(s)
                        LinkText("Reset to white") {
                            s = s.copy(subtitleColor = "#FFFFFF", subtitleEdge = "OUTLINE", subtitleEdgeColor = "#000000", subtitleBackground = false, subtitleBackgroundColor = "#000000", subtitleBackgroundOpacity = 0.63f)
                        }
                    }
                    Group("Find subtitles online") {
                        Toggle(
                            "Find subtitles automatically",
                            "When subtitles are on and a video has none in your language (or only forced ones), the best match is downloaded and shown.",
                            s.autoSubtitles,
                        ) { s = s.copy(autoSubtitles = it) }
                        Hint("Searches Podnapisi, which needs no account. Adding a free OpenSubtitles API key adds the biggest library, and matches by the file itself, so the timing fits your exact release.")
                        KeyField("OpenSubtitles API key (optional)", s.openSubtitlesKey) { s = s.copy(openSubtitlesKey = it) }
                        Field("OpenSubtitles username (optional)", s.openSubtitlesUser) { s = s.copy(openSubtitlesUser = it.trim()) }
                        KeyField("OpenSubtitles password", s.openSubtitlesPassword) { s = s.copy(openSubtitlesPassword = it) }
                        Hint("Get a key: sign up free at opensubtitles.com, open opensubtitles.com/consumers, create a consumer (any name, e.g. \"Riptide\") and copy its API key. Without a login OpenSubtitles allows only a handful of downloads a day; logging in raises that.")
                    }
                    Group("Audio") {
                        Label("Preferred audio language")
                        LanguagePicker(s.audioLanguage) { s = s.copy(audioLanguage = it) }
                        Hint("Used when a video has several audio tracks, e.g. original and dubbed.")
                    }
                }

                SettingsSection.STREAMING -> {
                    Group("Streaming") {
                        Steps("Read-ahead", listOf(4, 8, 16, 32, 64, 128), s.readaheadMb, { "$it MB" }) { s = s.copy(readaheadMb = it) }
                        Hint("How much of the video ahead of you is fetched urgently. Raise it if playback stutters on fast connections.")
                        Toggle("Download in order", "Fetches the video from start to end, best for streaming.", s.sequential) { s = s.copy(sequential = it) }
                        Toggle("Fetch the start and end first", "Most video files keep their index there, so playback starts faster.", s.prioritizeEdges) { s = s.copy(prioritizeEdges = it) }
                        Toggle("Wi-Fi only", "Pauses downloading and seeding on mobile data.", s.wifiOnly) { s = s.copy(wifiOnly = it) }
                    }
                    Group("Speed limits") {
                        val rates = listOf(0, 128, 256, 512, 1024, 2048, 5120, 10240, 20480)
                        Steps("Download limit", rates, s.downloadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(downloadLimitKBps = it) }
                        Steps("Upload limit", rates, s.uploadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(uploadLimitKBps = it) }
                    }
                    Group("Connections") {
                        Steps("Total connections", listOf(50, 100, 200, 300, 500, 800), s.maxConnections, { "$it" }) { s = s.copy(maxConnections = it) }
                        Steps("Per torrent", listOf(20, 40, 80, 150, 300, 0), s.maxConnectionsPerTorrent, { if (it == 0) "Unlimited" else "$it" }) { s = s.copy(maxConnectionsPerTorrent = it) }
                        Hint("Fewer connections can help on slow phones or routers.")
                    }
                }

                SettingsSection.NETWORK -> {
                    Group("Private trackers") {
                        Hint("Private torrents never use DHT, peer exchange or local discovery, and no extra trackers are added.")
                        Toggle("Private-only mode", "Turn DHT and local discovery off for everything.", s.privateOnlyMode) { s = s.copy(privateOnlyMode = it) }
                        Field("Treat these tracker hosts as private", s.privateTrackerHosts, "tracker.example.org, example.net") { s = s.copy(privateTrackerHosts = it) }
                        Hint("Client identity: ${TorrentEngine.clientIdentity}. Many private trackers only allow approved clients, so check your tracker's rules.")
                    }
                    Group("Finding peers") {
                        Toggle("DHT", "Find peers without a tracker (public torrents).", s.enableDht && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableDht = it) }
                        Toggle("Local peer discovery", "Find peers on your Wi-Fi network.", s.enableLsd && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableLsd = it) }
                        Toggle("Announce to every tracker", "Contact all of a torrent's trackers instead of the first that works.", s.announceAllTrackers) { s = s.copy(announceAllTrackers = it) }
                    }
                    Group("Connectivity") {
                        Toggle("UPnP / NAT-PMP", "Ask your router to open the port so peers can reach you.", s.enableUpnp) { s = s.copy(enableUpnp = it) }
                        Toggle("µTP", "A congestion-friendly protocol; turn off if your network handles it badly.", s.enableUtp) { s = s.copy(enableUtp = it) }
                        Field("Listen port", port, "Automatic", KeyboardType.Number) { port = it.filter(Char::isDigit).take(5) }
                        Label("Encryption")
                        Choice(Encryption.entries.map { it.name to it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, s.encryption.name) {
                            s = s.copy(encryption = Encryption.valueOf(it))
                        }
                        Hint("\"Require\" only connects to encrypted peers, which can mean fewer peers.")
                    }
                }

                SettingsSection.TRANSFERS -> TransfersPage()
                SettingsSection.SEEDING -> {
                    Group("After you watch") {
                        Toggle("Keep seeding", "Finishes the download and keeps uploading in the background. Avoids hit-and-run warnings on private trackers.", s.keepSeeding) { s = s.copy(keepSeeding = it) }
                        Toggle(
                            "Seed everything cached",
                            "Keeps sharing every video still on this device from streaming, in the background, with no end. Only what's already downloaded is shared: nothing more is fetched. Uses upload bandwidth and battery.",
                            s.passiveSeeding,
                        ) { s = s.copy(passiveSeeding = it) }
                        if (s.keepSeeding) {
                            Steps("Stop at ratio", listOf(0f, 0.5f, 1f, 1.5f, 2f, 3f, 5f), s.seedRatio, { if (it == 0f) "Never" else "$it" }) { s = s.copy(seedRatio = it) }
                            Steps("…or after seeding for", listOf(0, 1, 6, 12, 24, 48, 72, 168), s.seedHours, {
                                when { it == 0 -> "No limit"; it >= 24 -> "${it / 24} day${if (it >= 48) "s" else ""}"; else -> "${it}h" }
                            }) { s = s.copy(seedHours = it) }
                            Hint("Seeding stops when either target is reached. Private trackers usually ask for a ratio of 1 or a few days.")
                            Toggle("Delete the download afterwards", "Frees space once seeding is done. It stays in your library.", s.deleteAfterSeeding) { s = s.copy(deleteAfterSeeding = it) }
                        }
                    }
                }

                SettingsSection.LIBRARY -> {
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

                SettingsSection.STORAGE -> {
                    Group("Your downloads") {
                        Toggle(
                            "Keep downloads",
                            "Episodes, seasons and films you download (Download buttons) don't count towards the storage limit, and are never deleted to make room or after seeding.",
                            s.keepDownloads,
                        ) { s = s.copy(keepDownloads = it) }
                    }
                    Group("Download size limit") {
                        Steps("Limit", listOf(0, 2, 5, 10, 20, 30, 50, 75, 100, 200, 500), s.storageLimitGb, { if (it == 0) "No limit" else "$it GB" }) { s = s.copy(storageLimitGb = it) }
                        Hint("When full, the least recently watched downloads are deleted. They stay in your library and download again when played.")
                    }
                    Group("Downloads") {
                        val used = remember { TorrentEngine.diskUsage().values.sum() }
                        Hint("Currently using ${formatBytes(used)}.")
                        NavRow("Manage downloads", "See what's using space and delete downloads") { leave(onStorage) }
                    }
                }

                SettingsSection.SYNC -> {} // has its own screen
                SettingsSection.SEARCH -> {
                    Group("Sites") {
                        Hint(
                            "The app searches these sites itself, all at once. Add any site with an RSS feed (most trackers have one, " +
                                "private ones included) or a search page with magnet links."
                        )
                        SiteList(s) { s = it }
                    }
                    Group("Jackett / Prowlarr (optional)") {
                        Hint("Not needed. If you already run one of these, its sites are searched too.")
                        Choice(listOf("JACKETT" to "Jackett", "PROWLARR" to "Prowlarr"), s.searchBackend) { s = s.copy(searchBackend = it) }
                        androidx.compose.material3.OutlinedTextField(
                            value = s.searchUrl,
                            onValueChange = { s = s.copy(searchUrl = it.trim()) },
                            label = { Text("Address (leave empty to skip)") },
                            placeholder = { Text(if (s.searchBackend == "PROWLARR") "http://192.168.1.10:9696" else "http://192.168.1.10:9117") },
                            singleLine = true,
                            shape = RoundedCornerShape(r(14)),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (s.searchUrl.isNotBlank()) {
                            KeyField("API key", s.searchApiKey) { s = s.copy(searchApiKey = it) }
                            SearchSites(s) { s = it }
                        }
                    }
                    Group("Results") {
                        Toggle("Movies and TV only", "Skip music, games, software and so on.", s.searchVideoOnly) { s = s.copy(searchVideoOnly = it) }
                        Steps("Minimum seeders", listOf(0, 1, 3, 5, 10, 25), s.searchMinSeeders, { if (it == 0) "Any" else "$it+" }) { s = s.copy(searchMinSeeders = it) }
                    }
                }
                SettingsSection.ADVANCED -> {
                    Group("Troubleshooting") {
                        Toggle("Show diagnostics", "Adds a diagnostics button to the library.", s.showDiagnostics) { s = s.copy(showDiagnostics = it) }
                        Toggle("Verbose log", "Logs everything for debugging: every torrent event, every read the player makes and the player's own messages, also saved to a log file (Diagnostics → Log file). Slower and uses some storage; turn it off when you're done. Applies to videos opened after saving.", s.verboseLog) { s = s.copy(verboseLog = it) }
                        NavRow("Open diagnostics", "Live log of what the torrent engine is doing") { leave(onDiagnostics) }
                    }
                    Group("Reset") {
                        GhostButton("Reset all settings to defaults", modifier = Modifier.fillMaxWidth()) { confirmReset = true }
                        Hint("Your library, downloads and OMDb key are kept.")
                    }
                    Group("Updates") { UpdateSettings(s.autoUpdate) { s = s.copy(autoUpdate = it) } }
                    Group("About & licences") { LicensesInfo() }
                }
            }
            Spacer(Modifier.height(24.dp))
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

// ---------------- Building blocks ----------------

@Composable
internal fun Group(title: String, content: @Composable () -> Unit) {
    Panel(Modifier.entrance(0)) {
        SectionCaption(title)
        content()
    }
}

@Composable
internal fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.tuck(6.dp))

@Composable
internal fun Label(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.tuck(4.dp))

/**
 * Items in a group are spaced evenly; a hint or a label belongs to the control next to it, so
 * this pulls it [by] closer to the item above without leaving a gap below.
 */
internal fun Modifier.tuck(by: androidx.compose.ui.unit.Dp) = this.then(
    Modifier.layout { m, c ->
        val p = m.measure(c)
        val dy = by.roundToPx()
        layout(p.width, (p.height - dy).coerceAtLeast(0)) { p.place(0, -dy) }
    }
)

@Composable
internal fun LinkText(text: String, onClick: () -> Unit) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = Palette.Sky, modifier = Modifier.bouncyClickable(onClick = onClick))

@Composable
internal fun Toggle(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // Same height whether or not there's a subtitle; the switch's extra touch padding is dropped
    // (the whole row is tappable instead) so rows line up with the other controls.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).bouncyClickable(pressedScale = 0.99f, enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Palette.Text else Palette.TextFaint)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
        }
        Spacer(Modifier.width(12.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified) {
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Palette.Coral,
                uncheckedThumbColor = Palette.TextFaint,
                uncheckedTrackColor = Palette.Haze,
                uncheckedBorderColor = Palette.Haze,
            ),
        )
        }
    }
}

/** A row of chips; one is selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(
    options: List<Pair<String, String>>,
    selected: String,
    icons: Map<String, ImageVector> = emptyMap(),
    onSelect: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) -> Chip(label, selected = key == selected, icon = icons[key]) { onSelect(key) } }
    }
}

/** A slider over fixed steps with the current value shown on the right. */
@Composable
private fun <T> Steps(title: String, values: List<T>, current: T, label: (T) -> String, onChange: (T) -> Unit) {
    val index = values.indexOf(current).takeIf { it >= 0 } ?: 0
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(label(values[index]), style = MaterialTheme.typography.titleSmall, color = Palette.Coral)
        }
        Slider(
            modifier = Modifier.height(32.dp),
            value = index.toFloat(),
            onValueChange = { onChange(values[it.toInt().coerceIn(0, values.lastIndex)]) },
            valueRange = 0f..values.lastIndex.toFloat(),
            steps = (values.size - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = Palette.Coral,
                activeTrackColor = Palette.Coral,
                inactiveTrackColor = Palette.Haze,
                activeTickColor = Color.White.copy(alpha = 0.5f),
                inactiveTickColor = Palette.TextFaint.copy(alpha = 0.5f),
            ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentPicker(selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccentChoices.forEach { (key, c1, c2) ->
            val scale by animateFloatAsState(if (key == selected) 1.12f else 1f, spring(dampingRatio = 0.45f), label = "acc")
            Box(
                Modifier
                    .size(44.dp)
                    .bouncyClickable { onSelect(key) }
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(c1, c2)))
                    .border(if (key == selected) 3.dp else 0.dp, Palette.Text, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (key == selected) Icon(Icons.Rounded.Check, key, tint = Color.White, modifier = Modifier.size((20 * scale).dp))
            }
        }
    }
}

private val commonLanguages = listOf(
    "" to "Any", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
    "it" to "Italian", "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean",
)

@Composable
private fun LanguagePicker(value: String, onChange: (String) -> Unit) {
    var other by remember { mutableStateOf(commonLanguages.none { it.first == value }) }
    Choice(commonLanguages + ("OTHER" to "Other…"), if (other) "OTHER" else value) { key ->
        if (key == "OTHER") {
            other = true
        } else {
            other = false
            onChange(key)
        }
    }
    if (other) Field("Language code", value, "e.g. nl, sv, zh") { onChange(it.trim().lowercase().take(8)) }
}

@Composable
private fun SubtitlePreview(s: AppSettings) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(90.dp)
            .clip(RoundedCornerShape(r(14)))
            .background(Brush.linearGradient(listOf(Color(0xFF2B3A55), Color(0xFF6B4F3A)))),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            "This is how subtitles will look.",
            color = Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleColor).toLong()),
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = MaterialTheme.typography.bodyLarge.fontSize * s.subtitleScale,
                shadow = if (s.subtitleEdge == "NONE") null else androidx.compose.ui.graphics.Shadow(
                    Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleEdgeColor, 0).toLong()),
                    if (s.subtitleEdge == "OUTLINE") Offset.Zero else if (s.subtitleEdge == "DEPRESSED") Offset(-2f, -2f) else Offset(3f, 3f),
                    if (s.subtitleEdge == "OUTLINE") 6f else 3f,
                ),
            ),
            modifier = Modifier
                .padding(10.dp)
                .then(if (s.subtitleBackground) Modifier.background(Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleBackgroundColor, 0).toLong()).copy(alpha = s.subtitleBackgroundOpacity)) else Modifier)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(14)))
            .background(Palette.glass(0.05f))
            .bouncyClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder, color = Palette.TextFaint) },
        singleLine = true,
        shape = RoundedCornerShape(r(14)),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = modifier,
    )
}

@Composable
internal fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(r(14)),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Text(
                if (visible) "Hide" else "Show",
                color = Palette.Sky,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(end = 12.dp).bouncyClickable { visible = !visible },
            )
        },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = Modifier.fillMaxWidth(),
    )
}


/** Grid of theme previews: each card shows the theme's background, a card and its accents. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemePicker(selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Presets.forEach { (key, t) ->
            val on = key == selected
            val a1 = Color(t.accent1 ?: 0xFFFF5C7A)
            val a2 = Color(t.accent2 ?: 0xFF8B5CFF)
            Column(
                Modifier
                    .width(104.dp)
                    .bouncyClickable { onSelect(key) }
                    .clip(RoundedCornerShape(r(14)))
                    .background(Color(t.ink))
                    .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Coral else Color(t.haze), RoundedCornerShape(r(14)))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(r(8))).background(Color(t.night))) {
                    Row(Modifier.align(Alignment.CenterStart).padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(a1))
                        Box(Modifier.size(10.dp).clip(CircleShape).background(a2))
                    }
                }
                Box(Modifier.fillMaxWidth(0.7f).height(5.dp).clip(CircleShape).background(Brush.horizontalGradient(t.brand?.map { Color(it) } ?: listOf(a1, a2))))
                Text(t.name, color = Color(t.text), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/** Pick any colour: common ones as swatches, or any hue, or a typed #RRGGBB. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(value: String, onChange: (String) -> Unit) {
    val current = io.github.aeradawn.riptide.SubtitleColors.rgb(value)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        io.github.aeradawn.riptide.SubtitleColors.presets.forEach { hex ->
            val rgb = io.github.aeradawn.riptide.SubtitleColors.rgb(hex)
            val on = rgb == current
            Box(
                Modifier
                    .size(34.dp)
                    .bouncyClickable { onChange(hex) }
                    .clip(CircleShape)
                    .background(Color(0xFF000000 or rgb.toLong()))
                    .border(if (on) 3.dp else 1.dp, if (on) Palette.Coral else Palette.Haze, CircleShape),
            )
        }
    }
    var hue by remember { mutableStateOf(run { val hsv = FloatArray(3); hsvOf(current, hsv); hsv[0].toInt() }) }
    HueSlider(hue) { h ->
        hue = h
        val c = Color.hsv(h.toFloat(), 0.75f, 1f)
        onChange(io.github.aeradawn.riptide.SubtitleColors.hex(((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()))
    }
    var text by remember(value) { mutableStateOf(io.github.aeradawn.riptide.SubtitleColors.hex(current)) }
    Field("Colour code", text, "#FFFFFF") { t ->
        text = t
        val clean = t.trim().removePrefix("#")
        if (clean.length == 6 && clean.toIntOrNull(16) != null) onChange("#" + clean.uppercase())
    }
}

private fun hsvOf(rgb: Int, out: FloatArray) {
    val r = (rgb shr 16 and 255) / 255f; val g = (rgb shr 8 and 255) / 255f; val b = (rgb and 255) / 255f
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    out[0] = when { d == 0f -> 0f; max == r -> 60 * (((g - b) / d) % 6); max == g -> 60 * ((b - r) / d + 2); else -> 60 * ((r - g) / d + 4) }.let { if (it < 0) it + 360 else it }
    out[1] = if (max == 0f) 0f else d / max
    out[2] = max
}

/** A rainbow bar to pick the custom accent's hue. */
@Composable
private fun HueSlider(hue: Int, onChange: (Int) -> Unit) {
    val colors = remember { (0..12).map { Color.hsv(it * 30f % 360f, 0.7f, 1f) } }
    Box(Modifier.fillMaxWidth().height(34.dp)) {
        Box(Modifier.fillMaxWidth().height(14.dp).align(Alignment.Center).clip(CircleShape).background(Brush.horizontalGradient(colors)))
        androidx.compose.material3.Slider(
            value = hue.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = 0f..359f,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = Color.hsv(hue.toFloat(), 0.7f, 1f),
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}


/** Lists the sites set up in Jackett/Prowlarr (using the unsaved address/key) with on/off switches. */
@Composable
private fun SearchSites(s: AppSettings, onChange: (AppSettings) -> Unit) {
    var sites by remember { mutableStateOf<List<io.github.aeradawn.riptide.search.TorrentSearch.Indexer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun load() {
        loading = true; error = null
        scope.launch {
            val saved = Settings.current
            try {
                // Try the address/key as typed, without saving them yet.
                Settings.preview(s)
                sites = io.github.aeradawn.riptide.search.TorrentSearch.indexers()
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                Settings.preview(saved)
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { if (s.searchUrl.isNotBlank() && s.searchApiKey.isNotBlank()) load() }
    val off = s.searchDisabled.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    GhostButton(if (loading) "Connecting…" else if (sites == null) "Connect & list sites" else "Refresh list", Icons.Rounded.Sync, Modifier.fillMaxWidth()) { load() }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    sites?.let { list ->
        if (list.isEmpty()) Hint("No sites are set up yet. Add some in Jackett/Prowlarr first.")
        list.forEach { site ->
            Toggle(site.name, if (site.private) "Private tracker" else "Public site", site.id !in off) { on ->
                val next = if (on) off - site.id else off + site.id
                onChange(s.copy(searchDisabled = next.joinToString(",")))
            }
        }
    }
}


/** The sites searched directly: on/off switches, edit, delete, add. */
@Composable
private fun SiteList(s: AppSettings, onChange: (AppSettings) -> Unit) {
    val sites = io.github.aeradawn.riptide.search.SiteSearch.sites(s.searchSites)
    var editing by remember { mutableStateOf<io.github.aeradawn.riptide.search.SiteSearch.Site?>(null) }
    fun save(list: List<io.github.aeradawn.riptide.search.SiteSearch.Site>) =
        onChange(s.copy(searchSites = io.github.aeradawn.riptide.search.SiteSearch.encode(list)))
    fun move(index: Int, by: Int) {
        val to = index + by
        if (to !in sites.indices) return
        save(sites.toMutableList().apply { add(to, removeAt(index)) })
    }
    if (sites.size > 1) Hint("Sites are searched in this order: when the same torrent is on several sites, the higher one is used, and it comes first among equals. Use the arrows to reorder.")
    sites.forEachIndexed { index, site ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Cog on the left opens the site's settings (the built-in Internet Archive has none).
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .then(if (site.type != "ARCHIVE") Modifier.background(Palette.glass(0.07f)).bouncyClickable { editing = site } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (site.type == "ARCHIVE") Icons.Rounded.Public else Icons.Rounded.Settings,
                    if (site.type == "ARCHIVE") null else "Edit ${site.name}",
                    tint = if (site.type == "ARCHIVE") Palette.TextFaint else Palette.TextDim,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                Toggle(site.name, when (site.type) {
                    "ARCHIVE" -> "Built in · public-domain films and shows"
                    "RSS" -> "RSS feed"
                    "JSON" -> "Search API"
                    "DETAILS" -> "Search page + detail pages"
                    else -> "Search page with magnet links"
                } + if (site.cookie.isNotBlank()) " · logged in" else "", site.enabled) { on ->
                    save(sites.map { if (it.id == site.id) it.copy(enabled = on) else it })
                }
            }
            if (sites.size > 1) Column(Modifier.padding(start = 6.dp)) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp, "Move ${site.name} up",
                    tint = if (index > 0) Palette.TextDim else Palette.TextFaint.copy(alpha = 0.3f),
                    modifier = Modifier.size(26.dp).clip(CircleShape).bouncyClickable(enabled = index > 0) { move(index, -1) },
                )
                Icon(
                    Icons.Rounded.KeyboardArrowDown, "Move ${site.name} down",
                    tint = if (index < sites.lastIndex) Palette.TextDim else Palette.TextFaint.copy(alpha = 0.3f),
                    modifier = Modifier.size(26.dp).clip(CircleShape).bouncyClickable(enabled = index < sites.lastIndex) { move(index, 1) },
                )
            }
        }
    }
    GhostButton("Add a site", Icons.Rounded.Add, Modifier.fillMaxWidth()) {
        editing = io.github.aeradawn.riptide.search.SiteSearch.Site(java.util.UUID.randomUUID().toString().take(8), "", "RSS", "")
    }
    editing?.let { site ->
        SiteEditor(
            site,
            isNew = sites.none { it.id == site.id },
            onSave = { edited ->
                save(if (sites.any { it.id == edited.id }) sites.map { if (it.id == edited.id) edited else it } else sites + edited)
                editing = null
            },
            onDelete = { save(sites.filter { it.id != site.id }); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun SiteEditor(
    site: io.github.aeradawn.riptide.search.SiteSearch.Site,
    isNew: Boolean,
    onSave: (io.github.aeradawn.riptide.search.SiteSearch.Site) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(site.name) }
    var type by remember { mutableStateOf(site.type) }
    var url by remember { mutableStateOf(site.url) }
    var pattern by remember { mutableStateOf(site.detailPattern) }
    var cookie by remember { mutableStateOf(site.cookie) }
    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral)
    var address by remember { mutableStateOf("") }
    var testWord by remember { mutableStateOf("1080p") }
    var detecting by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }
    var found by remember { mutableStateOf<Int?>(null) }
    var requests by remember { mutableStateOf<List<String>>(emptyList()) }
    var showRequests by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(!isNew) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Sheet,
        title = { Text(if (isNew) "Add a site" else "Edit ${site.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Automatic setup: paste the site's address, the app finds its feed or search.
                Label("Set up automatically")
                KeyField("Cookie (optional, for logged-in sites)", cookie) { cookie = it }
                var loginAt by remember { mutableStateOf<String?>(null) }
                val loginBase = (address.ifBlank { url }).let { a ->
                    runCatching { java.net.URL(if (a.startsWith("http")) a else "https://$a").let { "${it.protocol}://${it.host}/" } }.getOrNull()
                }
                GhostButton("Log in here to get the cookie", Icons.Rounded.Login, Modifier.fillMaxWidth()) {
                    loginAt = loginBase
                }
                if (loginBase == null) Hint("Enter the site address above first.")
                loginAt?.let { start ->
                    LoginBrowser(start, onDone = { c -> if (c.isNotBlank()) cookie = c; loginAt = null }, onCancel = { loginAt = null })
                }
                CookieHelp()
                androidx.compose.material3.OutlinedTextField(address, { address = it.trim() }, label = { Text("Site address") },
                    placeholder = { Text("example.org") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(testWord, { testWord = it }, label = { Text("Test search word") },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                GradientButton(if (detecting) "Looking…" else "Find search & test it", Modifier.fillMaxWidth(), icon = Icons.Rounded.Search,
                    enabled = address.isNotBlank() && testWord.isNotBlank() && !detecting, loading = detecting) {
                    detecting = true; report = emptyList(); found = null
                    scope.launch {
                        val d = io.github.aeradawn.riptide.search.SiteSearch.detect(address, testWord.trim(), cookie)
                        report = d.log
                        requests = d.requests
                        found = d.results
                        d.site?.let { site ->
                            name = site.name; type = site.type; url = site.url; pattern = site.detailPattern
                        }
                        manual = true
                        detecting = false
                    }
                }
                report.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = if (found != null && found!! > 0 && it == report.last()) Palette.Mint else Palette.TextDim) }
                if (requests.isNotEmpty()) {
                    LinkText(if (showRequests) "Hide diagnostics" else "Show diagnostics (${requests.size} requests)") { showRequests = !showRequests }
                    if (showRequests) {
                        val all = (report + "" + requests).joinToString("\n")
                        val copy = copyTextFn()
                        LinkText("Copy diagnostics") { copy(all) }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(r(10))).background(Palette.glass(0.05f)).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            requests.take(120).forEach {
                                Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = Palette.TextDim)
                            }
                        }
                    }
                }
                if (!manual) {
                    LinkText("Or set it up by hand") { manual = true }
                    return@Column
                }
                Label(if (found != null && found!! > 0) "Found: check and save" else "Site details")
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Choice(listOf("RSS" to "RSS feed", "JSON" to "Search API", "PAGE" to "Search page", "DETAILS" to "Page + details"), type) { type = it }
                Hint(
                    when (type) {
                        "RSS" -> "The site's RSS search feed. Put {query} where the search words go. Private trackers usually include your key in the feed address (copy it from the site's RSS page)."
                        "JSON" -> "A search address that answers with JSON (what many modern sites use behind the scenes), with {query} for the words. Titles, sizes, seeders and magnets or info-hashes are picked up automatically."
                        "DETAILS" -> "The search results page, with {query} for the words, plus a pattern that links to each result's page (for example /torrent/\\d+/). The app opens those pages to find the magnet or .torrent."
                        else -> "The search results page, with {query} where the words go. Results need magnet links on that page."
                    }
                )
                androidx.compose.material3.OutlinedTextField(url, { url = it.trim() }, label = { Text("Search address") },
                    placeholder = { Text("https://example.org/search?q={query}") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                if (type == "DETAILS") {
                    androidx.compose.material3.OutlinedTextField(pattern, { pattern = it }, label = { Text("Result link pattern (regex)") },
                        singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                }
                if (!isNew) LinkText("Delete this site") { onDelete() }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = name.isNotBlank() && url.startsWith("http") && "{query}" in url,
                onClick = { onSave(site.copy(name = name.trim(), type = type, url = url, detailPattern = pattern.trim(), cookie = cookie.trim())) },
            ) { Text("Save", color = Palette.Coral) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextDim) } },
    )
}


/** Step-by-step help for copying a site's login cookie (collapsed until asked for). */
@Composable
private fun CookieHelp() {
    var open by remember { mutableStateOf(false) }
    LinkText(if (open) "Hide cookie help" else "How do I get my cookie?") { open = !open }
    if (!open) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(r(14))).background(Palette.glass(0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("A cookie lets the app search a private tracker as you, while you're logged in.", style = MaterialTheme.typography.bodySmall, color = Palette.Text)
        Text("Tip: if the tracker offers an RSS feed with your key in it (many private trackers do), use that instead: no cookie needed, and it doesn't expire.", style = MaterialTheme.typography.bodySmall, color = Palette.Amber)
        Text("On a computer (Chrome, Edge or Firefox):", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        listOf(
            "Log in to the tracker and open its search or browse page.",
            "Press F12 to open the developer tools, then choose the Network tab.",
            "Press F5 to reload the page. Click the first entry in the list (the page itself).",
            "Under Request Headers, find the line called \"cookie\". Right-click its value → Copy value.",
            "Paste it into the Cookie box here. It looks like uid=12345; pass=abc123…",
        ).forEachIndexed { i, t -> Text("${i + 1}. $t", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
        Text("On this phone (easiest):", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        Text(
            "Tap \"Log in here to get the cookie\", log in to the site in the page that opens, then tap \"Use this login\". " +
                "The app copies the cookie for you.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text(
            "Keep it private: anyone with this cookie can use your account. It stops working when you log out of the site or it expires; just copy a fresh one.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint,
        )
    }
}


/**
 * A small in-app browser: log in to a site, then hand its cookies back. Phones' own browsers
 * don't show cookies, so this is the easy way to get one on Android.
 */
@Composable
private fun LoginBrowser(start: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var current by remember { mutableStateOf(start) }
    var loading by remember { mutableStateOf(true) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onCancel,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Palette.Sheet)) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.Rounded.Close, "Cancel", onClick = onCancel)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Log in, then tap Use this login", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(current, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 1)
                }
                GradientButton("Use this login", loading = false) {
                    val cm = android.webkit.CookieManager.getInstance()
                    cm.flush()
                    onDone(cm.getCookie(current) ?: cm.getCookie(start) ?: "")
                }
            }
            if (loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Coral, trackColor = Palette.Haze)
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun onPageStarted(view: android.webkit.WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                loading = true; url?.let { current = it }
                            }
                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                loading = false; url?.let { current = it }
                            }
                        }
                        loadUrl(start)
                    }
                },
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
            )
        }
    }
}

@Composable
private fun copyTextFn(): (String) -> Unit {
    val cb = androidx.compose.ui.platform.LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return { t -> cb.setText(androidx.compose.ui.text.AnnotatedString(t)); android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show() }
}

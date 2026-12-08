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
 * The unsaved settings a section page edits, and what the page around it offers ([SettingsPage]
 * owns the state; each section is its own composable).
 */
internal class SettingsDraft(
    val state: MutableState<AppSettings>,
    val port: MutableState<String>,
    val confirmReset: MutableState<Boolean>,
    val preview: (AppSettings) -> Unit,
    val leave: (() -> Unit) -> Unit,
    val onStorage: () -> Unit,
    val onDiagnostics: () -> Unit,
)

@Composable
internal fun AppearanceSettings(d: SettingsDraft) {
    var s by d.state
    fun preview(next: AppSettings) = d.preview(next)
    fun leave(action: () -> Unit) = d.leave(action)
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
    HomeLookSettings(s) { s = it }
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

@Composable
internal fun PlayerSettings(d: SettingsDraft) {
    var s by d.state
    Group("Playback") {
        Toggle("Resume where you left off", "Otherwise videos always start from the beginning.", s.resumeMode != "NEVER") {
            s = s.copy(resumeMode = if (it) "ALWAYS" else "NEVER")
        }
        Toggle("Pause other audio", "Music and podcast apps pause when a video starts.", s.pauseOtherAudio) { s = s.copy(pauseOtherAudio = it) }
        Toggle("Play next episode automatically", null, s.autoPlayNext) { s = s.copy(autoPlayNext = it) }
        if (s.autoPlayNext) {
            if (!Platform.isDesktop) Toggle(
                "Count down at the end credits",
                "Shows “Playing next episode in 5” as soon as the credits start (times from TheIntroDB, when known), on the phone and when casting.",
                s.upNextAtCredits,
            ) { s = s.copy(upNextAtCredits = it) }
            Steps("Countdown before next episode", listOf(3, 5, 8, 10, 15), s.upNextSeconds, { "${it}s" }) { s = s.copy(upNextSeconds = it) }
        }
        Steps("Default speed", listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), s.defaultSpeed, { if (it == 1f) "Normal" else "${it}×" }) { s = s.copy(defaultSpeed = it) }
        Label("Default picture")
        Choice(listOf("FIT" to "Fit", "ZOOM" to "Zoom to fill", "STRETCH" to "Stretch"), s.defaultResize) { s = s.copy(defaultResize = it) }
        if (Platform.isDesktop) {
            Toggle("Open videos full screen", "Start playback filling the whole screen (F or double-click toggles).", s.orientation == "LANDSCAPE") { s = s.copy(orientation = if (it) "LANDSCAPE" else "AUTO") }
        } else {
            Label("Screen rotation")
            Choice(listOf("LANDSCAPE" to "Landscape", "AUTO" to "Auto-rotate", "DEVICE" to "Follow phone"), s.orientation) { s = s.copy(orientation = it) }
        }
    }
    Group(if (Platform.isDesktop) "Controls & keyboard" else "Controls & gestures") {
        Label(if (Platform.isDesktop) "Skip buttons and ← → keys" else "Skip buttons and double-tap jump")
        Choice(listOf("5" to "5 s", "10" to "10 s", "30" to "30 s"), s.skipSeconds.toString()) { s = s.copy(skipSeconds = it.toInt()) }
        if (Platform.isDesktop) {
            Toggle("Scroll wheel changes volume", "Scroll over the video to turn it up or down.", s.gestureVolume) { s = s.copy(gestureVolume = it) }
            Hint("Space or K: play/pause · ← →: skip · ↑ ↓: volume · F or double-click: full screen · M: mute · C: subtitles · Esc: back")
        } else {
            Toggle("Double-tap to skip", "Double-tap the left or right side of the video.", s.doubleTapSeek) { s = s.copy(doubleTapSeek = it) }
            Toggle("Swipe for brightness", "Swipe up and down on the left side.", s.gestureBrightness) { s = s.copy(gestureBrightness = it) }
            Toggle("Swipe for volume", "Swipe up and down on the right side.", s.gestureVolume) { s = s.copy(gestureVolume = it) }
        }
        Steps("Hide controls after", listOf(2, 3, 4, 6, 8, 12), s.controlsTimeoutSec, { "${it}s" }) { s = s.copy(controlsTimeoutSec = it) }
        Toggle("Show download speed & peers", "The torrent info under the play button.", s.showPlayerStats) { s = s.copy(showPlayerStats = it) }
        Label("Seek bar")
        Choice(
            listOf("CLASSIC" to "Classic", "WAVE" to "Wave", "SHIMMER" to "Shimmer", "NEON" to "Neon", "DOTS" to "Dots"),
            s.seekBarStyle,
        ) { s = s.copy(seekBarStyle = it) }
        SeekBarPreview(s.seekBarStyle)
    }
    PlayerLookSettings(s) { s = it }
    Group("Casting") {
        Label("Convert for the TV")
        Choice(listOf("AUTO" to "When needed", "ALWAYS" to "Always", "NEVER" to "Never"), s.castConvert) { s = s.copy(castConvert = it) }
        Hint("Apple TVs and most Chromecasts can't play MKV, x265 or DTS. Converting re-encodes the video on this ${Platform.deviceName} as it plays, so any file works, with a few seconds' delay.")
        Steps("Dim screen while casting", listOf(0, 10, 15, 30, 60, 120, 300), s.castDimSeconds, { if (it == 0) "Never" else if (it >= 60) "${it / 60} min" else "${it}s" }) { s = s.copy(castDimSeconds = it) }
        Hint("After this long without a touch, the phone fades to a black screen that saves battery. Tap to wake it.")
        Label("Converted quality")
        Choice(listOf("1080" to "1080p", "720" to if (Platform.isDesktop) "720p (lighter on the PC)" else "720p (cooler phone)"), s.castQuality) { s = s.copy(castQuality = it) }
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

@Composable
internal fun SubtitlesSettings(d: SettingsDraft) {
    var s by d.state
    Group("Subtitles") {
        Toggle("Turn subtitles on by default", "Picks your language when the video has it.", s.subtitlesOn) { s = s.copy(subtitlesOn = it) }
        Label("Subtitle language")
        LanguagePicker(s.subtitleLanguage) { s = s.copy(subtitleLanguage = it) }
        Steps("Text size", listOf(0.75f, 0.9f, 1f, 1.2f, 1.4f, 1.7f), s.subtitleScale, { "${(it * 100).toInt()}%" }) { s = s.copy(subtitleScale = it) }
        SubtitlePreview(s)
        if (!Platform.isDesktop) Toggle(
            "Styled ASS subtitles",
            "Anime and fansub subtitles (ASS/SSA) shown as their files style them: their fonts, sizes, colours, positions and signs. The size and colours here are for other subtitles. Off: their text only, in your style.",
            s.styledAss,
        ) { s = s.copy(styledAss = it) }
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
    if (!Platform.isDesktop) Group("Find subtitles online") {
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

@Composable
internal fun StreamingSettings(d: SettingsDraft) {
    var s by d.state
    Group("Streaming") {
        Steps("Read-ahead", listOf(4, 8, 16, 32, 64, 128), s.readaheadMb, { "$it MB" }) { s = s.copy(readaheadMb = it) }
        Hint("How much of the video ahead of you is fetched urgently. Raise it if playback stutters on fast connections.")
        Toggle("Download in order", "Fetches the video from start to end, best for streaming.", s.sequential) { s = s.copy(sequential = it) }
        Toggle("Fetch the start and end first", "Most video files keep their index there, so playback starts faster.", s.prioritizeEdges) { s = s.copy(prioritizeEdges = it) }
        if (!Platform.isDesktop) Toggle("Wi-Fi only", "Pauses downloading and seeding on mobile data.", s.wifiOnly) { s = s.copy(wifiOnly = it) }
    }
    Group("Faster starts and seeks") {
        Toggle(
            "Warm up when a title opens",
            "Opening a show's or film's page connects to the peers of what you'd play next and fetches its first pieces, so pressing play doesn't wait for the swarm to wake up. Downloads up to a few pieces per title opened (a few MB, more for torrents with big pieces).",
            s.warmUp,
        ) { s = s.copy(warmUp = it) }
        Toggle(
            "Play pieces as they arrive",
            "Plays the parts of a piece already downloaded instead of waiting for all of it. Much faster with torrents that use big pieces; a rare bad block from a peer can show as a brief glitch.",
            s.partialPieces,
        ) { s = s.copy(partialPieces = it) }
        Toggle(
            "Ask peers for what's playing",
            "When the player is waiting, asks the fastest peers for exactly the parts it needs next instead of letting them send a piece from its start. Mostly helps starting and seeking in torrents with big pieces.",
            s.blockRequests,
        ) { s = s.copy(blockRequests = it) }
        Toggle(
            "Skip re-checking downloaded files",
            "Remembers what's already downloaded, so torrents you've watched from start straight away after the app restarts instead of checking every piece on disk first.",
            s.resumeData,
        ) { s = s.copy(resumeData = it) }
        Toggle(
            "Keep magnet peers",
            "The peers found while reading a magnet link's file list stay connected for playback, instead of being dropped and searched for again.",
            s.keepMagnetPeers,
        ) { s = s.copy(keepMagnetPeers = it) }
        Toggle(
            "Browser peers (WebTorrent)",
            "Adds WebTorrent trackers to public torrents, so Riptide can also download from people sharing in a web browser. Never used for private trackers.",
            s.webPeers,
        ) { s = s.copy(webPeers = it) }
        Toggle(
            "Remember fast peers",
            "Notes which peers send each torrent's data fastest and connects to them first next time, before trackers answer. Kept encrypted on this ${io.github.aeradawn.riptide.Platform.deviceName}.",
            s.rememberPeers,
        ) { s = s.copy(rememberPeers = it) }
        if (s.rememberPeers) {
            var known by remember { mutableStateOf(io.github.aeradawn.riptide.PeerMemory.count()) }
            if (known > 0) GhostButton("Forget remembered peers ($known torrent${if (known == 1) "" else "s"})") { io.github.aeradawn.riptide.PeerMemory.clear(); known = 0 }
        }
        Label("Prepare episodes ahead")
        Choice(
            listOf("OFF" to "Off", "EPISODES" to "Next episodes", "SEASON" to "Rest of the season", "SHOW" to "Whole show"),
            s.prepareAhead,
        ) { s = s.copy(prepareAhead = it) }
        if (s.prepareAhead == "EPISODES") Steps("Episodes", listOf(1, 2, 3, 4, 5, 6, 8, 10), s.prepareCount, { "$it" }) { s = s.copy(prepareCount = it) }
        Hint("While an episode plays, the start and end of the next unwatched ones download in the background, so they begin almost at once. A few MB to about 30 MB each, depending on the torrent; the space used is shown in Settings → Storage.")
    }
    Group("Speed limits") {
        val rates = listOf(0, 128, 256, 512, 1024, 2048, 5120, 10240, 20480)
        Steps("Download limit", rates, s.downloadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(downloadLimitKBps = it) }
        Steps("Upload limit", rates, s.uploadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(uploadLimitKBps = it) }
    }
    Group("Connections") {
        Steps("Total connections", listOf(50, 100, 200, 300, 500, 800), s.maxConnections, { "$it" }) { s = s.copy(maxConnections = it) }
        Steps("Per torrent", listOf(20, 40, 80, 150, 300, 0), s.maxConnectionsPerTorrent, { if (it == 0) "Unlimited" else "$it" }) { s = s.copy(maxConnectionsPerTorrent = it) }
        Hint(if (Platform.isDesktop) "Fewer connections can help on slow routers." else "Fewer connections can help on slow phones or routers.")
    }
}

@Composable
internal fun NetworkSettings(d: SettingsDraft) {
    var s by d.state
    var port by d.port
    Group("Private trackers") {
        Hint("Private torrents never use DHT, peer exchange or local discovery, and no extra trackers are added.")
        Toggle("Private-only mode", "Turn DHT and local discovery off for everything.", s.privateOnlyMode) { s = s.copy(privateOnlyMode = it) }
        Field("Treat these tracker hosts as private", s.privateTrackerHosts, "tracker.example.org, example.net") { s = s.copy(privateTrackerHosts = it) }
        Hint("Client identity: ${TorrentEngine.clientIdentity}. Many private trackers only allow approved clients, so check your tracker's rules.")
    }
    Group("Finding peers") {
        Toggle("DHT", "Find peers without a tracker (public torrents).", s.enableDht && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableDht = it) }
        Toggle("Local peer discovery", "Find peers on your local network.", s.enableLsd && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableLsd = it) }
        Toggle("Announce to every tracker", "Contact all of a torrent's trackers instead of the first that works.", s.announceAllTrackers) { s = s.copy(announceAllTrackers = it) }
        Toggle("Add open trackers", "Public torrents also ask well-known open trackers for peers (never private ones).", s.addPublicTrackers) { s = s.copy(addPublicTrackers = it) }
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

@Composable
internal fun SeedingSettings(d: SettingsDraft) {
    var s by d.state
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
        Hint("When full, the least recently watched downloads are deleted. They stay in your library and download again when played.")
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
internal fun SearchSettings(d: SettingsDraft) {
    var s by d.state
    fun leave(action: () -> Unit) = d.leave(action)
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
        Toggle("Filter Pornography", "Leaves out results from adult categories and with explicit names. Films and shows with adult ratings (R, M, 18) aren't affected.", s.hideAdult) { s = s.copy(hideAdult = it) }
        Steps("Minimum seeders", listOf(0, 1, 3, 5, 10, 25), s.searchMinSeeders, { if (it == 0) "Any" else "$it+" }) { s = s.copy(searchMinSeeders = it) }
        Label("Preferred quality")
        Choice(io.github.aeradawn.riptide.search.ReleaseInfo.CHOICES.map { it.toString() to io.github.aeradawn.riptide.search.ReleaseInfo.label(it) }, s.preferredResolution.toString()) { s = s.copy(preferredResolution = it.toInt()) }
        Hint("When Riptide picks torrents for missing episodes, it goes for this resolution first, then the closest one that's well seeded.")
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
        Toggle("Verbose log", "Logs everything for debugging: every torrent event, every read the player makes and the player's own messages, also saved to a log file (Diagnostics → Log file). Slower and uses some storage; turn it off when you're done. Applies to videos opened after saving.", s.verboseLog) { s = s.copy(verboseLog = it) }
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

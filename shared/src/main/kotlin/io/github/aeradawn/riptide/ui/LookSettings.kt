package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Platform

// Settings for the player's and the home screen's looks: presets with previews, then every detail.

@Composable
internal fun PlayerLookSettings(s: AppSettings, onChange: (AppSettings) -> Unit) {
    val look = s.player
    fun set(l: PlayerLook) = onChange(s.copy(playerLook = l.toJson()))
    var details by remember { mutableStateOf(false) }
    Group("Player look") {
        Hint("Pick a style, then adjust any detail. Changing a detail makes it your own (Custom).")
        PresetRow(PlayerLook.PRESET_NAMES, look.preset, PlayerLook.PRESETS, if (Platform.isDesktop) 200.dp else 150.dp,
            preview = { l, m -> PlayerLookPreview(l.copy(fileInfo = look.fileInfo), m) }) { key ->
            // A preset keeps your file-details choices.
            PlayerLook.PRESETS[key]?.let { p -> set(p.copy(fileInfo = look.fileInfo, fileInfoAlways = look.fileInfoAlways, fileInfoSize = look.fileInfoSize, fileInfoOpacity = look.fileInfoOpacity)) }
        }
        Label(if (look.preset == "CUSTOM") "Your look (Custom)" else "Your look")
        PlayerLookPreview(look, Modifier.fillMaxWidth().widthIn(max = 520.dp))
        Toggle("Adjust details", null, details) { details = it }
    }
    if (details) Group("Player details") {
        Label("Shade behind the controls")
        Choice(listOf("GRADIENT" to "Top & bottom", "SOLID" to "Whole picture", "NONE" to "None"), look.scrim) { v -> set(look.edited { copy(scrim = v) }) }
        if (look.scrim != "NONE") Steps("Shade strength", listOf(0.3f, 0.5f, 0.6f, 0.8f, 1f, 1.3f), look.scrimStrength, { "${(it * 100).toInt()}%" }) { v -> set(look.edited { copy(scrimStrength = v) }) }
        Toggle("Big buttons in the middle", "Play and skip in the centre. Off: play moves to the bottom bar.", look.centerControls) { v -> set(look.edited { copy(centerControls = v) }) }
        if (look.centerControls) {
            Steps("Play button size", listOf(0.7f, 0.85f, 1f, 1.25f, 1.5f), look.playSize, { "${(it * 100).toInt()}%" }) { v -> set(look.edited { copy(playSize = v) }) }
            Toggle("Skip buttons", "Back and forward beside play.", look.skipButtons) { v -> set(look.edited { copy(skipButtons = v) }) }
        }
        Label("Buttons")
        Choice(listOf("PILLS" to "Icon and words", "ICONS" to "Icons only"), look.buttonStyle) { v -> set(look.edited { copy(buttonStyle = v) }) }
        Label("Behind the bottom controls")
        Choice(listOf("NONE" to "Nothing", "GLASS" to "Glass panel", "BAR" to "Solid bar"), look.bottomPanel) { v -> set(look.edited { copy(bottomPanel = v) }) }
        Label("Times")
        Choice(listOf("ABOVE" to "Above the seek bar", "BESIDE" to "Beside it"), look.timeLayout) { v -> set(look.edited { copy(timeLayout = v) }) }
        Choice(listOf("REMAINING" to "Time left", "TOTAL" to "Total length"), look.timeRight) { v -> set(look.edited { copy(timeRight = v) }) }
        Steps("Seek bar thickness", listOf(0.75f, 1f, 1.25f, 1.5f, 2f), look.seekThickness, { "${(it * 100).toInt()}%" }) { v -> set(look.edited { copy(seekThickness = v) }) }
        Toggle("Title", "The video's name at the top.", look.showTitle) { v -> set(look.edited { copy(showTitle = v) }) }
        if (look.showTitle) Toggle("Centre the title", null, look.titleCentered) { v -> set(look.edited { copy(titleCentered = v) }) }
        Label("Download speed & peers")
        Choice(listOf("CENTER" to "Under play", "TOP" to "Top corner"), look.statsPlace) { v -> set(look.edited { copy(statsPlace = v) }) }
    }
    Group("File details") {
        Toggle("Show file details", "Fine print on the right of the video: file, size, resolution, codecs, bitrate, peers.", look.fileInfo) { v -> set(look.copy(fileInfo = v)) }
        if (look.fileInfo) {
            Toggle("Keep them on screen", "Off: they show only with the controls.", look.fileInfoAlways) { v -> set(look.copy(fileInfoAlways = v)) }
            Steps("Size", listOf(0.8f, 1f, 1.2f, 1.4f), look.fileInfoSize, { "${(it * 100).toInt()}%" }) { v -> set(look.copy(fileInfoSize = v)) }
            Steps("Opacity", listOf(0.4f, 0.55f, 0.75f, 0.9f, 1f), look.fileInfoOpacity, { "${(it * 100).toInt()}%" }) { v -> set(look.copy(fileInfoOpacity = v)) }
        }
    }
}

@Composable
internal fun HomeLookSettings(s: AppSettings, onChange: (AppSettings) -> Unit) {
    val look = s.home
    // The older poster-size and continue-watching settings follow the look (they're still read
    // by anything that doesn't know about looks).
    fun set(l: HomeLook) = onChange(s.copy(homeLook = l.toJson(), gridSize = l.posterSize, showContinueWatching = l.continueWatching))
    var details by remember { mutableStateOf(false) }
    Group("Home screen") {
        Hint("Pick a layout, then adjust any detail. Changing a detail makes it your own (Custom).")
        PresetRow(HomeLook.PRESET_NAMES, look.preset, HomeLook.PRESETS, if (Platform.isDesktop) 200.dp else 104.dp,
            preview = { l, m -> HomeLookPreview(l, m, wide = Platform.isDesktop) }) { key -> HomeLook.PRESETS[key]?.let { set(it) } }
        Label(if (look.preset == "CUSTOM") "Your layout (Custom)" else "Your layout")
        HomeLookPreview(look, Modifier.fillMaxWidth(if (Platform.isDesktop) 0.6f else 0.5f), wide = Platform.isDesktop)
        Toggle("Adjust details", null, details) { details = it }
    }
    if (details) Group("Home details") {
        Label("Layout")
        Choice(listOf("GRID" to "Poster grid", "SHELVES" to "Rows by category", "LIST" to "List"), look.layout) { v -> set(look.edited { copy(layout = v) }) }
        Label("Poster size")
        Choice(listOf("SMALL" to "Small", "MEDIUM" to "Medium", "LARGE" to "Large"), look.posterSize) { v -> set(look.edited { copy(posterSize = v) }) }
        Label("Spacing")
        Choice(listOf("TIGHT" to "Tight", "NORMAL" to "Normal", "ROOMY" to "Roomy"), look.spacing) { v -> set(look.edited { copy(spacing = v) }) }
        Steps("Poster corners", listOf(0f, 0.3f, 0.6f, 1f, 1.5f), look.posterCorners, { when (it) { 0f -> "Square"; 1f -> "Normal"; else -> "${(it * 100).toInt()}%" } }) { v -> set(look.edited { copy(posterCorners = v) }) }
        Toggle("Most recently played first", "On the Home tab (otherwise most recently added first). The sort button still changes it.", look.recentFirst) { v -> set(look.edited { copy(recentFirst = v) }) }
        Steps("Titles on the Home tab", listOf(6, 12, 18, 24, 36, 48, 0), look.limit, { if (it == 0) "All" else "$it" }) { v -> set(look.edited { copy(limit = v) }) }
        Toggle("Heading", "“Your library” and how many titles.", look.header) { v -> set(look.edited { copy(header = v) }) }
        Toggle("Featured banner", "A big banner for what you watched last.", look.hero) { v -> set(look.edited { copy(hero = v) }) }
        Toggle("Search bar", null, look.search) { v -> set(look.edited { copy(search = v) }) }
        Toggle("Continue watching row", null, look.continueWatching) { v -> set(look.edited { copy(continueWatching = v) }) }
        Toggle("Filters", "Movies/Shows switch, unwatched and sort.", look.filters) { v -> set(look.edited { copy(filters = v) }) }
        Toggle("Genre chips", null, look.genres) { v -> set(look.edited { copy(genres = v) }) }
        Toggle("Titles under posters", null, look.captions) { v -> set(look.edited { copy(captions = v) }) }
        Toggle("Poster labels", "“3 new”, “TV” and “Watched”.", look.badges) { v -> set(look.edited { copy(badges = v) }) }
    }
}

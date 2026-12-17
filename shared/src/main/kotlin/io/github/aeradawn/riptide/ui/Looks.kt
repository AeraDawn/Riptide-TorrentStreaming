package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.formatBytes
import org.json.JSONObject

// Player and home-screen looks: a few named presets, every detail adjustable. Each look is kept
// as one JSON setting per device (it travels with the other appearance options in sync).

/** How the player's controls look and are laid out. */
data class PlayerLook(
    val preset: String = "MODERN",
    /** Shade over the video behind the controls: GRADIENT (top and bottom), SOLID, NONE. */
    val scrim: String = "GRADIENT",
    val scrimStrength: Float = 1f,
    /** Big play and skip buttons in the middle; otherwise play sits in the bottom bar. */
    val centerControls: Boolean = true,
    val playSize: Float = 1f,
    val skipButtons: Boolean = true,
    /** PILLS (icon and words) or ICONS (round icon buttons) for speed, tracks, picture, next. */
    val buttonStyle: String = "PILLS",
    /** Times ABOVE the seek bar at each end, or BESIDE it. */
    val timeLayout: String = "ABOVE",
    /** The right-hand time: REMAINING or TOTAL. */
    val timeRight: String = "REMAINING",
    /** Behind the bottom controls: NONE, GLASS (a rounded frosted panel) or BAR (full width). */
    val bottomPanel: String = "NONE",
    val showTitle: Boolean = true,
    val titleCentered: Boolean = false,
    val seekThickness: Float = 1f,
    /** Download speed and peers: CENTER (under play) or TOP (top bar). */
    val statsPlace: String = "CENTER",
    /** Fine-print file details on the right of the video. */
    val fileInfo: Boolean = false,
    /** Fine print stays when the controls hide (otherwise it shows with them). */
    val fileInfoAlways: Boolean = true,
    val fileInfoSize: Float = 1f,
    val fileInfoOpacity: Float = 0.75f,
) {
    fun toJson(): String = JSONObject().apply {
        put("preset", preset); put("scrim", scrim); put("scrimStrength", scrimStrength.toDouble())
        put("centerControls", centerControls); put("playSize", playSize.toDouble()); put("skipButtons", skipButtons)
        put("buttonStyle", buttonStyle); put("timeLayout", timeLayout); put("timeRight", timeRight)
        put("bottomPanel", bottomPanel); put("showTitle", showTitle); put("titleCentered", titleCentered)
        put("seekThickness", seekThickness.toDouble()); put("statsPlace", statsPlace)
        put("fileInfo", fileInfo); put("fileInfoAlways", fileInfoAlways)
        put("fileInfoSize", fileInfoSize.toDouble()); put("fileInfoOpacity", fileInfoOpacity.toDouble())
    }.toString()

    /** The same details under another preset name (CUSTOM once anything is changed by hand). */
    fun edited(change: PlayerLook.() -> PlayerLook): PlayerLook = change(this).let { it.copy(preset = it.matchingPreset()) }

    private fun matchingPreset(): String = PRESETS.entries.firstOrNull { (_, p) -> p.copy(fileInfo = fileInfo, fileInfoAlways = fileInfoAlways, fileInfoSize = fileInfoSize, fileInfoOpacity = fileInfoOpacity) == copy(preset = p.preset) }?.key ?: "CUSTOM"

    companion object {
        fun parse(text: String): PlayerLook {
            if (text.isBlank()) return PlayerLook()
            return runCatching {
                val j = JSONObject(text); val d = PlayerLook()
                PlayerLook(
                    preset = j.optString("preset", d.preset),
                    scrim = j.optString("scrim", d.scrim),
                    scrimStrength = j.optDouble("scrimStrength", d.scrimStrength.toDouble()).toFloat(),
                    centerControls = j.optBoolean("centerControls", d.centerControls),
                    playSize = j.optDouble("playSize", d.playSize.toDouble()).toFloat(),
                    skipButtons = j.optBoolean("skipButtons", d.skipButtons),
                    buttonStyle = j.optString("buttonStyle", d.buttonStyle),
                    timeLayout = j.optString("timeLayout", d.timeLayout),
                    timeRight = j.optString("timeRight", d.timeRight),
                    bottomPanel = j.optString("bottomPanel", d.bottomPanel),
                    showTitle = j.optBoolean("showTitle", d.showTitle),
                    titleCentered = j.optBoolean("titleCentered", d.titleCentered),
                    seekThickness = j.optDouble("seekThickness", d.seekThickness.toDouble()).toFloat(),
                    statsPlace = j.optString("statsPlace", d.statsPlace),
                    fileInfo = j.optBoolean("fileInfo", d.fileInfo),
                    fileInfoAlways = j.optBoolean("fileInfoAlways", d.fileInfoAlways),
                    fileInfoSize = j.optDouble("fileInfoSize", d.fileInfoSize.toDouble()).toFloat(),
                    fileInfoOpacity = j.optDouble("fileInfoOpacity", d.fileInfoOpacity.toDouble()).toFloat(),
                )
            }.getOrDefault(PlayerLook())
        }

        /** The presets. MODERN is the player as it has always looked. */
        val PRESETS: Map<String, PlayerLook> = linkedMapOf(
            "MODERN" to PlayerLook(),
            "CLASSIC" to PlayerLook(
                preset = "CLASSIC", scrim = "NONE", centerControls = false, skipButtons = true, buttonStyle = "ICONS",
                timeLayout = "BESIDE", timeRight = "TOTAL", bottomPanel = "BAR", seekThickness = 0.75f, statsPlace = "TOP",
            ),
            "AERO" to PlayerLook(
                preset = "AERO", scrim = "GRADIENT", scrimStrength = 0.5f, playSize = 0.85f, buttonStyle = "ICONS",
                timeLayout = "BESIDE", bottomPanel = "GLASS", titleCentered = true, seekThickness = 1.25f,
            ),
            "MINIMAL" to PlayerLook(
                preset = "MINIMAL", scrim = "GRADIENT", scrimStrength = 0.6f, centerControls = false, skipButtons = false,
                buttonStyle = "ICONS", timeLayout = "BESIDE", showTitle = false, seekThickness = 0.75f, statsPlace = "TOP",
            ),
            "CINEMA" to PlayerLook(
                preset = "CINEMA", scrim = "SOLID", scrimStrength = 0.8f, playSize = 1.25f, timeRight = "TOTAL",
                titleCentered = true, seekThickness = 1.5f,
            ),
        )

        val PRESET_NAMES = linkedMapOf("MODERN" to "Modern", "CLASSIC" to "Classic", "AERO" to "Aero", "MINIMAL" to "Minimal", "CINEMA" to "Cinema")
    }
}

/** How the home screen (the library) is laid out. */
data class HomeLook(
    val preset: String = "STANDARD",
    /** GRID of posters, LIST of rows, or SHELVES (a sideways row per category). */
    val layout: String = "GRID",
    /** SMALL, MEDIUM or LARGE posters. */
    val posterSize: String = "MEDIUM",
    /** TIGHT, NORMAL or ROOMY gaps between posters. */
    val spacing: String = "NORMAL",
    /** Poster corner rounding (times the app's corner setting). */
    val posterCorners: Float = 1f,
    /** The big "Your library" heading and counts. */
    val header: Boolean = true,
    /** A large banner for what you watched last (or added last). */
    val hero: Boolean = false,
    val search: Boolean = true,
    val continueWatching: Boolean = true,
    /** Movies/Shows switch, unwatched, sort. */
    val filters: Boolean = true,
    val genres: Boolean = true,
    /** Title and year under each poster. */
    val captions: Boolean = true,
    /** "3 new", "TV" and "Watched" labels on posters. */
    val badges: Boolean = true,
    /** Home tab: most recently played first (otherwise most recently added). */
    val recentFirst: Boolean = false,
    /** Home tab: at most this many titles (0 = all); the Shows, Movies and Anime tabs show everything. */
    val limit: Int = 12,
) {
    fun toJson(): String = JSONObject().apply {
        put("preset", preset); put("layout", layout); put("posterSize", posterSize); put("spacing", spacing)
        put("posterCorners", posterCorners.toDouble()); put("header", header); put("hero", hero); put("search", search)
        put("continueWatching", continueWatching); put("filters", filters); put("genres", genres)
        put("captions", captions); put("badges", badges); put("recentFirst", recentFirst); put("limit", limit)
    }.toString()

    fun edited(change: HomeLook.() -> HomeLook): HomeLook = change(this).let { it.copy(preset = it.matchingPreset()) }

    private fun matchingPreset(): String = PRESETS.entries.firstOrNull { (_, p) -> p == copy(preset = p.preset) }?.key ?: "CUSTOM"

    companion object {
        /** [gridSize] and [continueRow]: the older settings, filling in fields a saved look lacks. No saved look = Showcase. */
        fun parse(text: String, gridSize: String = "MEDIUM", continueRow: Boolean = true): HomeLook {
            val d = HomeLook(posterSize = gridSize, continueWatching = continueRow)
            // Never chosen: Showcase (the default since 2026-12-11).
            if (text.isBlank()) return PRESETS.getValue("SHOWCASE")
            return runCatching {
                val j = JSONObject(text)
                HomeLook(
                    preset = j.optString("preset", d.preset),
                    layout = j.optString("layout", d.layout),
                    posterSize = j.optString("posterSize", d.posterSize),
                    spacing = j.optString("spacing", d.spacing),
                    posterCorners = j.optDouble("posterCorners", d.posterCorners.toDouble()).toFloat(),
                    header = j.optBoolean("header", d.header),
                    hero = j.optBoolean("hero", d.hero),
                    search = j.optBoolean("search", d.search),
                    continueWatching = j.optBoolean("continueWatching", d.continueWatching),
                    filters = j.optBoolean("filters", d.filters),
                    genres = j.optBoolean("genres", d.genres),
                    captions = j.optBoolean("captions", d.captions),
                    badges = j.optBoolean("badges", d.badges),
                    recentFirst = j.optBoolean("recentFirst", d.recentFirst),
                    limit = j.optInt("limit", d.limit),
                )
            }.getOrDefault(d)
        }

        /** The presets. STANDARD is the home screen as it has always looked. */
        val PRESETS: Map<String, HomeLook> = linkedMapOf(
            "STANDARD" to HomeLook(),
            // The default (owner's pick, 2026-12-11): banner, poster grid, no search/continue/filters/genres rows.
            "SHOWCASE" to HomeLook(
                preset = "SHOWCASE", hero = true, search = false, continueWatching = false, filters = false, genres = false, recentFirst = true,
            ),
            "COMPACT" to HomeLook(preset = "COMPACT", posterSize = "SMALL", spacing = "TIGHT", header = false, genres = false, posterCorners = 0.6f),
            "LIST" to HomeLook(preset = "LIST", layout = "LIST", posterSize = "SMALL", header = false),
            "WALL" to HomeLook(
                preset = "WALL", posterSize = "SMALL", spacing = "TIGHT", posterCorners = 0.3f, header = false, search = false,
                continueWatching = false, filters = false, genres = false, captions = false, badges = false, limit = 0,
            ),
        )

        val PRESET_NAMES = linkedMapOf("STANDARD" to "Standard", "SHOWCASE" to "Showcase", "COMPACT" to "Compact", "LIST" to "List", "WALL" to "Poster wall")
    }
}

// ---------------- Previews ----------------

/** A small sketch of the player with [look]'s layout, for picking presets. */
@Composable
fun PlayerLookPreview(look: PlayerLook, modifier: Modifier = Modifier) {
    val ink = Color(0xFF0B1020)
    val white = Color.White
    BoxWithConstraints(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(r(10)))
            .background(Brush.linearGradient(listOf(Color(0xFF2B3A67), Color(0xFF5A3D6B), Color(0xFF1C4E5E))))
    ) {
        val u = maxWidth / 100 // one hundredth of the width
        // Shade.
        val a = (0.6f * look.scrimStrength).coerceIn(0f, 0.95f)
        when (look.scrim) {
            "GRADIENT" -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to ink.copy(alpha = a), 0.3f to Color.Transparent, 0.6f to Color.Transparent, 1f to ink.copy(alpha = a * 1.2f))))
            "SOLID" -> Box(Modifier.fillMaxSize().background(ink.copy(alpha = a * 0.8f)))
        }
        // Top bar: back, title, (speed & peers), cast, lock — as in the player.
        val topStats = look.statsPlace == "TOP" || !look.centerControls
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = u * 3, vertical = u * 3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 2)) {
            Box(Modifier.size(u * 5).clip(CircleShape).background(white.copy(alpha = 0.3f)))
            Box(Modifier.weight(1f), contentAlignment = if (look.titleCentered) Alignment.Center else Alignment.CenterStart) {
                if (look.showTitle) Box(Modifier.width(u * 26).height(u * 3).clip(RoundedCornerShape(u)).background(white.copy(alpha = 0.85f)))
            }
            if (topStats) Box(Modifier.width(u * 14).height(u * 3.5f).clip(CircleShape).background(white.copy(alpha = 0.35f)))
            Box(Modifier.size(u * 5).clip(CircleShape).background(white.copy(alpha = 0.3f)))
            Box(Modifier.size(u * 5).clip(CircleShape).background(white.copy(alpha = 0.3f)))
        }
        // Middle.
        if (look.centerControls) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(u * 2)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 7 * look.playSize)) {
                if (look.skipButtons) Box(Modifier.size(u * 6).clip(CircleShape).background(white.copy(alpha = 0.35f)))
                Box(Modifier.size(u * 12 * look.playSize).clip(CircleShape).background(BrandGradient))
                if (look.skipButtons) Box(Modifier.size(u * 6).clip(CircleShape).background(white.copy(alpha = 0.35f)))
            }
            if (!topStats) Box(Modifier.width(u * 16).height(u * 3.5f).clip(CircleShape).background(white.copy(alpha = 0.3f)))
        }
        // Bottom controls.
        val panel = look.bottomPanel
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = if (panel == "GLASS") u * 5 else if (panel == "BAR") 0.dp else u * 5, vertical = if (panel == "BAR") 0.dp else u * 3)
                .then(
                    when (panel) {
                        "GLASS" -> Modifier.clip(RoundedCornerShape(u * 3)).background(white.copy(alpha = 0.16f)).border(0.5.dp, white.copy(alpha = 0.3f), RoundedCornerShape(u * 3))
                        "BAR" -> Modifier.background(ink.copy(alpha = 0.92f))
                        else -> Modifier
                    }
                )
                .padding(horizontal = if (panel == "NONE") 0.dp else u * 3, vertical = if (panel == "NONE") 0.dp else u * 2),
            verticalArrangement = Arrangement.spacedBy(u * 1.5f),
        ) {
            val bar: @Composable (Modifier) -> Unit = { m ->
                Box(m.height((u * 1.2f * look.seekThickness).coerceAtLeast(1.dp)).clip(CircleShape).background(white.copy(alpha = 0.3f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(0.4f).background(BrandGradientH))
                }
            }
            val time: @Composable () -> Unit = { Box(Modifier.width(u * 7).height(u * 2).clip(RoundedCornerShape(u)).background(white.copy(alpha = 0.7f))) }
            // Without the middle buttons: skip, gradient play, skip — beside the seek bar when the
            // times are beside it, otherwise at the start of the button row (as in the player).
            val inline: @Composable () -> Unit = {
                if (look.skipButtons) Box(Modifier.size(u * 4).clip(CircleShape).background(white.copy(alpha = 0.25f)))
                Box(Modifier.size(u * 5).clip(CircleShape).background(BrandGradient))
                if (look.skipButtons) Box(Modifier.size(u * 4).clip(CircleShape).background(white.copy(alpha = 0.25f)))
            }
            if (look.timeLayout == "ABOVE") {
                Row { time(); Spacer(Modifier.weight(1f)); time() }
                bar(Modifier.fillMaxWidth())
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 2)) {
                if (!look.centerControls) inline()
                time(); bar(Modifier.weight(1f)); time()
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 1.5f)) {
                if (!look.centerControls && look.timeLayout == "ABOVE") inline()
                repeat(3) {
                    if (look.buttonStyle == "PILLS") Box(Modifier.width(u * 13).height(u * 4).clip(CircleShape).background(white.copy(alpha = 0.25f)))
                    else Box(Modifier.size(u * 4).clip(CircleShape).background(white.copy(alpha = 0.25f)))
                }
            }
        }
        if (look.fileInfo) Column(Modifier.align(Alignment.CenterEnd).padding(end = u * 3), verticalArrangement = Arrangement.spacedBy(u * 0.8f), horizontalAlignment = Alignment.End) {
            repeat(5) { i -> Box(Modifier.width(u * (14 - i % 3 * 3) * look.fileInfoSize).height(u * 1.2f).background(white.copy(alpha = look.fileInfoOpacity * 0.7f))) }
        }
    }
}

/** A small sketch of the home screen with [look]'s layout. */
@Composable
fun HomeLookPreview(look: HomeLook, modifier: Modifier = Modifier, wide: Boolean = false) {
    val dim = Palette.Text.copy(alpha = 0.18f)
    val poster = Brush.verticalGradient(listOf(Palette.Coral.copy(alpha = 0.75f), Palette.Sky.copy(alpha = 0.55f)))
    BoxWithConstraints(
        modifier
            .aspectRatio(if (wide) 4f / 3f else 9f / 16f)
            .clip(RoundedCornerShape(r(10)))
            .background(Palette.Night)
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(10)))
    ) {
        val u = maxWidth / 100
        val full = maxWidth
        // Wide (Windows): a short canvas, so heights shrink; sized for a phone, the parts above
        // pushed the posters out of the preview.
        val k = if (wide) 0.6f else 1f
        val gap = when (look.spacing) { "TIGHT" -> u * 1.5f; "ROOMY" -> u * 5; else -> u * 3 }
        val cols = (if (wide) 2 else 1) * when (look.posterSize) { "SMALL" -> 4; "LARGE" -> 2; else -> 3 }
        val corner = u * 2 * look.posterCorners
        Column(Modifier.fillMaxSize().padding(u * 5 * k), verticalArrangement = Arrangement.spacedBy(u * 3 * k)) {
            if (look.header) Box(Modifier.width(u * 45 * k).height(u * 5 * k).clip(RoundedCornerShape(u)).background(Palette.Text.copy(alpha = 0.7f)))
            // Its own row, inside the margins, rounded like the app's corners.
            if (look.hero) Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 5.5f else 4f / 3f).clip(RoundedCornerShape(r(10) * 0.6f)).background(Brush.linearGradient(listOf(Palette.Coral, Palette.Sky)))) {
                Box(Modifier.align(Alignment.BottomStart).padding(u * 3).width(u * 30).height(u * 3).clip(RoundedCornerShape(u)).background(Color.White.copy(alpha = 0.85f)))
            }
            if (look.search) Box(Modifier.fillMaxWidth().height(u * 6 * k).clip(RoundedCornerShape(u * 2 * k)).background(dim))
            if (look.continueWatching) Row(horizontalArrangement = Arrangement.spacedBy(u * 2)) {
                repeat(if (wide) 3 else 2) { Box(Modifier.width(u * 40 * k).aspectRatio(16f / 9f).clip(RoundedCornerShape(u * 2)).background(Palette.Sky.copy(alpha = 0.45f))) }
            }
            if (look.filters) Row(horizontalArrangement = Arrangement.spacedBy(u * 2)) {
                Box(Modifier.weight(1f).height(u * 5 * k).clip(RoundedCornerShape(u * 2 * k)).background(dim))
                Box(Modifier.size(u * 5 * k).clip(CircleShape).background(dim)); Box(Modifier.size(u * 5 * k).clip(CircleShape).background(dim))
            }
            if (look.genres) Row(horizontalArrangement = Arrangement.spacedBy(u * 1.5f)) { repeat(if (wide) 6 else 4) { Box(Modifier.width(u * 14 * k).height(u * 3.5f * k).clip(CircleShape).background(dim)) } }
            // Clipped: a row given less height than its posters need (near the bottom of the
            // preview) drew them over the row above.
            val tile: @Composable (Modifier) -> Unit = { m ->
                Column(m.clipToBounds(), verticalArrangement = Arrangement.spacedBy(u)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(corner)).background(poster)) {
                        if (look.badges) Box(Modifier.padding(u).width(u * 6).height(u * 2.5f).clip(RoundedCornerShape(u * 0.6f)).background(Color.Black.copy(alpha = 0.5f)))
                    }
                    if (look.captions) Box(Modifier.fillMaxWidth(0.8f).height(u * 2).clip(RoundedCornerShape(u * 0.5f)).background(Palette.Text.copy(alpha = 0.5f)))
                }
            }
            when (look.layout) {
                "LIST" -> repeat(6) {
                    Row(Modifier.clipToBounds(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 3)) {
                        Box(Modifier.width(u * 12).aspectRatio(2f / 3f).clip(RoundedCornerShape(corner)).background(poster))
                        Column(verticalArrangement = Arrangement.spacedBy(u * 1.5f)) {
                            Box(Modifier.width(u * 45).height(u * 2.5f).clip(RoundedCornerShape(u)).background(Palette.Text.copy(alpha = 0.6f)))
                            if (look.captions) Box(Modifier.width(u * 25).height(u * 2f).clip(RoundedCornerShape(u)).background(dim))
                        }
                    }
                }
                "SHELVES" -> repeat(3) {
                    Column(Modifier.clipToBounds(), verticalArrangement = Arrangement.spacedBy(u * 1.5f)) {
                        Box(Modifier.width(u * 22).height(u * 2.5f).clip(RoundedCornerShape(u)).background(Palette.Text.copy(alpha = 0.5f)))
                        // A sideways row: the last poster runs off the edge, cut there.
                        val w = (full - u * 10 - gap * (cols - 1)) / (cols + 0.4f)
                        Box(Modifier.fillMaxWidth().clipToBounds()) {
                            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                repeat(cols + 1) { tile(Modifier.width(w)) }
                            }
                        }
                    }
                }
                else -> repeat(3) {
                    Row(Modifier.clipToBounds(), horizontalArrangement = Arrangement.spacedBy(gap)) { repeat(cols) { tile(Modifier.weight(1f)) } }
                }
            }
        }
    }
}

/** Preset cards in a sideways row, each a preview with its name; the chosen one outlined. */
@Composable
fun <T> PresetRow(
    names: Map<String, String>,
    selected: String,
    looks: Map<String, T>,
    cardWidth: Dp,
    preview: @Composable (T, Modifier) -> Unit,
    onPick: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(names.entries.toList()) { (key, name) ->
            val on = key == selected
            Column(
                Modifier.width(cardWidth)
                    .clip(RoundedCornerShape(r(14)))
                    .background(if (on) Palette.Coral.copy(alpha = 0.14f) else Palette.glass(0.05f))
                    .border(if (on) 2.dp else 1.dp, if (on) Palette.Coral else Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(14)))
                    .bouncyClickable { onPick(key) }
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                looks[key]?.let { preview(it, Modifier.fillMaxWidth()) }
                Text(name, style = MaterialTheme.typography.labelLarge, color = if (on) Palette.Coral else Palette.Text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** The play button for looks without the big middle buttons: a small gradient disc, in the bar. */
@Composable
fun BarPlayButton(playing: Boolean, ended: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).clip(CircleShape).background(BrandGradient).bouncyClickable(pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            when {
                ended -> androidx.compose.material.icons.Icons.Rounded.Replay
                playing -> androidx.compose.material.icons.Icons.Rounded.Pause
                else -> androidx.compose.material.icons.Icons.Rounded.PlayArrow
            },
            if (ended) "Replay" else if (playing) "Pause" else "Play",
            tint = Color.White,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** Fine-print file details on the right of the video (the player's "File details" option). */
@Composable
fun FileInfoReadout(lines: List<String>, look: PlayerLook, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) return
    Column(
        modifier
            .padding(end = 14.dp)
            .clip(RoundedCornerShape(r(8)))
            .background(Color.Black.copy(alpha = 0.28f * look.fileInfoOpacity))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        val style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            fontSize = MaterialTheme.typography.labelSmall.fontSize * 0.9f * look.fileInfoSize,
            lineHeight = MaterialTheme.typography.labelSmall.lineHeight * 0.9f * look.fileInfoSize,
        )
        lines.forEach { Text(it, style = style, color = Color.White.copy(alpha = look.fileInfoOpacity), textAlign = TextAlign.End, maxLines = 1) }
    }
}

/**
 * The torrent side of the file-details readout: the first two lines describe the file, the rest
 * the stream (the platforms put the decoder's and device's details between and after).
 * Native calls: call off the main thread.
 */
fun torrentInfoLines(stream: io.github.aeradawn.riptide.TorrentStream?, positionMs: Long, durationMs: Long): List<String> {
    val s = stream ?: return emptyList()
    fun mb(b: Long) = if (b >= 1L shl 30) "%.2f GB".format(java.util.Locale.US, b / 1073741824.0) else "%.0f MB".format(java.util.Locale.US, b / 1048576.0)
    val rate = if (durationMs > 0) s.length * 8 / (durationMs / 1000.0) / 1_000_000 else 0.0
    return listOf(
        s.fileName.takeLast(64),
        "${s.fileName.substringAfterLast('.', "").uppercase()} · ${mb(s.length)}" + (if (rate > 0) " · avg %.1f Mb/s".format(java.util.Locale.US, rate) else "") +
            " · ${io.github.aeradawn.riptide.formatDuration(positionMs)} / ${io.github.aeradawn.riptide.formatDuration(durationMs)}",
    ) + s.debugInfo()
}

/** The session line of the readout: every torrent together. */
fun sessionInfoLine(): String = runCatching {
    val all = io.github.aeradawn.riptide.Transfers.list()
    "session: ${all.size} torrent${if (all.size == 1) "" else "s"} · ↓ ${formatBytes(all.sumOf { it.downRate.toLong() })}/s ↑ ${formatBytes(all.sumOf { it.upRate.toLong() })}/s"
}.getOrDefault("")

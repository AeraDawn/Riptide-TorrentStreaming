package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.key
import io.github.aeradawn.riptide.Platform

import androidx.compose.material.icons.rounded.Add
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.MatchState
import io.github.aeradawn.riptide.MediaEntity
import io.github.aeradawn.riptide.Playback
import io.github.aeradawn.riptide.TorrentEntity
import io.github.aeradawn.riptide.VideoEntity
import io.github.aeradawn.riptide.formatBytes
import io.github.aeradawn.riptide.formatDuration
import kotlinx.coroutines.launch

// Pieces of the title page (DetailsScreen.kt): hero, notices, episode and season rows, find-torrents dialog.

/** Episodes as a list, or two columns when the window is wide. */
@Composable
internal fun <T> EpisodeGrid(list: List<T>, row: @Composable (Int, T) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 860.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { list.forEachIndexed { i, v -> row(i, v) } }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                list.chunked(2).forEachIndexed { r, pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        pair.forEachIndexed { c, v -> Box(Modifier.weight(1f)) { row(r * 2 + c, v) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun Hero(m: MediaEntity, scroll: Int) {
    var zoom = 1.08f
    var pan = 0f
    if (!ThemeState.reduceMotion) {
        val t = rememberInfiniteTransition(label = "kenburns")
        zoom = t.animateFloat(1.04f, 1.18f, infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Reverse), label = "z").value
        pan = t.animateFloat(-1f, 1f, infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse), label = "p").value
    }
    // clipToBounds: the zoom and parallax must never push the artwork below the header.
    Box(Modifier.fillMaxWidth().height(if (Platform.isDesktop) 540.dp else 470.dp).clipToBounds()) {
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .graphicsLayer {
                    translationY = scroll * 0.45f
                    scaleX = zoom; scaleY = zoom
                    translationX = pan * 18.dp.toPx()
                    alpha = (1f - scroll / 900f).coerceIn(0f, 1f)
                }
        ) {
            if (m.backdropUrl != null) NetImage(m.backdropUrl, Modifier.fillMaxSize())
            else Aurora(Modifier.fillMaxSize(), intensity = 1.3f)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0f to Palette.Ink.copy(alpha = 0.35f), 0.4f to Color.Transparent, 0.75f to Palette.Ink.copy(alpha = 0.9f), 0.94f to Palette.Ink, 1f to Palette.Ink))
        )
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .desktopContent()
                .padding(horizontal = detailsEdge, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                Modifier
                    .width(if (Platform.isDesktop) 190.dp else 118.dp)
                    .aspectRatio(2f / 3f)
                    .sharedBounds("poster-${m.id}")
                    .clip(RoundedCornerShape(r(16)))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(r(16)))
            ) { PosterImage(m, Modifier.fillMaxSize(), textSize = 14) }
            Spacer(Modifier.width(if (Platform.isDesktop) 28.dp else 16.dp))
            Column(Modifier.weight(1f).padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(if (Platform.isDesktop) 8.dp else 6.dp)) {
                Text(m.title, style = if (Platform.isDesktop) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                // Anime: the Japanese title under the English one (an option).
                if (m.anime && io.github.aeradawn.riptide.Settings.current.animeJapaneseTitle) m.nativeTitle?.takeIf { it != m.title }?.let { jp ->
                    Text(jp, style = MaterialTheme.typography.titleMedium.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic), color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val meta = listOfNotNull(
                    m.year?.toString(),
                    if (m.anime) "Anime" else if (m.kind == Kind.SHOW) "Series" else "Film",
                    m.runtimeMin?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
                ).joinToString("  ·  ")
                Text(meta, style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
                if (m.genreList.isNotEmpty()) {
                    Text(m.genreList.take(3).joinToString(" / "), style = MaterialTheme.typography.labelMedium, color = Palette.Coral)
                }
            }
        }
    }
}

@Composable
internal fun MatchNotice(m: MediaEntity, matching: Boolean, onFixMatch: () -> Unit, onOpenSettings: () -> Unit) {
    when {
        matching -> Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(r(16)))
                .background(Palette.Night)
                .shimmer()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.Violet)
            Spacer(Modifier.width(12.dp))
            Text("Looking up artwork, ratings and episodes…", color = Palette.TextDim)
        }
        m.matchState == MatchState.UNMATCHED -> NoticeCard(
            icon = { Icon(Icons.Rounded.Edit, null, tint = Palette.Amber) },
            title = "Couldn't identify this automatically",
            body = "Search for the right title to get artwork and details.",
            action = "Find match",
            onAction = onFixMatch,
        )
    }
}

@Composable
internal fun NoticeCard(icon: @Composable () -> Unit, title: String, body: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(18)))
            .background(Brush.linearGradient(listOf(Palette.Dusk, Palette.Night)))
            .border(1.dp, Palette.Amber.copy(alpha = 0.25f), RoundedCornerShape(r(18)))
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            Text(
                action,
                color = Palette.Amber,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 6.dp).bouncyClickable(onClick = onAction),
            )
        }
    }
}

@Composable
internal fun ExpandableText(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 480f))
            .bouncyClickable(pressedScale = 0.99f) { expanded = !expanded }
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = Palette.Text.copy(alpha = 0.88f),
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedVisibility(!expanded && text.length > 220) {
            Text("More", color = Palette.Coral, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
internal fun EpisodeRow(
    v: VideoEntity,
    m: MediaEntity,
    preparing: Boolean,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onToggleWatched: () -> Unit,
    onPlay: () -> Unit,
) {
    Row(modifier.fillMaxWidth().bouncyClickable(pressedScale = 0.97f, onLongClick = onLongClick, onClick = onPlay), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(148.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(r(12)))
                .selectedOutline(selected)
        ) {
            PosterImage(m, Modifier.fillMaxSize(), textSize = 11)
            NetImage(v.stillUrl ?: m.backdropUrl, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Palette.Scrim.copy(alpha = if (v.watched) 0.55f else 0.15f)))
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Palette.Scrim.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                if (preparing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            if (v.positionMs > 0 && !v.watched) ProgressLine(v.progress, Modifier.align(Alignment.BottomCenter).padding(6.dp))
            SelectionMark(selecting, selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("EPISODE ${io.github.aeradawn.riptide.EpisodeGuide.number(v, m)}", style = CaptionStyle, color = Palette.Coral)
            Text(v.episodeTitle ?: v.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            v.episodeOverview?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        DownloadIcon(listOf(v), Modifier.padding(start = 6.dp))
        Icon(
            Icons.Rounded.CheckCircle,
            if (v.watched) "Watched" else "Mark watched",
            tint = if (v.watched) Palette.Mint else Palette.Text.copy(alpha = 0.22f),
            modifier = Modifier.padding(start = 8.dp).size(26.dp).bouncyClickable(onClick = onToggleWatched),
        )
    }
}

@Composable
internal fun SourceRow(t: TorrentEntity) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(14)))
            .background(Palette.Night)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(formatBytes(t.totalSize), style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        }
        if (t.isPrivate) {
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.clip(CircleShape).background(Palette.Violet.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Security, null, tint = Palette.Violet, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Private", style = MaterialTheme.typography.labelSmall, color = Palette.Violet)
            }
        }
    }
}


/** One season in the seasons list: thumbnail, episode count, progress. */
/** "Mark season watched" / "Mark season unwatched", depending on whether it's all watched. */
@Composable
internal fun SeasonWatchedButton(episodes: List<VideoEntity>, onSet: (Boolean) -> Unit) {
    val allWatched = episodes.isNotEmpty() && episodes.all { it.watched }
    var confirm by remember { mutableStateOf(false) }
    GhostButton(
        if (allWatched) "Mark season unwatched" else "Mark season watched",
        icon = if (allWatched) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
        modifier = Modifier.fillMaxWidth(),
    ) { if (allWatched) confirm = true else onSet(true) }
    if (confirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Palette.Night,
            title = { Text("Mark the whole season unwatched?") },
            text = { Text("This clears watched for all ${episodes.size} episodes.", color = Palette.TextDim) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { onSet(false); confirm = false }) { Text("Mark unwatched", color = Palette.Coral) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirm = false }) { Text("Cancel", color = Palette.TextDim) } },
        )
    }
}

/**
 * Find torrents for a show: which of its missing episodes (all, some seasons or groups, or a
 * range counted straight through), and whether you choose them or Riptide picks and adds them.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun FindTorrentsDialog(
    missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>,
    groupLabel: (Int?) -> String,
    groupOf: (io.github.aeradawn.riptide.EpisodeGuide.Entry) -> Int?,
    onDismiss: () -> Unit,
    onFind: (List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, Boolean) -> Unit,
) {
    var what by remember { mutableStateOf("ALL") }
    val groups = remember(missing) { missing.mapNotNull { groupOf(it) }.distinct().sorted() }
    val chosen = remember { androidx.compose.runtime.mutableStateListOf<Int>() }
    val lowest = missing.minOfOrNull { it.absolute } ?: 1
    val highest = missing.maxOfOrNull { it.absolute } ?: 1
    var from by remember { mutableStateOf(lowest.toString()) }
    var to by remember { mutableStateOf(highest.toString()) }
    var auto by remember { mutableStateOf(true) }
    val picked = when (what) {
        "GROUPS" -> missing.filter { groupOf(it) in chosen }
        "RANGE" -> {
            val a = from.toIntOrNull() ?: lowest; val b = to.toIntOrNull() ?: highest
            missing.filter { it.absolute in minOf(a, b)..maxOf(a, b) }
        }
        else -> missing
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Night,
        title = { Text("Find torrents") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Which episodes", style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Everything missing (${missing.size})", selected = what == "ALL") { what = "ALL" }
                    if (groups.size > 1) Chip(if (groupLabel(groups.first()).startsWith("Season")) "Some seasons" else "Some groups", selected = what == "GROUPS") { what = "GROUPS" }
                    Chip("A range of episodes", selected = what == "RANGE") { what = "RANGE" }
                }
                if (what == "GROUPS") androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { g ->
                        Chip("${groupLabel(g)} (${missing.count { groupOf(it) == g }})", selected = g in chosen) { if (g in chosen) chosen -= g else chosen += g }
                    }
                }
                if (what == "RANGE") {
                    Text("Counted straight through every season ($lowest–$highest are missing).", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(from, { from = it.filter(Char::isDigit).take(5) }, label = { Text("From") }, singleLine = true, modifier = Modifier.weight(1f))
                        androidx.compose.material3.OutlinedTextField(to, { to = it.filter(Char::isDigit).take(5) }, label = { Text("To") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
                Text("How", style = MaterialTheme.typography.labelLarge, color = Palette.TextDim)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Pick for me", selected = auto) { auto = true }
                    Chip("Let me choose", selected = !auto) { auto = false }
                }
                Text(
                    if (auto) "Riptide searches your sites and adds the best-seeded torrents in your preferred quality, packs first, to cover what's missing."
                    else "Riptide searches your sites and lists what it finds, with its picks at the top; you choose what to add.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = picked.isNotEmpty(), onClick = { onFind(picked, auto) }) {
                Text(if (picked.isEmpty()) "Nothing chosen" else "Find ${picked.size} episode${if (picked.size == 1) "" else "s"}", color = if (picked.isEmpty()) Palette.TextFaint else Palette.Coral)
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextDim) } },
    )
}

/** Group key for episodes the listing doesn't number (kept in their season). */
internal const val UNNUMBERED = 100_000

@Composable
internal fun SeasonCard(
    season: Int,
    episodes: List<VideoEntity>,
    missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry> = emptyList(),
    onFind: () -> Unit = {},
    media: MediaEntity,
    isUpNext: Boolean,
    modifier: Modifier = Modifier,
    /** "Season 2", or "Episodes 51–100" for anime in groups. */
    title: String = "Season $season",
    /** On the thumbnail: "S2", or "51–100". */
    short: String = "S$season",
    onToggleWatched: ((Boolean) -> Unit)? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val watched = episodes.count { it.watched }
    val thumb = (episodes.firstOrNull { !it.watched } ?: episodes.firstOrNull())?.stillUrl ?: missing.firstOrNull()?.stillUrl
    // A season none of your torrents have: greyed out.
    val absent = episodes.isEmpty()
    Row(
        modifier
            .graphicsLayer { alpha = if (absent && !selected) 0.55f else 1f }
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(18)))
            .background(Palette.Night)
            .border(if (selected) 3.dp else 1.dp, if (selected) Palette.Coral else Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(18)))
            .bouncyClickable(pressedScale = 0.97f, onLongClick = onLongClick, onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(132.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(r(12)))
        ) {
            PosterImage(media, Modifier.fillMaxSize(), textSize = 11)
            NetImage(thumb ?: media.backdropUrl, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Palette.Scrim.copy(alpha = 0.25f)))
            SelectionMark(selecting, selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
            Text(
                short,
                color = Color.White,
                style = if (short.length > 4) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (isUpNext && watched < episodes.size) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(CircleShape).background(BrandGradientH).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("Up next", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            val gone = missing.count { it.aired }
            val upcoming = missing.size - gone
            Text(
                if (absent) listOfNotNull(
                    gone.takeIf { it > 0 }?.let { "$it episode${if (it == 1) "" else "s"} · not in your torrents" },
                    upcoming.takeIf { it > 0 }?.let { "$it to air" + (missing.firstOrNull { !it.aired }?.airDate?.let { d -> " from $d" } ?: "") },
                ).joinToString(" · ")
                else "${episodes.size} episode${if (episodes.size == 1) "" else "s"}" +
                    (if (watched == episodes.size && watched > 0) " · all watched" else if (watched > 0) " · $watched watched" else "") +
                    (if (gone > 0) " · $gone missing" else "") + (if (upcoming > 0) " · $upcoming to air" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextDim,
            )
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Palette.Haze)
            ) {
                if (episodes.isNotEmpty() && watched > 0) {
                    Box(Modifier.fillMaxWidth(watched.toFloat() / episodes.size).height(4.dp).clip(CircleShape).background(BrandGradientH))
                }
            }
        }
        if (missing.any { it.aired } && !selecting) {
            Icon(
                Icons.Rounded.TravelExplore,
                "Find torrents for this season",
                tint = Palette.Coral,
                modifier = Modifier.padding(start = 8.dp).size(26.dp).bouncyClickable(onClick = onFind),
            )
        }
        if (onToggleWatched != null && episodes.isNotEmpty()) {
            val all = episodes.all { it.watched }
            Icon(
                Icons.Rounded.DoneAll,
                if (all) "Season watched" else "Mark season watched",
                tint = if (all) Palette.Mint else Palette.Text.copy(alpha = 0.25f),
                modifier = Modifier.padding(start = 8.dp).size(26.dp).bouncyClickable { onToggleWatched(!all) },
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextFaint, modifier = Modifier.padding(start = 6.dp))
    }
}


/** "12 episodes not in your torrents · next: S03E04 airs Mar 3, 2027", with a button to find them. */
@Composable
internal fun MissingSummary(missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, anime: Boolean, onFind: () -> Unit) {
    val gone = missing.filter { it.aired }
    val next = missing.filter { !it.aired && it.airsAt != null }.minByOrNull { it.airsAt!! }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            listOfNotNull(
                gone.size.takeIf { it > 0 }?.let { "$it episode${if (it == 1) "" else "s"} not in your torrents" },
                next?.let { if (anime) "next: episode ${it.absolute} airs ${it.airDate}" else "next: S%02dE%02d airs %s".format(it.season, it.episode, it.airDate) },
            ).joinToString(" · ").replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextDim,
        )
        if (gone.isNotEmpty()) FindMissingButton(gone, onFind)
    }
}

@Composable
internal fun FindMissingButton(missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, onFind: () -> Unit) {
    val n = missing.count { it.aired }
    Chip("Find torrents for $n missing episode${if (n == 1) "" else "s"}", selected = false, icon = Icons.Rounded.TravelExplore, onClick = onFind)
}

/** An episode no torrent has (or one still to air): greyed, with a button to find it. */
@Composable
internal fun MissingEpisodeRow(
    e: io.github.aeradawn.riptide.EpisodeGuide.Entry,
    m: MediaEntity,
    modifier: Modifier = Modifier,
    /** Inside a pack's range but not in it: usually a special (crossover) batches leave out. */
    skipped: Boolean = false,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onFind: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().bouncyClickable(pressedScale = 0.97f, onLongClick = onLongClick, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(148.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(r(12)))
                .selectedOutline(selected)
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f }) {
                PosterImage(m, Modifier.fillMaxSize(), textSize = 11)
                NetImage(e.stillUrl ?: m.backdropUrl, Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxSize().background(Palette.Scrim.copy(alpha = 0.35f)))
            Icon(
                if (e.aired) Icons.Rounded.TravelExplore else Icons.Rounded.Schedule, null,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.Center).size(22.dp),
            )
            SelectionMark(selecting, selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).graphicsLayer { alpha = 0.6f }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("EPISODE ${if (m.anime) e.absolute else e.episode}", style = CaptionStyle, color = Palette.TextFaint)
            Text(e.title, style = MaterialTheme.typography.titleSmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (!e.aired) "Airs ${e.airDate}"
                else io.github.aeradawn.riptide.WatchHistory.mark(m, e.season, e.episode)?.let { k ->
                    // Watched before its torrent was removed: kept for when it's added again.
                    if (k.watched) "Watched · not in your torrents" else "Stopped at ${formatDuration(k.positionMs)} · not in your torrents"
                } ?: ((if (skipped) "Special · not in your pack" else "Not in your torrents") + (e.airDate?.let { " · aired $it" } ?: "")),
                style = MaterialTheme.typography.bodySmall,
                color = if (e.aired) Palette.TextFaint else Palette.Amber,
            )
        }
        if (e.aired && !selecting) {
            Icon(
                Icons.Rounded.TravelExplore,
                "Find torrents for this episode",
                tint = Palette.Coral,
                modifier = Modifier.padding(start = 8.dp).size(26.dp).bouncyClickable(onClick = onFind),
            )
        }
    }
}

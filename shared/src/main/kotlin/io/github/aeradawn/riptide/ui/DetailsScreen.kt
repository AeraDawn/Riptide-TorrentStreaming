package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.key
import io.github.aeradawn.riptide.Platform

import androidx.compose.material.icons.rounded.Add
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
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

@Composable
fun DetailsScreen(
    mediaId: Long,
    onBack: () -> Unit,
    /** Opens the match screen for this title (its id: a title added from a preview has a new one). */
    onFixMatch: (Long) -> Unit,
    onFind: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // A title from the catalogue that isn't in the library yet (a negative id) becomes a
    // library one when it's added: the page carries on with that id.
    var currentId by remember(mediaId) { mutableStateOf(mediaId) }
    val preview = io.github.aeradawn.riptide.Previews.isPreview(currentId)
    var media by remember { mutableStateOf<MediaEntity?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(currentId) {
        (if (preview) io.github.aeradawn.riptide.Previews.media(currentId) else Library.dao.media(currentId)).collect { media = it; loaded = true }
    }
    LaunchedEffect(loaded, media) { if (loaded && media == null) onBack() }

    val allVideos by remember(currentId) { Library.dao.videosFor(currentId) }.collectAsState(initial = emptyList())
    val torrents by Library.torrents.collectAsState()
    // One copy of each episode, even when several torrents have it.
    val videos = remember(allVideos, torrents) { io.github.aeradawn.riptide.Duplicates.visible(allVideos, torrents) }
    val duplicateCount = allVideos.size - videos.size
    var dupePlan by remember { mutableStateOf<io.github.aeradawn.riptide.Duplicates.Plan?>(null) }
    val matching by Library.matching.collectAsState()
    val preparing by Playback.preparing.collectAsState()
    val m = media ?: run { Box(Modifier.fillMaxSize().background(Palette.Ink)); return }

    val episodes = videos.filter { it.episode != null }
    // Press and hold an episode or season to select; see SelectionBar.
    val selection = rememberSelection<String>()
    fun selectedVideos() = videos.filter { it.key in selection }
    // Episodes no torrent has (and ones still to air), from the show's listing, greyed out.
    val showMissing = io.github.aeradawn.riptide.Settings.current.showMissingEpisodes
    var guide by remember(currentId) { mutableStateOf<List<io.github.aeradawn.riptide.EpisodeGuide.Entry>>(emptyList()) }
    // Every show: the listing names the episodes and gives their pictures (filled in below when
    // they didn't come at match time), numbers anime straight through, and lists what's missing.
    val needGuide = m.kind == Kind.SHOW
    // Keyed by the page's id too: adding a previewed title gives it a new id (and a fresh,
    // empty guide) while its IMDb id stays the same. A long listing that doesn't come (One
    // Piece's is over a thousand episodes) is asked for again a few times.
    LaunchedEffect(currentId, m.imdbId, m.kind, needGuide) {
        if (!needGuide) { guide = emptyList(); return@LaunchedEffect }
        for (attempt in 0 until 4) {
            val g = io.github.aeradawn.riptide.EpisodeGuide.forMedia(m)
            if (g.isNotEmpty()) { guide = g; return@LaunchedEffect }
            if (m.kind != Kind.SHOW || m.imdbId == null) return@LaunchedEffect
            kotlinx.coroutines.delay(5_000L * (attempt + 1))
        }
    }
    // Episodes without their name or picture (the listing didn't come when they were added or
    // matched): filled in from it now. Only what's different is written.
    val episodeKeys = remember(episodes) { episodes.map { Triple(it.key, it.season, it.episode) to (it.episodeTitle to it.stillUrl) } }
    LaunchedEffect(guide, episodeKeys) {
        if (preview || guide.isEmpty() || episodes.isEmpty()) return@LaunchedEffect
        val byKey = guide.associateBy { it.season to it.episode }
        val stale = episodes.any { v ->
            val e = byKey[(v.season ?: 1) to v.episode] ?: return@any (v.season ?: 1) == 1 // anime numbered straight through, not yet mapped
            v.episodeTitle != e.title || (e.stillUrl != null && v.stillUrl != e.stillUrl)
        }
        if (stale) runCatching { Library.fillEpisodesFromGuide(m.id, guide) }
    }
    val missing = remember(guide, episodes, showMissing) {
        if (!showMissing) return@remember emptyList()
        val have = episodes.map { (it.season ?: 1) to it.episode }.toSet()
        guide.filter { (it.season to it.episode) !in have }
    }
    // Anime in groups of episodes (1–50, 51–100…) instead of seasons, when that look is on:
    // long anime is numbered straight through, and its "seasons" are often arbitrary.
    val looks = io.github.aeradawn.riptide.Settings.current
    val groupSize = looks.animeGroupSize.coerceAtLeast(10)
    val absOf = remember(guide) { guide.associate { (it.season to it.episode) to it.absolute } }
    val maxAbs = remember(absOf) { absOf.values.maxOrNull() ?: 0 }
    val grouped = m.kind == Kind.SHOW && m.anime && looks.animeEpisodeGroups && absOf.isNotEmpty()
    fun absoluteOf(s: Int?, e: Int?): Int? = e?.let { absOf[(s ?: 1) to it] }
    /** The season, or with groups on the group (1 = episodes 1–50); episodes the listing doesn't know stay in their season (100000 + season). */
    fun groupOf(s: Int?, e: Int?): Int? = if (!grouped) s else absoluteOf(s, e)?.let { (it - 1) / groupSize + 1 } ?: s?.let { UNNUMBERED + it }
    fun vGroup(v: VideoEntity) = groupOf(v.season, v.episode)
    fun eGroup(e: io.github.aeradawn.riptide.EpisodeGuide.Entry) = groupOf(e.season, e.episode)
    fun groupLabel(g: Int?): String = when {
        g == null -> "Episodes"
        !grouped -> "Season $g"
        g >= UNNUMBERED -> "Season ${g - UNNUMBERED}"
        else -> "Episodes ${(g - 1) * groupSize + 1}–${minOf(g * groupSize, maxAbs)}"
    }
    fun groupShort(g: Int): String = when {
        !grouped -> "S$g"
        g >= UNNUMBERED -> "S${g - UNNUMBERED}"
        else -> "${(g - 1) * groupSize + 1}–${minOf(g * groupSize, maxAbs)}"
    }
    fun missingIn(s: Int?) = missing.filter { eGroup(it) == s }
    // Not in the library yet: "Add to library" first; then finding torrents opens a dialog
    // (choose them yourself, or have Riptide pick; everything missing, some seasons, a range).
    var addingTitle by remember { mutableStateOf(false) }
    var findDialog by remember { mutableStateOf(false) }
    fun addToLibrary() {
        if (!preview || addingTitle) return
        addingTitle = true
        scope.launch {
            runCatching { io.github.aeradawn.riptide.Previews.add(currentId) }
                .onSuccess { currentId = it }
                .onFailure { io.github.aeradawn.riptide.TorrentEngine.note("APP", "Couldn't add ${m.title}: ${it.message}") }
            addingTitle = false
        }
    }
    /** Open the torrent search for these missing episodes (the ones already aired); [auto]: Riptide adds its picks. */
    fun findMissing(list: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, auto: Boolean = false) {
        if (preview) { addToLibrary(); return }
        val aired = list.filter { it.aired }
        if (aired.isEmpty()) return
        val t = io.github.aeradawn.riptide.search.EpisodeFinder.Target(
            titles = listOf(m.title, m.detectedTitle).filter { it.isNotBlank() }.distinct(),
            wanted = aired.map { it.season to it.episode },
            absolute = guide.associate { (it.season to it.episode) to it.absolute },
            anime = m.anime,
            seasonSizes = guide.groupingBy { it.season }.eachCount(),
            year = m.year,
            mediaId = m.id,
            auto = auto,
        )
        onFind(io.github.aeradawn.riptide.search.EpisodeFinder.prepare(t))
    }
    /** Torrents for everything missing (a show), or for the film. */
    fun findAll() {
        if (preview) { addToLibrary(); return }
        if (m.kind == Kind.SHOW && missing.any { it.aired }) { findDialog = true; return }
        else onFind(listOfNotNull(m.title, m.year?.toString()).joinToString(" "))
    }
    // Just added by name: start looking for torrents straight away (once its episode list is in).
    LaunchedEffect(m.id, guide.size) {
        if (AddByName.findFor != m.id) return@LaunchedEffect
        if (m.kind == Kind.SHOW && guide.isEmpty()) { kotlinx.coroutines.delay(8_000) }
        if (AddByName.findFor != m.id) return@LaunchedEffect
        AddByName.findFor = null
        findAll()
    }
    fun seasonKeys(sn: Int) = episodes.filter { vGroup(it) == sn }.map { it.key } + missingIn(sn).map { it.key }
    val seasons = (episodes.mapNotNull { vGroup(it) } + missing.mapNotNull { eGroup(it) }).distinct().sorted()
    /** One season's episodes, the ones you have and the missing ones, in order. */
    fun seasonItems(sn: Int?): List<Any> =
        (episodes.filter { vGroup(it) == sn } + missingIn(sn)).sortedBy {
            if (it is VideoEntity) (if (grouped) absoluteOf(it.season, it.episode) else null) ?: it.episode ?: 0
            else (it as io.github.aeradawn.riptide.EpisodeGuide.Entry).let { e -> if (grouped) e.absolute else e.episode }
        }
    /** Marks a season (or group of episodes) watched or not. */
    fun markGroup(g: Int, all: Boolean) {
        scope.launch {
            if (grouped) Library.setWatched(episodes.filter { vGroup(it) == g }, all) else Library.setSeasonWatched(m.id, g, all)
        }
    }
    var season by rememberSaveable(currentId) { mutableStateOf<Int?>(null) }
    // Season list (default) vs tabs; in list mode, which season's episodes are open.
    val seasonList = io.github.aeradawn.riptide.Settings.current.seasonStyle != "TABS"
    var openSeason by rememberSaveable(currentId) { mutableStateOf<Int?>(null) }
    var seasonToClear by remember { mutableStateOf<Int?>(null) }
    BackHandler(enabled = seasonList && openSeason != null) { openSeason = null }
    val upNext = remember(videos) { pickUpNext(m, videos) }
    // Get the swarm for what you'll most likely play moving before you press play.
    LaunchedEffect(upNext?.infoHash, upNext?.fileIndex) { upNext?.let { io.github.aeradawn.riptide.TorrentEngine.warmUp(it.infoHash, it.fileIndex) } }
    LaunchedEffect(seasons, upNext) { if (season == null || season !in seasons) season = upNext?.let { vGroup(it) } ?: seasons.firstOrNull() }

    /** One row of a season: an episode you have, or a missing / upcoming one (greyed). */
    val episodeItem: @Composable (Int, Any) -> Unit = { i, x ->
        when (x) {
            is VideoEntity -> EpisodeRow(
                x, m,
                preparing = preparing == "${x.infoHash}:${x.fileIndex}",
                modifier = Modifier.entrance(i),
                selecting = selection.active,
                selected = x.key in selection,
                onLongClick = { selection.toggle(x.key) },
                onToggleWatched = { scope.launch { Library.setWatched(x, !x.watched) } },
            ) { selection.click(x.key) { Playback.play(x) } }
            is io.github.aeradawn.riptide.EpisodeGuide.Entry -> MissingEpisodeRow(
                x, m,
                modifier = Modifier.entrance(i),
                selecting = selection.active,
                selected = x.key in selection,
                onLongClick = { selection.toggle(x.key) },
                onFind = { findMissing(listOf(x)) },
            ) { selection.click(x.key) { findMissing(listOf(x)) } }
            else -> {}
        }
    }

    val listState = rememberLazyListState()
    val heroScroll by remember { derivedStateOf { if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else 2000 } }
    var confirmRemove by remember { mutableStateOf(false) }
    var showTorrents by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item { Hero(m, heroScroll) }

            item {
                Column(Modifier.desktopContent().padding(horizontal = edge), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (io.github.aeradawn.riptide.Settings.current.showRatings) RatingBadges(m)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val v = upNext
                        // Nothing to play yet (added by name, or its torrents removed): find some.
                        if (preview) {
                            GradientButton("Add to library", modifier = Modifier.weight(1f), icon = Icons.Rounded.Add, loading = addingTitle) { addToLibrary() }
                        } else if (v == null) {
                            GradientButton("Find torrents", modifier = Modifier.weight(1f), icon = Icons.Rounded.TravelExplore) { findAll() }
                        } else {
                        val label = when {
                            v == null -> "No video"
                            v.positionMs > 0 -> "Resume ${if (m.kind == Kind.SHOW) io.github.aeradawn.riptide.EpisodeGuide.label(v, m) + " · " else ""}${formatDuration(v.positionMs)}"
                            m.kind == Kind.SHOW -> "Play ${io.github.aeradawn.riptide.EpisodeGuide.label(v, m)}"
                            else -> "Play"
                        }
                        GradientButton(
                            label,
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.PlayArrow,
                            enabled = v != null,
                            loading = v != null && preparing == "${v.infoHash}:${v.fileIndex}",
                        ) { v?.let { Playback.play(it) } }
                        }
                        m.trailerKey?.let { key ->
                            GhostButton("Trailer", Icons.Rounded.Theaters) {
                                Platform.openUrl("https://www.youtube.com/watch?v=$key")
                            }
                        }
                    }
                    MatchNotice(m, m.id in matching, { onFixMatch(m.id) }, onOpenSettings)
                    m.awards?.let { awards ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.EmojiEvents, null, tint = Palette.Amber, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(awards, style = MaterialTheme.typography.labelLarge, color = Palette.Amber)
                        }
                    }
                    m.tagline?.let {
                        Text("“$it”", style = MaterialTheme.typography.titleMedium, fontStyle = FontStyle.Italic, color = Palette.TextDim)
                    }
                    m.overview?.let { ExpandableText(it) }
                    if (missing.isNotEmpty() && !preview) MissingSummary(missing, m.anime) { findDialog = true }
                }
            }

            if (m.kind == Kind.SHOW && seasons.size > 1 && seasonList) {
                item {
                    AnimatedContent(
                        targetState = openSeason,
                        transitionSpec = {
                            val opening = targetState != null
                            (slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 512f)) { if (opening) it / 2 else -it / 2 } + fadeIn()) togetherWith
                                (slideOutHorizontally(tween(150)) { if (opening) -it / 3 else it / 3 } + fadeOut(tween(110)))
                        },
                        label = "seasons",
                    ) { open ->
                        if (open == null) {
                            Column(Modifier.desktopContent().padding(start = edge, end = edge, top = 26.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionCaption(if (grouped) "Episodes" else "Seasons")
                                seasons.forEachIndexed { i, sn ->
                                    SeasonCard(
                                        season = sn,
                                        episodes = episodes.filter { vGroup(it) == sn }.sortedBy { it.episode },
                                        missing = missingIn(sn),
                                        onFind = { findMissing(missingIn(sn)) },
                                        media = m,
                                        isUpNext = upNext?.let { vGroup(it) } == sn,
                                        title = groupLabel(sn),
                                        short = groupShort(sn),
                                        modifier = Modifier.entrance(i),
                                        onToggleWatched = { all ->
                                            if (all) markGroup(sn, true) else seasonToClear = sn
                                        },
                                        selecting = selection.active,
                                        selected = seasonKeys(sn).let { l -> l.isNotEmpty() && l.all { it in selection } },
                                        onLongClick = { selection.toggleAll(seasonKeys(sn)) },
                                    ) {
                                        if (selection.active) selection.toggleAll(seasonKeys(sn)) else openSeason = sn
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.desktopContent().padding(start = edge, end = edge, top = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Chip(if (grouped) "All episodes" else "All seasons", selected = false, icon = Icons.AutoMirrored.Rounded.ArrowBack) { openSeason = null }
                                    Spacer(Modifier.width(12.dp))
                                    val list = episodes.filter { vGroup(it) == open }
                                    Text(groupLabel(open), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                    if (list.isNotEmpty()) Text("${list.count { it.watched }}/${list.size} watched", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                                }
                                val owned = episodes.filter { vGroup(it) == open }
                                if (owned.isNotEmpty()) {
                                    SeasonWatchedButton(owned) { all -> markGroup(open, all) }
                                    DownloadGroupButton(owned, "season")
                                }
                                if (missingIn(open).any { it.aired }) FindMissingButton(missingIn(open)) { findMissing(missingIn(open)) }
                                EpisodeGrid(seasonItems(open)) { i, x -> episodeItem(i, x) }
                            }
                        }
                    }
                }
            } else if (m.kind == Kind.SHOW && seasons.isNotEmpty()) {
                item {
                    Column(Modifier.desktopContent().padding(top = 26.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionCaption("Episodes", Modifier.padding(horizontal = edge))
                        LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons) { s ->
                                val list = episodes.filter { vGroup(it) == s }
                                val watched = list.count { it.watched }
                                Chip(if (list.isEmpty()) "${groupLabel(s)} · none yet" else "${groupLabel(s)} · $watched/${list.size}", selected = s == season) { season = s }
                            }
                        }
                    }
                }
                item {
                    AnimatedContent(
                        targetState = season,
                        transitionSpec = {
                            val dir = if ((targetState ?: 0) > (initialState ?: 0)) 1 else -1
                            (slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 480f)) { it / 3 * dir } + fadeIn()) togetherWith
                                (slideOutHorizontally(tween(140)) { -it / 3 * dir } + fadeOut(tween(100)))
                        },
                        label = "season",
                    ) { s ->
                        Column(Modifier.desktopContent().padding(horizontal = edge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            val seasonList = episodes.filter { vGroup(it) == s }
                            if (s != null && seasonList.isNotEmpty()) {
                                SeasonWatchedButton(seasonList) { all -> markGroup(s, all) }
                                DownloadGroupButton(seasonList, "season")
                            }
                            if (missingIn(s).any { it.aired }) FindMissingButton(missingIn(s)) { findMissing(missingIn(s)) }
                            EpisodeGrid(seasonItems(s)) { i, x -> episodeItem(i, x) }
                        }
                    }
                }
            }

            val extras = if (m.kind == Kind.SHOW) videos.filter { it.episode == null } else videos.drop(0).sortedByDescending { it.size }.drop(1)
            if (extras.isNotEmpty()) {
                item {
                    Column(Modifier.desktopContent().padding(horizontal = edge, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionCaption(if (m.kind == Kind.SHOW) "Other videos" else "Extras")
                        extras.forEach { v ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(r(14)))
                                    .background(Palette.Night)
                                    .bouncyClickable(pressedScale = 0.97f) { Playback.play(v) }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = Palette.Coral)
                                Spacer(Modifier.width(10.dp))
                                Text(v.fileName, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(formatBytes(v.size), color = Palette.TextFaint, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            item {
                val sources = torrents.filter { t -> allVideos.any { it.infoHash == t.infoHash } }
                if (sources.isNotEmpty()) {
                    Column(Modifier.desktopContent().padding(horizontal = edge, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionCaption("Source")
                        sources.forEach { SourceRow(it) }
                        if (duplicateCount > 0) {
                            Text(
                                "$duplicateCount episode${if (duplicateCount == 1) " is" else "s are"} in more than one torrent; only one copy of each is shown.",
                                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                            )
                            Chip("Remove duplicates", selected = false, icon = Icons.Rounded.Delete) {
                                scope.launch { dupePlan = io.github.aeradawn.riptide.Duplicates.plan(m.id) }
                            }
                        }
                    }
                }
            }
        }

        // Floating top bar: title fades in once the hero scrolls away.
        val barAlpha = ((heroScroll - 600) / 200f).coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxWidth()
                .background(Palette.Ink.copy(alpha = 0.92f * barAlpha))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            BackButton(Modifier.align(Alignment.CenterStart), onBack)
            Text(
                m.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 60.dp).graphicsLayer { alpha = barAlpha },
            )
            // Not in the library yet: nothing to favourite, download or remove.
            if (!preview) Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                // Favourite: shown in a row at the top of the Shows / Movies / Anime pages.
                val favKeys by io.github.aeradawn.riptide.Favorites.keys.collectAsState()
                val fav = io.github.aeradawn.riptide.Favorites.isFavorite(m, favKeys)
                CircleIconButton(
                    if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (fav) "Remove from favourites" else "Add to favourites",
                ) { io.github.aeradawn.riptide.Favorites.toggle(m) }
                Spacer(Modifier.width(6.dp))
                Box {
                var menu by remember { mutableStateOf(false) }
                CircleIconButton(Icons.Rounded.MoreVert, "More") { menu = true }
                DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = Palette.Dusk) {
                    DropdownMenuItem(
                        text = { Text(if (m.kind == Kind.SHOW) "Download every episode" else "Download") },
                        leadingIcon = { Icon(Icons.Rounded.Download, null) },
                        onClick = { menu = false; scope.launch { io.github.aeradawn.riptide.DownloadPins.download(if (m.kind == Kind.SHOW) videos.filter { it.episode != null } else videos.sortedByDescending { it.size }.take(1)) } },
                    )
                    DropdownMenuItem(
                        text = { Text("Find more torrents") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        onClick = { menu = false; onFind(m.title) },
                    )
                    DropdownMenuItem(
                        text = { Text("Fix match") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; onFixMatch(m.id) },
                    )
                    m.imdbId?.let { imdb ->
                        DropdownMenuItem(
                            text = { Text("Refresh details") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                            onClick = {
                                menu = false
                                scope.launch { runCatching { Library.applyMatch(m.id, imdb, m.kind, m.matchState == MatchState.MANUAL) } }
                            },
                        )
                    }
                    if (videos.isNotEmpty()) DropdownMenuItem(
                        text = { Text("Remove a torrent…", color = Palette.Coral) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Palette.Coral) },
                        onClick = { menu = false; showTorrents = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove from library", color = Palette.Coral) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = Palette.Coral) },
                        onClick = { menu = false; confirmRemove = true },
                    )
                }
            }
            }
        }
        SelectionBar(
            selection,
            listOf(
                *(if (selection.items.any { it.startsWith("missing:") }) arrayOf(SelectionAction("Find torrents") {
                    val keys = selection.items.toSet()
                    findMissing(missing.filter { it.key in keys })
                    selection.clear()
                }) else emptyArray<SelectionAction>()),
                SelectionAction("Mark watched") { val v = selectedVideos(); scope.launch { Library.setWatched(v, true) } },
                SelectionAction("Mark unwatched") { val v = selectedVideos(); scope.launch { Library.setWatched(v, false) } },
                SelectionAction("Download") { val v = selectedVideos(); scope.launch { io.github.aeradawn.riptide.DownloadPins.download(v) } },
                SelectionAction(
                    "Remove from library",
                    confirm = "Removes the selected episodes from your library (and their downloads, when nothing else uses the torrent).",
                ) { val v = selectedVideos(); scope.launch { Library.removeVideos(v) } },
            ) + io.github.aeradawn.riptide.selftest.selfTestActions({ selectedVideos() }, m.title),
            onSelectAll = { selection.toggleAll(videos.map { it.key } + missing.map { it.key }) },
        )
    }

    if (showTorrents) SourceTorrentsDialog(m.id, m.title) { showTorrents = false }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = Palette.Dusk,
            title = { Text("Remove ${m.title}?") },
            text = { Text("This deletes its torrents and any downloaded video from this ${Platform.deviceName}.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    scope.launch { Library.remove(m.id) }
                }) { Text("Remove", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }

    dupePlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { dupePlan = null },
            containerColor = Palette.Sheet,
            title = { Text("Remove duplicates?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (plan.isEmpty) "Nothing to remove." else io.github.aeradawn.riptide.Duplicates.describe(plan))
                    plan.torrents.take(6).forEach { (_, name) -> Text("• $name", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (!plan.isEmpty) Text("Season packs and the copies you've watched are kept; watched marks and resume points carry over.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                }
            },
            confirmButton = {
                TextButton(onClick = { val p = plan; dupePlan = null; if (!p.isEmpty) scope.launch { io.github.aeradawn.riptide.Duplicates.apply(p) } }) { Text(if (plan.isEmpty) "OK" else "Remove", color = Palette.Coral) }
            },
            dismissButton = { if (!plan.isEmpty) TextButton(onClick = { dupePlan = null }) { Text("Cancel") } },
        )
    }

    if (findDialog) FindTorrentsDialog(
        missing = missing.filter { it.aired },
        groupLabel = { g -> groupLabel(g) },
        groupOf = { e -> eGroup(e) },
        onDismiss = { findDialog = false },
    ) { list, auto -> findDialog = false; findMissing(list, auto) }
    seasonToClear?.let { sn ->
        AlertDialog(
            onDismissRequest = { seasonToClear = null },
            containerColor = Palette.Dusk,
            title = { Text("Mark season $sn unwatched?") },
            text = { Text("This clears watched for every episode in the season.") },
            confirmButton = {
                TextButton(onClick = {
                    seasonToClear = null
                    markGroup(sn, false)
                }) { Text("Mark unwatched", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { seasonToClear = null }) { Text("Cancel") } },
        )
    }
}

/** The video the big Play button plays: in-progress first, then the next unwatched episode. */
private fun pickUpNext(m: MediaEntity, videos: List<VideoEntity>): VideoEntity? {
    if (videos.isEmpty()) return null
    if (m.kind == Kind.MOVIE) return videos.maxByOrNull { it.size }
    val eps = videos.filter { it.episode != null }.sortedWith(compareBy({ it.season ?: 0 }, { it.episode }))
    if (eps.isEmpty()) return videos.first()
    // Where everything before is watched: the first unwatched episode in order (resuming it if
    // it was started), even if a later episode was watched or started out of order.
    return eps.firstOrNull { !it.watched } ?: eps.first()
}

/** Side margin of the page: roomier on a PC. */
private val edge get() = if (Platform.isDesktop) 32.dp else 20.dp

/** Episodes as a list, or two columns when the window is wide. */
@Composable
private fun <T> EpisodeGrid(list: List<T>, row: @Composable (Int, T) -> Unit) {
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
private fun Hero(m: MediaEntity, scroll: Int) {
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
                .padding(horizontal = edge, vertical = 8.dp),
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
private fun MatchNotice(m: MediaEntity, matching: Boolean, onFixMatch: () -> Unit, onOpenSettings: () -> Unit) {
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
private fun NoticeCard(icon: @Composable () -> Unit, title: String, body: String, action: String, onAction: () -> Unit) {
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
private fun ExpandableText(text: String) {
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
private fun EpisodeRow(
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
private fun SourceRow(t: TorrentEntity) {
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
private fun SeasonWatchedButton(episodes: List<VideoEntity>, onSet: (Boolean) -> Unit) {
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
private fun FindTorrentsDialog(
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
private const val UNNUMBERED = 100_000

@Composable
private fun SeasonCard(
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
private fun MissingSummary(missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, anime: Boolean, onFind: () -> Unit) {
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
private fun FindMissingButton(missing: List<io.github.aeradawn.riptide.EpisodeGuide.Entry>, onFind: () -> Unit) {
    val n = missing.count { it.aired }
    Chip("Find torrents for $n missing episode${if (n == 1) "" else "s"}", selected = false, icon = Icons.Rounded.TravelExplore, onClick = onFind)
}

/** An episode no torrent has (or one still to air): greyed, with a button to find it. */
@Composable
private fun MissingEpisodeRow(
    e: io.github.aeradawn.riptide.EpisodeGuide.Entry,
    m: MediaEntity,
    modifier: Modifier = Modifier,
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
                } ?: ("Not in your torrents" + (e.airDate?.let { " · aired $it" } ?: "")),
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

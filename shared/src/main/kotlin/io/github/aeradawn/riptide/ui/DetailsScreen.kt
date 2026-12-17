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

@Composable
fun DetailsScreen(
    mediaId: Long,
    onBack: () -> Unit,
    /** Opens the match screen for this title (its id: a title added from a preview has a new one). */
    onFixMatch: (Long) -> Unit,
    onFind: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    /** Opens another title's page (Related and Cast tabs). */
    onOpenTitle: (Long) -> Unit = {},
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
            if (g.isNotEmpty()) {
                guide = g
                // Anime: Kitsu's episode pictures come after the listing shows (A4).
                if (m.anime) {
                    guide = io.github.aeradawn.riptide.EpisodeGuide.withAnimePictures(m, g)
                    // Pictures keep coming in the background (A4): redraw as they're saved.
                    io.github.aeradawn.riptide.AnimeStills.changed.collect { id ->
                        if (id == m.imdbId) guide = io.github.aeradawn.riptide.EpisodeGuide.withAnimePictures(m, g)
                    }
                }
                return@LaunchedEffect
            }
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
    // Anime: an episode a pack skips in the middle of its range (crossover specials, which
    // batches often leave out) is shown as skipped, not counted or searched as missing.
    val skipped = remember(missing, episodes, guide) {
        if (!m.anime || missing.isEmpty()) return@remember emptySet<String>()
        val abs = guide.associate { (it.season to it.episode) to it.absolute }
        val ranges = episodes.groupBy { it.infoHash }.values.filter { it.size >= 10 }
            .mapNotNull { pack -> pack.mapNotNull { abs[(it.season ?: 1) to it.episode] }.takeIf { it.isNotEmpty() }?.let { it.min()..it.max() } }
        missing.filter { e -> e.aired && ranges.any { e.absolute in it } }.map { it.key }.toSet()
    }
    val gaps = remember(missing, skipped) { missing.filter { it.key !in skipped } }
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
    fun missingIn(s: Int?) = gaps.filter { eGroup(it) == s }
    /** Rows of a group: missing and skipped episodes. */
    fun absentIn(s: Int?) = missing.filter { eGroup(it) == s }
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
            imdbId = m.imdbId,
        )
        onFind(io.github.aeradawn.riptide.search.EpisodeFinder.prepare(t))
    }
    /** Torrents for everything missing (a show), or for the film. */
    fun findAll() {
        if (preview) { addToLibrary(); return }
        if (m.kind == Kind.SHOW && gaps.any { it.aired }) { findDialog = true; return }
        else onFind(io.github.aeradawn.riptide.search.TorrentSearch.prepareFilm(listOfNotNull(m.title, m.year?.toString()).joinToString(" "), m.imdbId))
    }
    // Just added by name: start looking for torrents straight away (once its episode list is in).
    LaunchedEffect(m.id, guide.size) {
        if (AddByName.findFor != m.id) return@LaunchedEffect
        if (m.kind == Kind.SHOW && guide.isEmpty()) { kotlinx.coroutines.delay(8_000) }
        if (AddByName.findFor != m.id) return@LaunchedEffect
        AddByName.findFor = null
        findAll()
    }
    fun seasonKeys(sn: Int) = episodes.filter { vGroup(it) == sn }.map { it.key } + absentIn(sn).map { it.key }
    val seasons = (episodes.mapNotNull { vGroup(it) } + missing.mapNotNull { eGroup(it) }).distinct().sorted()
    /** One season's episodes, the ones you have and the missing ones, in order. */
    fun seasonItems(sn: Int?): List<Any> =
        (episodes.filter { vGroup(it) == sn } + absentIn(sn)).sortedBy {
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
    LaunchedEffect(upNext?.infoHash, upNext?.fileIndex) { upNext?.let { io.github.aeradawn.riptide.TorrentEngine.warmUp(it.infoHash, it.fileIndex, it.positionMs, it.durationMs) } }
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
                skipped = x.key in skipped,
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
    var showVideoPrefs by remember { mutableStateOf(false) }
    // A8: tabs above the episode list: Content, Cast, Related (films: Cast and Related only).
    val tabs = if (m.kind == Kind.SHOW) DetailsTab.entries.toList() else listOf(DetailsTab.CAST, DetailsTab.RELATED)
    var tab by rememberSaveable(currentId) { mutableStateOf(tabs.first()) }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item { Hero(m, heroScroll) }

            item {
                Column(Modifier.desktopContent().padding(horizontal = detailsEdge), verticalArrangement = Arrangement.spacedBy(18.dp)) {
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
                    if (gaps.isNotEmpty() && !preview) MissingSummary(gaps, m.anime) { findDialog = true }
                }
            }

            if (m.imdbId != null) item {
                DetailsTabRow(tabs, tab, Modifier.desktopContent().fillMaxWidth().padding(start = detailsEdge, end = detailsEdge, top = 22.dp)) { tab = it }
            }
            if (tab == DetailsTab.RELATED && m.imdbId != null) item {
                RelatedTab(m, Modifier.desktopContent().fillMaxWidth().padding(horizontal = detailsEdge, vertical = 14.dp), onOpenTitle)
            }
            if (tab == DetailsTab.CAST && m.imdbId != null) item {
                CastTab(m, Modifier.desktopContent().fillMaxWidth().padding(horizontal = detailsEdge, vertical = 14.dp), onOpenTitle)
            }
            val episodesTab = tab == DetailsTab.EPISODES || m.imdbId == null
            if (!episodesTab) Unit
            else if (m.kind == Kind.SHOW && seasons.size > 1 && seasonList) {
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
                            Column(Modifier.desktopContent().padding(start = detailsEdge, end = detailsEdge, top = 26.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionCaption(if (grouped) "Episodes" else "Seasons")
                                seasons.forEachIndexed { i, sn ->
                                    SeasonCard(
                                        season = sn,
                                        episodes = episodes.filter { vGroup(it) == sn }.sortedBy { it.episode },
                                        missing = missingIn(sn),
                                        onFind = { findMissing(missingIn(sn)) },
                                        media = m,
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
                            Column(Modifier.desktopContent().padding(start = detailsEdge, end = detailsEdge, top = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                        SectionCaption("Episodes", Modifier.padding(horizontal = detailsEdge))
                        LazyRow(contentPadding = PaddingValues(horizontal = detailsEdge), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        Column(Modifier.desktopContent().padding(horizontal = detailsEdge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                    Column(Modifier.desktopContent().padding(horizontal = detailsEdge, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    Column(Modifier.desktopContent().padding(horizontal = detailsEdge, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    // P13: this show's own speed, picture, subtitles, audio and skip intro.
                    if (videos.isNotEmpty()) DropdownMenuItem(
                        text = { Text("Video settings…") },
                        leadingIcon = { Icon(Icons.Rounded.Tune, null) },
                        onClick = { menu = false; showVideoPrefs = true },
                    )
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

    if (showVideoPrefs) ShowVideoSettingsDialog(m) { showVideoPrefs = false }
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
        missing = gaps.filter { it.aired },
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
internal val detailsEdge get() = if (Platform.isDesktop) 32.dp else 20.dp

package io.github.aeradawn.riptide.ui

import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalMovies
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Settings as CogIcon
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.MediaEntity
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Playback
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.VideoEntity

/** The same library page, focused differently for each bottom tab. */
/** LIBRARY: shows, movies and anime as swipeable sections of one tab (CombinedLibrary). */
enum class LibraryMode { HOME, SEARCH, SHOWS, MOVIES, ANIME, LIBRARY }

internal enum class SortBy(val label: String) { RECENT("Recently added"), WATCHED("Last watched"), TITLE("Title"), RATING("Rating"), YEAR("Year") }

/** Ids already animated in, so scrolling back doesn't replay entrances. */
private val introduced = mutableSetOf<Long>()

@Composable
fun LibraryScreen(
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    onDiagnostics: () -> Unit,
    mode: LibraryMode = LibraryMode.HOME,
    /** Open torrent search (Jackett/Prowlarr) for a query. */
    onFind: (String) -> Unit = {},
    /** Space kept free at the bottom for the tab bar. */
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
    /** In the combined Library tab: the section switcher, shown in place of the heading. */
    sections: (@Composable () -> Unit)? = null,
) {
    if (mode == LibraryMode.LIBRARY) {
        CombinedLibrary(onOpen, onAdd, onDiagnostics, onFind, bottomInset)
        return
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalPosterGroup provides mode.name) {
        LibraryScreenContent(onOpen = onOpen, onAdd = onAdd, onDiagnostics = onDiagnostics, mode = mode, onFind = onFind, bottomInset = bottomInset, sections = sections)
    }
}

@Composable
private fun LibraryScreenContent(
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    onDiagnostics: () -> Unit,
    mode: LibraryMode,
    /** Open torrent search (Jackett/Prowlarr) for a query. */
    onFind: (String) -> Unit,
    /** Space kept free at the bottom for the tab bar. */
    bottomInset: androidx.compose.ui.unit.Dp,
    sections: (@Composable () -> Unit)? = null,
) {
    val media by Library.media.collectAsState()
    val allVideos by Library.videos.collectAsState()
    val allTorrents by Library.torrents.collectAsState()
    // Episodes in several torrents count once.
    val videos = remember(allVideos, allTorrents) { io.github.aeradawn.riptide.Duplicates.visible(allVideos, allTorrents) }
    val matching by Library.matching.collectAsState()
    val settings by Settings.flow.collectAsState()

    // The Search page keeps its text, filters and scroll in SearchMemory, so coming back from a
    // title's page finds it as it was (rememberSaveable alone is lost on Windows and for browsing).
    val remembered = mode == LibraryMode.SEARCH
    var chosenKind by if (remembered) SearchMemory.kind else rememberSaveable { mutableStateOf("ALL") }
    val kind = when (mode) { LibraryMode.SHOWS -> Kind.SHOW; LibraryMode.MOVIES -> Kind.MOVIE; LibraryMode.ANIME -> "ALL"; else -> chosenKind }
    // With the Anime tab on, anime lives there and not under Shows or Movies.
    val animeTab = settings.animeCategory
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    if (mode == LibraryMode.SEARCH) {
        androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
    }
    var genre by if (remembered) SearchMemory.genre else rememberSaveable { mutableStateOf<String?>(null) }
    // Home: most recently played first when the home look asks for it.
    var sort by if (remembered) SearchMemory.sort else rememberSaveable(settings.home.recentFirst) { mutableStateOf(if (mode == LibraryMode.HOME && settings.home.recentFirst) SortBy.WATCHED else SortBy.RECENT) }
    var query by if (remembered) SearchMemory.query else rememberSaveable { mutableStateOf("") }
    var unwatchedOnly by if (remembered) SearchMemory.unwatchedOnly else rememberSaveable { mutableStateOf(false) }
    // Search page: shows and films from the catalogue too, not only what's in the library.
    // Opening one doesn't add it; its page has "Add to library".
    var catalogue by remember { mutableStateOf<List<io.github.aeradawn.riptide.Metadata.SearchResult>>(emptyList()) }
    var catalogueLoading by remember { mutableStateOf(false) }
    if (mode == LibraryMode.SEARCH) androidx.compose.runtime.LaunchedEffect(query, kind) {
        val q = query.trim()
        if (q.length < 2) { catalogue = emptyList(); catalogueLoading = false; return@LaunchedEffect }
        val k = if (kind == "ALL") null else kind
        val inLibrary = Library.media.value.orEmpty().mapNotNull { it.imdbId }.toSet()
        // F2: a query seen before shows at once; otherwise a short pause, and each key press
        // cancels the last search (this effect restarts on every change of query).
        io.github.aeradawn.riptide.Metadata.cachedSuggest(q, k)?.let { hit ->
            catalogue = hit.filter { it.id !in inLibrary }.sortedByDescending { it.rank }.take(30)
            catalogueLoading = false
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(150)
        catalogueLoading = true
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { io.github.aeradawn.riptide.Metadata.suggest(q, k) }.getOrDefault(emptyList())
        }
        catalogue = found.filter { it.id !in inLibrary }.sortedByDescending { it.rank }.take(30)
        catalogueLoading = false
    }

    // F2: an empty search box browses the catalogue (genre, sort, year, rating) instead of listing the library.
    val browsing = mode == LibraryMode.SEARCH && query.isBlank()
    val browse = if (mode == LibraryMode.SEARCH) rememberBrowseState(SearchMemory.browse, kind, browsing) else null
    // Search page: just the search bar; the filters (kind, sort, genres…) open from a button beside it.
    var filtersOpen by SearchMemory.filtersOpen

    val all = media.orEmpty()
    val byMedia = remember(videos) { videos.groupBy { it.mediaId } }
    var torrentsFor by remember { mutableStateOf<MediaEntity?>(null) }
    val mediaById = remember(all) { all.associateBy { it.id } }
    val genres = remember(all) { all.flatMap { it.genreList }.distinct().sorted() }

    val filtered = remember(all, byMedia, kind, genre, sort, query, unwatchedOnly, animeTab, mode) {
        val q = query.trim().lowercase()
        all.filter { m ->
            (kind == "ALL" || m.kind == kind) &&
                (when (mode) { LibraryMode.ANIME -> m.anime; LibraryMode.SHOWS, LibraryMode.MOVIES -> !(animeTab && m.anime); else -> true }) &&
                (genre == null || genre in m.genreList) &&
                (q.isEmpty() || m.title.lowercase().contains(q) || m.genres.lowercase().contains(q) ||
                    m.overview.orEmpty().lowercase().contains(q) || m.year?.toString() == q) &&
                (!unwatchedOnly || byMedia[m.id].orEmpty().any { !it.watched })
        }.let { list ->
            when (sort) {
                SortBy.RECENT -> list.sortedByDescending { it.addedAt }
                SortBy.WATCHED -> list.sortedByDescending { it.lastPlayedAt }
                SortBy.TITLE -> list.sortedBy { it.title.lowercase().removePrefix("the ") }
                SortBy.RATING -> list.sortedByDescending { it.imdbRating?.toDoubleOrNull() ?: it.tmdbRating ?: 0.0 }
                SortBy.YEAR -> list.sortedByDescending { it.year ?: 0 }
            }
        }
    }
    val continueWatching = remember(videos, mediaById) {
        videos.filter { it.positionMs > 0 && !it.watched }
            .sortedByDescending { it.lastPlayedAt }
            .mapNotNull { v -> mediaById[v.mediaId]?.let { v to it } }
            .distinctBy { it.second.id }
            .take(12)
    }

    val selection = rememberSelection<Long>()
    val selectionScope = rememberCoroutineScope()
    // The home screen's look (Settings → Appearance → Home screen). On the Shows, Movies and
    // Anime pages, grid or list and poster size can be changed right there (kept per page).
    val pageView = mode == LibraryMode.SHOWS || mode == LibraryMode.MOVIES || mode == LibraryMode.ANIME
    val viewPrefs = remember { io.github.aeradawn.riptide.Prefs("library-view") }
    var pageLayout by remember(mode) { mutableStateOf(viewPrefs.getString("${mode.name}.layout", null)) }
    var pageSize by remember(mode) { mutableStateOf(viewPrefs.getString("${mode.name}.size", null)) }
    val home = settings.home.let { h -> if (!pageView) h else h.copy(layout = pageLayout ?: h.layout, posterSize = pageSize ?: h.posterSize) }
    // Favourites: their own row at the top of the Shows, Movies and Anime pages.
    val favKeys by io.github.aeradawn.riptide.Favorites.keys.collectAsState()
    val favorites = if (pageView && query.isBlank()) filtered.filter { io.github.aeradawn.riptide.Favorites.isFavorite(it, favKeys) } else emptyList()
    val favoriteIds = favorites.map { it.id }.toSet()
    // Everything else (a favourite appears once, in its row).
    val rest = if (favorites.isEmpty()) filtered else filtered.filter { it.id !in favoriteIds }
    val gap = when (home.spacing) { "TIGHT" -> 0.55f; "ROOMY" -> 1.5f; else -> 1f }
    val posterWidth = if (Platform.isDesktop) when (home.posterSize) { "SMALL" -> 140.dp; "LARGE" -> 230.dp; else -> 180.dp }
        else when (home.posterSize) { "SMALL" -> 92.dp; "LARGE" -> 148.dp; else -> 112.dp }
    // Shelves: a sideways row per kind on the home tab, per genre on the others (each title once).
    val shelves = remember(rest, home.layout, mode, query, genre, settings.animeCategory) {
        if (home.layout != "SHELVES" || query.isNotBlank() || genre != null) emptyList()
        else if (mode == LibraryMode.HOME) listOf(
            "Movies" to rest.filter { it.kind == Kind.MOVIE && !(settings.animeCategory && it.anime) },
            "Shows" to rest.filter { it.kind == Kind.SHOW && !(settings.animeCategory && it.anime) },
            "Anime" to rest.filter { settings.animeCategory && it.anime },
        ).filter { it.second.isNotEmpty() }
        else rest.groupBy { it.genreList.firstOrNull() ?: "Other" }.entries.sortedByDescending { it.value.size }.map { it.key to it.value }
    }
    // Home: at most the look's number of titles (with a button for the rest); the other tabs show all.
    var showAll by rememberSaveable { mutableStateOf(false) }
    val homeLimit = if (mode == LibraryMode.HOME && query.isBlank() && genre == null && !showAll && home.limit > 0) home.limit else Int.MAX_VALUE
    // P51: the top of Continue watching is what you'll most likely press: get its swarm moving now.
    val firstUp = continueWatching.firstOrNull()?.first
    androidx.compose.runtime.LaunchedEffect(mode, firstUp?.infoHash, firstUp?.fileIndex) {
        if (mode == LibraryMode.HOME && firstUp != null)
            io.github.aeradawn.riptide.TorrentEngine.warmUp(firstUp.infoHash, firstUp.fileIndex, firstUp.positionMs, firstUp.durationMs)
    }
    val hero = remember(continueWatching, all) {
        continueWatching.firstOrNull()?.second ?: all.filter { it.backdropUrl != null }.maxByOrNull { it.addedAt }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.backdropArea(380.dp))

        LazyVerticalGrid(
            state = if (remembered) SearchMemory.grid else androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
            columns = if (home.layout == "LIST") GridCells.Adaptive(if (Platform.isDesktop) 440.dp else 320.dp) else GridCells.Adaptive(posterWidth),
            modifier = Modifier.fillMaxSize(),
            contentPadding = if (Platform.isDesktop) PaddingValues(start = 36.dp, end = 36.dp, bottom = 110.dp + bottomInset)
                else PaddingValues(start = 16.dp, end = 16.dp, bottom = 128.dp + bottomInset),
            horizontalArrangement = Arrangement.spacedBy((if (Platform.isDesktop) 20.dp else 12.dp) * gap),
            verticalArrangement = Arrangement.spacedBy((if (Platform.isDesktop) 26.dp else 18.dp) * gap),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.statusBarsPadding().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The Windows sidebar already shows the name.
                    if (Platform.isDesktop) Spacer(Modifier.weight(1f)) else Wordmark(Modifier.weight(1f))
                    if (settings.showDiagnostics) {
                        CircleIconButton(Icons.Rounded.BugReport, "Diagnostics", onClick = onDiagnostics)
                    }
                    // This page's own view (grid or list, poster size), kept per page, behind a cog.
                    if (pageView) {
                        if (settings.showDiagnostics) Spacer(Modifier.width(8.dp))
                        Box {
                            var open by remember { mutableStateOf(false) }
                            CircleIconButton(Icons.Rounded.CogIcon, "View options") { open = true }
                            androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Palette.Dusk) {
                                fun keep(key: String, v: String) = viewPrefs.edit().putString("${mode.name}.$key", v).apply()
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Layout", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ViewChip("Grid", home.layout != "LIST") { pageLayout = "GRID"; keep("layout", "GRID") }
                                        ViewChip("List", home.layout == "LIST") { pageLayout = "LIST"; keep("layout", "LIST") }
                                    }
                                    Text("Poster size", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("SMALL" to "S", "MEDIUM" to "M", "LARGE" to "L").forEach { (v, label) ->
                                            ViewChip(label, home.posterSize == v) { pageSize = v; keep("size", v) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (home.header || mode == LibraryMode.SEARCH || sections != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (sections != null) sections() else Text(
                        when (mode) {
                            LibraryMode.HOME -> "Your library"
                            LibraryMode.SEARCH -> "Search"
                            LibraryMode.SHOWS -> "Shows"
                            LibraryMode.MOVIES -> "Movies"
                            LibraryMode.ANIME -> "Anime"
                            LibraryMode.LIBRARY -> "Library"
                        },
                        style = MaterialTheme.typography.displaySmall,
                    )
                    val inTab = if (animeTab) all.filter { !it.anime } else all
                    val shows = inTab.count { it.kind == Kind.SHOW }
                    val movies = inTab.count { it.kind == Kind.MOVIE }
                    val anime = all.count { it.anime }
                    Text(
                        when {
                            all.isEmpty() -> "Nothing here yet"
                            mode == LibraryMode.SHOWS -> "$shows show${if (shows == 1) "" else "s"}"
                            mode == LibraryMode.MOVIES -> "$movies movie${if (movies == 1) "" else "s"}"
                            mode == LibraryMode.ANIME -> "$anime title${if (anime == 1) "" else "s"}"
                            mode == LibraryMode.SEARCH && query.isNotBlank() -> "${filtered.size} result${if (filtered.size == 1) "" else "s"}"
                            mode == LibraryMode.SEARCH -> "Titles, genres, years and summaries"
                            else -> "$movies movie${if (movies == 1) "" else "s"} · $shows show${if (shows == 1) "" else "s"}" +
                                (if (animeTab && anime > 0) " · $anime anime" else "")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.TextDim,
                    )
                }
            }
            if (mode == LibraryMode.HOME && home.hero && query.isBlank()) hero?.let { h ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    HeroBanner(h, continueWatching.firstOrNull()?.takeIf { it.second.id == h.id }?.first) { onOpen(h.id) }
                }
            }
            if (mode == LibraryMode.SEARCH) {
                // The search field, and a menu with "Find torrents" (searching your sites by text).
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SearchField(query, searchFocus, placeholder = "Search") { query = it } }
                        Spacer(Modifier.width(8.dp))
                        // A dot on the button when a filter is set while they're hidden.
                        val filterSet = chosenKind != "ALL" || (if (browsing) browse?.changed == true else genre != null || unwatchedOnly)
                        Box {
                            CircleIconButton(Icons.Rounded.Tune, if (filtersOpen) "Hide filters" else "Filters") { filtersOpen = !filtersOpen }
                            if (filterSet && !filtersOpen) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Palette.Coral))
                        }
                        Spacer(Modifier.width(8.dp))
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            CircleIconButton(Icons.Rounded.MoreVert, "More") { menu = true }
                            androidx.compose.material3.DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = Palette.Dusk) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (query.isBlank()) "Find new torrents" else "Find torrents for “${query.trim()}”") },
                                    leadingIcon = { Icon(Icons.Rounded.TravelExplore, null) },
                                    onClick = { menu = false; onFind(query) },
                                )
                            }
                        }
                    }
                }
            } else if (all.isNotEmpty() && home.search) {
                item(span = { GridItemSpan(maxLineSpan) }) { SearchField(query, searchFocus) { query = it } }
            }
            if (mode == LibraryMode.HOME && home.continueWatching && continueWatching.isNotEmpty() && query.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionCaption("Continue watching")
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(end = 16.dp),
                        ) {
                            itemsIndexed(continueWatching, key = { _, p -> "${p.first.infoHash}:${p.first.fileIndex}" }) { i, (v, m) ->
                                ContinueCard(v, m, Modifier.entrance(i)) { Playback.play(v) }
                            }
                        }
                    }
                }
            }
            if (browsing && browse != null) {
                browseItems(browse, kind, showFilters = filtersOpen, onKind = { chosenKind = it }) { r -> onOpen(io.github.aeradawn.riptide.Previews.open(r)) }
            }
            if (!browsing && all.isNotEmpty() && (if (mode == LibraryMode.SEARCH) filtersOpen else home.filters || home.genres)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (home.filters || mode == LibraryMode.SEARCH) Row(verticalAlignment = Alignment.CenterVertically) {
                            if (mode == LibraryMode.HOME || mode == LibraryMode.SEARCH) {
                                KindSwitch(kind, Modifier.weight(1f)) { chosenKind = it }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.width(8.dp))
                            CircleIconButton(
                                if (unwatchedOnly) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                if (unwatchedOnly) "Showing unwatched" else "Showing all",
                            ) { unwatchedOnly = !unwatchedOnly }
                            Spacer(Modifier.width(8.dp))
                            SortButton(sort) { sort = it }
                        }
                        if (genres.isNotEmpty() && (home.genres || mode == LibraryMode.SEARCH)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(listOf<String?>(null) + genres) { _, g ->
                                    Chip(g ?: "All genres", selected = genre == g) { genre = g }
                                }
                            }
                        }
                    }
                }
            }

            if (favorites.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "favorites") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionCaption("Favourites · ${favorites.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy((if (Platform.isDesktop) 20.dp else 12.dp) * gap), contentPadding = PaddingValues(end = 16.dp)) {
                        itemsIndexed(favorites, key = { _, m -> "fav-${m.id}" }) { i, m ->
                            PosterTile(
                                media = m, videos = byMedia[m.id].orEmpty(), loading = m.id in matching,
                                modifier = Modifier.width(posterWidth),
                                selecting = selection.active, selected = m.id in selection,
                                onLongClick = { selection.toggle(m.id) }, look = home,
                            ) { selection.click(m.id) { onOpen(m.id) } }
                        }
                    }
                }
            }
            // Search: library matches first under their own heading, catalogue results below (F2).
            if (mode == LibraryMode.SEARCH && query.isNotBlank() && filtered.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "library-caption") { SectionCaption("In your library") }
            }
            when {
                media == null || browsing -> Unit
                all.isEmpty() && mode == LibraryMode.SEARCH -> Unit
                all.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) { EmptyLibrary(onAdd) }
                filtered.isEmpty() && mode == LibraryMode.SEARCH -> if (query.isNotBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("Nothing in your library by that name.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                }
                filtered.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Nothing matches those filters.",
                        color = Palette.TextDim,
                        modifier = Modifier.padding(vertical = 40.dp).fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                shelves.isNotEmpty() -> shelves.forEach { (name, list) ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "shelf-$name") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionCaption("$name · ${list.size}")
                            val list = list.take(homeLimit)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy((if (Platform.isDesktop) 20.dp else 12.dp) * gap), contentPadding = PaddingValues(end = 16.dp)) {
                                itemsIndexed(list, key = { _, m -> m.id }) { i, m ->
                                    val animate = m.id !in introduced
                                    introduced += m.id
                                    PosterTile(
                                        media = m, videos = byMedia[m.id].orEmpty(), loading = m.id in matching,
                                        modifier = Modifier.width(posterWidth).entrance(i, animate),
                                        selecting = selection.active, selected = m.id in selection,
                                        onLongClick = { selection.toggle(m.id) }, look = home,
                                    ) { selection.click(m.id) { onOpen(m.id) } }
                                }
                            }
                        }
                    }
                }
                home.layout == "LIST" -> itemsIndexed(rest.take(homeLimit), key = { _, m -> m.id }) { i, m ->
                    val animate = m.id !in introduced
                    introduced += m.id
                    ListTile(
                        media = m, videos = byMedia[m.id].orEmpty(), loading = m.id in matching,
                        modifier = Modifier.animateItem().entrance(i, animate),
                        selecting = selection.active, selected = m.id in selection,
                        onLongClick = { selection.toggle(m.id) }, look = home,
                    ) { selection.click(m.id) { onOpen(m.id) } }
                }
                else -> itemsIndexed(rest.take(homeLimit), key = { _, m -> m.id }) { i, m ->
                    val animate = m.id !in introduced
                    introduced += m.id
                    PosterTile(
                        media = m,
                        videos = byMedia[m.id].orEmpty(),
                        loading = m.id in matching,
                        modifier = Modifier.animateItem().entrance(i, animate),
                        selecting = selection.active,
                        selected = m.id in selection,
                        onLongClick = { selection.toggle(m.id) },
                        look = home,
                    ) { selection.click(m.id) { onOpen(m.id) } }
                }
            }
            // From the catalogue: shows and films not in the library.
            if (mode == LibraryMode.SEARCH && query.trim().length >= 2) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "catalogue-caption") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionCaption(if (catalogue.isEmpty() && !catalogueLoading) "Not found elsewhere either" else "More to add")
                        if (catalogueLoading) {
                            Spacer(Modifier.width(10.dp))
                            androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = Palette.Coral, strokeWidth = 2.dp)
                        }
                    }
                }
                itemsIndexed(catalogue, key = { _, r -> "cat-${r.id}" }) { i, r ->
                    CatalogueTile(r, Modifier.entrance(i)) { onOpen(io.github.aeradawn.riptide.Previews.open(r)) }
                }
            }
            // More than the Home tab's limit: a button for the rest.
            val hidden = if (shelves.isNotEmpty()) shelves.sumOf { (it.second.size - homeLimit).coerceAtLeast(0) } else (rest.size - homeLimit).coerceAtLeast(0)
            if (hidden > 0 && homeLimit != Int.MAX_VALUE) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    GhostButton("Show all ${filtered.size}") { showAll = true }
                }
            }
        }

        SelectionBar(
            selection,
            listOf(
                SelectionAction("Add to favourites") { val ids = selection.items.toSet(); io.github.aeradawn.riptide.Favorites.set(all.filter { it.id in ids }, true) },
                SelectionAction("Remove from favourites") { val ids = selection.items.toSet(); io.github.aeradawn.riptide.Favorites.set(all.filter { it.id in ids }, false) },
                SelectionAction("Mark watched") { selectionScope.launch { Library.setMediaWatched(selection.items, true) } },
                SelectionAction("Mark unwatched") { selectionScope.launch { Library.setMediaWatched(selection.items, false) } },
                SelectionAction("Download") { val ids = selection.items; selectionScope.launch { io.github.aeradawn.riptide.DownloadPins.download(Library.videosOf(ids)) } },
                *(if (selection.size == 1) arrayOf(SelectionAction("Remove a torrent…") {
                    torrentsFor = all.firstOrNull { it.id == selection.items.first() }
                }) else emptyArray<SelectionAction>()),
                SelectionAction(
                    "Remove from library",
                    confirm = "Removes the selected shows and movies, their torrents and anything downloaded from this ${Platform.deviceName}.",
                ) { val ids = selection.items; selectionScope.launch { ids.forEach { Library.remove(it) } } },
            ),
            Modifier.align(Alignment.TopCenter),
            onSelectAll = { selection.toggleAll(filtered.map { it.id }) },
        )

        torrentsFor?.let { m -> SourceTorrentsDialog(m.id, m.title) { torrentsFor = null } }

        if (!selection.active) AddButton(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 22.dp, bottom = 22.dp + bottomInset),
            onClick = onAdd,
        )
    }
}

/** A show or film from the catalogue (not in the library): its poster, title and year. */
@Composable
internal fun CatalogueTile(hit: io.github.aeradawn.riptide.Metadata.SearchResult, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.bouncyClickable(pressedScale = 0.96f, onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NetImage(hit.posterUrl, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(r(14))).background(Palette.Night))
        Text(hit.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(hit.year?.toString(), if (hit.kind == Kind.SHOW) "Show" else "Film").joinToString(" · "),
            style = MaterialTheme.typography.labelSmall, color = Palette.TextDim,
        )
    }
}

@Composable
internal fun SearchField(
    value: String,
    focus: androidx.compose.ui.focus.FocusRequester,
    placeholder: String = "Search titles, genres, years…",
    onChange: (String) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(r(16)))
            .background(if (ThemeState.opaqueSearch) Palette.Sheet else Palette.glass(0.07f))
            .border(1.dp, if (ThemeState.opaqueSearch) Palette.Haze else Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(16)))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = Palette.TextDim)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            // One line: a long hint is cut, never wrapped (typed text scrolls sideways, singleLine).
            if (value.isEmpty()) Text(placeholder, color = Palette.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Coral),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        AnimatedVisibility(value.isNotEmpty(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            Icon(
                Icons.Rounded.Close, "Clear", tint = Palette.TextDim,
                modifier = Modifier.size(20.dp).bouncyClickable { onChange("") },
            )
        }
    }
}

/** All / Movies / Shows with a sliding gradient indicator. */
@Composable
internal fun KindSwitch(selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    val options = listOf(
        Triple("ALL", "All", Icons.Rounded.LocalMovies),
        Triple(Kind.MOVIE, "Movies", Icons.Rounded.Movie),
        Triple(Kind.SHOW, "Shows", Icons.Rounded.Tv),
    )
    BoxWithConstraints(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(r(14)))
            .background(Palette.glass(0.07f))
            .padding(4.dp)
    ) {
        val segment = maxWidth / options.size
        val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        val offset by animateDpAsState(segment * index, spring(dampingRatio = 0.7f, stiffness = 640f), label = "seg")
        Box(
            Modifier
                .offset(x = offset)
                .width(segment)
                .fillMaxHeight()
                .clip(RoundedCornerShape(r(11)))
                .background(BrandGradientH)
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { (key, label, icon) ->
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .bouncyClickable { onSelect(key) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fg = if (key == selected) Color.White else Palette.Text
                    Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SortButton(sort: SortBy, onSelect: (SortBy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CircleIconButton(Icons.AutoMirrored.Rounded.Sort, "Sort: ${sort.label}") { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Palette.Dusk) {
            SortBy.entries.forEach { s ->
                DropdownMenuItem(
                    text = {
                        Text(
                            s.label,
                            fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal,
                            color = if (s == sort) Palette.Coral else Palette.Text,
                        )
                    },
                    onClick = { onSelect(s); open = false },
                )
            }
        }
    }
}

@Composable
fun Chip(label: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val bg = if (selected) BrandGradientH else Brush.linearGradient(listOf(Palette.glass(0.07f), Palette.glass(0.07f)))
    Row(
        Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(bg)
            .then(if (selected) Modifier.aeroGloss() else Modifier)
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (selected) Color.White else Palette.TextDim, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) Color.White else Palette.TextDim)
    }
}

@Composable
private fun PosterTile(
    media: MediaEntity,
    videos: List<VideoEntity>,
    loading: Boolean,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    look: HomeLook = HomeLook(),
    onClick: () -> Unit,
) {
    val inProgress = videos.filter { it.positionMs > 0 && !it.watched }.maxByOrNull { it.lastPlayedAt }
    val unwatchedEpisodes = if (media.kind == Kind.SHOW) videos.count { !it.watched && it.episode != null } else 0
    val allWatched = videos.isNotEmpty() && videos.all { it.watched }
    val group = LocalPosterGroup.current
    Column(modifier.bouncyClickable(onLongClick = onLongClick) { if (!selecting) PosterFlight.from = group; onClick() }) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .sharedBounds(if (LocalPosterGroup.current == PosterFlight.from) "poster-${media.id}" else "poster-${LocalPosterGroup.current}-${media.id}", durationMs = 170) // the trip back home: quick
                .clip(RoundedCornerShape(r(16) * look.posterCorners))
                .selectedOutline(selected)
                .then(if (loading) Modifier.shimmer() else Modifier)
        ) {
            PosterImage(media, Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Palette.Scrim.copy(alpha = 0.7f))))
            )
            if (media.kind == Kind.SHOW && look.badges) {
                TileBadge(
                    if (unwatchedEpisodes > 0) "$unwatchedEpisodes new" else "TV",
                    Modifier.align(Alignment.TopStart).padding(7.dp),
                    highlight = unwatchedEpisodes > 0,
                )
            }
            if (selecting) SelectionMark(true, selected, Modifier.align(Alignment.TopEnd).padding(7.dp))
            else if (allWatched && look.badges) TileBadge("✓ Watched", Modifier.align(Alignment.TopEnd).padding(7.dp))
            inProgress?.let {
                ProgressLine(it.progress, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }
        if (look.captions) {
            Spacer(Modifier.height(8.dp))
            Text(media.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(media.year?.toString(), media.genreList.firstOrNull()).joinToString(" · ").ifEmpty { if (media.kind == Kind.SHOW) "Show" else "Movie" },
                style = MaterialTheme.typography.labelSmall,
                color = Palette.TextFaint,
                maxLines = 1,
            )
        }
    }
}

/** The list layout: small poster, title, year and genres, progress. */
@Composable
private fun ListTile(
    media: MediaEntity,
    videos: List<VideoEntity>,
    loading: Boolean,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    look: HomeLook,
    onClick: () -> Unit,
) {
    val inProgress = videos.filter { it.positionMs > 0 && !it.watched }.maxByOrNull { it.lastPlayedAt }
    val unwatched = if (media.kind == Kind.SHOW) videos.count { !it.watched && it.episode != null } else 0
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(14)))
            .selectedOutline(selected)
            .background(Palette.glass(0.04f))
            .bouncyClickable(pressedScale = 0.98f, onLongClick = onLongClick, onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(if (look.posterSize == "LARGE") 84.dp else if (look.posterSize == "SMALL") 52.dp else 66.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(r(10) * look.posterCorners))
                .then(if (loading) Modifier.shimmer() else Modifier)
        ) { PosterImage(media, Modifier.fillMaxSize(), textSize = 10) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(media.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (look.captions) Text(
                listOfNotNull(media.year?.toString(), if (media.anime) "Anime" else if (media.kind == Kind.SHOW) "Show" else "Movie", media.genreList.take(2).joinToString(", ").ifEmpty { null })
                    .joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 1,
            )
            if (look.badges && unwatched > 0) Text("$unwatched new", style = MaterialTheme.typography.labelSmall, color = Palette.Coral)
            inProgress?.let { ProgressLine(it.progress, Modifier.fillMaxWidth(0.6f)) }
        }
        if (selecting) SelectionMark(true, selected)
    }
}

/** The featured banner: the title you watched last (or added last), wide, with its backdrop. */
@Composable
private fun HeroBanner(media: MediaEntity, resume: VideoEntity?, onOpen: () -> Unit) {
    // A row of its own, inside the screen's margins, with the app's corner rounding.
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(if (Platform.isDesktop) 3f else 4f / 3f)
            .clip(RoundedCornerShape(r(20)))
            .bouncyClickable(pressedScale = 0.98f, onClick = onOpen)
    ) {
        NetImage(media.backdropUrl ?: media.posterUrl, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (resume != null) "Continue watching" else "Recently added", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
            Text(media.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            resume?.let { v ->
                Text(io.github.aeradawn.riptide.EpisodeGuide.label(v, media), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
                ProgressLine(v.progress, Modifier.fillMaxWidth(0.4f))
            }
        }
    }
}

@Composable
private fun TileBadge(text: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    Box(
        modifier
            .clip(RoundedCornerShape(r(8)))
            .background(if (highlight) BrandGradientH else Brush.linearGradient(listOf(Palette.Scrim.copy(alpha = 0.72f), Palette.Scrim.copy(alpha = 0.72f))))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

@Composable
private fun ContinueCard(video: VideoEntity, media: MediaEntity, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val preparing by Playback.preparing.collectAsState()
    val isPreparing = preparing == "${video.infoHash}:${video.fileIndex}"
    Column(modifier.width(250.dp).bouncyClickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(r(18)))
        ) {
            PosterImage(media, Modifier.fillMaxSize(), textSize = 14)
            NetImage(video.stillUrl ?: media.backdropUrl, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Scrim.copy(alpha = 0.88f)))))
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f))
                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (isPreparing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                Text(media.title, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (media.kind == Kind.SHOW) {
                    Text(
                        listOfNotNull(io.github.aeradawn.riptide.EpisodeGuide.label(video, media), video.episodeTitle).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                ProgressLine(video.progress)
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onAdd: () -> Unit) {
    val t = rememberInfiniteTransition(label = "float")
    val y by t.animateFloat(-8f, 8f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "y")
    val density = LocalDensity.current
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .graphicsLayer { translationY = with(density) { y.dp.toPx() } }
                .size(96.dp)
                .clip(RoundedCornerShape(r(30)))
                .background(BrandGradient),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.LocalMovies, null, tint = Color.White, modifier = Modifier.size(48.dp))
        }
        Text("Start your library", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Add a .torrent file or a magnet link. Movies and shows are detected automatically and start playing in seconds.",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextDim,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        GradientButton("Add your first torrent", icon = Icons.Rounded.Add, onClick = onAdd)
    }
}

@Composable
private fun AddButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "glow")
    val glow by t.animateFloat(0.25f, 0.6f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "g")
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 128.dp, height = 60.dp)
                .graphicsLayer { alpha = glow; scaleX = 1.08f; scaleY = 1.25f }
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Palette.Coral.copy(alpha = 0.6f), Color.Transparent)))
        )
        Row(
            Modifier
                .height(56.dp)
                .clip(CircleShape)
                .background(BrandGradientH)
                .bouncyClickable(pressedScale = 0.9f, onClick = onClick)
                .padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("Add", style = MaterialTheme.typography.titleSmall, color = Color.White)
        }
    }
}


/** A small on/off pill for the page's view controls (grid or list, poster size). */
@Composable
private fun ViewChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(r(10)))
            .background(if (on) Palette.Coral.copy(alpha = 0.22f) else Palette.glass(0.06f))
            .border(1.dp, if (on) Palette.Coral.copy(alpha = 0.7f) else Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(10)))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) Palette.Text else Palette.TextDim) }
}

/** The Search page's state for the app's run: text, filters, browse results and scroll position. */
internal object SearchMemory {
    val query = androidx.compose.runtime.mutableStateOf("")
    val kind = androidx.compose.runtime.mutableStateOf("ALL")
    val genre = androidx.compose.runtime.mutableStateOf<String?>(null)
    val sort = androidx.compose.runtime.mutableStateOf(SortBy.RECENT)
    val unwatchedOnly = androidx.compose.runtime.mutableStateOf(false)
    val filtersOpen = androidx.compose.runtime.mutableStateOf(false)
    val browse = BrowseState()
    val grid = androidx.compose.foundation.lazy.grid.LazyGridState()
}

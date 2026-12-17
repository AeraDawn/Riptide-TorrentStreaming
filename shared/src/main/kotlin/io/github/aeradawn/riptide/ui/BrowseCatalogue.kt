package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Metadata
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Browsing the catalogue on the Search page while the search box is empty (F2): genre, sort
 * (popular, top rated, newest), and year and rating limits applied here (Cinemeta has none).
 * Results open the show page the same way search results do.
 */
@Stable
internal class BrowseState {
    var genre by mutableStateOf<String?>(null)
    var sort by mutableStateOf("POPULAR")
    /** First year of a decade (2020 = 2020s), 0 = before 1990, null = any. */
    var decade by mutableStateOf<Int?>(null)
    var minRating by mutableStateOf<Double?>(null)
    var results by mutableStateOf<List<Metadata.SearchResult>>(emptyList())
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    /** The filters the results are for. */
    var loadedFor: List<Any?>? = null
    /** Next page per kind; a kind that ran out is gone. */
    private var cursors: Map<String, Metadata.BrowseCursor> = emptyMap()
    val more: Boolean get() = cursors.isNotEmpty()
    /** A filter other than the defaults is set. */
    val changed: Boolean get() = genre != null || sort != "POPULAR" || decade != null || minRating != null

    private fun passes(r: Metadata.SearchResult): Boolean {
        val d = decade
        val yearOk = d == null || r.year == null || (if (d == 0) r.year < 1990 else r.year in d until d + 10)
        val rated = minRating?.let { min -> (r.rating ?: 0.0) >= min } ?: true
        return yearOk && rated
    }

    /** Loads the first page ([fresh]) or the next, until about 24 new titles pass the limits (at most 6 asks per kind). */
    suspend fun load(kind: String, fresh: Boolean) {
        if (loading && !fresh) return
        val kinds = if (kind == "ALL") listOf(Kind.MOVIE, Kind.SHOW) else listOf(kind)
        if (fresh) { results = emptyList(); cursors = kinds.associateWith { Metadata.BrowseCursor() } }
        loading = true; failed = false
        try {
            val seen = results.map { it.id }.toHashSet()
            val found = mutableListOf<Metadata.SearchResult>()
            var asks = 0
            while (found.size < 24 && cursors.isNotEmpty() && asks < 6) {
                asks++
                val pages = coroutineScope {
                    cursors.entries.map { (k, c) -> async { k to runCatching { Metadata.browse(k, genre, sort, c) }.getOrNull() } }.awaitAll()
                }
                if (pages.all { it.second == null }) { failed = true; break }
                val next = cursors.toMutableMap()
                // Films and shows side by side, not all films first.
                val lists = pages.map { (k, p) ->
                    if (p == null) emptyList() else { if (p.next == null) next.remove(k) else next[k] = p.next; p.results }
                }
                cursors = next
                val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
                found += mixed.filter { passes(it) && seen.add(it.id) }
            }
            results = results + found
        } finally {
            loading = false
        }
    }
}

@Composable
internal fun rememberBrowseState(state: BrowseState, kind: String, active: Boolean): BrowseState {
    // Loads while browsing is shown; typing a search and clearing it again keeps what was loaded.
    LaunchedEffect(active, kind, state.genre, state.sort, state.decade, state.minRating) {
        if (!active) return@LaunchedEffect
        val key = listOf(kind, state.genre, state.sort, state.decade, state.minRating)
        if (key == state.loadedFor && state.results.isNotEmpty()) return@LaunchedEffect
        state.loadedFor = key
        state.load(kind, fresh = true)
    }
    return state
}

/** The browse filters and results, as items of the Search page's grid. */
internal fun LazyGridScope.browseItems(state: BrowseState, kind: String, showFilters: Boolean, onKind: (String) -> Unit, onOpen: (Metadata.SearchResult) -> Unit) {
    if (showFilters) item(span = { GridItemSpan(maxLineSpan) }, key = "browse-filters") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            KindSwitch(kind, Modifier.fillMaxWidth()) { onKind(it) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("POPULAR" to "Popular", "RATING" to "Top rated", "NEWEST" to "Newest")) { (v, label) ->
                    Chip(label, selected = state.sort == v) { state.sort = v }
                }
                item { Spacer(Modifier.width(8.dp)) }
                // IMDb rating at least this: "Star rating" = any, then 6+ / 7+ / 8+.
                item { Chip("Star rating", selected = state.minRating == null, icon = Icons.Rounded.Star) { state.minRating = null } }
                items(listOf(6.0, 7.0, 8.0)) { v ->
                    Chip("${v.toInt()}+", selected = state.minRating == v) { state.minRating = if (state.minRating == v) null else v }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf<Int?>(null, 2020, 2010, 2000, 1990, 0)) { d ->
                    val label = when (d) { null -> "Any year"; 0 -> "Older"; else -> "${d}s" }
                    Chip(label, selected = state.decade == d) { state.decade = d }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf<String?>(null) + Metadata.browseGenres) { g ->
                    Chip(g ?: "All genres", selected = state.genre == g) { state.genre = g }
                }
            }
        }
    }
    item(span = { GridItemSpan(maxLineSpan) }, key = "browse-caption") {
        val sort = when (state.sort) { "RATING" -> "Top rated"; "NEWEST" -> "Newest"; else -> "Popular" }
        SectionCaption(listOfNotNull(sort, state.genre).joinToString(" · "))
    }
    itemsIndexed(state.results, key = { _, r -> "browse-${r.kind}-${r.id}" }) { i, r ->
        CatalogueTile(r, Modifier.entrance(i % 24)) { onOpen(r) }
    }
    item(span = { GridItemSpan(maxLineSpan) }, key = "browse-more") {
        val scope = rememberCoroutineScope()
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.size(24.dp), color = Palette.Coral, strokeWidth = 2.dp)
                state.failed && state.results.isEmpty() -> Text("Couldn't reach the catalogue. Check your connection.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                state.results.isEmpty() -> Text("Nothing matches those filters.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                state.more -> GhostButton("More") { scope.launch { state.load(kind, fresh = false) } }
            }
        }
    }
}

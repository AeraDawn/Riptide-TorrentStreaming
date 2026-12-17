package io.github.aeradawn.riptide

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Shows and films opened from the catalogue (search) that aren't in the library: their page
 * opens without adding them. They get negative ids, so a title page tells them apart; "Add to
 * library" makes them real (see [add]).
 */
object Previews {
    private val next = AtomicLong(-1)
    private val byId = ConcurrentHashMap<Long, MutableStateFlow<MediaEntity?>>()
    private val results = ConcurrentHashMap<Long, Metadata.SearchResult>()
    private val byImdb = ConcurrentHashMap<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun isPreview(id: Long) = id < 0

    /** A page id for [r]: shown at once from what the search knows, filled in with its details. */
    fun open(r: Metadata.SearchResult): Long {
        byImdb[r.id]?.let { return it }
        val id = next.getAndDecrement()
        val flow = MutableStateFlow<MediaEntity?>(
            MediaEntity(id = id, kind = r.kind, title = r.title, detectedTitle = r.title, year = r.year, imdbId = r.id, posterUrl = r.posterUrl, addedAt = 0, matchState = MatchState.MATCHED)
        )
        byId[id] = flow
        results[id] = r
        byImdb[r.id] = id
        scope.launch {
            runCatching {
                val d = Metadata.details(r.id, r.kind)
                val base = flow.value ?: return@runCatching
                val full = base.copy(
                    title = d.title, year = d.year ?: base.year, overview = d.overview, posterUrl = d.posterUrl ?: base.posterUrl,
                    backdropUrl = d.backdropUrl, genres = d.genres.joinToString(","), runtimeMin = d.runtimeMin,
                    trailerKey = d.trailerKey, awards = d.awards, imdbRating = d.imdbRating,
                )
                flow.value = full
                flow.value = runCatching { Library.withAnime(full, d.genres, full.title) }.getOrDefault(full)
            }
        }
        return id
    }

    fun media(id: Long): StateFlow<MediaEntity?> = byId[id] ?: MutableStateFlow(null)

    /** Adds the preview [id] to the library; the library id (also kept for when it's opened again). */
    suspend fun add(id: Long): Long {
        val r = results[id] ?: error("Not found")
        return Library.addTitle(r)
    }
}

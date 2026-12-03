package io.github.aeradawn.riptide

import java.util.concurrent.ConcurrentHashMap

/**
 * Every episode a show has (or will have), from its IMDb listing: so a show's page can show
 * the episodes and seasons no torrent has, greyed out, and the ones still to air with dates.
 */
object EpisodeGuide {

    data class Entry(
        val season: Int,
        val episode: Int,
        val title: String,
        val overview: String?,
        val stillUrl: String?,
        /** Air date (midnight UTC, epoch ms), when known. */
        val airsAt: Long?,
        /** Counted straight through every season (anime is often released numbered that way). */
        val absolute: Int,
    ) {
        val aired: Boolean get() = airsAt == null || airsAt <= System.currentTimeMillis()
        /** Selection key for a missing episode on a show's page. */
        val key: String get() = "missing:$season:$episode"
        val airDate: String? get() = airsAt?.let { date.get()!!.format(java.util.Date(it)) }
    }

    // SimpleDateFormat isn't thread-safe; ThreadLocal.withInitial needs Android 8.
    private fun format(pattern: String, locale: java.util.Locale) = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() = java.text.SimpleDateFormat(pattern, locale).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    }
    private val date = format("MMM d, yyyy", java.util.Locale.getDefault())
    private val iso = format("yyyy-MM-dd", java.util.Locale.US)
    private val cache = ConcurrentHashMap<String, Pair<Long, List<Entry>>>()
    private const val KEEP_MS = 6 * 60 * 60 * 1000L

    /** The show's episodes in order (no specials), or empty when it isn't matched or can't be fetched. */
    suspend fun forMedia(m: MediaEntity): List<Entry> {
        if (m.kind != Kind.SHOW) return emptyList()
        val id = m.imdbId ?: return emptyList()
        cache[id]?.let { (at, list) -> if (System.currentTimeMillis() - at < KEEP_MS) return list }
        val eps = runCatching { Metadata.details(id, Kind.SHOW).episodes }.getOrNull() ?: return cache[id]?.second.orEmpty()
        val list = eps.filter { it.season > 0 }
            .distinctBy { it.season to it.episode }
            .sortedWith(compareBy({ it.season }, { it.episode }))
            .mapIndexed { i, e ->
                Entry(e.season, e.episode, e.title, e.overview, e.stillUrl,
                    e.released?.take(10)?.let { d -> runCatching { iso.get()!!.parse(d)?.time }.getOrNull() }, i + 1)
            }
        cache[id] = System.currentTimeMillis() to list
        return list
    }
}

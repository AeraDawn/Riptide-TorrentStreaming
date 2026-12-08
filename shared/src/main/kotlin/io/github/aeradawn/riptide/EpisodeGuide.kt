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
            .let { l ->
                // Anime: Kitsu's pictures first; metahub's are mostly one stock picture (A4).
                // Only the ones already kept: fetching waited up to 30 s, and the page has no
                // listing (so no straight-through numbers) until this returns. [withAnimePictures]
                // fetches new ones after the page shows.
                if (m.anime) withPictures(l, AnimeStills.known(id)) else l
            }
        cache[id] = System.currentTimeMillis() to list
        if (m.anime) rememberSizes(id, list)
        return list
    }

    private fun withPictures(l: List<Entry>, pics: Map<Int, String>) =
        if (pics.isEmpty()) l else l.map { e -> pics[e.absolute]?.let { e.copy(stillUrl = it) } ?: e }

    /**
     * Anime: [list] with the Kitsu episode pictures kept so far, and fetching the rest started in
     * the background ([AnimeStills.changed] says when more came). The kept listing gets them too.
     * Not anime: [list] as it is.
     */
    fun withAnimePictures(m: MediaEntity, list: List<Entry>): List<Entry> {
        val id = m.imdbId
        if (!m.anime || id == null || list.isEmpty()) return list
        AnimeStills.ensure(id, m.title, m.year)
        val out = withPictures(list, AnimeStills.known(id))
        cache[id]?.let { (at, _) -> cache[id] = at to out }
        return out
    }

    // Anime is shown numbered straight through ("Episode 70", not "S2 · E9") everywhere, even
    // before its page has been opened this run: each anime's season sizes are kept on disk.
    private val sizesFile get() = java.io.File(Platform.dataDir, "anime-seasons.json")
    private val sizes: ConcurrentHashMap<String, Map<Int, Int>> by lazy {
        val map = ConcurrentHashMap<String, Map<Int, Int>>()
        runCatching {
            val j = org.json.JSONObject(SafeFiles.readable(sizesFile)?.readText() ?: return@runCatching)
            for (id in j.keys()) {
                val o = j.getJSONObject(id)
                map[id] = o.keys().asSequence().associate { it.toInt() to o.getInt(it) }
            }
        }
        map
    }

    private fun rememberSizes(id: String, list: List<Entry>) {
        val s = list.groupingBy { it.season }.eachCount()
        if (s.isEmpty() || sizes[id] == s) return
        sizes[id] = s
        runCatching {
            val j = org.json.JSONObject()
            for ((k, v) in sizes) j.put(k, org.json.JSONObject().apply { v.forEach { (sn, n) -> put(sn.toString(), n) } })
            SafeFiles.write(sizesFile, j.toString())
        }
    }

    /** An anime episode's number counted straight through its seasons, when known. */
    fun absolute(m: MediaEntity?, season: Int?, episode: Int?): Int? {
        if (m == null || !m.anime || m.kind != Kind.SHOW || episode == null) return null
        val id = m.imdbId ?: return null
        val sn = season ?: 1
        cache[id]?.second?.firstOrNull { it.season == sn && it.episode == episode }?.let { return it.absolute }
        val s = sizes[id] ?: return null
        if (sn !in s) return null
        return s.filterKeys { it in 1 until sn }.values.sum() + episode
    }

    /** How an episode is named: "Episode 70" for anime (straight through), else "S2 · E9". */
    fun label(v: VideoEntity, m: MediaEntity?): String = absolute(m, v.season, v.episode)?.let { "Episode $it" } ?: v.label

    /** The number shown on an episode's row: straight through for anime. */
    fun number(v: VideoEntity, m: MediaEntity?): Int? = absolute(m, v.season, v.episode) ?: v.episode
}

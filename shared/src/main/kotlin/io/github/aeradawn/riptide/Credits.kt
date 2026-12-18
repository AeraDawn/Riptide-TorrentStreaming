package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * When the end credits start, from TheIntroDB (theintrodb.org): a free, community-built
 * database of intro / recap / credits timestamps for shows and films, readable without an
 * account. Used to mark a video watched once its credits begin, to offer the next episode
 * right there, and to skip the intro. Answers are cached on the device (including "not known").
 */
object Credits {
    private const val API = "https://api.theintrodb.org/v4/media"

    /** What TheIntroDB knows for one video; -1 = it has nothing for that part. */
    private data class Times(val credits: Long, val introStart: Long, val introEnd: Long, val tvdb: Long = -1)

    /** Cached results by video. The old credits-only cache (credits-cache.json) is left unread. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Times>()
    @Volatile private var loaded = false
    private val file get() = File(TorrentEngine.saveDir.absoluteFile.parentFile ?: TorrentEngine.saveDir, "introdb-cache.json")

    private fun key(m: MediaEntity, v: VideoEntity) = "${m.tmdbId ?: m.imdbId}:${v.season ?: 0}:${v.episode ?: 0}"

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val j = JSONObject(file.readText())
                j.keys().forEach { k -> j.optJSONObject(k)?.let { cache[k] = Times(it.optLong("c", -1), it.optLong("is", -1), it.optLong("ie", -1), it.optLong("tv", -1)) } }
            }
            loaded = true
        }
    }

    private fun save() = runCatching {
        val j = JSONObject()
        cache.forEach { (k, t) -> j.put(k, JSONObject().put("c", t.credits).put("is", t.introStart).put("ie", t.introEnd).put("tv", t.tvdb)) }
        SafeFiles.write(file, j.toString())
    }

    /**
     * Credits start in ms for [v], or null when unknown. P56 (owner 12-17), in order:
     * 1. TheIntroDB's version closest in length to this file ([durationMs]);
     * 2. its other version (asked without the length), if that time fits this file;
     * 3. for an episode, how long the credits run before the end on the show's other episodes;
     * 4. null: the player says it couldn't find the credits, with a link to submit them.
     */
    suspend fun startMs(m: MediaEntity?, v: VideoEntity?, durationMs: Long): Long? {
        val show = m?.let { it.tmdbId?.toString() ?: it.imdbId }
        val episode = v?.episode != null
        val ms = times(m, v, durationMs)?.credits?.takeIf { it > 0 }
        ms?.let { creditsPlausible(it, durationMs) }?.let { at ->
            // Remember how long this show's credits run before the end (step 3).
            if (show != null && episode && durationMs > 0) rememberTail(show, durationMs - at)
            return at
        }
        // Step 2. Arcane S01E04: its 38:50 version says credits at 38:55, past its own end; the
        // 40:42 version says 36:53, right for the 38:50 file too.
        times(m, v, durationMs, anyCut = true)?.credits?.takeIf { it > 0 && it != ms }?.let { other ->
            creditsPlausible(other, durationMs)?.let { at ->
                TorrentEngine.note("PLAYER", "Credits: the closest version's time didn't fit; using another version's ${at / 1000}s (P56)")
                return at
            }
        }
        // Step 3.
        val tail = if (show != null && episode && durationMs > 0) tails()[show] else null
        if (tail != null) {
            val at = durationMs - tail
            creditsPlausible(at, durationMs)?.let {
                TorrentEngine.note("PLAYER", "Credits: no usable time from TheIntroDB; using ${at / 1000}s, ${tail / 1000}s before the end as on this show's other episodes (P56)")
                return it
            }
        }
        TorrentEngine.note("PLAYER", "Credits: no usable time for this video (P56)")
        return null
    }

    /** P56: TheIntroDB's site, where people can submit the credits time themselves. */
    const val SITE = "https://theintrodb.org"

    /**
     * The page to submit [v]'s times on: the show's page (theintrodb.org/tv/<TVDB id>, episodes
     * listed there; owner 12-17), by the TVDB id TheIntroDB sent with its answer. Otherwise the site.
     */
    fun pageUrl(m: MediaEntity?, v: VideoEntity?): String {
        if (m == null || v == null || v.episode == null) return SITE
        load()
        val tvdb = cache[key(m, v)]?.tvdb?.takeIf { it > 0 } ?: cache[key(m, v) + "|any"]?.tvdb?.takeIf { it > 0 }
        return if (tvdb != null) "$SITE/tv/$tvdb" else SITE
    }

    /** P56: credits length before the end, by show (tmdb or imdb id), from episodes whose time fit. */
    private val tailFile get() = File(file.parentFile, "credits-tails.json")
    @Volatile private var tailCache: MutableMap<String, Long>? = null

    private fun tails(): MutableMap<String, Long> = tailCache ?: synchronized(this) {
        tailCache ?: java.util.concurrent.ConcurrentHashMap<String, Long>().also { map ->
            runCatching { val j = JSONObject(tailFile.readText()); j.keys().forEach { k -> map[k] = j.optLong(k) } }
            tailCache = map
        }
    }

    private fun rememberTail(show: String, tail: Long) {
        if (tail <= 0 || tails()[show] == tail) return
        tails()[show] = tail
        runCatching { SafeFiles.write(tailFile, JSONObject(tails() as Map<*, *>).toString()) }
    }

    /** The opening (intro) as start..end in ms, or null when unknown (P12: Skip intro). */
    suspend fun introMs(m: MediaEntity?, v: VideoEntity?, durationMs: Long): LongRange? {
        var t = times(m, v, durationMs) ?: return null
        // P56: the closest version may have no intro entry (Arcane S01E04's 38:50 one); the main one may.
        if (t.introEnd <= 0 || t.introEnd <= t.introStart) t = times(m, v, durationMs, anyCut = true) ?: return null
        if (t.introEnd <= 0 || t.introEnd <= t.introStart) return null
        val start = t.introStart.coerceAtLeast(0)
        // An intro ending past the middle is a bad entry or a different cut.
        if (durationMs > 0 && t.introEnd > durationMs / 2) return null
        return start..t.introEnd
    }

    /**
     * [anyCut]: ask without the video's length, so TheIntroDB answers from its main version
     * rather than the one closest in length (P56: used when that one's entry is unusable).
     */
    private suspend fun times(m: MediaEntity?, v: VideoEntity?, durationMs: Long, anyCut: Boolean = false): Times? = withContext(Dispatchers.IO) {
        if (m == null || v == null || (m.tmdbId == null && m.imdbId == null)) return@withContext null
        load()
        val k = key(m, v) + if (anyCut) "|any" else ""
        val which = if (anyCut) "TheIntroDB, any version" else "TheIntroDB"
        // Saved before P56 (no TVDB id, -1): asked once more so the submit link can point at the show.
        cache[k]?.takeIf { it.tvdb != -1L }?.let {
            TorrentEngine.debug("PLAYER") { "$which (saved): credits ${if (it.credits > 0) "at ${it.credits / 1000}s" else "unknown"}" }
            return@withContext it
        }
        val q = buildList {
            if (m.tmdbId != null) add("tmdb_id=${m.tmdbId}") else add("imdb_id=${m.imdbId}")
            if (v.episode != null) { add("season=${v.season ?: 1}"); add("episode=${v.episode}") }
            if (durationMs > 0 && !anyCut) add("duration_ms=$durationMs")
        }.joinToString("&")
        val result = runCatching {
            val c = URL("$API?$q").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8_000; c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "Riptide")
                c.setRequestProperty("Accept", "application/json")
                when (c.responseCode) {
                    200 -> parse(JSONObject(c.inputStream.bufferedReader().readText()))
                    404 -> Times(-1, -1, -1, 0)
                    else -> null // rate-limited or down: ask again next time
                }
            } finally { c.disconnect() }
        }.getOrNull()
        if (result != null) {
            cache[k] = result
            save()
            fun t(ms: Long) = "${ms / 60_000}:${"%02d".format(ms / 1000 % 60)}"
            TorrentEngine.note("PLAYER", listOf(
                if (result.credits > 0) "credits start at ${t(result.credits)}" else "no credits time",
                if (result.introEnd > 0) "intro ${t(result.introStart.coerceAtLeast(0))}–${t(result.introEnd)}" else "no intro time",
            ).joinToString(", ", prefix = "$which: ") + if (durationMs > 0) " (video ${t(durationMs)})" else "")
        }
        result
    }

    /** Segments are {start_ms, end_ms}; an intro's null start means "from the beginning", 0/0 means none. */
    private fun parse(j: JSONObject): Times {
        fun segs(name: String) = j.optJSONArray(name).let { a ->
            (0 until (a?.length() ?: 0)).mapNotNull { i ->
                val s = a!!.optJSONObject(i) ?: return@mapNotNull null
                (if (s.isNull("start_ms")) null else s.optLong("start_ms")) to (if (s.isNull("end_ms")) null else s.optLong("end_ms"))
            }
        }
        // The earliest valid credits segment (start set; 0/0 means "no credits").
        val credits = segs("credits").mapNotNull { (start, end) -> start?.takeIf { it > 0 && (end == null || end > it) } }.minOrNull() ?: -1L
        // The first intro with an end.
        val intro = segs("intro").filter { (start, end) -> end != null && end > (start ?: 0) }.minByOrNull { it.first ?: 0 }
        return Times(credits, intro?.first ?: if (intro != null) 0L else -1L, intro?.second ?: -1L, j.optLong("tvdb_id", 0))
    }

    /**
     * Ignore credits times that can't be right for this file (a different cut, or a bad entry).
     * End credits sit in the last 15 % of a video (8 minutes for short episodes); half the video
     * let a wrong entry put the up-next countdown 15 minutes before the end (P6).
     */
    fun creditsPlausible(ms: Long, durationMs: Long): Long? {
        if (durationMs <= 0) return ms
        val window = maxOf(durationMs * 15 / 100, 8 * 60_000L)
        return ms.takeIf { it in (durationMs - window).coerceAtLeast(durationMs / 2) until durationMs }
            ?: run { TorrentEngine.debug("PLAYER", "Ignoring credits time ${ms / 1000}s for a ${durationMs / 1000}s video"); null }
    }
}

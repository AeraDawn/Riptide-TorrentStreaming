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
    private data class Times(val credits: Long, val introStart: Long, val introEnd: Long)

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
                j.keys().forEach { k -> j.optJSONObject(k)?.let { cache[k] = Times(it.optLong("c", -1), it.optLong("is", -1), it.optLong("ie", -1)) } }
            }
            loaded = true
        }
    }

    private fun save() = runCatching {
        val j = JSONObject()
        cache.forEach { (k, t) -> j.put(k, JSONObject().put("c", t.credits).put("is", t.introStart).put("ie", t.introEnd)) }
        SafeFiles.write(file, j.toString())
    }

    /** Credits start in ms for [v], or null when unknown. [durationMs] picks the right cut of a film. */
    suspend fun startMs(m: MediaEntity?, v: VideoEntity?, durationMs: Long): Long? =
        times(m, v, durationMs)?.credits?.takeIf { it > 0 }?.let { creditsPlausible(it, durationMs) }

    /** The opening (intro) as start..end in ms, or null when unknown (P12: Skip intro). */
    suspend fun introMs(m: MediaEntity?, v: VideoEntity?, durationMs: Long): LongRange? {
        val t = times(m, v, durationMs) ?: return null
        if (t.introEnd <= 0 || t.introEnd <= t.introStart) return null
        val start = t.introStart.coerceAtLeast(0)
        // An intro ending past the middle is a bad entry or a different cut.
        if (durationMs > 0 && t.introEnd > durationMs / 2) return null
        return start..t.introEnd
    }

    private suspend fun times(m: MediaEntity?, v: VideoEntity?, durationMs: Long): Times? = withContext(Dispatchers.IO) {
        if (m == null || v == null || (m.tmdbId == null && m.imdbId == null)) return@withContext null
        load()
        val k = key(m, v)
        cache[k]?.let {
            TorrentEngine.debug("PLAYER") { "TheIntroDB (saved): credits ${if (it.credits > 0) "at ${it.credits / 1000}s" else "unknown"}" }
            return@withContext it
        }
        val q = buildList {
            if (m.tmdbId != null) add("tmdb_id=${m.tmdbId}") else add("imdb_id=${m.imdbId}")
            if (v.episode != null) { add("season=${v.season ?: 1}"); add("episode=${v.episode}") }
            if (durationMs > 0) add("duration_ms=$durationMs")
        }.joinToString("&")
        val result = runCatching {
            val c = URL("$API?$q").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8_000; c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "Riptide")
                c.setRequestProperty("Accept", "application/json")
                when (c.responseCode) {
                    200 -> parse(JSONObject(c.inputStream.bufferedReader().readText()))
                    404 -> Times(-1, -1, -1)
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
            ).joinToString(", ", prefix = "TheIntroDB: ") + if (durationMs > 0) " (video ${t(durationMs)})" else "")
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
        return Times(credits, intro?.first ?: if (intro != null) 0L else -1L, intro?.second ?: -1L)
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

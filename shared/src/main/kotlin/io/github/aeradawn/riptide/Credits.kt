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
 * account. Used to mark a video watched once its credits begin, and to offer the next
 * episode right there. Answers are cached on the device (including "not known").
 */
object Credits {
    private const val API = "https://api.theintrodb.org/v4/media"
    /** Cached results: key → credits start in ms, or -1 when the database has none. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var loaded = false
    private val file get() = File(TorrentEngine.saveDir.absoluteFile.parentFile ?: TorrentEngine.saveDir, "credits-cache.json")

    private fun key(m: MediaEntity, v: VideoEntity) = "${m.tmdbId ?: m.imdbId}:${v.season ?: 0}:${v.episode ?: 0}"

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching { val j = JSONObject(file.readText()); j.keys().forEach { cache[it] = j.getLong(it) } }
            loaded = true
        }
    }

    private fun save() = runCatching { file.writeText(JSONObject(cache as Map<*, *>).toString()) }

    /** Credits start in ms for [v], or null when unknown. [durationMs] picks the right cut of a film. */
    suspend fun startMs(m: MediaEntity?, v: VideoEntity?, durationMs: Long): Long? = withContext(Dispatchers.IO) {
        if (m == null || v == null || (m.tmdbId == null && m.imdbId == null)) return@withContext null
        load()
        val k = key(m, v)
        cache[k]?.let { return@withContext it.takeIf { ms -> ms > 0 }?.let { ms -> plausible(ms, durationMs) } }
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
                    200 -> {
                        val j = JSONObject(c.inputStream.bufferedReader().readText())
                        val arr = j.optJSONArray("credits")
                        // The earliest valid credits segment (start set; 0/0 means "no credits").
                        (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                            val s = arr!!.optJSONObject(i) ?: return@mapNotNull null
                            val start = if (s.isNull("start_ms")) null else s.optLong("start_ms")
                            val end = if (s.isNull("end_ms")) null else s.optLong("end_ms")
                            start?.takeIf { it > 0 && (end == null || end > it) }
                        }.minOrNull() ?: -1L
                    }
                    404 -> -1L
                    else -> null // rate-limited or down: ask again next time
                }
            } finally { c.disconnect() }
        }.getOrNull()
        if (result != null) {
            cache[k] = result
            save()
            TorrentEngine.note("PLAYER", if (result > 0) "Credits start at ${result / 60_000}:${"%02d".format(result / 1000 % 60)} (TheIntroDB)" else "TheIntroDB has no credits time for this video")
        }
        result?.takeIf { it > 0 }?.let { plausible(it, durationMs) }
    }

    /** Ignore times that can't be right for this file (a different cut, or a bad entry). */
    private fun plausible(ms: Long, durationMs: Long): Long? =
        if (durationMs <= 0) ms else ms.takeIf { it in (durationMs / 2) until durationMs }
}

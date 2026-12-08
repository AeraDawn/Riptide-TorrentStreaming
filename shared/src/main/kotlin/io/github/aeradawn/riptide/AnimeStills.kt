package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Episode pictures for anime from Kitsu (public, no key). Cinemeta's come from metahub, which
 * serves one stock picture for every episode it has none for: most of a long anime (One Piece).
 * Kitsu numbers anime episodes straight through, so pictures are keyed by that number.
 * Kept on disk per show; fetched again after [KEEP_MS] so airing shows get new episodes.
 */
object AnimeStills {

    // kitsu.io moved to kitsu.app; HttpURLConnection won't follow a redirect to another host.
    private val HOSTS = listOf("https://kitsu.app/api/edge", "https://kitsu.io/api/edge")
    private const val PAGE = 20 // Kitsu's largest page for episodes
    private const val KEEP_MS = 3 * 24 * 60 * 60 * 1000L
    private val dir get() = File(Platform.dataDir, "anime-stills")
    private val memory = ConcurrentHashMap<String, Pair<Long, Map<Int, String>>>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Pictures already kept (memory or disk), without asking Kitsu: instant, maybe old or empty. */
    fun known(imdbId: String): Map<Int, String> =
        (memory[imdbId] ?: load(imdbId)?.also { memory[imdbId] = it })?.second.orEmpty()

    /** Picture per straight-through episode number, or empty when Kitsu has none or can't be reached. */
    suspend fun forShow(imdbId: String, title: String, year: Int?): Map<Int, String> =
        locks.getOrPut(imdbId) { Mutex() }.withLock {
            val now = System.currentTimeMillis()
            val known = memory[imdbId] ?: load(imdbId)?.also { memory[imdbId] = it }
            if (known != null && now - known.first < KEEP_MS) return@withLock known.second
            // Runs after the page shows, so it may take a while (One Piece: ~60 pages). What came
            // before a timeout is kept (it was all thrown away, so One Piece never got past
            // metahub's pictures), saved as out of date so the next visit fetches again.
            val got = ConcurrentHashMap<Int, String>()
            val done = withTimeoutOrNull(120_000) { runCatching { fetch(title, year, got) }.isSuccess } == true
            val pics = (known?.second.orEmpty()) + got
            TorrentEngine.note("ARTWORK", "Kitsu episode pictures for $title: ${got.size} fetched" + if (done) "" else " (stopped early; kept)")
            if (got.isEmpty()) return@withLock known?.second.orEmpty()
            val at = if (done) now else 0L
            memory[imdbId] = at to pics
            save(imdbId, at, pics)
            pics
        }

    /** Fills [out] as pages come in, so a timeout keeps what came. Throws if Kitsu can't be used. */
    private suspend fun fetch(title: String, year: Int?, out: MutableMap<Int, String>): Unit = withContext(Dispatchers.IO) {
        val (base, id) = find(title, year) ?: throw java.io.IOException("not found on Kitsu")
        val first = JSONObject(get("$base/anime/$id/episodes?page[limit]=$PAGE&page[offset]=0&sort=number"))
        val total = first.optJSONObject("meta")?.optInt("count") ?: 0
        fun take(page: JSONObject) {
            val data = page.optJSONArray("data") ?: return
            for (i in 0 until data.length()) {
                val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
                val n = a.optInt("number", -1).takeIf { it > 0 } ?: continue
                val pic = a.optJSONObject("thumbnail")?.let { it.str("original") ?: it.str("large") } ?: continue
                out[n] = pic
            }
        }
        take(first)
        // The rest in a few parallel batches (One Piece: ~60 pages).
        (PAGE until total step PAGE).chunked(10).forEach { batch ->
            coroutineScope {
                batch.map { off -> async { runCatching { JSONObject(get("$base/anime/$id/episodes?page[limit]=$PAGE&page[offset]=$off&sort=number")) }.getOrNull() } }
                    .awaitAll().filterNotNull().forEach { take(it) }
            }
        }
    }

    /** Kitsu's id for the anime that's really [title]: one of its names matches, year within one. */
    private fun find(title: String, year: Int?): Pair<String, String>? {
        val want = NameParser.normalize(title)
        for (base in HOSTS) {
            val body = runCatching { get("$base/anime?filter[text]=${encode(title)}&page[limit]=10") }.getOrNull() ?: continue
            val data = JSONObject(body).optJSONArray("data") ?: return null
            val hits = (0 until data.length()).mapNotNull { data.optJSONObject(it) }.filter { d ->
                val a = d.optJSONObject("attributes") ?: return@filter false
                val names = buildList {
                    a.str("canonicalTitle")?.let(::add)
                    a.optJSONObject("titles")?.let { t -> t.keys().forEach { k -> t.str(k)?.let(::add) } }
                    a.optJSONArray("abbreviatedTitles")?.let { s -> for (i in 0 until s.length()) s.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
                }
                val y = a.str("startDate")?.take(4)?.toIntOrNull()
                names.any { NameParser.normalize(it) == want } && (year == null || y == null || kotlin.math.abs(y - year) <= 1)
            }
            // The TV series over a film or special of the same name.
            val pick = hits.firstOrNull { it.optJSONObject("attributes")?.str("subtype") == "TV" } ?: hits.firstOrNull()
            return pick?.optString("id")?.takeIf { it.isNotBlank() }?.let { base to it }
        }
        return null
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.api+json")
            if (c.responseCode !in 200..299) throw java.io.IOException("Kitsu HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    private fun file(imdbId: String) = File(dir, "$imdbId.json")

    private fun load(imdbId: String): Pair<Long, Map<Int, String>>? = runCatching {
        val j = JSONObject(SafeFiles.readable(file(imdbId))?.readText() ?: return null)
        val p = j.getJSONObject("pictures")
        j.getLong("at") to p.keys().asSequence().associate { it.toInt() to p.getString(it) }
    }.getOrNull()

    private fun save(imdbId: String, at: Long, pics: Map<Int, String>) {
        runCatching {
            dir.mkdirs()
            val p = JSONObject().apply { pics.forEach { (n, u) -> put(n.toString(), u) } }
            SafeFiles.write(file(imdbId), JSONObject().put("at", at).put("pictures", p).toString())
        }
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun encode(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
}

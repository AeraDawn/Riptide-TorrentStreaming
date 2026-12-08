package io.github.aeradawn.riptide

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Episode pictures for anime from TVmaze and Kitsu (both public, no key). Cinemeta's come from
 * metahub, which serves one stock picture for every episode it has none for: most of a long anime
 * (One Piece). Pictures are keyed by the straight-through episode number. TVmaze has nearly every
 * episode in one request (found by IMDb id, numbered by counting its regular episodes in order);
 * Kitsu's own numbers win where it has a picture, but it often has few (One Piece: 53).
 * Kept on disk per show; fetched again after [KEEP_MS] so airing shows get new episodes.
 * Fetched in the background ([ensure]) from when a show is in the library until every page
 * came, saving as it goes; [changed] tells an open show page to redraw.
 */
object AnimeStills {

    // kitsu.io moved to kitsu.app; HttpURLConnection won't follow a redirect to another host.
    private val HOSTS = listOf("https://kitsu.app/api/edge", "https://kitsu.io/api/edge")
    private const val PAGE = 20 // Kitsu's largest page for episodes
    private const val KEEP_MS = 3 * 24 * 60 * 60 * 1000L
    private const val FORMAT = 3 // 3: TVmaze added, so older sets are fetched again
    private const val PARALLEL = 3 // more got pages refused (One Piece: ~55 pages)
    private val dir get() = File(Platform.dataDir, "anime-stills")
    private val memory = ConcurrentHashMap<String, Pair<Long, Map<Int, String>>>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap.newKeySet<String>()

    /** IMDb id of a show whose pictures just grew. */
    val changed = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Pictures already kept (memory or disk), without asking Kitsu: instant, maybe old or empty. */
    fun known(imdbId: String): Map<Int, String> =
        (memory[imdbId] ?: load(imdbId)?.also { memory[imdbId] = it })?.second.orEmpty()

    /** Starts fetching in the background unless the kept pictures are complete and fresh. */
    fun ensure(imdbId: String, title: String, year: Int?) {
        if (fresh(imdbId) || !running.add(imdbId)) return
        scope.launch {
            try {
                // Unreachable or refused part way: try again later (1, 2, 4 … up to 30 min).
                var wait = 60_000L
                while (!fetchShow(imdbId, title, year)) { delay(wait); wait = (wait * 2).coerceAtMost(30 * 60_000L) }
            } finally { running.remove(imdbId) }
        }
    }

    private fun fresh(imdbId: String): Boolean {
        val k = memory[imdbId] ?: load(imdbId)?.also { memory[imdbId] = it } ?: return false
        return k.first > 0 && System.currentTimeMillis() - k.first < KEEP_MS
    }

    /** One full pass; true when it's settled (every page came, or Kitsu doesn't have the show). */
    private suspend fun fetchShow(imdbId: String, title: String, year: Int?): Boolean =
        locks.getOrPut(imdbId) { Mutex() }.withLock {
            if (fresh(imdbId)) return@withLock true
            val now = System.currentTimeMillis()
            val pics = ConcurrentHashMap(known(imdbId))
            val before = pics.size
            TorrentEngine.note("ARTWORK", "Fetching episode pictures for $title ($before kept)")
            // TVmaze first: one request for every episode. Kitsu's (exact numbers) replace these below.
            val tv = runCatching { tvmaze(imdbId) }
            tv.getOrNull()?.forEach { (n, u) -> pics.putIfAbsent(n, u) }
            TorrentEngine.note("ARTWORK", "TVmaze episode pictures for $title: " + (tv.getOrNull()?.size?.toString() ?: "unreachable (${tv.exceptionOrNull()?.message})"))
            if (!tv.getOrNull().isNullOrEmpty()) { save(imdbId, 0L, pics); changed.tryEmit(imdbId) }
            // Saved after every batch as out of date (at 0), so a closed app keeps what came.
            val result = runCatching { fetch(title, year, pics) { save(imdbId, 0L, pics); changed.tryEmit(imdbId) } }
            val missing = result.getOrNull()
            val notOnKitsu = result.exceptionOrNull() is NotOnKitsu
            // TVmaze's full set is enough to stop retrying; Kitsu gets another go when this goes stale.
            val done = missing == 0 || notOnKitsu || !tv.getOrNull().isNullOrEmpty()
            TorrentEngine.note("ARTWORK", "Kitsu episode pictures for $title: ${pics.size} (${pics.size - before} new)" + when {
                notOnKitsu -> "; not on Kitsu"
                missing == null -> "; Kitsu unreachable (${result.exceptionOrNull()?.message}), trying again later"
                missing > 0 -> "; $missing pages didn't come, trying again later"
                else -> ""
            })
            save(imdbId, if (done) now else 0L, pics)
            changed.tryEmit(imdbId)
            done
        }

    /**
     * Every regular TVmaze episode's picture, numbered 1, 2, 3… in TVmaze's order (season, then
     * number; long anime are filed by year there, restarting at 1 each year). Empty when TVmaze
     * doesn't have the show.
     */
    private fun tvmaze(imdbId: String): Map<Int, String> {
        val show = try { JSONObject(get("https://api.tvmaze.com/lookup/shows?imdb=${encode(imdbId)}", json = "application/json")) }
            catch (e: java.io.FileNotFoundException) { return emptyMap() }
        val id = show.optInt("id").takeIf { it > 0 } ?: return emptyMap()
        val all = org.json.JSONArray(get("https://api.tvmaze.com/shows/$id/episodes", json = "application/json"))
        val regular = (0 until all.length()).mapNotNull { all.optJSONObject(it) }
            .filter { (it.str("type") ?: "regular") == "regular" && !it.isNull("number") && !it.isNull("season") }
            .sortedWith(compareBy({ it.optInt("season") }, { it.optInt("number") }))
        val out = HashMap<Int, String>()
        regular.forEachIndexed { i, e -> e.optJSONObject("image")?.let { it.str("original") ?: it.str("medium") }?.let { out[i + 1] = it } }
        return out
    }

    private class NotOnKitsu : java.io.IOException("not found on Kitsu")

    /**
     * Fills [out] page by page, calling [saved] after each batch. Returns how many pages failed
     * (each tried three times); throws if Kitsu can't be used at all.
     */
    private suspend fun fetch(title: String, year: Int?, out: MutableMap<Int, String>, saved: () -> Unit): Int = withContext(Dispatchers.IO) {
        val (base, id) = find(title, year) ?: throw NotOnKitsu()
        fun url(off: Int) = "$base/anime/$id/episodes?page[limit]=$PAGE&page[offset]=$off&sort=number"
        val first = JSONObject(get(url(0)))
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
        suspend fun page(off: Int): JSONObject? {
            repeat(3) { attempt ->
                runCatching { return JSONObject(get(url(off))) }
                delay(2_000L shl attempt) // refused when asked too fast
            }
            return null
        }
        take(first)
        var failed = 0
        (PAGE until total step PAGE).chunked(PARALLEL).forEach { batch ->
            coroutineScope { batch.map { off -> async { page(off) } }.awaitAll() }.forEach { if (it == null) failed++ else take(it) }
            saved()
        }
        failed
    }

    /** Kitsu's id for the anime that's really [title]: one of its names matches, year within one. */
    private fun find(title: String, year: Int?): Pair<String, String>? {
        val want = NameParser.normalize(title)
        var error: Throwable? = null
        for (base in HOSTS) {
            val body = runCatching { get("$base/anime?filter[text]=${encode(title)}&page[limit]=10") }.onFailure { error = it }.getOrNull() ?: continue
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
        // No host answered: that's not "not on Kitsu".
        throw error ?: java.io.IOException("Kitsu unreachable")
    }

    private fun get(url: String, json: String = "application/vnd.api+json"): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", json)
            if (c.responseCode == 404) throw java.io.FileNotFoundException(url)
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode} from ${URL(url).host}")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    private fun file(imdbId: String) = File(dir, "$imdbId.json")

    private fun load(imdbId: String): Pair<Long, Map<Int, String>>? = runCatching {
        val j = JSONObject(SafeFiles.readable(file(imdbId))?.readText() ?: return null)
        val p = j.getJSONObject("pictures")
        // Before v2 a pass with refused pages was saved as complete (One Piece stuck at 53 for 3
        // days): older files count as out of date, so they're fetched again.
        val at = if (j.optInt("v") >= FORMAT) j.getLong("at") else 0L
        at to p.keys().asSequence().associate { it.toInt() to p.getString(it) }
    }.getOrNull()

    private fun save(imdbId: String, at: Long, pics: Map<Int, String>) {
        runCatching {
            dir.mkdirs()
            val p = JSONObject().apply { pics.forEach { (n, u) -> put(n.toString(), u) } }
            SafeFiles.write(file(imdbId), JSONObject().put("v", FORMAT).put("at", at).put("pictures", p).toString())
        }
    }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun encode(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
}

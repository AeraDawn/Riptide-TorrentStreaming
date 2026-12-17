package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.AddController
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.sync.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Torrent search through the user's own Jackett or Prowlarr. Those tools manage the sites
 * (public or private, with the user's own logins) and expose one search API; each of their
 * indexers can be switched off here.
 */
object TorrentSearch {
    data class Indexer(val id: String, val name: String, val private: Boolean)

    data class Result(
        val title: String,
        val indexer: String,
        val size: Long,
        val seeders: Int,
        val leechers: Int,
        val published: String?,
        val category: String?,
        /** .torrent download (through Jackett/Prowlarr), preferred: keeps private-tracker passkeys. */
        val downloadUrl: String?,
        val magnet: String?,
        /** Cookie for downloading from a logged-in site. */
        val cookie: String = "",
        /** Whether it's a video (from the site's category or the name); null when unknown. */
        val video: Boolean? = null,
    ) {
        val isVideo: Boolean? get() = video ?: ResultParser.isVideo(category, title)
    }

    private val s get() = Settings.current
    /** Jackett/Prowlarr is optional: only used when an address and key are filled in. */
    val bridgeConfigured: Boolean get() = s.searchUrl.isNotBlank() && s.searchApiKey.isNotBlank()
    val configured: Boolean get() = bridgeConfigured || SiteSearch.sites().any { it.enabled }

    /** Per-site problems from the last search ("Site: reason"), shown under the results. */
    @Volatile var lastProblems: List<String> = emptyList()
        private set
    private val base get() = s.searchUrl.trim().trimEnd('/')
    private val prowlarr get() = s.searchBackend == "PROWLARR"
    private fun disabled() = s.searchDisabled.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun get(url: String): String {
        val r = Http.request("GET", url, headers = if (prowlarr) mapOf("X-Api-Key" to s.searchApiKey.trim()) else emptyMap())
        if (r.code == 401 || r.code == 403) throw IllegalStateException("${if (prowlarr) "Prowlarr" else "Jackett"} rejected the API key.")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        return r.body
    }

    /** The indexers (sites) set up in Jackett/Prowlarr. */
    suspend fun indexers(): List<Indexer> = withContext(Dispatchers.IO) {
        if (prowlarr) {
            val a = JSONArray(get("$base/api/v1/indexer"))
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("enable", true) }.map {
                Indexer(it.getInt("id").toString(), it.optString("name"), it.optString("privacy") == "private")
            }
        } else {
            val a = JSONArray(get("$base/api/v2.0/indexers?configured=true&apikey=${Http.enc(s.searchApiKey.trim())}"))
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Indexer(it.getString("id"), it.optString("name"), it.optString("type") == "private")
            }
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * Searches every enabled site at once (and Jackett/Prowlarr, if set up). [onPartial] gets the
     * results gathered so far each time a site answers, so they can be shown as they come in;
     * [onProgress] gets (sites done, sites asked). [onlyHost]: just that site (searched again after
     * its browser check passed), without Jackett/Prowlarr.
     */
    suspend fun search(
        query: String,
        onPartial: (List<Result>) -> Unit = {},
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onlyHost: String? = null,
        /** Pages to ask for where paging works (Prowlarr): more for long shows (F1). */
        pages: Int = 1,
        /** Also ask Jackett/Prowlarr by this IMDb id (a film's page, F1). */
        imdbId: String? = null,
    ): List<Result> = withContext(Dispatchers.IO) {
        val problems = java.util.Collections.synchronizedList(mutableListOf<String>())
        val gathered = mutableListOf<Result>()
        val lock = Any()
        val sites = SiteSearch.sites().filter { it.enabled && (onlyHost == null || onlyHost in it.url) }
        val bridge = bridgeConfigured && onlyHost == null
        val byId = bridge && imdbId != null
        val total = sites.size + (if (bridge) 1 else 0) + (if (byId) 1 else 0)
        var done = 0
        onProgress(0, total)
        fun arrived(rs: List<Result>) {
            val snapshot = synchronized(lock) { gathered += rs; done++; lastProblems = problems.toList(); tidy(gathered.toList()) to done }
            onProgress(snapshot.second, total)
            onPartial(snapshot.first)
        }
        kotlinx.coroutines.coroutineScope {
            sites.forEach { site ->
                launch {
                    val rs = waitAtMost(45_000) {
                        runCatching { SiteSearch.searchOrRepair(site, query) }.onFailure { problems += "${site.name}: ${it.message}" }.getOrDefault(emptyList())
                    } ?: emptyList<Result>().also { problems += "${site.name}: took too long" }
                    arrived(rs)
                }
            }
            if (byId) launch { arrived(runCatching { searchById(imdbId!!) }.getOrDefault(emptyList())) }
            if (bridge) launch {
                arrived(runCatching { searchBridge(query, pages) }.onFailure { problems += "${if (prowlarr) "Prowlarr" else "Jackett"}: ${it.message}" }.getOrDefault(emptyList()))
            }
        }
        lastProblems = problems.toList()
        synchronized(lock) { tidy(gathered.toList()) }
    }

    private val btih = Regex("btih:([^&]+)", RegexOption.IGNORE_CASE)

    /** Two sets of results as one (filtered, no duplicates, by seeders). */
    fun merge(a: List<Result>, b: List<Result>): List<Result> = tidy(a + b)

    /** Filters (seeders, video only, adult), drops duplicates and sorts by seeders. */
    private fun tidy(all: List<Result>): List<Result> =
        all.filter { it.seeders < 0 || it.seeders >= s.searchMinSeeders || it.seeders == 0 && s.searchMinSeeders <= 1 }
            .filter { !s.searchVideoOnly || it.isVideo != false }
            .filter { !s.hideAdult || !AdultFilter.isAdult(it) }
            .distinctBy { (it.magnet?.let { m -> btih.find(m)?.groupValues?.get(1)?.lowercase() }) ?: (it.indexer + it.title) }
            .sortedByDescending { it.seeders }

    private suspend fun searchBridge(query: String, pages: Int = 1): List<Result> = withContext(Dispatchers.IO) {
        val off = disabled()
        val enabled = indexers().filter { it.id !in off }
        if (enabled.isEmpty()) return@withContext emptyList()
        val q = Http.enc(query.trim())
        val cats = if (s.searchVideoOnly) listOf(2000, 5000) else emptyList() // Movies, TV
        val results = if (prowlarr) {
            val pageSize = 200
            val url = "$base/api/v1/search?query=$q&type=search&limit=$pageSize" +
                enabled.joinToString("") { "&indexerIds=${it.id}" } + cats.joinToString("") { "&categories=$it" }
            val out = mutableListOf<Result>()
            val seen = HashSet<String>()
            for (page in 0 until pages.coerceAtLeast(1)) {
                val a = JSONArray(get(if (page == 0) url else "$url&offset=${page * pageSize}"))
                val fresh = prowlarrResults(a)
                    .filter { seen.add(it.indexer + "\u0000" + it.title) }
                out += fresh
                // Next page only while this one was full and still brought something new.
                if (a.length() < pageSize || fresh.isEmpty()) break
            }
            out
        } else {
            val url = "$base/api/v2.0/indexers/all/results?apikey=${Http.enc(s.searchApiKey.trim())}&Query=$q" +
                enabled.joinToString("") { "&Tracker%5B%5D=${Http.enc(it.id)}" } + cats.joinToString("") { "&Category%5B%5D=$it" }
            val a = JSONObject(get(url)).optJSONArray("Results") ?: JSONArray()
            (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
                Result(
                    title = j.optString("Title"),
                    indexer = j.optString("Tracker"),
                    size = j.optLong("Size"),
                    seeders = j.optInt("Seeders"),
                    leechers = j.optInt("Peers") - j.optInt("Seeders"),
                    published = j.optString("PublishDate").takeIf { it.isNotBlank() },
                    category = j.optString("CategoryDesc").takeIf { it.isNotBlank() },
                    video = j.optJSONArray("Category")?.let { a -> ResultParser.isVideoCategoryId((0 until a.length()).map { a.optInt(it) }) },
                    downloadUrl = j.optString("Link").takeIf { it.startsWith("http") },
                    magnet = j.optString("MagnetUri").takeIf { it.startsWith("magnet:") },
                )
            }
        }
        results.filter { it.seeders >= s.searchMinSeeders }.sortedByDescending { it.seeders }
    }

    private fun prowlarrResults(a: JSONArray): List<Result> = (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
        Result(
            title = j.optString("title"),
            indexer = j.optString("indexer"),
            size = j.optLong("size"),
            seeders = j.optInt("seeders"),
            leechers = j.optInt("leechers"),
            published = j.optString("publishDate").takeIf { it.isNotBlank() },
            category = j.optJSONArray("categories")?.optJSONObject(0)?.optString("name"),
            video = j.optJSONArray("categories")?.let { a -> ResultParser.isVideoCategoryId((0 until a.length()).mapNotNull { a.optJSONObject(it)?.optInt("id") }) },
            downloadUrl = j.optString("downloadUrl").takeIf { it.isNotBlank() },
            magnet = j.optString("magnetUrl").takeIf { it.startsWith("magnet:") },
        )
    }

    /**
     * Search by IMDb id through Jackett/Prowlarr (F1): sites that know ids return exact matches,
     * no name guessing; sites that don't simply return nothing. [season]/[episode] for shows
     * ([show] true), none for a film. Empty when Jackett/Prowlarr isn't set up.
     */
    suspend fun searchById(imdbId: String, show: Boolean = false, season: Int? = null, episode: Int? = null): List<Result> = withContext(Dispatchers.IO) {
        if (!bridgeConfigured || !imdbId.startsWith("tt")) return@withContext emptyList()
        val off = disabled()
        val enabled = indexers().filter { it.id !in off }
        if (enabled.isEmpty()) return@withContext emptyList()
        val tv = show || season != null
        val results = if (prowlarr) {
            // Prowlarr reads ids written into the query: {ImdbId:tt…}{Season:N}{Episode:N}.
            val q = "{ImdbId:$imdbId}" + (season?.let { "{Season:$it}" } ?: "") + (episode?.let { "{Episode:$it}" } ?: "")
            val url = "$base/api/v1/search?query=${Http.enc(q)}&type=${if (tv) "tvsearch" else "movie"}&limit=200" +
                enabled.joinToString("") { "&indexerIds=${it.id}" } + "&categories=${if (tv) 5000 else 2000}"
            prowlarrResults(JSONArray(get(url)))
        } else {
            // Jackett: its Torznab feed takes ids (the JSON results address doesn't).
            val url = "$base/api/v2.0/indexers/all/results/torznab/api?apikey=${Http.enc(s.searchApiKey.trim())}" +
                "&t=${if (tv) "tvsearch" else "movie"}&imdbid=$imdbId" + (season?.let { "&season=$it" } ?: "") +
                (episode?.let { "&ep=$it" } ?: "") + "&cat=${if (tv) 5000 else 2000}"
            torznab(get(url))
        }
        tidy(results)
    }

    /** Results from a Torznab (RSS) answer: title, link, size, seeders, peers, magnet. */
    internal fun torznab(xml: String): List<Result> {
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = f.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
        val items = doc.getElementsByTagName("item")
        return (0 until items.length).mapNotNull { i ->
            val item = items.item(i) as? org.w3c.dom.Element ?: return@mapNotNull null
            fun text(tag: String) = item.getElementsByTagName(tag).item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            val attrs = item.getElementsByTagName("torznab:attr").let { n ->
                (0 until n.length).mapNotNull { n.item(it) as? org.w3c.dom.Element }.associate { it.getAttribute("name") to it.getAttribute("value") }
            }
            val link = text("link")
            val seeders = attrs["seeders"]?.toIntOrNull() ?: 0
            Result(
                title = text("title") ?: return@mapNotNull null,
                indexer = text("jackettindexer") ?: text("prowlarrindexer") ?: "Jackett",
                size = text("size")?.toLongOrNull() ?: attrs["size"]?.toLongOrNull() ?: 0,
                seeders = seeders,
                leechers = ((attrs["peers"]?.toIntOrNull() ?: seeders) - seeders).coerceAtLeast(0),
                published = text("pubDate"),
                category = attrs["category"],
                downloadUrl = link?.takeIf { it.startsWith("http") },
                magnet = attrs["magneturl"]?.takeIf { it.startsWith("magnet:") } ?: link?.takeIf { it.startsWith("magnet:") },
            )
        }
    }

    // A film's page hands its IMDb id to the search screen, which is opened with just its text.
    @Volatile private var pendingId: Pair<String, String>? = null

    /** Opens a search for a film: returns the text; the search also asks by [imdbId]. */
    fun prepareFilm(query: String, imdbId: String?): String { pendingId = imdbId?.let { query to it }; return query }

    /** The id handed over with [query] by [prepareFilm], once. */
    fun claimId(query: String): String? = pendingId?.takeIf { it.first == query }?.second.also { if (it != null) pendingId = null }

    /** Add a result to the library: the .torrent if available (keeps private passkeys), else the magnet. */
    /** Adds [r] to the library; [into]: the show it was found for (see [Library.add]). */
    suspend fun add(r: Result, into: Long? = null) = withContext(Dispatchers.IO) {
        var problem: String? = null
        r.downloadUrl?.let { url ->
            runCatching {
                val headersCookie = r.cookie
                val (code, bytes) = if (r.indexer.isNotBlank() && bridgeConfigured && url.startsWith(base) && prowlarr) {
                    val c = Http.request("GET", url, mapOf("X-Api-Key" to s.searchApiKey.trim())); c.code to c.raw
                } else SiteSearch.fetch(url, headersCookie)
                when {
                    code == 299 -> { AddController.addQuietly(magnet = bytes.decodeToString(), into = into); return@withContext }
                    code in 200..299 && bytes.isNotEmpty() && bytes[0] == 'd'.code.toByte() -> { AddController.addQuietly(bytes = bytes, into = into); return@withContext }
                    code in 200..299 && bytes.decodeToString().trim().startsWith("magnet:") -> { AddController.addQuietly(magnet = bytes.decodeToString().trim(), into = into); return@withContext }
                    code in 200..299 && bytes.decodeToString(0, minOf(bytes.size, 2000)).contains("<html", true) -> {
                        // A download page rather than the file: follow its torrent/magnet link once.
                        val page = bytes.decodeToString()
                        if (Regex("(?i)<input[^>]+type=[\"']?password").containsMatchIn(page)) throw IllegalStateException("${r.indexer} asked to log in. Update its cookie in Settings → Search.")
                        val row = ResultParser.parse(page, url).firstOrNull { it.torrentUrl != null || it.magnet != null }
                        row?.torrentUrl?.let { t ->
                            val (c2, b2) = SiteSearch.fetch(t, headersCookie)
                            if (c2 in 200..299 && b2.isNotEmpty() && b2[0] == 'd'.code.toByte()) { AddController.addQuietly(bytes = b2, into = into); return@withContext }
                            if (c2 == 299) { AddController.addQuietly(magnet = b2.decodeToString(), into = into); return@withContext }
                        }
                        row?.magnet?.let { AddController.addQuietly(magnet = it, into = into); return@withContext }
                    }
                    code == 401 || code == 403 -> if (r.magnet == null) throw IllegalStateException("${r.indexer} refused the download (code $code). Its cookie may have expired: update it in Settings → Search.")
                    code >= 400 -> problem = "${r.indexer} answered with code $code."
                    else -> problem = "${r.indexer} didn't send a torrent file."
                }
            }.onFailure { problem = it.message }
        }
        r.magnet?.let { AddController.addQuietly(magnet = it, into = into); return@withContext }
        throw IllegalStateException(problem ?: "Couldn't download this torrent from ${r.indexer}.")
    }
}

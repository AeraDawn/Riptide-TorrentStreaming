package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app's own search engine: searches sites directly, with nothing else to install.
 * Each site is a small definition the user can add or edit:
 *  - RSS: an RSS/Torznab feed URL with {query} (most trackers, private ones included, offer one)
 *  - PAGE: a search page whose results contain magnet links
 *  - DETAILS: a search page linking to detail pages that hold the magnet / .torrent
 *  - ARCHIVE: the Internet Archive (built in)
 */
object SiteSearch {
    data class Site(
        val id: String,
        val name: String,
        val type: String,
        /** Search address with {query} where the words go. */
        val url: String,
        /** DETAILS: regex that result links must match (e.g. /torrent/\d+/). */
        val detailPattern: String = "",
        /** Optional cookie (logged-in private sites). */
        val cookie: String = "",
        val enabled: Boolean = true,
    ) {
        fun toJson() = JSONObject().put("id", id).put("name", name).put("type", type).put("url", url)
            .put("detailPattern", detailPattern).put("cookie", cookie).put("enabled", enabled)

        companion object {
            fun from(j: JSONObject) = Site(
                j.getString("id"), j.optString("name"), j.optString("type", "PAGE"), j.optString("url"),
                j.optString("detailPattern"), j.optString("cookie"), j.optBoolean("enabled", true),
            )
        }
    }

    val defaults = listOf(
        Site("archive", "Internet Archive", "ARCHIVE", "https://archive.org"),
    )

    fun sites(json: String = Settings.current.searchSites): List<Site> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).map { Site.from(a.getJSONObject(it)) }
    }.getOrNull()?.takeIf { json.isNotBlank() } ?: defaults

    fun encode(list: List<Site>): String = JSONArray(list.map { it.toJson() }).toString()

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"

    /** When set, every request is written here (for the setup diagnostics). */
    private val trace = ThreadLocal<MutableList<String>?>()
    @Volatile private var traceAll: MutableList<String>? = null

    private fun note(line: String) {
        (trace.get() ?: traceAll)?.let { synchronized(it) { if (it.size < 400) it += line } }
    }

    /** Short description of what came back: bot checks, JavaScript-only pages, and so on. */
    private fun describe(body: ByteArray, type: String?): String {
        val t = body.decodeToString(0, minOf(body.size, 200_000))
        val hints = mutableListOf<String>()
        if (Regex("(?i)just a moment|cf-chl|challenge-platform|cf_clearance|attention required").containsMatchIn(t)) hints += "Cloudflare bot check"
        if (Regex("(?i)captcha|are you a robot|ddos-guard|checking your browser").containsMatchIn(t)) hints += "bot check / captcha"
        val magnets = Regex("magnet:\\?xt=", RegexOption.IGNORE_CASE).findAll(t).count()
        if (magnets > 0) hints += "$magnets magnet link${if (magnets == 1) "" else "s"}"
        val scripts = Regex("<script", RegexOption.IGNORE_CASE).findAll(t).count()
        val text = t.replace(Regex("(?s)<script.*?</script>|<style.*?</style>|<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
        if (type?.contains("html") == true && scripts > 0 && text.length < 400) hints += "page is built by JavaScript ($scripts scripts, almost no text)"
        if (t.trimStart().startsWith("{") || t.trimStart().startsWith("[")) hints += "JSON"
        if (t.contains("<rss") || t.contains("<feed")) hints += "RSS/Atom feed"
        // The page's title says a lot when results are missing ("Login", "Just a moment…").
        Regex("(?is)<title[^>]*>(.*?)</title>").find(t)?.groupValues?.get(1)
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
            ?.let { hints += "titled “${unescape(it)}”" }
        if (Regex("(?i)type=[\"']?password").containsMatchIn(t)) hints += "has a password field (not logged in? check the cookie)"
        return listOfNotNull(type?.substringBefore(';'), "${body.size / 1024} KB").joinToString(", ") +
            if (hints.isEmpty()) "" else " · " + hints.joinToString(", ")
    }

    fun fetch(url: String, cookie: String = ""): Pair<Int, ByteArray> {
        var target = url
        repeat(5) {
            val c = URL(target).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 12_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "*/*")
            if (cookie.isNotBlank()) c.setRequestProperty("Cookie", cookie)
            try {
                val code = try { c.responseCode } catch (e: Exception) {
                    note("GET $target → failed: ${e.javaClass.simpleName}: ${e.message}")
                    throw e
                }
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    note("GET $target → $code redirect to ${loc.take(120)}")
                    if (loc.startsWith("magnet:")) return 299 to loc.toByteArray()
                    target = URL(URL(target), loc).toString()
                    return@repeat
                }
                val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                note("GET $target → $code · ${describe(body, c.contentType)}")
                return code to body
            } finally {
                c.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun page(url: String, cookie: String): String {
        val (code, body) = fetch(url, cookie)
        if (code == 403 || code == 503) throw IllegalStateException("blocked the request (code $code; it may need a browser check)")
        if (code == 429) throw RateLimited()
        if (code >= 400) throw IllegalStateException("answered with code $code")
        return body.decodeToString()
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">")

    private fun magnetName(m: String): String? =
        Regex("[?&]dn=([^&]+)").find(m)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

    private fun magnetSize(m: String): Long = Regex("[?&]xl=(\\d+)").find(m)?.groupValues?.get(1)?.toLongOrNull() ?: 0

    /** Size like "1.4 GiB" / "700 MB" near a result. */
    private fun sizeIn(text: String): Long {
        val m = Regex("(\\d+(?:[.,]\\d+)?)\\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB)", RegexOption.IGNORE_CASE).find(text) ?: return 0
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues[2].uppercase().first()) { 'T' -> 1L shl 40; 'G' -> 1L shl 30; 'M' -> 1L shl 20; else -> 1L shl 10 }
        return (n * mult).toLong()
    }

    /** Working replacements found for addresses with a '#' (see [pageResults]), by site id. */
    val fixedUrls = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Search pages used by common tracker software, relative to the site. */
    val TRACKER_PATHS = listOf(
        "/t?q={query}", "/browse.php?search={query}", "/torrents.php?searchstr={query}", "/torrents.php?search={query}",
        "/torrents/?search={query}", "/browse?search={query}", "/torrents?search={query}", "/search?q={query}",
    )

    private fun dehashed(template: String): List<String> {
        val base = template.substringBefore('#').trimEnd('/')
        val origin = runCatching { URL(base).let { "${it.protocol}://${it.authority}" } }.getOrDefault(base)
        val frag = template.substringAfter('#').trimStart('!', '/')
        return (listOf("$origin/$frag") + TRACKER_PATHS.map { origin + it }).distinct()
    }

    private fun url(site: Site, query: String) =
        (fixedUrls[site.id] ?: site.url).replace("{query}", URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20"))

    suspend fun search(site: Site, query: String): List<TorrentSearch.Result> = withContext(Dispatchers.IO) {
        when (site.type) {
            "ARCHIVE" -> archive(query)
            "JSON" -> json(site, query)
            "RSS" -> rss(site, query)
            else -> pageResults(site, query)
        }
    }

    private fun archive(query: String): List<TorrentSearch.Result> {
        val q = URLEncoder.encode("($query) AND mediatype:(movies)", "UTF-8")
        val body = page("https://archive.org/advancedsearch.php?q=$q&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=item_size&fl%5B%5D=downloads&fl%5B%5D=publicdate&rows=60&output=json", "")
        val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        return (0 until docs.length()).map { docs.getJSONObject(it) }.map { d ->
            val id = d.getString("identifier")
            TorrentSearch.Result(
                title = d.optString("title", id), indexer = "Internet Archive", size = d.optLong("item_size"),
                seeders = d.optInt("downloads").coerceAtMost(999), leechers = 0, published = d.optString("publicdate").takeIf { it.isNotBlank() },
                category = "Public domain", downloadUrl = "https://archive.org/download/$id/${id}_archive.torrent", magnet = null,
                video = true,
            )
        }
    }

    private fun rss(site: Site, query: String): List<TorrentSearch.Result> {
        val (code, body) = fetch(url(site, query), site.cookie)
        if (code >= 400) throw IllegalStateException("answered with code $code")
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }.newDocumentBuilder().parse(body.inputStream())
        val items = doc.getElementsByTagName("item")
        return (0 until items.length).map { items.item(it) as org.w3c.dom.Element }.mapNotNull { e ->
            fun tag(n: String) = e.getElementsByTagName(n).item(0)?.textContent?.trim()
            val attrs = HashMap<String, String>()
            for (name in listOf("torznab:attr", "newznab:attr")) {
                val list = e.getElementsByTagName(name)
                for (i in 0 until list.length) (list.item(i) as org.w3c.dom.Element).let { attrs[it.getAttribute("name")] = it.getAttribute("value") }
            }
            val enclosure = (e.getElementsByTagName("enclosure").item(0) as? org.w3c.dom.Element)?.getAttribute("url")
            val link = enclosure?.takeIf { it.isNotBlank() } ?: tag("link")
            val magnet = attrs["magneturl"] ?: link?.takeIf { it.startsWith("magnet:") }
            val title = tag("title") ?: return@mapNotNull null
            val desc = tag("description").orEmpty().replace(Regex("<[^>]+>"), " ")
            val catIds = buildList {
                attrs["category"]?.toIntOrNull()?.let(::add)
                val cats = e.getElementsByTagName("category")
                for (i in 0 until cats.length) cats.item(i).textContent.trim().toIntOrNull()?.let(::add)
                // Several torznab:attr name="category" entries.
                val all = e.getElementsByTagName("torznab:attr")
                for (i in 0 until all.length) (all.item(i) as org.w3c.dom.Element).takeIf { it.getAttribute("name") == "category" }?.getAttribute("value")?.toIntOrNull()?.let(::add)
            }
            val catText = (0 until e.getElementsByTagName("category").length).map { e.getElementsByTagName("category").item(it).textContent.trim() }
                .filter { it.toIntOrNull() == null && it.isNotBlank() }.joinToString(" / ").ifBlank { null }
            val seeders = attrs["seeders"]?.toIntOrNull() ?: tag("seeders")?.toIntOrNull()
                ?: Regex("""(?i)\bseed(?:er)?s?\b\s*[:=]?\s*(\d[\d,]*)""").find(desc)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            val leechers = attrs["leechers"]?.toIntOrNull() ?: attrs["peers"]?.toIntOrNull()?.minus(seeders ?: 0)
                ?: tag("leechers")?.toIntOrNull() ?: Regex("""(?i)\b(?:leech(?:er)?s?|peers)\b\s*[:=]?\s*(\d[\d,]*)""").find(desc)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            TorrentSearch.Result(
                title = title, indexer = site.name,
                size = attrs["size"]?.toLongOrNull() ?: tag("size")?.toLongOrNull() ?: tag("contentLength")?.toLongOrNull()
                    ?: (e.getElementsByTagName("enclosure").item(0) as? org.w3c.dom.Element)?.getAttribute("length")?.toLongOrNull()?.takeIf { it > 1_000_000 }
                    ?: ResultParser.parseSize(desc),
                seeders = seeders ?: -1,
                leechers = leechers ?: -1,
                published = tag("pubDate"), category = catText ?: catIds.firstOrNull()?.toString(),
                downloadUrl = link?.takeIf { it.startsWith("http") }, magnet = magnet, cookie = site.cookie,
                video = ResultParser.isVideoCategoryId(catIds) ?: ResultParser.isVideo(catText, title),
            )
        }
    }

    /**
     * A JSON search API (many modern sites build their pages from one). Finds the list of
     * results anywhere in the reply and reads common field names; a bare info-hash becomes
     * a magnet link.
     */
    private fun json(site: Site, query: String): List<TorrentSearch.Result> {
        val (code, body) = fetch(url(site, query), site.cookie)
        if (code >= 400) throw IllegalStateException("answered with code $code")
        val root: Any = org.json.JSONTokener(body.decodeToString().trim()).nextValue()
        fun objects(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        fun looksLikeResults(l: List<JSONObject>) = l.isNotEmpty() && l.any { o -> TITLE_KEYS.any { o.has(it) } }
        fun findList(x: Any?, depth: Int = 0): List<JSONObject>? = when {
            depth > 4 -> null
            x is JSONArray -> objects(x).takeIf(::looksLikeResults)
            x is JSONObject -> x.keys().asSequence().mapNotNull { findList(x.opt(it), depth + 1) }.maxByOrNull { it.size }
            else -> null
        }
        val list = findList(root) ?: return emptyList()
        fun JSONObject.pick(keys: List<String>): String? = keys.firstNotNullOfOrNull { k -> optString(k).takeIf { has(k) && it.isNotBlank() && it != "null" } }
        fun JSONObject.pickNum(keys: List<String>): Int? = keys.firstNotNullOfOrNull { k -> if (has(k)) ResultParser.parseCount(optString(k)) else null }
        return list.mapNotNull { o ->
            val title = o.pick(TITLE_KEYS) ?: return@mapNotNull null
            val hash = o.pick(listOf("info_hash", "infohash", "infoHash", "hash", "btih"))?.takeIf { Regex("^[0-9a-fA-F]{40}$|^[A-Z2-7]{32}$").matches(it) }
            if (hash != null && hash.trim('0').isEmpty()) return@mapNotNull null // "no results" placeholder rows
            val magnet = o.pick(listOf("magnet", "magnet_uri", "magnetUri", "magnetUrl", "magnet_link", "magnetLink"))?.takeIf { it.startsWith("magnet:") }
                ?: hash?.let { "magnet:?xt=urn:btih:$it&dn=" + URLEncoder.encode(title, "UTF-8") }
            val torrent = o.pick(listOf("torrent", "torrent_url", "torrentUrl", "download", "download_url", "downloadUrl", "link", "url"))
                ?.takeIf { it.startsWith("http") }?.let { URL(URL(url(site, query)), it).toString() }
            if (magnet == null && torrent == null) return@mapNotNull null
            TorrentSearch.Result(
                title = title, indexer = site.name,
                size = o.pick(listOf("size", "size_bytes", "sizeBytes", "length", "bytes"))?.toLongOrNull() ?: sizeIn(o.pick(listOf("size", "size_text")).orEmpty()),
                seeders = o.pickNum(listOf("seeders", "seeds", "seed", "complete", "num_seeders", "nseeders", "seeder", "Seeders", "S"))
                    ?: o.optJSONObject("stats")?.pickNum(listOf("seeders", "seeds")) ?: -1,
                leechers = o.pickNum(listOf("leechers", "leeches", "leechs", "peers", "incomplete", "num_leechers", "nleechers", "leecher", "Leechers", "L"))
                    ?: o.optJSONObject("stats")?.pickNum(listOf("leechers", "peers")) ?: -1,
                published = o.pick(listOf("added", "date", "created", "pubDate", "uploaded", "time"))?.let { d ->
                    d.toLongOrNull()?.takeIf { it > 100_000_000 }?.let { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(if (it < 10_000_000_000) it * 1000 else it)) } ?: d
                },
                category = o.pick(listOf("category", "category_name", "categoryName", "cat", "type", "category_str")), downloadUrl = torrent, magnet = magnet, cookie = site.cookie,
                video = ResultParser.isVideoCategoryId(listOfNotNull(o.optInt("category", -1).takeIf { it >= 1000 })) ?: ResultParser.isVideo(o.pick(listOf("category", "category_name", "categoryName", "cat", "type", "category_str")), title),
            )
        }
    }

    private val TITLE_KEYS = listOf("name", "title", "torrent_name", "filename", "release")

    /**
     * A results page in any layout (see [ResultParser]). Results that only link to their own
     * page get their magnet / .torrent from there; seeders and sizes come from the list.
     */
    private suspend fun pageResults(site: Site, query: String): List<TorrentSearch.Result> = coroutineScope {
        var searchUrl = url(site, query)
        var html = page(searchUrl, site.cookie)
        var rows = ResultParser.parse(html, searchUrl, if (site.type == "DETAILS") site.detailPattern else "", query)
        if (rows.isEmpty() && site.url.contains('#') && site.url.substringAfter('#').contains("{query}")) {
            // An address like https://site/#torrents?q={query}: everything after '#' stays in the
            // browser and never reaches the site, so it always returns its home page. Try the
            // same search as a real address, and the usual tracker search pages.
            for (alt in dehashed(site.url)) {
                val u = alt.replace("{query}", java.net.URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20"))
                val h = runCatching { page(u, site.cookie) }.getOrNull() ?: continue
                val r = ResultParser.parse(h, u, "", query)
                note("Tried $alt instead (the address had a '#'): ${r.size} result${if (r.size == 1) "" else "s"}")
                if (r.isNotEmpty()) { searchUrl = u; html = h; rows = r; fixedUrls[site.id] = alt; break }
            }
        }
        note("Read ${rows.size} result${if (rows.size == 1) "" else "s"} from the page" +
            " (${rows.count { it.magnet != null }} magnets, ${rows.count { it.torrentUrl != null }} torrent files, ${rows.count { it.seeders != null }} with seeders)")
        val gate = Semaphore(6)
        rows.take(60).mapIndexed { i, r ->
            async {
                var magnet = r.magnet
                var torrent = r.torrentUrl
                var row = r
                if (magnet == null && torrent == null && r.detailUrl != null && i < 30) {
                    gate.withPermit {
                        withTimeoutOrNull(20_000) {
                            runCatching {
                                val d = page(r.detailUrl, site.cookie)
                                val inner = ResultParser.parse(d, r.detailUrl)
                                val best = inner.firstOrNull { it.magnet != null || it.torrentUrl != null }
                                magnet = best?.magnet ?: Regex("""magnet:\?xt=urn:btih:[^"'<>\s]+""", RegexOption.IGNORE_CASE).find(d)?.value?.let(ResultParser::decode)
                                torrent = best?.torrentUrl
                                // The result page may also say what the list didn't.
                                if (row.seeders == null || row.size == 0L) {
                                    val text = ResultParser.parseHtml(d).text()
                                    row = row.copy(
                                        seeders = row.seeders ?: Regex("""(?i)\bseed(?:er)?s?\b\s*:?\s*([\d,]+)""").find(text)?.groupValues?.get(1)?.let(ResultParser::parseCount),
                                        leechers = row.leechers ?: Regex("""(?i)\bleech(?:er)?s?\b\s*:?\s*([\d,]+)""").find(text)?.groupValues?.get(1)?.let(ResultParser::parseCount),
                                        size = row.size.takeIf { it > 0 } ?: magnet?.let(ResultParser::magnetSize)?.takeIf { it > 0 } ?: ResultParser.parseSize(text),
                                    )
                                }
                            }
                        }
                    }
                }
                if (magnet == null && torrent == null) return@async null
                TorrentSearch.Result(
                    title = row.title, indexer = site.name, size = row.size,
                    seeders = row.seeders ?: -1, leechers = row.leechers ?: -1,
                    published = row.date, category = row.category,
                    downloadUrl = torrent, magnet = magnet, cookie = site.cookie,
                    video = ResultParser.isVideo(row.category, row.title),
                )
            }
        }.awaitAll().filterNotNull()
    }

    // ---------------- Automatic setup ----------------

    data class Detection(val site: Site?, val log: List<String>, val results: Int, val requests: List<String> = emptyList())

    private fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.let(::unescape)

    /** Put {query} into a URL in place of a search parameter's value (or the test word). */
    private fun templated(url: String, testWord: String): String? {
        val enc = URLEncoder.encode(testWord, "UTF-8")
        if (url.contains(enc)) return url.replace(enc, "{query}")
        for (p in listOf("q", "query", "search", "s", "searchTerm", "term", "keyword", "keywords", "k", "f", "name", "title")) {
            val r = Regex("([?&;]$p=)[^&;]*", RegexOption.IGNORE_CASE)
            if (r.containsMatchIn(url)) return r.replace(url) { it.groupValues[1] + "{query}" }
        }
        return null
    }

    /**
     * Works out how to search a site from its address: OpenSearch descriptions, RSS feeds,
     * then the site's search form, tested with [testWord]. Runs the real search to confirm.
     */
    suspend fun detect(address: String, testWord: String, cookie: String = ""): Detection {
        val requests = mutableListOf<String>()
        traceAll = requests
        val d = try { detectInner(address, testWord, cookie) } finally { traceAll = null }
        val r = synchronized(requests) { requests.toList() }
        // Also into the Diagnostics log, so it can be shared from there.
        runCatching {
            io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "Setup for $address (test “$testWord”): ${d.log.lastOrNull().orEmpty()}")
            r.forEach { io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", it) }
        }
        return d.copy(requests = r)
    }

    private suspend fun detectInner(address: String, testWord: String, cookie: String = ""): Detection = withContext(Dispatchers.IO) {
        val log = mutableListOf<String>()
        val home = address.trim().substringBefore('#').let { if (it.startsWith("http")) it else "https://$it" }
        val name = runCatching { URL(home).host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() } }.getOrDefault("Site")
        val html = try { page(home, cookie) } catch (e: Exception) {
            return@withContext Detection(null, listOf("Couldn't open $home: ${e.message}"), 0)
        }
        if (Regex("(?i)<input[^>]+type=[\"']?password").containsMatchIn(html)) {
            log += if (cookie.isBlank()) "The site shows a login page. Add your cookie (or use “Log in here”) and try again."
            else "The site still shows a login page, so the cookie may have expired. Get a fresh one and try again."
        }
        val heads = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).map { it.value }.toList()
        val candidates = mutableListOf<Site>()
        val id = java.util.UUID.randomUUID().toString().take(8)

        // 1. OpenSearch description: the site's own search template.
        heads.filter { attr(it, "type")?.contains("opensearchdescription") == true }.mapNotNull { attr(it, "href") }.forEach { href ->
            runCatching {
                val xml = page(URL(URL(home), href).toString(), cookie)
                Regex("<Url\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(xml).forEach { u ->
                    val tpl = attr(u.value, "template")?.replace("{searchTerms}", "{query}") ?: return@forEach
                    val type = attr(u.value, "type").orEmpty()
                    if ("{query}" in tpl) {
                        candidates += Site(id, name, if ("rss" in type || "atom" in type || "x-bittorrent" in type) "RSS" else "PAGE", URL(URL(home), tpl.replace(Regex("\\{[a-zA-Z:]+\\?\\}"), "")).toString())
                        log += "Found the site's search description (${if ("rss" in type) "feed" else "page"})."
                    }
                }
            }
        }
        // 2. RSS/Atom feeds linked from the page.
        heads.filter { attr(it, "type")?.let { t -> "rss" in t || "atom" in t } == true }.mapNotNull { attr(it, "href") }.forEach { href ->
            val abs = URL(URL(home), href).toString()
            val tpl = templated(abs, testWord)
            if (tpl != null) { candidates += Site(id, name, "RSS", tpl); log += "Found a searchable RSS feed." }
            else log += "Found an RSS feed without search ($abs)."
        }
        // 3. The site's search form.
        Regex("<form\\b[^>]*>(.*?)</form>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html).forEach { f ->
            val tag = f.value.substringBefore('>')
            if (attr(tag, "method")?.equals("post", true) == true) return@forEach
            val inputs = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(f.groupValues[1]).map { it.value }.toList()
            val field = inputs.firstOrNull { (attr(it, "type") ?: "text").lowercase() in setOf("search", "text") && attr(it, "name") != null } ?: return@forEach
            val action = URL(URL(home), attr(tag, "action")?.ifBlank { null } ?: home).toString().substringBefore('#')
            val hidden = inputs.filter { attr(it, "type")?.lowercase() == "hidden" && attr(it, "name") != null }
                .joinToString("") { "&" + attr(it, "name") + "=" + URLEncoder.encode(attr(it, "value").orEmpty(), "UTF-8") }
            candidates += Site(id, name, "PAGE", action + (if ('?' in action) "&" else "?") + attr(field, "name") + "={query}" + hidden)
            log += "Found a search box."
        }
        // 4. Pages built by JavaScript: look in the site's scripts for search-API addresses.
        val scripts = Regex("<script\\b[^>]*\\bsrc\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(html)
            .map { URL(URL(home), unescape(it.groupValues[1])).toString() }.take(8).toList()
        val code = buildString {
            append(html)
            scripts.forEach { src -> runCatching { append('\n').append(page(src, cookie).take(800_000)) } }
        }
        // Search paths in the scripts, e.g. "/api/search?q=" + words. Sites often serve their API
        // from a separate address kept in a variable, so pair relative paths with every web
        // address the scripts mention, as well as the site itself.
        val pathHits = Regex("[\"'`]((?:https?:)?//[^\"'`\\s]+|/?[A-Za-z0-9_./-]*)\\?([A-Za-z_]+)=", RegexOption.IGNORE_CASE).findAll(code)
            .filter { it.groupValues[2].lowercase() in setOf("q", "query", "search", "s", "term", "keyword", "keywords", "name", "f", "search_query", "searchterm") }
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { (path, _) -> path.isNotBlank() && !path.endsWith(".js") && !path.endsWith(".css") }
            .distinct().take(8).toList()
        val origins = (listOf(URL(home).let { "${it.protocol}://${it.authority}" }) +
            Regex("[\"'`](https?://[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?::\\d+)?)/?[\"'`]").findAll(code).map { it.groupValues[1] }
                .filter { o -> listOf("google", "facebook", "twitter", "cloudflare", "jquery", "gstatic", "w3.org", "schema.org", "youtube").none { it in o } }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(5)).distinct()
        val apiUrls = pathHits.flatMap { (path, param) ->
            val p2 = when {
                path.startsWith("//") -> listOf("https:$path")
                path.startsWith("http") -> listOf(path)
                else -> origins.map { o -> o + (if (path.startsWith("/")) path else "/$path") }
            }
            p2.map { "$it?$param={query}" }
        }.distinct().take(24)
        if (apiUrls.isNotEmpty()) log += "Found ${pathHits.size} search path${if (pathHits.size == 1) "" else "s"} in the site's scripts" +
            (if (origins.size > 1) " and ${origins.size - 1} other address${if (origins.size == 2) "" else "es"} they use" else "") + "; testing them…"
        // Test these together (they're quick to rule out).
        val apiHit = kotlinx.coroutines.coroutineScope {
            apiUrls.map { u ->
                async {
                    val site = Site(id, name, "JSON", u, cookie = cookie)
                    val n = runCatching { withTimeoutOrNull(15_000) { search(site, testWord).size } ?: 0 }.getOrDefault(0)
                    if (n > 0) site to n else null
                }
            }.awaitAll().filterNotNull().maxByOrNull { it.second }
        }
        if (apiHit != null) {
            log += "Test search for “$testWord” found ${apiHit.second} result${if (apiHit.second == 1) "" else "s"} through the site's search API."
            return@withContext Detection(apiHit.first, log, apiHit.second)
        }
        apiUrls.take(6).forEach { candidates += Site(id, name, "PAGE", it) }

        // 5. Common search addresses, as a fallback.
        (listOf("/search?q={query}", "/search/{query}", "/search/{query}/1/", "/?s={query}", "/search.php?q={query}", "/s/?q={query}", "/?q={query}", "/rss?q={query}") + TRACKER_PATHS).forEach {
            candidates += Site(id, name, "PAGE", URL(URL(home), it).toString())
        }

        // Test each candidate with a real search; pick the first that returns results.
        for (c in candidates.distinctBy { it.url }) {
            val site = c.copy(cookie = cookie)
            run {
                val t = site
                val result = runCatching { withTimeoutOrNull(40_000) { search(t, testWord).size } ?: 0 }
                if (result.exceptionOrNull() is RateLimited) {
                    log += "The site is limiting how fast it's asked (code 429), so testing stopped. Wait a minute and try again, " +
                        "or set the site up by hand (private trackers usually offer an RSS feed with search; see the site's RSS page)."
                    return@withContext Detection(candidates.firstOrNull()?.copy(cookie = cookie), log, 0)
                }
                val n = result.getOrElse { log += "${t.url}: ${it.message}"; 0 }
                if (n > 0) {
                    log += "Test search for “$testWord” found $n result${if (n == 1) "" else "s"}" + when (t.type) {
                        "RSS" -> " in the feed."; "JSON" -> " through the site's search API."; "DETAILS" -> " (via result pages)."; else -> " on the results page."
                    }
                    return@withContext Detection(t, log, n)
                }
            }
        }
        log += "None of the search options returned results for “$testWord”. Try another test word, or set the site up by hand."
        Detection(candidates.firstOrNull()?.copy(cookie = cookie), log, 0)
    }
}

/** The site answered 429 Too Many Requests. */
private class RateLimited : IllegalStateException("the site is rate-limiting requests (code 429)")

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
        /** DEF: the community site definition's id (see [Definitions]). */
        val definition: String = "",
        /** DEF: your settings for it (JSON: username, password, API key, options…). */
        val config: String = "",
    ) {
        fun toJson() = JSONObject().put("id", id).put("name", name).put("type", type).put("url", url)
            .put("detailPattern", detailPattern).put("cookie", cookie).put("enabled", enabled)
            .put("definition", definition).put("config", config)

        companion object {
            fun from(j: JSONObject) = Site(
                j.getString("id"), j.optString("name"), j.optString("type", "PAGE"), j.optString("url"),
                j.optString("detailPattern"), j.optString("cookie"), j.optBoolean("enabled", true),
                j.optString("definition"), j.optString("config"),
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
    @Volatile internal var traceAll: MutableList<String>? = null

    internal fun note(line: String) {
        (trace.get() ?: traceAll)?.let { synchronized(it) { if (it.size < 400) it += line } }
        // With the verbose log on, every site request goes to the log too (they only went to
        // the setup report, so a search that hung left nothing to look at).
        if (Settings.current.verboseLog) runCatching { io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", line) }
    }

    /** Short description of what came back: bot checks, JavaScript-only pages, and so on. */
    internal fun describe(body: ByteArray, type: String?): String {
        val t = body.decodeToString(0, minOf(body.size, 200_000))
        val hints = mutableListOf<String>()
        if (BotCheck.isBlock(t)) hints += "Cloudflare block (“you have been blocked”)"
        else if (BotCheck.isCheck(t)) hints += "Cloudflare bot check"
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

    /** A response: status, body, the address it finally came from (after redirects), its type. */
    class Fetched(val code: Int, val body: ByteArray, val finalUrl: String, val contentType: String?, val setCookies: String = "") {
        val text: String get() = body.decodeToString()
    }

    fun fetch(url: String, cookie: String = ""): Pair<Int, ByteArray> = fetchFull(url, cookie).let { it.code to it.body }

    /**
     * GET [url] with [cookie], following redirects. Sites behind a bot check (Cloudflare) are
     * opened once in a real browser engine (see WebRenderer); its clearance is then reused for
     * ordinary requests to that site.
     */
    fun fetchFull(
        url: String,
        cookie: String = "",
        useBrowser: Boolean = true,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Fetched {
        var target = url
        var verb = method
        var payload = body
        val received = LinkedHashMap<String, String>()
        val pass = Clearance.forUrl(url)
        val ua = pass?.userAgent ?: UA
        // The site's own cookies from a passed check, then yours (a login wins), then the bot-check
        // clearance itself (fresher than any copied with a login).
        val cookies = Cookies.merge(pass?.cookies, cookie, pass?.cookies?.let { c -> Cookies.parse(c).filterKeys { it.startsWith("cf_") || it.startsWith("__cf") || it.startsWith("__ddg") }.entries.joinToString("; ") { "${it.key}=${it.value}" } })
        repeat(6) {
            target = safeUrl(target)
            val c = URL(target).openConnection() as HttpURLConnection
            val tracked = OpenRequests.current.get()?.also { it.add(c) }
            c.instanceFollowRedirects = false
            c.connectTimeout = 12_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", ua)
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7")
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            val jar = Cookies.merge(cookies, received.entries.joinToString("; ") { "${it.key}=${it.value}" })
            if (jar.isNotBlank()) c.setRequestProperty("Cookie", jar)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (verb != "GET") {
                c.requestMethod = verb
                if (payload != null) {
                    c.doOutput = true
                    if (headers.keys.none { it.equals("Content-Type", true) }) c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(payload!!.toByteArray()) }
                }
            }
            try {
                val code = try { c.responseCode } catch (e: Exception) {
                    note("GET $target → failed: ${e.javaClass.simpleName}: ${e.message}")
                    throw e
                }
                // Cookies the site sets (logins) are kept along the way and handed back.
                c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }.forEach { sc ->
                    val kv = sc.substringBefore(';')
                    if ('=' in kv) received[kv.substringBefore('=').trim()] = kv.substringAfter('=').trim()
                }
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    if (code != 307 && code != 308) { verb = "GET"; payload = null }
                    note("GET $target → $code redirect to ${loc.take(120)}")
                    if (loc.startsWith("magnet:")) return Fetched(299, loc.toByteArray(), target, null, received.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    target = URL(URL(target), loc).toString()
                    return@repeat
                }
                val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                note("GET $target → $code · ${describe(body, c.contentType)}")
                if (code == 429) {
                    // Rate limited: wait as asked (a little) and try once more.
                    val wait = c.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1, 15) ?: 5
                    if (it == 0) { note("Waiting ${wait}s as the site asks…"); Thread.sleep(wait * 1000); return@repeat }
                }
                // Blocked outright by the site's firewall: nothing to pass, say so.
                if (BotCheck.isBlock(body.decodeToString(0, minOf(body.size, 60_000)))) {
                    throw IllegalStateException("the site blocks this connection (Cloudflare “you have been blocked”); try another of its addresses, or another network")
                }
                // A bot check, or a bare "403 Forbidden" for anything that isn't a browser.
                if (useBrowser && (BotCheck.isCheck(code, body) || (code == 403 && body.size < 4_000))) {
                    browserFetch(target, cookies, pass?.userAgent)?.let { return it }
                }
                // Sent to the site's own "checking your browser" page (e.g. /check.htm?returnto=…):
                // let a browser engine go through it from the address we wanted.
                if (useBrowser && target != url && code == 200 && body.size < 12_000 &&
                    Regex("(?i)/(check|checking|verify|challenge)[a-z]*(\\.html?|\\.php)?([?/]|$)").containsMatchIn(URL(target).path + "?")) {
                    browserFetch(url, cookies, pass?.userAgent)?.let { return it }
                }
                return Fetched(code, body, target, c.contentType, received.entries.joinToString("; ") { "${it.key}=${it.value}" })
            } finally {
                c.disconnect()
                tracked?.remove(c)
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    /**
     * An address Java will open: line breaks and stray spaces dropped from the ends, and characters
     * not allowed in a URL (spaces, quotes, braces, non-ASCII letters…) percent-encoded. Existing
     * %XX escapes are kept.
     */
    internal fun safeUrl(url: String): String {
        val u = url.replace(Regex("[\\r\\n\\t]"), "").trim()
        val sb = StringBuilder()
        for (ch in u) {
            when {
                ch.code in 0x21..0x7e && ch !in " \"<>{}|\\^`" -> sb.append(ch)
                else -> ch.toString().toByteArray(Charsets.UTF_8).forEach { b -> sb.append('%').append("%02X".format(b.toInt() and 0xff)) }
            }
        }
        return sb.toString()
    }

    private val failedChecks = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Sites whose browser check the engine couldn't pass on its own (host → address to open):
     * the search screen offers to open each for you, and searches it again once you're through.
     */
    val needsCheck = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())

    /** You passed [host]'s check: try it again straight away. */
    fun checkPassed(host: String) {
        failedChecks.remove(host)
        needsCheck.value = needsCheck.value - host
    }

    private fun askForCheck(host: String, url: String) {
        val root = runCatching { URL(url).let { "${it.protocol}://${it.host}/" } }.getOrDefault(url)
        needsCheck.value = needsCheck.value + (host to root)
    }

    /** Opens [url] in the browser engine (bot checks, JavaScript); null if it didn't get past. */
    private fun browserFetch(url: String, cookie: String, userAgent: String?): Fetched? {
        if (!WebRenderer.available) {
            note("$url shows a bot check, and there's no browser engine here to pass it")
            return null
        }
        // A check the engine couldn't pass a moment ago won't pass now: don't spend another
        // 25 s on every result page of the same site.
        val host = runCatching { URL(url).host }.getOrDefault(url)
        failedChecks[host]?.let { at -> if (System.currentTimeMillis() - at < 120_000 && (Clearance.forUrl(url)?.at ?: 0L) < at) { note("$url shows a bot check (not passed on this site a moment ago; skipped)"); askForCheck(host, url); return null } }
        note("$url shows a bot check: opening it in a browser engine…")
        val r = kotlinx.coroutines.runBlocking { WebRenderer.render(url, cookie, userAgent) }
        if (r == null || !r.finalUrl.startsWith("http")) { failedChecks[host] = System.currentTimeMillis(); askForCheck(host, url); return null }
        return if (BotCheck.isCheck(r.html)) {
            note("Still a bot check after waiting (it may need a person: use “Log in here”, pass the check, then try again)")
            Clearance.forget(url)
            failedChecks[host] = System.currentTimeMillis()
            askForCheck(host, url)
            null
        } else {
            note("Passed the check in the browser engine (${r.html.length / 1024} KB)")
            // Browsers show JSON, XML and plain text wrapped in a page (<pre>…</pre>): hand back what the site sent.
            val pre = Regex("(?is)^\\s*(?:<html[^>]*>)?\\s*(?:<head>.*?</head>)?\\s*<body[^>]*>\\s*<pre[^>]*>(.*?)</pre>").find(r.html)?.groupValues?.get(1)
            val raw = pre?.let { org.jsoup.parser.Parser.unescapeEntities(it, false).trim() }
            when {
                raw != null && (raw.startsWith("{") || raw.startsWith("[")) -> Fetched(200, raw.toByteArray(), r.finalUrl, "application/json")
                raw != null && raw.startsWith("<") -> Fetched(200, raw.toByteArray(), r.finalUrl, "application/xml")
                else -> Fetched(200, r.html.toByteArray(), r.finalUrl, "text/html")
            }
        }
    }

    /** The page after its scripts have run (sites built by JavaScript). */
    /** Requests made by the last pages rendered on this thread (the detector reads them). */
    internal val lastRenderRequests = java.util.concurrent.ConcurrentLinkedQueue<String>()

    internal fun rendered(url: String, cookie: String): String {
        if (!WebRenderer.available) throw IllegalStateException("this site needs a browser engine (JavaScript), which isn't available here")
        val pass = Clearance.forUrl(url)
        val r = kotlinx.coroutines.runBlocking { WebRenderer.render(url, Cookies.merge(cookie, pass?.cookies), pass?.userAgent) }
            ?: throw IllegalStateException("the browser engine couldn't load the page")
        note("Rendered $url in the browser engine: ${describe(r.html.toByteArray(), "text/html")}" +
            if (r.requests.isNotEmpty()) " · it fetched ${r.requests.size} address${if (r.requests.size == 1) "" else "es"}" else "")
        r.requests.forEach { lastRenderRequests.add(it); if (lastRenderRequests.size > 300) lastRenderRequests.poll() }
        r.requests.filter { it != url }.take(8).forEach { note("   the page fetched $it") }
        val text = r.html.replace(Regex("(?s)<script.*?</script>|<style.*?</style>|<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
        if (text.length < 400) note("   its text: ${text.take(200)}")
        if (BotCheck.isCheck(r.html)) throw IllegalStateException("blocked by a bot check that needs a person (use “Log in here”, pass it, then try again)")
        return r.html
    }

    private fun page(url: String, cookie: String): String {
        val f = fetchFull(url, cookie)
        if (f.code == 403 || f.code == 503) throw IllegalStateException("blocked the request (code ${f.code}; it may need a browser check)")
        if (f.code == 429) throw RateLimited()
        if (f.code == 404 || f.code == 410) throw NotFound(f.code)
        if (f.code >= 400) throw IllegalStateException("answered with code ${f.code}")
        return f.text
    }

    internal fun unescape(s: String) = s.replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&lt;", "<").replace("&gt;", ">")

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

    suspend fun search(site: Site, query: String): List<TorrentSearch.Result> = withContext(siteIo) {
        when (site.type) {
            "ARCHIVE" -> archive(query)
            "JSON" -> json(site, query)
            "RSS" -> rss(site, query)
            "JS" -> pageResults(site, query, render = true)
            "DEF" -> Cardigann.search(site, query)
            "PICKED" -> Picked.search(site, query)
            "LIST" -> listResults(site, query)
            else -> pageResults(site, query)
        }
    }

    private val repaired = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * Searches [site]; when its search address has stopped existing (sites move them), works out
     * the new one from the site itself, using this search as the test, saves it and carries on.
     * Tried once per site per run.
     */
    suspend fun searchOrRepair(site: Site, query: String): List<TorrentSearch.Result> = try {
        search(site, query)
    } catch (e: NotFound) {
        if (site.type == "ARCHIVE" || site.type == "DEF" || !repaired.add(site.id)) throw e
        val origin = runCatching { URL(site.url).let { "${it.protocol}://${it.authority}/" } }.getOrNull() ?: throw e
        io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "${site.name}: ${site.url} doesn't exist any more; looking for its new search address…")
        val d = SiteDetector.detect(origin, query, site.cookie)
        val fixed = d.site?.takeIf { d.results > 0 } ?: throw IllegalStateException("its search address moved and a new one couldn't be found (${e.message})")
        val updated = site.copy(type = fixed.type, url = fixed.url, detailPattern = fixed.detailPattern)
        Settings.update { now -> now.copy(searchSites = encode(sites(now.searchSites).map { if (it.id == site.id) updated else it })) }
        io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "${site.name}: now searching ${updated.url} (${updated.type})")
        search(updated, query)
    }

    /** A page or feed that lists torrents without a search: keep the entries whose names match. */
    private suspend fun listResults(site: Site, query: String): List<TorrentSearch.Result> {
        val f = fetchFull(site.url, site.cookie)
        if (f.code == 404 || f.code == 410) throw NotFound(f.code)
        if (f.code >= 400) throw IllegalStateException("answered with code ${f.code}")
        val head = f.text.take(600).trimStart()
        // Read the whole list (not narrowed to the query by the page parser), then keep what matches,
        // by title or by the name in its magnet / .torrent address.
        val all = if (head.startsWith("<?xml") || head.contains("<rss") || head.contains("<feed")) rss(site, "") else pageResults(site, "")
        return all.filter { r ->
            matchesAll(r.title, query) || r.magnet?.let { m -> magnetName(m)?.let { matchesAll(it, query) } } == true ||
                r.downloadUrl?.let { u -> matchesAll(java.net.URLDecoder.decode(u.substringAfterLast('/'), "UTF-8"), query) } == true
        }
    }

    /** Every word of [query] appears in [title] (for sites that only list torrents). */
    internal fun matchesAll(title: String, query: String): Boolean {
        fun norm(x: String) = x.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        val t = " " + norm(title) + " "
        return norm(query).split(' ').filter { it.isNotBlank() }.all { t.contains(it) }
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
        if (code == 404 || code == 410) throw NotFound(code)
        if (code == 429) throw RateLimited()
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
        if (code == 404 || code == 410) throw NotFound(code)
        if (code == 429) throw RateLimited()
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
    private suspend fun pageResults(site: Site, query: String, render: Boolean = false): List<TorrentSearch.Result> = coroutineScope {
        var searchUrl = url(site, query)
        var html = if (render) rendered(searchUrl, site.cookie) else page(searchUrl, site.cookie)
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
                        waitAtMost(20_000) {
                            runCatching {
                                val d = page(r.detailUrl, site.cookie)
                                val inner = ResultParser.parse(d, r.detailUrl)
                                val best = inner.firstOrNull { it.magnet != null || it.torrentUrl != null }
                                magnet = best?.magnet ?: magnetRe.find(d)?.value?.let(ResultParser::decode)
                                torrent = best?.torrentUrl
                                // The result page may also say what the list didn't.
                                if (row.seeders == null || row.size == 0L) {
                                    val text = ResultParser.parseHtml(d).text()
                                    row = row.copy(
                                        seeders = row.seeders ?: seedersRe.find(text)?.groupValues?.get(1)?.let(ResultParser::parseCount),
                                        leechers = row.leechers ?: leechersRe.find(text)?.groupValues?.get(1)?.let(ResultParser::parseCount),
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

    private val magnetRe = Regex("""magnet:\?xt=urn:btih:[^"'<>\s]+""", RegexOption.IGNORE_CASE)
    private val seedersRe = Regex("""(?i)\bseed(?:er)?s?\b\s*:?\s*([\d,]+)""")
    private val leechersRe = Regex("""(?i)\bleech(?:er)?s?\b\s*:?\s*([\d,]+)""")

    // ---------------- Automatic setup (see SiteDetector) ----------------

    data class Detection(val site: Site?, val log: List<String>, val results: Int, val requests: List<String> = emptyList())

    suspend fun detect(address: String, testWord: String, cookie: String = ""): Detection = SiteDetector.detect(address, testWord, cookie)
}

/** The site answered 429 Too Many Requests. */
internal class RateLimited : IllegalStateException("the site is rate-limiting requests (code 429)")

/** The address doesn't exist on the site (404/410). */
internal class NotFound(code: Int) : IllegalStateException("answered with code $code (no such page)")

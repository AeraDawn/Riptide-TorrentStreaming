package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.search.SiteSearch.Detection
import io.github.aeradawn.riptide.search.SiteSearch.Site
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URL
import java.net.URLEncoder

/**
 * Works out how to search a site from just its address, then proves it with a real search.
 *
 * It gathers every lead it can find, each with a confidence: an address you pasted that already
 * holds a search, the site's OpenSearch description, its RSS feeds, search boxes (on the home
 * page and on its Search / Browse pages), links that carry a search word, search APIs named in
 * its scripts, and finally the addresses common tracker software uses. Leads are tested best
 * first, gently (one at a time, waiting when the site asks, skipping addresses already known
 * not to exist), and a lead only wins if its results actually match the test word. Pages that
 * are built by JavaScript, or hidden behind a bot check, are loaded in a browser engine.
 */
internal object SiteDetector {

    // Pages are matched against dozens of patterns, many per link or form: each is compiled
    // once and kept, instead of on every call.
    private val compiled = java.util.concurrent.ConcurrentHashMap<Pair<String, Set<RegexOption>>, Regex>()
    private fun re(pattern: String, vararg options: RegexOption): Regex =
        compiled.getOrPut(pattern to options.toSet()) { Regex(pattern, options.toSet()) }

    private class Lead(val site: Site, val score: Int, val why: String)
    private class Outcome(val results: Int, val relevant: Int, val error: Throwable?)

    suspend fun detect(address: String, testWord: String, cookie: String): Detection {
        val requests = mutableListOf<String>()
        SiteSearch.traceAll = requests
        // Searches run blocking network code, which a coroutine timeout can't interrupt: each
        // test and the whole setup are bounded with waitAtMost, so a site that never answers
        // (a browser check, a blocked address) ends with a message instead of spinning forever.
        val d = try {
            waitAtMost(150_000) { inner(address, testWord, cookie) }
                ?: SiteSearch.Detection(null, listOf(
                    "Setting up $address took over 2½ minutes, so it was stopped. The site may be blocked on this network, " +
                        "or showing a browser check. Try opening it with “Or point at a result on the site”, or sign in first, then try again."
                ), 0)
        } finally { SiteSearch.traceAll = null }
        val r = synchronized(requests) { requests.toList() }
        runCatching {
            io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "Setup for $address (test “$testWord”): ${d.log.lastOrNull().orEmpty()}")
            r.forEach { io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", it) }
        }
        return d.copy(requests = r)
    }

    private val QUERY_PARAMS = listOf("q", "query", "search", "s", "searchstr", "searchTerm", "searchterm", "term", "keyword", "keywords", "k", "f", "name", "title", "search_query", "what", "text", "wd", "kw")

    /** [url] with {query} where a search value is: the test word, or a known search parameter. */
    fun templated(url: String, testWord: String): String? {
        // The whole search goes where the words are: someone who searched the site for
        // "squid game season 1 1080p" with test word "1080p" got a template that searched
        // "squid game season 1 <your words>" for ever after.
        if (testWord.isNotBlank()) {
            fun has(v: String) = runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v).contains(testWord, ignoreCase = true)
            re("([?&;][^=&;#]+=)([^&;#]*)").findAll(url).firstOrNull { has(it.groupValues[2]) }?.let { m ->
                return url.replaceRange(m.groups[2]!!.range, "{query}")
            }
            val q = url.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) url.length else it }
            val start = url.indexOf("://").let { if (it < 0) 0 else url.indexOf('/', it + 3).coerceAtLeast(0) }
            re("/([^/]+)").findAll(url.substring(0, q), start).firstOrNull { has(it.groupValues[1]) }?.let { m ->
                return url.replaceRange(m.groups[1]!!.range, "{query}")
            }
        }
        for (w in listOf(URLEncoder.encode(testWord, "UTF-8"), URLEncoder.encode(testWord, "UTF-8").replace("+", "%20"), testWord)) {
            if (w.isNotBlank() && url.contains(w)) return url.replace(w, "{query}")
        }
        for (p in QUERY_PARAMS) {
            val r = re("([?&;]${Regex.escape(p)}=)[^&;#]*", RegexOption.IGNORE_CASE)
            if (r.containsMatchIn(url)) return r.replaceFirst(url, "$1{query}")
        }
        return null
    }

    private fun attr(tag: String, name: String): String? =
        re("""\b$name\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.let(SiteSearch::unescape)
            ?: re("""\b$name\s*=\s*([^\s"'>]+)""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.let(SiteSearch::unescape)

    private fun abs(base: String, href: String): String? = runCatching { URL(URL(base), href.trim()).toString() }.getOrNull()

    private fun path(url: String) = runCatching { URL(url).let { it.host + it.path.trimEnd('/') } }.getOrDefault(url)

    /** Very little readable text but plenty of script: the page is filled in by JavaScript. */
    private fun scripted(html: String): Boolean {
        val scripts = re("<script", RegexOption.IGNORE_CASE).findAll(html).count()
        val text = html.replace(re("(?s)<script.*?</script>|<style.*?</style>|<[^>]+>"), " ").replace(re("\\s+"), " ").trim()
        val links = re("<a\\b", RegexOption.IGNORE_CASE).findAll(html).count()
        return scripts > 0 && (text.length < 600 || links < 5) ||
            re("<div id=[\"'](root|app|__next|__nuxt)[\"']>\\s*</div>", RegexOption.IGNORE_CASE).containsMatchIn(html)
    }

    private fun relevant(title: String, words: List<String>) = words.any { title.lowercase().contains(it) }

    /** The site's own domain (example.co.uk, example.org), to keep leads on the same site. */
    private fun domainOf(url: String): String = runCatching {
        val parts = URL(url).host.lowercase().split('.')
        val n = if (parts.size >= 3 && parts[parts.size - 2].length <= 3 && parts.last().length == 2) 3 else 2
        parts.takeLast(n).joinToString(".")
    }.getOrDefault("")

    private suspend fun inner(address: String, testWord: String, cookie: String): Detection = withContext(siteIo) {
        val log = mutableListOf<String>()
        val leads = mutableListOf<Lead>()
        SiteSearch.lastRenderRequests.clear()
        val id = java.util.UUID.randomUUID().toString().take(8)
        val raw = address.trim().let { if (it.startsWith("http")) it else "https://$it" }.substringBefore('#')
        val words = testWord.lowercase().split(re("\\W+")).filter { it.length >= 2 }.ifEmpty { listOf(testWord.lowercase()) }

        // 0. A pasted results address ("…/search?q=ubuntu") already says how to search.
        // Only the part after '?' (a word in the site's own name or path isn't a search).
        raw.substringAfter('?', "").takeIf { it.isNotEmpty() }?.let { q -> templated("?$q", testWord) }?.let { raw.substringBefore('?') + it }
            ?.takeIf { it != raw && "{query}" in it }?.let {
            leads += Lead(Site(id, "", if (re("(?i)rss|feed|xml|torznab").containsMatchIn(it)) "RSS" else "PAGE", it), 120, "the address you gave")
        }

        // 0b. A pasted feed (private trackers give one with your key): Torznab APIs take
        // t=search&q=…; plain RSS feeds may accept q=, and can always be searched by name.
        if (re("(?i)rss|feed|\\.xml|torznab|/api\\b|passkey|apikey|rsskey|torrent_pass|authkey").containsMatchIn(raw)) {
            val sep = if ('?' in raw) "&" else "?"
            if (re("(?i)/api\\b|torznab").containsMatchIn(raw)) {
                val base0 = raw.replace(re("([?&])(t|q)=[^&]*"), "$1").replace(re("[?&]+$"), "").replace("?&", "?")
                leads += Lead(Site(id, "", "RSS", base0 + (if ('?' in base0) "&" else "?") + "t=search&q={query}"), 130, "the Torznab feed you gave")
            }
            leads += Lead(Site(id, "", "RSS", raw + sep + "q={query}"), 115, "the feed you gave")
            leads += Lead(Site(id, "", "RSS", raw + sep + "search={query}"), 114, "the feed you gave")
            leads += Lead(Site(id, "", "LIST", raw), 110, "the feed you gave (searched by name)")
        }

        // 1. The site itself (falling back to plain http, and to the site's root).
        val first = listOf(raw, raw.replaceFirst("https://", "http://"), runCatching { URL(raw).let { "${it.protocol}://${it.authority}/" } }.getOrNull())
            .filterNotNull().distinct().firstNotNullOfOrNull { u -> runCatching { SiteSearch.fetchFull(u, cookie) }.getOrNull()?.takeIf { it.code < 400 && it.finalUrl.startsWith("http") } }
            ?: return@withContext Detection(null, listOf("Couldn't open $raw (check the address, or whether the site is up)."), 0)
        val base = first.finalUrl
        val origin = URL(base).let { "${it.protocol}://${it.authority}" }
        val name = URL(base).host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
        var html = first.text
        if (base != raw) log += "The site sent us on to $base."

        if (BotCheck.isCheck(html)) log += "The site shows a bot check (Cloudflare or similar) that couldn't be passed automatically. " +
            "Use “Log in here”, complete the check in the page that opens, then try again."
        if (re("(?i)<input[^>]+type=[\"']?password").containsMatchIn(html)) {
            log += if (cookie.isBlank()) "The site shows a login form: for a private site, add your cookie (or use “Log in here”) first."
            else "The site still shows a login form, so the cookie may not be valid any more. Get a fresh one (“Log in here”)."
        }

        // Pages built by JavaScript: look at them as a browser would.
        var jsSite = false
        if (scripted(html) && WebRenderer.available) {
            runCatching { SiteSearch.rendered(base, cookie) }.onSuccess { r ->
                jsSite = true
                html = r
                log += "The site is built by JavaScript; reading it with a browser engine."
            }
        }

        // 2. What the page itself offers.
        fun discover(page: String, pageUrl: String, bonus: Int) {
            val links = re("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(page).map { it.value }.toList()
            links.filter { attr(it, "type")?.contains("opensearchdescription") == true }.mapNotNull { attr(it, "href") }.forEach { href ->
                runCatching {
                    val xml = SiteSearch.fetchFull(abs(pageUrl, href)!!, cookie).text
                    re("<Url\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(xml).forEach { u ->
                        val tpl = attr(u.value, "template")?.replace("{searchTerms}", "{query}")?.replace(re("\\{[a-zA-Z:]+\\?}"), "") ?: return@forEach
                        val type = attr(u.value, "type").orEmpty()
                        if ("{query}" in tpl) leads += Lead(
                            Site(id, name, if ("rss" in type || "atom" in type || "x-bittorrent" in type) "RSS" else "PAGE", abs(pageUrl, tpl) ?: tpl),
                            100 + bonus, "the site's search description",
                        )
                    }
                }
            }
            links.filter { attr(it, "type")?.let { t -> "rss" in t || "atom" in t } == true }.mapNotNull { attr(it, "href") }.forEach { href ->
                val u = abs(pageUrl, href) ?: return@forEach
                templated(u, testWord)?.let { leads += Lead(Site(id, name, "RSS", it), 90 + bonus, "an RSS feed with search") }
                    ?: run {
                        // A feed without search: its items can still be searched by name.
                        leads += Lead(Site(id, name, "LIST", u), 25 + bonus, "the site's RSS feed (searched by name)")
                        // And many feeds accept a search anyway.
                        leads += Lead(Site(id, name, "RSS", u + (if ('?' in u) "&" else "?") + "q={query}"), 40 + bonus, "the site's RSS feed")
                        leads += Lead(Site(id, name, "RSS", u + (if ('?' in u) "&" else "?") + "search={query}"), 38 + bonus, "the site's RSS feed")
                    }
            }
            re("<form\\b[^>]*>(.*?)</form>", RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL).findAll(page).forEach { f ->
                val tag = f.value.substringBefore('>')
                if (attr(tag, "method")?.equals("post", true) == true) return@forEach
                val inputs = re("<(input|select)\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(f.groupValues[1]).map { it.value }.toList()
                val field = inputs.firstOrNull { (attr(it, "type") ?: "text").lowercase() in setOf("search", "text") && attr(it, "name") != null && !it.startsWith("<select", true) }
                    ?: return@forEach
                val fieldName = attr(field, "name")!!
                if (fieldName.lowercase() in setOf("username", "user", "login", "email", "password")) return@forEach
                val action = (abs(pageUrl, attr(tag, "action")?.ifBlank { null } ?: pageUrl) ?: return@forEach).substringBefore('#')
                val extras = inputs.filter { (attr(it, "type")?.lowercase() == "hidden") && attr(it, "name") != null && attr(it, "name") != fieldName }
                    .joinToString("") { "&" + attr(it, "name") + "=" + URLEncoder.encode(attr(it, "value").orEmpty(), "UTF-8") }
                val looksSearch = re("(?i)search|query|find|torrent|browse").containsMatchIn(tag + field) || fieldName.lowercase() in QUERY_PARAMS.map { it.lowercase() }
                leads += Lead(
                    Site(id, name, "PAGE", action.substringBefore('?') + "?" + (action.substringAfter('?', "").let { if (it.isBlank()) "" else "$it&" }) + "$fieldName={query}$extras"),
                    (if (looksSearch) 85 else 60) + bonus, "a search box",
                )
            }
            // Links that already carry a search word, e.g. /browse.php?search=… or ?cat=1&q=…
            re("<a\\b[^>]*\\bhref\\s*=\\s*[\"']([^\"'#]+\\?[^\"'#]+)[\"']", RegexOption.IGNORE_CASE).findAll(page).map { it.groupValues[1] }
                .mapNotNull { href -> abs(pageUrl, SiteSearch.unescape(href)) }
                .filter { u -> QUERY_PARAMS.any { p -> re("[?&;]${Regex.escape(p)}=", RegexOption.IGNORE_CASE).containsMatchIn(u) } }
                .mapNotNull { u -> templated(u, "\u0000")?.let { it.replace(re("([?&;])(page|p|start|offset)=\\d+"), "$1") } }
                .distinct().take(6).forEach { leads += Lead(Site(id, name, "PAGE", it), 70 + bonus, "a search link on the site") }
        }
        discover(html, base, 0)

        // 3. The site's own Search / Browse / Torrents pages, for their search boxes.
        re("<a\\b[^>]*\\bhref\\s*=\\s*[\"']([^\"'#]+)[\"'][^>]*>(.*?)</a>", RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL).findAll(html)
            .filter { m -> re("(?i)\\b(search|browse|torrents?|advanced search)\\b").containsMatchIn(m.groupValues[2].replace(re("<[^>]+>"), " ") + " " + m.groupValues[1]) }
            .mapNotNull { abs(base, SiteSearch.unescape(it.groupValues[1])) }
            .filter { it.startsWith(origin) && it.substringBefore('#') != base }
            .distinct().take(2).toList()
            .forEach { u ->
                runCatching { SiteSearch.fetchFull(u, cookie) }.getOrNull()?.takeIf { it.code < 400 }?.let { p ->
                    discover(if (scripted(p.text) && jsSite) runCatching { SiteSearch.rendered(u, cookie) }.getOrDefault(p.text) else p.text, p.finalUrl, -5)
                }
            }

        // 4. Search APIs named in the site's scripts (pages built by JavaScript).
        val scripts = re("<script\\b[^>]*\\bsrc\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(html)
            .mapNotNull { abs(base, SiteSearch.unescape(it.groupValues[1])) }.filter { it.startsWith(origin) || "/static/" in it || "/assets/" in it }.take(6).toList()
        val code = buildString {
            append(html)
            scripts.forEach { src -> runCatching { append('\n').append(SiteSearch.fetchFull(src, cookie, useBrowser = false).text.take(800_000)) } }
        }
        val pathHits = re("[\"'`]((?:https?:)?//[^\"'`\\s]+|/?[A-Za-z0-9_./-]*)\\?([A-Za-z_]+)=", RegexOption.IGNORE_CASE).findAll(code)
            .filter { it.groupValues[2].lowercase() in QUERY_PARAMS.map(String::lowercase) }
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { (p, _) -> p.isNotBlank() && !p.endsWith(".js") && !p.endsWith(".css") }
            .distinct().take(8).toList()
        val siteDomain = domainOf(base)
        val apiUrls = pathHits.flatMap { (p, param) ->
            when {
                p.startsWith("//") -> listOf("https:$p")
                p.startsWith("http") -> listOf(p)
                else -> listOf(origin + (if (p.startsWith("/")) p else "/$p"))
            }.map { "$it?$param={query}" }
        }.distinct().filter { domainOf(it) == siteDomain }.take(12)
        if (apiUrls.isNotEmpty()) {
            log += "Found ${apiUrls.size} search address${if (apiUrls.size == 1) "" else "es"} in the site's scripts; testing them…"
            val hit = coroutineScope {
                apiUrls.map { u ->
                    async {
                        val s = Site(id, name, "JSON", u, cookie = cookie)
                        val r = runCatching { waitAtMost(15_000) { SiteSearch.search(s, testWord) } }.getOrNull().orEmpty()
                        val rel = r.count { relevant(it.title, words) }
                        if (rel > 0) Triple(s, r.size, rel) else null
                    }
                }.awaitAll().filterNotNull().maxByOrNull { it.third }
            }
            if (hit != null) {
                log += "Test search for “$testWord” found ${hit.second} result${if (hit.second == 1) "" else "s"} (${hit.third} matching) through the site's search API."
                return@withContext Detection(hit.first.copy(name = name), log, hit.second)
            }
            apiUrls.take(4).forEach { leads += Lead(Site(id, name, "PAGE", it), 30, "a search address in the site's scripts") }
        }


        // Last resorts. Pages that simply list torrents (no search at all): search them by
        // keeping the entries whose names match. Then the usual search addresses of common
        // site and tracker software (only reached when nothing better worked).
        for ((pageUrl, pageHtml) in listOf(raw to first.text, base to html).distinctBy { it.first }) {
            val rows = ResultParser.parse(pageHtml, pageUrl).count { it.magnet != null || it.torrentUrl != null }
            if (rows >= 1) leads += Lead(Site(id, name, "LIST", pageUrl), if (rows >= 3) 20 else 12, "a page listing $rows torrent${if (rows == 1) "" else "s"}")
        }
        // Only addresses the site itself points at (its links or scripts name the page), so a site
        // without them isn't sent requests for pages that don't exist.
        val mentioned = (html + "\n" + first.text)
        (listOf("/search?q={query}", "/?s={query}", "/search/{query}") + SiteSearch.TRACKER_PATHS)
            // The page and its search parameter as written on the site ("/search?q=", "browse.php?search=").
            .filter { p -> val stem = p.substringBefore("{query}").trimStart('/'); stem.length > 2 && mentioned.contains(stem) }
            .forEach { leads += Lead(Site(id, name, "PAGE", origin + it), 10, "a search address the site links to") }

        // Test the leads, best first, only those on this site (not a share link to a social
        // network or a "search with Google" box).
        val site0 = domainOf(base)
        fun onSite(u: String) = domainOf(u) == site0 || domainOf(u) == domainOf(raw)
        val queue = leads.filter { onSite(it.site.url) }.distinctBy { it.site.type + it.site.url }.sortedByDescending { it.score }.toMutableList()
        val seen = queue.map { it.site.type + it.site.url }.toMutableSet()
        val good = queue.filter { it.score > 10 }
        log += "Found ${good.size} lead${if (good.size == 1) "" else "s"} on the site" +
            (if (good.isNotEmpty()) " (${good.map { it.why }.distinct().joinToString(", ")})" else "") + "; testing…"

        /** Addresses the site's own scripts fetched with the test word in them: its real search. */
        fun harvest() {
            val enc = listOf(URLEncoder.encode(testWord, "UTF-8"), URLEncoder.encode(testWord, "UTF-8").replace("+", "%20"), testWord)
            while (true) {
                val u = SiteSearch.lastRenderRequests.poll() ?: break
                if (!onSite(u) || enc.none { it in u }) continue
                val tpl = templated(u, testWord) ?: continue
                val type = when {
                    re("(?i)rss|feed|\\.xml|torznab").containsMatchIn(tpl.substringBefore('?')) -> "RSS"
                    re("(?i)/api/|json|ajax|graphql|/v\\d/").containsMatchIn(tpl) -> "JSON"
                    else -> "JSON"
                }
                for (t in listOf(type, "PAGE")) if (seen.add(t + tpl)) {
                    queue.add(0, Lead(Site(id, name, t, tpl), 95, "a request the site's page makes when searching"))
                }
            }
        }
        harvest()

        val dead = mutableSetOf<String>()
        var best: Pair<Site, Outcome>? = null
        var jsTries = 0
        var tested = 0
        suspend fun test(s: Site): Outcome {
            val r = runCatching { waitAtMost(if (s.type == "JS") 50_000 else 35_000) { SiteSearch.search(s, testWord) } ?: emptyList() }
            return r.fold({ list -> Outcome(list.size, list.count { relevant(it.title, words) || (s.type == "LIST") }, null) }, { Outcome(0, 0, it) })
        }
        /** A real search gives different results for nonsense; a feed or page that ignores the words doesn't. */
        suspend fun reallySearches(s: Site, o: Outcome): Boolean {
            if (s.type == "LIST") return true
            val junk = "zq" + java.util.UUID.randomUUID().toString().filter { it.isLetter() }.take(7)
            val other = runCatching { waitAtMost(35_000) { SiteSearch.search(s, junk) } }.getOrNull() ?: return true
            val same = other.size >= o.results && other.isNotEmpty() && other.count { relevant(it.title, words) } >= o.relevant
            if (same) SiteSearch.note("${s.url} gives the same results for nonsense, so it isn't really searching")
            return !same
        }
        while (queue.isNotEmpty()) {
            val lead = queue.removeAt(0)
            // The common addresses only when nothing the site offered has worked.
            if (lead.score <= 10 && best != null) break
            val s = lead.site.copy(name = name, cookie = cookie)
            if (path(s.url) in dead && s.type != "LIST") continue
            if (tested++ > 0) delay(350) // gently: one request after another
            var o = test(s)
            when (o.error) {
                is RateLimited -> {
                    log += "The site is limiting how fast it's asked (code 429), so testing stopped. Wait a minute and try again, or set it up by hand " +
                        "(private trackers usually offer an RSS feed with search; see the site's RSS page)."
                    return@withContext Detection(best?.first ?: s, log, best?.second?.results ?: 0)
                }
                is NotFound -> { dead += path(s.url); continue }
            }
            var site = s
            // Nothing found on a page that may be filled in by JavaScript: look again with a browser engine.
            if (o.relevant == 0 && s.type == "PAGE" && WebRenderer.available && (jsSite || lead.score >= 60) && jsTries < 3) {
                jsTries++
                val js = s.copy(type = "JS")
                val oj = test(js)
                harvest() // the rendered page may have shown how it really searches
                if (oj.relevant > o.relevant) { o = oj; site = js }
            }
            if (o.relevant > 0 && (best == null || o.relevant > best.second.relevant) && reallySearches(site, o)) best = site to o
            if (best != null && best.second.relevant >= 3) break
        }
        val found = best
        if (found != null) {
            val (site, o) = found
            log += "Test search for “$testWord” found ${o.results} result${if (o.results == 1) "" else "s"}" +
                (if (o.relevant < o.results) " (${o.relevant} matching)" else "") + when (site.type) {
                    "RSS" -> " in the feed."; "JSON" -> " through the site's search API."; "JS" -> " (page read with a browser engine)."
                    "LIST" -> ". The site has no search, so its list of torrents is searched by name."
                    else -> " on the results page."
                }
            return@withContext Detection(site, log, o.results)
        }
        log += "None of the search options returned results for “$testWord”. Try another test word, or paste the address of a search results page " +
            "from your browser (search for something on the site, then copy the address)."
        Detection(good.firstOrNull()?.site?.copy(name = name, cookie = cookie), log, 0)
    }
}

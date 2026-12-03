package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.Platform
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
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/**
 * Site definitions maintained by the Jackett / Prowlarr community (Cardigann YAML): for each of
 * several hundred torrent sites, how to search it, where each result's title, size, seeders and
 * links are, and how to log in. Riptide downloads the current set when it's first needed (and
 * weekly after that) from the Prowlarr Indexers repository; they aren't part of the app.
 */
object Definitions {
    private const val ZIP = "https://codeload.github.com/Prowlarr/Indexers/zip/refs/heads/master"
    private const val FOLDER = "definitions/v11/"
    private const val REFRESH_MS = 7L * 24 * 60 * 60 * 1000

    private val dir get() = File(Platform.dataDir, "definitions")

    /** One site the community describes. */
    class Entry(
        val id: String,
        val name: String,
        val description: String,
        /** public, semi-private or private. */
        val type: String,
        val language: String,
        val links: List<String>,
        val adult: Boolean,
    )

    @Volatile private var cache: List<Entry>? = null
    private val parsed = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()

    val downloaded: Boolean get() = dir.listFiles()?.any { it.name.endsWith(".yml") } == true

    /** Fetches (or refreshes) the definitions. */
    suspend fun update(force: Boolean = false) = withContext(Dispatchers.IO) {
        val stamp = File(dir, ".updated")
        if (!force && downloaded && System.currentTimeMillis() - stamp.lastModified() < REFRESH_MS) return@withContext
        val f = SiteSearch.fetchFull(ZIP, useBrowser = false)
        if (f.code != 200) throw IllegalStateException("Couldn't download the site list (code ${f.code})")
        val tmp = File(dir.parentFile, "definitions.tmp").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(f.body.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val inside = e.name.substringAfter('/') // strip "Indexers-master/"
                if (!e.isDirectory && inside.startsWith(FOLDER) && inside.endsWith(".yml")) {
                    File(tmp, inside.removePrefix(FOLDER)).writeBytes(zip.readBytes())
                }
            }
        }
        if ((tmp.listFiles()?.size ?: 0) < 50) { tmp.deleteRecursively(); throw IllegalStateException("The site list looked incomplete") }
        dir.deleteRecursively()
        tmp.renameTo(dir)
        File(dir, ".updated").writeText(System.currentTimeMillis().toString())
        cache = null
        parsed.clear()
    }

    private val VIDEO_WORDS = Regex("(?i)\\b(movies?|films?|tv|series|shows?|anime|episodes?)\\b")
    private val ADULT = Regex("(?i)\\b(porn\\w*|xxx|adult|hentai|jav|erotic\\w*|sex\\w*|nsfw|18\\+)\\b")

    /** Every site, by name. */
    suspend fun all(): List<Entry> = withContext(Dispatchers.IO) {
        cache?.let { return@withContext it }
        update()
        val list = dir.listFiles { f -> f.name.endsWith(".yml") }.orEmpty().mapNotNull { f ->
            runCatching {
                val d = load(f.nameWithoutExtension)
                @Suppress("UNCHECKED_CAST")
                val cats = (((d["caps"] as? Map<String, Any?>)?.get("categorymappings")) as? List<Map<String, Any?>>).orEmpty().map { it["cat"]?.toString().orEmpty() }
                val adult = (cats.isNotEmpty() && cats.all { it.startsWith("XXX") }) ||
                    ADULT.containsMatchIn((d["name"]?.toString().orEmpty()) + " " + (d["description"]?.toString().orEmpty()))
                // Only sites with shows, films or anime: not music, books, games or software.
                val video = cats.any { it.startsWith("TV") || it.startsWith("Movies") } ||
                    (cats.isEmpty() && VIDEO_WORDS.containsMatchIn((d["name"]?.toString().orEmpty()) + " " + (d["description"]?.toString().orEmpty())))
                if (!video) return@runCatching null
                Entry(
                    f.nameWithoutExtension, d["name"]?.toString() ?: f.nameWithoutExtension, d["description"]?.toString().orEmpty(),
                    d["type"]?.toString() ?: "public", d["language"]?.toString().orEmpty(),
                    (d["links"] as? List<*>).orEmpty().map { it.toString() }, adult,
                )
            }.getOrNull()
        }.sortedBy { it.name.lowercase() }
        cache = list
        list
    }

    /** The parsed definition for [id]. */
    @Suppress("UNCHECKED_CAST")
    fun load(id: String): Map<String, Any?> = parsed.getOrPut(id) {
        val f = File(dir, "$id.yml")
        if (!f.isFile) throw IllegalStateException("No definition for $id (update the site list)")
        yaml().load<Any?>(f.readText()) as? Map<String, Any?> ?: emptyMap()
    }

    /** A setting the site needs from you (username, password, cookie, API key, options…). */
    class Setting(val name: String, val type: String, val label: String, val default: Any?, val options: Map<String, String>)

    @Suppress("UNCHECKED_CAST")
    fun settings(id: String): List<Setting> = (load(id)["settings"] as? List<Map<String, Any?>>).orEmpty().mapNotNull { m ->
        val name = m["name"]?.toString() ?: return@mapNotNull null
        Setting(
            name, m["type"]?.toString() ?: "text", m["label"]?.toString() ?: name, m["default"],
            (m["options"] as? Map<Any?, Any?>).orEmpty().entries.associate { it.key.toString() to it.value.toString() },
        )
    }
}

/**
 * Runs a Cardigann site definition: logs in when the site needs it, searches, reads each result
 * by the definition's selectors and filters, and fetches download links from result pages.
 */
internal object Cardigann {

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.map(key: String): Map<String, Any?> = (this[key] as? Map<String, Any?>).orEmpty()
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(key: String): List<Any?> = (this[key] as? List<Any?>).orEmpty()
    private fun Map<String, Any?>.str(key: String): String? = this[key]?.toString()

    /** Settings with the definition's defaults filled in under the user's values. */
    private fun config(def: Map<String, Any?>, site: SiteSearch.Site): Map<String, Any?> {
        val user = runCatching { JSONObject(site.config.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val out = LinkedHashMap<String, Any?>()
        @Suppress("UNCHECKED_CAST")
        (def["settings"] as? List<Map<String, Any?>>).orEmpty().forEach { s ->
            val n = s["name"]?.toString() ?: return@forEach
            val type = s["type"]?.toString()
            val v: Any? = if (user.has(n)) user.get(n) else s["default"] ?: if (type == "checkbox") false else ""
            out[n] = if (type == "checkbox") (v == true || v.toString() == "true") else v?.toString().orEmpty()
        }
        out["sitelink"] = siteLink(def, site)
        return out
    }

    private fun siteLink(def: Map<String, Any?>, site: SiteSearch.Site) =
        (site.url.takeIf { it.startsWith("http") } ?: def.list("links").firstOrNull()?.toString().orEmpty()).let { if (it.endsWith("/")) it else "$it/" }

    /** Torznab categories Riptide wants (films, TV) as the site's own category ids. */
    private fun categories(def: Map<String, Any?>): List<String> =
        def.map("caps").list("categorymappings").mapNotNull { it as? Map<*, *> }
            .filter { val c = it["cat"]?.toString().orEmpty(); c.startsWith("Movies") || c.startsWith("TV") }
            .mapNotNull { it["id"]?.toString() }

    private fun categoryName(def: Map<String, Any?>, id: String?): String? = id?.let { want ->
        def.map("caps").list("categorymappings").mapNotNull { it as? Map<*, *> }.firstOrNull { it["id"]?.toString() == want }?.get("cat")?.toString()
    } ?: id

    private fun data(def: Map<String, Any?>, site: SiteSearch.Site, keywords: String, result: Map<String, Any?> = emptyMap()): Map<String, Any?> = mapOf(
        "Keywords" to keywords,
        "Query" to mapOf("Keywords" to keywords, "Type" to "search", "Q" to keywords, "IMDBID" to "", "IMDBIDShort" to "", "TMDBID" to "", "TVDBID" to "", "Season" to "", "Ep" to "", "Album" to "", "Artist" to "", "Year" to "", "Limit" to 100, "Offset" to 0),
        "Config" to config(def, site),
        "Categories" to categories(def),
        "Result" to result,
        "True" to true, "False" to false,
        "Today" to mapOf("Year" to java.time.LocalDate.now().year.toString()),
    )

    private fun abs(base: String, href: String): String = runCatching { URL(URL(base), href.trim()).toString() }.getOrDefault(href)

    // ---------------- Filters ----------------

    private fun applyFilters(value: String, filters: List<Any?>, tplData: Map<String, Any?>): String {
        var v = value
        for (f in filters) {
            val m = f as? Map<*, *> ?: continue
            val name = m["name"]?.toString() ?: continue
            val args: List<String> = when (val a = m["args"]) {
                null -> emptyList()
                is List<*> -> a.map { GoTemplate.render(it.toString(), tplData) }
                else -> listOf(GoTemplate.render(a.toString(), tplData))
            }
            v = runCatching {
                when (name) {
                    "replace" -> v.replace(args.getOrElse(0) { "" }, args.getOrElse(1) { "" })
                    "re_replace" -> Regex(GoTemplate.goRegex(args[0])).replace(v, GoTemplate.goReplacement(args.getOrElse(1) { "" }))
                    "regexp" -> Regex(GoTemplate.goRegex(args[0])).find(v)?.let { it.groupValues.getOrNull(1) ?: it.value } ?: ""
                    "trim" -> if (args.isEmpty()) v.trim() else v.trim(*args[0].toCharArray())
                    "append" -> v + args.getOrElse(0) { "" }
                    "prepend" -> args.getOrElse(0) { "" } + v
                    "split" -> v.split(args[0]).let { parts -> val i = args.getOrElse(1) { "0" }.toInt(); parts.getOrElse(if (i < 0) parts.size + i else i) { "" } }
                    "querystring" -> Regex("[?&]" + Regex.escape(args[0]) + "=([^&#]*)").find(v)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
                    "urldecode" -> java.net.URLDecoder.decode(v, "UTF-8")
                    "urlencode" -> URLEncoder.encode(v, "UTF-8")
                    "htmldecode" -> Jsoup.parse(v).text()
                    "htmlencode" -> org.jsoup.nodes.Entities.escape(v)
                    "tolower" -> v.lowercase()
                    "toupper" -> v.uppercase()
                    "diacritics" -> java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                    "validfilename" -> v.replace(Regex("[\\\\/:*?\"<>|]"), "")
                    "strdump", "dateparse", "timeago", "fuzzytime", "timeparse", "hexdump", "validate" -> v
                    else -> v
                }
            }.getOrDefault(v)
        }
        return v
    }

    // ---------------- Fields (HTML and JSON) ----------------

    /** One row being read: an HTML element, or a JSON object (with its parent, for "..field"). */
    private class Row(val el: Element?, val json: Any?, val parent: Any?)

    private fun jsonPath(root: Any?, path: String, parent: Any?): Any? {
        if (path == "$" || path.isBlank()) return root
        var cur: Any? = if (path.startsWith("..")) parent else root
        for (raw in path.removePrefix("..").removePrefix("$.").split('.')) {
            if (raw.isEmpty()) continue
            val key = raw.substringBefore('[')
            cur = when (cur) { is JSONObject -> if (key.isEmpty()) cur else cur.opt(key); else -> if (key.isEmpty()) cur else null }
            Regex("\\[(\\d+)]").findAll(raw).forEach { m -> cur = (cur as? JSONArray)?.opt(m.groupValues[1].toInt()) }
        }
        return cur.takeIf { it != JSONObject.NULL }
    }

    private fun readField(row: Row, spec: Map<String, Any?>, tplData: () -> Map<String, Any?>, base: String): String? {
        spec.str("text")?.let { return applyFilters(GoTemplate.render(it, tplData()), spec.list("filters"), tplData()) }
        val selector = spec.str("selector")?.let { GoTemplate.render(it, tplData()) }
        var raw: String? = null
        if (row.el != null) {
            val el = if (selector.isNullOrBlank() || selector == ":root") row.el else runCatching { row.el.selectFirst(selector) }.getOrNull()
            if (el != null) {
                val copy = el.clone()
                spec.str("remove")?.let { r -> runCatching { copy.select(r).remove() } }
                spec.map("case").takeIf { it.isNotEmpty() }?.let { cases ->
                    raw = cases.entries.firstOrNull { (k, _) -> k == "*" || runCatching { copy.`is`(k) || copy.selectFirst(k) != null }.getOrDefault(false) }?.value?.toString()
                }
                if (raw == null) raw = spec.str("attribute")?.let { a -> copy.attr(a) } ?: copy.text()
            }
        } else if (row.json != null) {
            val v = jsonPath(row.json, selector.orEmpty(), row.parent)
            if (v != null) {
                raw = spec.map("case").takeIf { it.isNotEmpty() }?.let { cases -> (cases[v.toString()] ?: cases["*"])?.toString() } ?: when (v) {
                    is JSONArray -> (0 until v.length()).joinToString(",") { v.opt(it).toString() }
                    else -> v.toString()
                }
            }
        }
        if (raw == null) {
            spec.str("default")?.let { return GoTemplate.render(it, tplData()) }
            return null
        }
        return applyFilters(raw!!.trim(), spec.list("filters"), tplData())
    }

    // ---------------- Login ----------------

    private val loggedIn = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Cookies for the site: yours (a pasted / “Log in here” cookie), or from logging in with the definition. */
    private fun login(def: Map<String, Any?>, site: SiteSearch.Site, keywords: String): String {
        val login = def.map("login")
        if (login.isEmpty()) return site.cookie
        val method = login.str("method") ?: "post"
        val cfg = config(def, site)
        if (method == "cookie") return (cfg["cookie"]?.toString().orEmpty()).ifBlank { site.cookie }
        loggedIn[site.id]?.let { return it }
        val base = siteLink(def, site)
        val d = data(def, site, keywords)
        val inputs = login.map("inputs").mapValues { GoTemplate.render(it.value?.toString().orEmpty(), d) }
        val path = abs(base, GoTemplate.render(login.str("path") ?: "", d))
        val f = when (method) {
            "form" -> {
                val page = SiteSearch.fetchFull(path, site.cookie)
                val doc = Jsoup.parse(page.text, page.finalUrl)
                val form = doc.selectFirst(login.str("form") ?: "form") ?: throw IllegalStateException("couldn't find the login form (use “Log in here” instead)")
                if (form.selectFirst("[name*=captcha], .g-recaptcha, .h-captcha, .cf-turnstile") != null)
                    throw IllegalStateException("the login has a captcha: use “Log in here” instead")
                val fields = LinkedHashMap<String, String>()
                form.select("input[name]").forEach { i -> if (i.attr("type") !in setOf("submit", "button", "checkbox") || i.hasAttr("checked")) fields[i.attr("name")] = i.attr("value") }
                fields.putAll(inputs)
                val action = abs(page.finalUrl, form.attr("action").ifBlank { page.finalUrl })
                SiteSearch.fetchFull(action, Cookies.merge(site.cookie, page.setCookies), method = "POST", body = encode(fields))
                    .let { SiteSearch.Fetched(it.code, it.body, it.finalUrl, it.contentType, Cookies.merge(page.setCookies, it.setCookies)) }
            }
            "get" -> SiteSearch.fetchFull(path + (if ('?' in path) "&" else "?") + encode(inputs), site.cookie)
            else -> SiteSearch.fetchFull(path, site.cookie, method = "POST", body = encode(inputs))
        }
        val cookie = Cookies.merge(site.cookie, f.setCookies)
        // A message the site shows on failure.
        val doc = Jsoup.parse(f.text, f.finalUrl)
        login.list("error").mapNotNull { it as? Map<String, Any?> }.forEach { e ->
            val hit = e.str("selector")?.let { runCatching { doc.selectFirst(it) }.getOrNull() }
            if (hit != null) {
                val msg = (e["message"] as? Map<*, *>)?.get("text")?.toString()?.let { GoTemplate.render(it, d) } ?: hit.text()
                throw IllegalStateException("login failed: ${msg.take(160)}")
            }
        }
        loggedIn[site.id] = cookie
        return cookie
    }

    private fun encode(m: Map<String, String>) = m.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }

    // ---------------- Search ----------------

    /** The site answered its own error page instead of results. */
    class ErrorPage(val title: String) : IllegalStateException("the site answered with an error page, “$title”")

    /**
     * Searches the site, and if its address answers with an error page, its other addresses
     * from the definition (1337x, KAT and the like run several, and one is often broken).
     */
    suspend fun search(site: SiteSearch.Site, query: String): List<TorrentSearch.Result> {
        val first = try { return searchAt(site, query) } catch (e: ErrorPage) { e }
        // 1337x and its copies: the sorted search page ("sort-search/…/time/desc/1/") answered its
        // error page while the plain one ("search/…/1/") worked in a browser. Try that first.
        runCatching { searchAt(site, query, plainSearch = true) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            SiteSearch.note("${site.name}: the sorted search page failed; the plain search page worked")
            return it
        }
        val def = runCatching { Definitions.load(site.definition) }.getOrNull() ?: throw first
        val tried = siteLink(def, site)
        val others = def.list("links").map { it.toString().let { l -> if (l.endsWith("/")) l else "$l/" } }.filter { it != tried }.take(3)
        for (link in others) {
            SiteSearch.note("${site.name}: ${first.message} at $tried; trying $link")
            val r = runCatching { searchAt(site.copy(url = link), query) }
            r.getOrNull()?.let { list -> if (list.isNotEmpty()) { SiteSearch.note("${site.name} works at $link: use that address in its settings to skip the broken one"); return list } }
        }
        throw first
    }

    private val sortedSearch = Regex("""sort-search/([^/]+)/[^/]+/[^/]+/(\d+)/""")

    private suspend fun searchAt(site: SiteSearch.Site, query: String, plainSearch: Boolean = false): List<TorrentSearch.Result> = withContext(siteIo) {
        val def = Definitions.load(site.definition)
        val search = def.map("search")
        val kwFilters = search.list("keywordsfilters")
        val keywords = applyFilters(query.trim(), kwFilters, data(def, site, query))
        var cookie = runCatching { login(def, site, keywords) }.getOrElse { throw IllegalStateException(it.message) }
        val d = data(def, site, keywords)
        val base = siteLink(def, site)

        val paths = search.list("paths").mapNotNull { it as? Map<String, Any?> }.ifEmpty { listOf(mapOf("path" to search.str("path"))) }
        val p = paths.first()
        val responseType = (p["response"] as? Map<*, *>)?.get("type")?.toString() ?: (search["response"] as? Map<*, *>)?.get("type")?.toString() ?: "html"
        val method = (p["method"] ?: search["method"])?.toString()?.uppercase() ?: "GET"
        val inputs = LinkedHashMap<String, String>()
        var rawQuery = ""
        (search.map("inputs") + ((p["inputs"] as? Map<String, Any?>).orEmpty())).forEach { (k, v) ->
            val value = GoTemplate.render(v?.toString().orEmpty(), d)
            if (k == "\$raw") rawQuery = value else inputs[k] = value
        }
        val headers0 = search.map("headers").mapValues { (_, v) -> GoTemplate.render(((v as? List<*>)?.firstOrNull() ?: v).toString(), d) }
        // A "cookie" header in the definition (site options like page size) joins the login cookie
        // rather than replacing it.
        headers0.entries.firstOrNull { it.key.equals("cookie", true) }?.let { cookie = Cookies.merge(it.value, cookie) }
        val headers = headers0.filterKeys { !it.equals("cookie", true) }
        // As in Jackett: the words go into the address encoded.
        val enc = URLEncoder.encode(keywords, "UTF-8")
        val pathData = d + mapOf("Keywords" to enc, "Query" to ((d["Query"] as? Map<String, Any?>).orEmpty() + mapOf("Keywords" to enc, "Q" to enc)))
        var url = abs(base, GoTemplate.render(p["path"]?.toString().orEmpty(), pathData).trim())
        if (plainSearch) {
            if (!sortedSearch.containsMatchIn(url)) return@withContext emptyList()
            url = url.replace(sortedSearch, "search/$1/$2/")
        }
        val qs = listOf(encode(inputs.filterValues { true }), rawQuery).filter { it.isNotBlank() }.joinToString("&")
        val body: String? = if (method == "POST") qs else null
        if (method != "POST" && qs.isNotBlank()) url += (if ('?' in url) "&" else "?") + qs

        var f = try { SiteSearch.fetchFull(url, cookie, method = method, body = body, headers = headers) }
            catch (e: Exception) { throw IllegalStateException("${e.message} ($method ${url.take(160)})", e) }
        // Logged out (cookie expired): log in again once.
        if (def.map("login").isNotEmpty() && (f.code == 401 || f.code == 403 || Regex("(?i)login|signin").containsMatchIn(runCatching { URL(f.finalUrl).path }.getOrDefault("")))) {
            loggedIn.remove(site.id)
            cookie = login(def, site, keywords)
            f = SiteSearch.fetchFull(url, cookie, method = method, body = body, headers = headers)
        }
        if (f.code == 404) throw NotFound(404)
        if (f.code == 429) throw RateLimited()
        if (f.code >= 400) throw IllegalStateException("answered with code ${f.code} (${method} ${url.take(160)})")

        val rowsSpec = search.map("rows")
        val fields = search.map("fields")
        val rows: List<Row> = if (responseType == "json") {
            val text = f.text.trim().let { t ->
                if (t.startsWith("<")) Jsoup.parse(t).select("pre").firstOrNull()?.wholeText()?.trim() ?: t else t
            }
            if (!text.startsWith("{") && !text.startsWith("[")) {
                throw IllegalStateException(if (BotCheck.isCheck(text)) "the site shows a bot check" else "the site didn't answer with the data expected (${SiteSearch.describe(f.body, f.contentType)})")
            }
            val root = org.json.JSONTokener(text).nextValue()
            val sel = GoTemplate.render(rowsSpec.str("selector") ?: "$", d).substringBefore(':')
            val list = jsonPath(root, sel, null)
            val items = when (list) { is JSONArray -> (0 until list.length()).map { list.opt(it) }; null -> emptyList(); else -> listOf(list) }
            val attribute = rowsSpec.str("attribute")
            if (attribute != null && rowsSpec["multiple"] == true) items.flatMap { parent ->
                val inner = (parent as? JSONObject)?.opt(attribute) as? JSONArray
                if (inner == null) emptyList() else (0 until inner.length()).map { Row(null, inner.opt(it), parent) }
            } else items.map { item -> Row(null, attribute?.let { (item as? JSONObject)?.opt(it) } ?: item, item) }
        } else {
            val doc = Jsoup.parse(f.text, f.finalUrl)
            val sel = GoTemplate.render(rowsSpec.str("selector") ?: "tr", d)
            val els = runCatching { doc.select(sel) }.getOrElse { throw IllegalStateException("the site definition's row selector didn't work here") }
            val after = (rowsSpec["after"] as? Number)?.toInt() ?: 0
            if (after > 0) els.chunked(after + 1).map { chunk ->
                Row(Element("tbody").also { t -> chunk.forEach { t.appendChild(it.clone()) } }, null, null)
            } else els.map { Row(it, null, null) }
        }

        val read = rows.mapNotNull { row ->
            val result = LinkedHashMap<String, Any?>()
            var ok = true
            for ((name, specAny) in fields) {
                val spec = (specAny as? Map<String, Any?>) ?: continue
                val v = runCatching { readField(row, spec, { data(def, site, keywords, result) }, f.finalUrl) }.getOrNull()
                if (v == null && spec["optional"] != true && name in setOf("title", "download", "magnet", "details") && !(name == "download" && fields.containsKey("magnet")) && !(name == "magnet" && fields.containsKey("download"))) { ok = false; break }
                result[name] = v ?: ""
            }
            if (!ok) return@mapNotNull null
            val title = result["title"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val magnet = result["magnet"]?.toString()?.takeIf { it.startsWith("magnet:") }
                ?: result["infohash"]?.toString()?.takeIf { Regex("^[0-9a-fA-F]{40}$").matches(it) }?.let { "magnet:?xt=urn:btih:$it&dn=" + URLEncoder.encode(title, "UTF-8") }
                ?: result["download"]?.toString()?.takeIf { it.startsWith("magnet:") }
            val download = result["download"]?.toString()?.takeIf { it.isNotBlank() && !it.startsWith("magnet:") }?.let { abs(f.finalUrl, it) }
            val details = result["details"]?.toString()?.takeIf { it.isNotBlank() }?.let { abs(f.finalUrl, it) }
            val cat = categoryName(def, result["category"]?.toString()?.split(',')?.firstOrNull()?.trim())
            Triple(
                TorrentSearch.Result(
                    title = title, indexer = site.name,
                    size = ResultParser.parseSize(result["size"]?.toString().orEmpty()).takeIf { it > 0 } ?: result["size"]?.toString()?.toLongOrNull() ?: 0,
                    seeders = ResultParser.parseCount(result["seeders"]?.toString().orEmpty()) ?: -1,
                    leechers = ResultParser.parseCount(result["leechers"]?.toString().orEmpty()) ?: -1,
                    published = result["date"]?.toString()?.takeIf { it.isNotBlank() },
                    category = cat,
                    downloadUrl = download, magnet = magnet, cookie = cookie,
                    video = ResultParser.isVideo(cat, title),
                ),
                details, download,
            )
        }
        SiteSearch.note("Read ${read.size} result${if (read.size == 1) "" else "s"} with the ${def.str("name")} definition from ${f.finalUrl}")
        // Nothing read and the page is the site's own error page ("Error something went wrong."):
        // say so, and let the caller try the site's other addresses.
        if (read.isEmpty()) {
            val title = runCatching { Jsoup.parse(f.text).title() }.getOrDefault("").trim()
            if (Regex("(?i)\\berror\\b|something went wrong|not available|maintenance|blocked").containsMatchIn(title)) throw ErrorPage(title)
        }

        // Links that lead to the result's own page: the definition says where the real link is there.
        val dl = def.map("download")
        val selectors = dl.list("selectors").mapNotNull { it as? Map<String, Any?> }
        if (selectors.isEmpty()) return@withContext read.map { it.first }
        val gate = Semaphore(5)
        val detailsUntil = System.currentTimeMillis() + 40_000
        coroutineScope {
            read.mapIndexed { i, (r, details, download) ->
                async {
                    if (r.magnet != null || i >= 25) return@async r.takeIf { it.magnet != null || it.downloadUrl != null }
                    val page = download ?: details ?: return@async null
                    gate.withPermit {
                        // Result pages, 5 at a time, for at most 40 s in all: a site behind a
                        // browser check made every one wait for the browser engine (minutes).
                        if (System.currentTimeMillis() > detailsUntil) return@withPermit null
                        waitAtMost(20_000) {
                            runCatching {
                                val pf = SiteSearch.fetchFull(page, cookie)
                                val doc = Jsoup.parse(pf.text, pf.finalUrl)
                                val link = selectors.firstNotNullOfOrNull { s ->
                                    val sel = GoTemplate.render(s.str("selector").orEmpty(), d)
                                    runCatching { doc.selectFirst(sel) }.getOrNull()?.let { el ->
                                        applyFilters(s.str("attribute")?.let { el.attr(it) } ?: el.text(), s.list("filters"), d).takeIf { it.isNotBlank() }
                                    }
                                }?.let { abs(pf.finalUrl, it) }
                                when {
                                    link == null -> null
                                    link.startsWith("magnet:") -> r.copy(magnet = link, downloadUrl = null)
                                    else -> r.copy(downloadUrl = link)
                                }
                            }.getOrNull()
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
}

/**
 * YAML the way the definitions mean it: only plain numbers and true/false are typed, so values
 * like "0_0" (a category) or "on" stay text (YAML 1.1 would read them as 0 and true).
 */
private class PlainResolver : org.yaml.snakeyaml.resolver.Resolver() {
    override fun addImplicitResolvers() {
        addImplicitResolver(org.yaml.snakeyaml.nodes.Tag.BOOL, java.util.regex.Pattern.compile("^(?:true|True|TRUE|false|False|FALSE)$"), "tTfF")
        addImplicitResolver(org.yaml.snakeyaml.nodes.Tag.INT, java.util.regex.Pattern.compile("^[-+]?(?:0|[1-9][0-9]*)$"), "-+0123456789")
        addImplicitResolver(org.yaml.snakeyaml.nodes.Tag.FLOAT, java.util.regex.Pattern.compile("^[-+]?[0-9]+\\.[0-9]+$"), "-+0123456789")
        addImplicitResolver(org.yaml.snakeyaml.nodes.Tag.NULL, java.util.regex.Pattern.compile("^(?:~|null|Null|NULL|)$"), "~nN\u0000")
        addImplicitResolver(org.yaml.snakeyaml.nodes.Tag.NULL, java.util.regex.Pattern.compile("^$"), null)
    }
}

private fun yaml(): org.yaml.snakeyaml.Yaml {
    val load = org.yaml.snakeyaml.LoaderOptions().apply { codePointLimit = 20 * 1024 * 1024 }
    val dump = org.yaml.snakeyaml.DumperOptions()
    return org.yaml.snakeyaml.Yaml(org.yaml.snakeyaml.constructor.Constructor(load), org.yaml.snakeyaml.representer.Representer(dump), dump, load, PlainResolver())
}


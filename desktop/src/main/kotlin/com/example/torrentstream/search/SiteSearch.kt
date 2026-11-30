package com.example.torrentstream.search

import com.example.torrentstream.Settings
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
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    if (loc.startsWith("magnet:")) return 299 to loc.toByteArray()
                    target = URL(URL(target), loc).toString()
                    return@repeat
                }
                val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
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

    private fun url(site: Site, query: String) =
        site.url.replace("{query}", URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20"))

    suspend fun search(site: Site, query: String): List<TorrentSearch.Result> = withContext(Dispatchers.IO) {
        when (site.type) {
            "ARCHIVE" -> archive(query)
            "RSS" -> rss(site, query)
            "DETAILS" -> details(site, query)
            else -> pageMagnets(site, query)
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
            TorrentSearch.Result(
                title = title, indexer = site.name,
                size = attrs["size"]?.toLongOrNull() ?: tag("size")?.toLongOrNull() ?: sizeIn(tag("description").orEmpty()),
                seeders = attrs["seeders"]?.toIntOrNull() ?: 0,
                leechers = attrs["peers"]?.toIntOrNull()?.minus(attrs["seeders"]?.toIntOrNull() ?: 0) ?: 0,
                published = tag("pubDate"), category = tag("category"),
                downloadUrl = link?.takeIf { it.startsWith("http") }, magnet = magnet, cookie = site.cookie,
            )
        }
    }

    private fun pageMagnets(site: Site, query: String): List<TorrentSearch.Result> {
        val html = page(url(site, query), site.cookie)
        val found = Regex("href\\s*=\\s*[\"'](magnet:\\?[^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(html).toList()
        return found.mapNotNull { m ->
            val magnet = unescape(m.groupValues[1])
            // The text around the link (its table row) usually holds size and seeders.
            val around = html.substring((m.range.first - 1500).coerceAtLeast(0), (m.range.last + 1500).coerceAtMost(html.length))
                .replace(Regex("<[^>]+>"), " ")
            TorrentSearch.Result(
                title = magnetName(magnet) ?: return@mapNotNull null, indexer = site.name,
                size = magnetSize(magnet).takeIf { it > 0 } ?: sizeIn(around), seeders = 0, leechers = 0,
                published = null, category = null, downloadUrl = null, magnet = magnet,
            )
        }.distinctBy { it.magnet }
    }

    private suspend fun details(site: Site, query: String): List<TorrentSearch.Result> = coroutineScope {
        val searchUrl = url(site, query)
        val html = page(searchUrl, site.cookie)
        val pattern = runCatching { Regex(site.detailPattern) }.getOrNull() ?: throw IllegalStateException("has an invalid detail-link pattern")
        val links = Regex("href\\s*=\\s*[\"']([^\"'#]+)[\"']", RegexOption.IGNORE_CASE).findAll(html)
            .map { unescape(it.groupValues[1]) }.filter { pattern.containsMatchIn(it) }
            .map { URL(URL(searchUrl), it).toString() }.distinct().take(25).toList()
        val gate = Semaphore(6)
        links.map { link ->
            async {
                gate.withPermit {
                    withTimeoutOrNull(20_000) {
                        runCatching {
                            val d = page(link, site.cookie)
                            val magnet = Regex("href\\s*=\\s*[\"'](magnet:\\?[^\"']+)[\"']", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.let(::unescape)
                            val torrent = Regex("href\\s*=\\s*[\"']([^\"']+\\.torrent[^\"']*)[\"']", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
                                ?.let { URL(URL(link), unescape(it)).toString() }
                            if (magnet == null && torrent == null) return@runCatching null
                            val title = magnet?.let(::magnetName)
                                ?: Regex("<title>([^<]+)</title>", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()?.let(::unescape) ?: link
                            val text = d.replace(Regex("<[^>]+>"), " ")
                            val seeders = Regex("(?i)seed(?:er)?s?\\s*:?\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                            val leechers = Regex("(?i)leech(?:er)?s?\\s*:?\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                            TorrentSearch.Result(
                                title = title, indexer = site.name, size = magnet?.let(::magnetSize)?.takeIf { it > 0 } ?: sizeIn(text),
                                seeders = seeders, leechers = leechers, published = null, category = null,
                                downloadUrl = torrent, magnet = magnet, cookie = site.cookie,
                            )
                        }.getOrNull()
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }
}

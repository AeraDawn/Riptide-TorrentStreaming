package io.github.aeradawn.riptide.search

import java.net.URI
import java.net.URLDecoder

/**
 * Reads torrent results out of a search-results web page, whatever its layout.
 *
 * Pure Kotlin with no Android or network dependencies, so it can be tested on its own. It:
 *  1. parses the HTML into a tree (tolerant of the broken markup real sites serve);
 *  2. finds each result's "key" link: a magnet, a .torrent / download link, or (if neither is on
 *     the page) a link to the result's own page;
 *  3. finds the repeating element that holds one result (a table row, list item, card…);
 *  4. reads each column by what it is: from table headers (text, icon titles, alt text, classes),
 *     from labels on the cells themselves (class names, data-label, title), from "Seeders: 12"
 *     style text, and finally from the shape of the row (sizes, dates, trailing numbers).
 */
object ResultParser {

    data class Row(
        val title: String,
        val magnet: String?,
        val torrentUrl: String?,
        /** Link to the result's own page (used to find a magnet/.torrent when the list has none). */
        val detailUrl: String?,
        val size: Long,
        val seeders: Int?,
        val leechers: Int?,
        val date: String?,
        val category: String?,
    )

    // ======================= HTML tree =======================

    class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val children = ArrayList<Any>() // Node or String
        fun attr(n: String) = attrs[n]
        val elements: List<Node> get() = children.filterIsInstance<Node>()

        fun text(): String {
            val sb = StringBuilder()
            fun walk(n: Node) {
                for (c in n.children) when (c) {
                    is String -> sb.append(c)
                    is Node -> {
                        val sep = c.tag !in INLINE
                        if (sep) sb.append(' ')
                        walk(c)
                        if (sep) sb.append(' ')
                    }
                }
            }
            walk(this)
            return sb.toString().replace(WS, " ").trim()
        }

        fun descendants(): Sequence<Node> = sequence {
            for (c in elements) { yield(c); yieldAll(c.descendants()) }
        }

        fun ancestors(): Sequence<Node> = generateSequence(parent) { it.parent }

        /** Class, id, title, alt, aria-label and data-* attributes: words that say what this is. */
        fun labels(): String = buildString {
            for (k in listOf("class", "id", "title", "alt", "aria-label", "data-label", "data-title", "data-th", "data-name", "data-col", "headers", "itemprop", "name")) {
                attrs[k]?.let { append(it).append(' ') }
            }
        }.lowercase()

        /** Own labels plus those of icons inside (e.g. <img alt="Seeders">, <i class="fa-arrow-up">). */
        fun deepLabels(): String = buildString {
            append(labels())
            descendants().take(12).forEach { d -> if (d.tag in setOf("img", "i", "span", "svg", "abbr", "use", "font", "b", "strong")) append(d.labels()) }
        }

        val signature: String get() = tag + "." + (attrs["class"]?.trim()?.split(WS)?.sorted()?.joinToString(".") ?: "")
        override fun toString() = "<$tag ${attrs}>"
    }

    private val WS = Regex("\\s+")
    /** Formatting tags that don't separate words. */
    private val INLINE = setOf("b", "i", "em", "strong", "u", "a", "font", "small", "abbr", "sup", "sub", "mark", "s", "strike", "wbr")
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr", "param", "keygen")
    private val BLOCK = setOf("div", "p", "li", "tr", "table", "section", "article", "ul", "ol", "h1", "h2", "h3", "h4", "h5", "h6", "dd", "dt", "dl", "header", "footer", "main", "nav", "aside")
    private val RAW = setOf("script", "style", "noscript", "template", "textarea")
    /** Opening one of these closes an open element of the listed kinds first (HTML's implied end tags). */
    private val CLOSES = mapOf(
        "td" to setOf("td", "th"), "th" to setOf("td", "th"),
        "tr" to setOf("tr", "td", "th"), "li" to setOf("li"), "p" to setOf("p"),
        "option" to setOf("option"), "dt" to setOf("dt", "dd"), "dd" to setOf("dt", "dd"),
        "thead" to setOf("tbody", "thead", "tr", "td", "th"), "tbody" to setOf("tbody", "thead", "tr", "td", "th"),
        "tfoot" to setOf("tbody", "thead", "tr", "td", "th"),
    )
    /** Implied end tags don't reach past these. */
    private val SCOPE = setOf("table", "ul", "ol", "dl", "select", "body", "html")

    private val ATTR = Regex("""([^\s"'<>/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?""")

    fun parseHtml(html: String): Node {
        val root = Node("#root", emptyMap(), null)
        var cur = root
        var i = 0
        val n = html.length
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) { cur.children += decode(text.toString()); text.clear() }
        }
        while (i < n) {
            val c = html[i]
            if (c != '<') { text.append(c); i++; continue }
            if (html.startsWith("<!--", i)) {
                val e = html.indexOf("-->", i + 4); i = if (e < 0) n else e + 3; continue
            }
            if (i + 1 < n && (html[i + 1] == '!' || html[i + 1] == '?')) {
                val e = html.indexOf('>', i); i = if (e < 0) n else e + 1; continue
            }
            // Find the tag's end, skipping '>' inside quoted attribute values.
            var j = i + 1
            var quote = 0.toChar()
            while (j < n) {
                val ch = html[j]
                if (quote != 0.toChar()) { if (ch == quote) quote = 0.toChar() }
                else if (ch == '"' || ch == '\'') {
                    var k = j - 1
                    while (k > i && html[k].isWhitespace()) k--
                    if (html[k] == '=') quote = ch
                } else if (ch == '>') break
                j++
            }
            if (j >= n) { text.append(html, i, n); break }
            val raw = html.substring(i + 1, j)
            i = j + 1
            if (raw.isEmpty() || !(raw[0].isLetter() || raw[0] == '/')) { text.append('<').append(raw).append('>'); continue }
            flush()
            if (raw.startsWith("/")) {
                val name = raw.substring(1).trim().lowercase().takeWhile { !it.isWhitespace() }
                // Close the nearest open element with this name (ignore stray end tags).
                var x: Node? = cur
                while (x != null && x !== root && x.tag != name) x = x.parent
                if (x != null && x !== root) cur = x.parent ?: root
                continue
            }
            val name = raw.takeWhile { !it.isWhitespace() && it != '/' }.lowercase()
            val attrs = HashMap<String, String>()
            ATTR.findAll(raw.substring(name.length)).forEach { m ->
                val k = m.groupValues[1].lowercase()
                if (k !in attrs) attrs[k] = decode(m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: "")
            }
            CLOSES[name]?.let { closes ->
                var x: Node? = cur
                while (x != null && x !== root && x.tag !in SCOPE) {
                    if (x.tag in closes) { cur = x.parent ?: root; break }
                    x = x.parent
                }
            }
            val node = Node(name, attrs, cur)
            cur.children += node
            if (name in RAW) {
                val end = html.indexOf("</$name", i, ignoreCase = true)
                val body = if (end < 0) html.substring(i) else html.substring(i, end)
                if (name == "noscript" || name == "template") node.children += decode(body.replace(Regex("<[^>]+>"), " "))
                i = if (end < 0) n else (html.indexOf('>', end).takeIf { it >= 0 } ?: n - 1) + 1
                continue
            }
            if (name !in VOID && !raw.endsWith("/")) cur = node
        }
        flush()
        return root
    }

    private val ENTITY = Regex("&(#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);?")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…", "middot" to "·", "raquo" to "»", "laquo" to "«", "times" to "×", "copy" to "©", "uarr" to "↑", "darr" to "↓")

    fun decode(s: String): String {
        if ('&' !in s) return s
        return ENTITY.replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                else -> NAMED[e.lowercase()] ?: m.value
            }
        }
    }

    // ======================= Link kinds =======================

    fun isMagnet(href: String) = href.startsWith("magnet:?", ignoreCase = true)

    private val TORRENT_PATH = Regex("""(?i)(\.torrent(?:$|[?#&/])|/(?:download|dl|get|grab|torrent/download|down)(?:\.php)?(?:[/?]|$)|[?&](?:action|act|do|mode)=(?:download|dl)\b|download\.php|dl\.php|downloadtorrent|torrentdownload|/download/|[?&]download=)""")
    private val NOT_TORRENT = Regex("""(?i)\.(?:jpg|jpeg|png|gif|webp|svg|nfo|txt|srt|zip|rar|exe|apk|mp3|flac|pdf|epub)(?:$|\?)|/(?:login|signup|register|account|faq|rules|forum|comments?|users?|profile)(?:[/?.]|$)""")

    /** A link address that looks like a .torrent download (when only the address is known). */
    fun isTorrentHref(href: String): Boolean {
        if (isMagnet(href) || href.startsWith("javascript:") || href.startsWith("#") || href.startsWith("mailto:")) return false
        if (href.contains(".torrent", true) && !href.contains(".torrent.", true)) return true
        return !NOT_TORRENT.containsMatchIn(href) && TORRENT_PATH.containsMatchIn(href)
    }

    /** A link that downloads a .torrent file (directly or via the site's download script). */
    fun isTorrentLink(a: Node, href: String): Boolean {
        if (isMagnet(href) || href.startsWith("javascript:") || href.startsWith("#") || href.startsWith("mailto:")) return false
        if (href.contains(".torrent", true) && !href.contains(".torrent.", true)) return true
        if (NOT_TORRENT.containsMatchIn(href)) return false
        if (TORRENT_PATH.containsMatchIn(href)) return true
        val l = a.deepLabels() + " " + a.text().lowercase()
        if (Regex("""\b(download torrent|torrent download|download \.torrent|dl torrent|get torrent|torrent file)\b""").containsMatchIn(l)) return true
        // Icon buttons: <a class="dl-btn"><i class="fa-download"></i></a> pointing at an address with an id.
        val attrs = a.deepLabels()
        val iconOnly = a.text().isBlank() || a.text().trim().lowercase() in setOf("dl", "download", "get", "↓", "⬇", "torrent", ".torrent")
        return iconOnly && Regex("""(?:^|[\s_-])(dl|download|tdl|torrent)(?:$|[\s_-])""").containsMatchIn(attrs) && Regex("""\d""").containsMatchIn(href)
    }

    // ======================= Rows =======================

    private enum class Col { NAME, SIZE, SEED, LEECH, PEERS, DATE, CAT, SNATCH, FILES, COMMENTS, OTHER }

    private fun roleOf(label: String): Col? {
        val l = label.lowercase().replace(Regex("[_-]"), " ").replace(WS, " ").trim()
        if (l.isEmpty()) return null
        val whole = l.replace(Regex("[^a-z↑↓#/]"), "")
        return when {
            whole in setOf("s", "se", "sd", "seed", "seeds", "seeders", "seeder", "↑", "up", "#s") -> Col.SEED
            whole in setOf("l", "le", "lee", "leech", "leechs", "leechers", "leecher", "leeches", "↓", "down", "#l") -> Col.LEECH
            whole in setOf("s/l", "sl", "se/le", "seeds/peers", "seeders/leechers", "s/p", "health") -> Col.PEERS
            Regex("""\bleech|\bincomplete\b|arrow down|↓|\bdownloaders\b|\bpeers? down""").containsMatchIn(l) -> Col.LEECH
            Regex("""\bseed|arrow up|↑|\bcomplete\b|\bpeers? up""").containsMatchIn(l) -> Col.SEED
            Regex("""\bpeers?\b""").containsMatchIn(l) -> Col.PEERS
            Regex("""\b(snatch(ed|es)?|completed|downloads|downloaded|dls?|grabs?|grabbed|finished|times completed)\b""").containsMatchIn(l) -> Col.SNATCH
            Regex("""\b(size|filesize)\b""").containsMatchIn(l) -> Col.SIZE
            Regex("""\b(files?|#files)\b""").containsMatchIn(l) -> Col.FILES
            Regex("""\b(comments?|cmts?|replies)\b""").containsMatchIn(l) -> Col.COMMENTS
            Regex("""\b(uploader|uploaded by|user|by|owner|poster)\b""").containsMatchIn(l) -> Col.OTHER
            Regex("""\b(date|added|age|uploaded|time|created|published|when|pub)\b""").containsMatchIn(l) -> Col.DATE
            Regex("""\b(category|categories|cat|type|genre|section|kind)\b""").containsMatchIn(l) -> Col.CAT
            Regex("""\b(name|title|torrent|torrents|release|description|details)\b""").containsMatchIn(l) -> Col.NAME
            else -> null
        }
    }

    private class Key(val node: Node, val kind: Int) // 0 magnet, 1 torrent, 2 detail

    /**
     * All results on the page. [detailPattern] (optional regex) marks links to result pages;
     * when empty, likely ones are guessed if the page has no magnet or download links at all.
     */
    fun parse(html: String, baseUrl: String, detailPattern: String = "", query: String = ""): List<Row> {
        val root = parseHtml(html)
        val anchors = root.descendants().filter { it.tag == "a" || it.attr("data-href") != null || it.attr("data-magnet") != null || it.attr("data-url") != null || it.attr("data-clipboard-text")?.startsWith("magnet:") == true }.toList()
        fun hrefOf(a: Node): String = (a.attr("href")?.takeIf { it.isNotBlank() && !it.startsWith("javascript") && it != "#" }
            ?: a.attr("data-magnet") ?: a.attr("data-href") ?: a.attr("data-url") ?: a.attr("data-clipboard-text") ?: "").trim()
        val detailRe = detailPattern.takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() }

        val keys = ArrayList<Key>()
        for (a in anchors) {
            val h = hrefOf(a)
            if (h.isEmpty()) continue
            when {
                isMagnet(h) -> keys += Key(a, 0)
                isTorrentLink(a, h) -> keys += Key(a, 1)
                detailRe != null && detailRe.containsMatchIn(h) -> keys += Key(a, 2)
            }
        }
        // Magnets inside buttons/scripts as plain text (e.g. onclick handlers or copy buttons).
        if (keys.isEmpty() && detailRe == null) {
            val guess = guessDetailLinks(anchors.filter { it.tag == "a" }, baseUrl, ::hrefOf)
            guess.forEach { keys += Key(it, 2) }
        }
        if (keys.isEmpty()) return magnetScan(html)

        // Group the key links by the element that holds one result.
        val rows = LinkedHashMap<Node, MutableList<Key>>()
        val containerCache = HashMap<Node, Node>()
        for (k in keys) {
            val c = containerOf(k.node, containerCache) ?: k.node
            rows.getOrPut(c) { ArrayList() } += k
        }
        // A "row" with many keys of the same kind is really the whole list: split it by key.
        val out = ArrayList<Pair<Node, Row>>() // (list it belongs to, row)
        for ((container, ks) in rows) {
            val perKind = ks.groupBy { it.kind }
            if ((perKind[0]?.size ?: 0) > 3 || (perKind[1]?.size ?: 0) > 3 || (perKind[2]?.size ?: 0) > 6 && perKind[0] == null && perKind[1] == null) {
                for (k in ks) readRow(k.node.parent ?: k.node, listOf(k), baseUrl, ::hrefOf)?.let { out += listNodeOf(container) to it }
            } else {
                readRow(container, ks, baseUrl, ::hrefOf)?.let { out += listNodeOf(container) to it }
            }
        }
        val unique = out.distinctBy { (_, r) -> (r.magnet?.let { btih(it) } ?: r.torrentUrl ?: r.detailUrl ?: r.title).lowercase() }
        return pickResultLists(unique, query)
    }

    private fun listNodeOf(container: Node): Node =
        if (container.tag == "tr") container.ancestors().firstOrNull { it.tag == "table" } ?: container.parent ?: container
        else container.parent ?: container

    /**
     * Pages often show other lists besides the results: "hot", "top", "new" or "featured" torrents.
     * Keep the list(s) that are actually about the search: their titles contain the search words.
     */
    private fun pickResultLists(rows: List<Pair<Node, Row>>, query: String): List<Row> {
        val groups = LinkedHashMap<Node, MutableList<Row>>()
        rows.forEach { (list, r) -> groups.getOrPut(list) { ArrayList() } += r }
        val q = words(query)
        fun matches(r: Row): Boolean {
            if (q.isEmpty()) return true
            val t = words(r.title + " " + (r.magnet?.let(::magnetName) ?: ""))
            val hit = q.count { w -> w in t || t.any { it.startsWith(w) && w.length >= 3 } }
            return hit >= maxOf(1, (q.size + 1) / 2)
        }
        if (q.isEmpty() || groups.size == 1 && groups.values.first().count(::matches) * 2 >= groups.values.first().size) {
            if (groups.size == 1) return groups.values.first()
        }
        val scored = groups.values.map { g ->
            val m = g.count(::matches).toDouble() / g.size
            val s = g.count { it.seeders != null }.toDouble() / g.size
            Triple(g, m, g.size + 15 * s + 40 * m)
        }
        if (q.isEmpty()) return scored.maxByOrNull { it.third }!!.first
        val relevant = scored.filter { it.second >= 0.5 }
        if (relevant.isNotEmpty()) return relevant.sortedByDescending { it.third }.flatMap { it.first }.let { all -> all.filter(::matches) + all.filterNot(::matches) }
        // Lists that mention the search words at all; none → the page has no results for it
        // (whatever is listed is the site's "hot"/"new" torrents, not search results).
        return scored.filter { it.second > 0 }.sortedByDescending { it.third }.flatMap { it.first }.filter(::matches)
    }

    private val STOP = setOf("the", "a", "an", "of", "and", "in", "on", "to", "for", "de", "la", "le", "el", "der", "die", "das")

    private fun words(s: String): Set<String> =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace("&", " and ").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in STOP }.toSet()

    /** The repeating element holding one result: a table row, or the item of a repeated list/card. */
    private fun containerOf(n: Node, cache: HashMap<Node, Node>): Node? {
        cache[n]?.let { return it }
        val tr = n.ancestors().firstOrNull { it.tag == "tr" }
        val result = if (tr != null) {
            // Some layouts use two rows per result; good enough to read the row with the link.
            tr
        } else {
            // Walk up until the element is one of several similar siblings.
            var best: Node? = null
            var x: Node? = n.parent
            var depth = 0
            while (x != null && x.tag != "#root" && x.tag != "body" && depth < 10) {
                val p = x.parent ?: break
                val same = p.elements.count { it.signature == x!!.signature }
                if (same >= 2 && x.tag !in setOf("span", "a", "b", "strong", "i", "em", "small", "font")) { best = x; break }
                x = p; depth++
            }
            best
        }
        if (result != null) cache[n] = result
        return result
    }

    /** On pages with no magnets or download links: the most common link shape with numbers in it. */
    private fun guessDetailLinks(anchors: List<Node>, baseUrl: String, hrefOf: (Node) -> String): List<Node> {
        val base = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
        val shaped = anchors.mapNotNull { a ->
            val u = runCatching { base.resolve(hrefOf(a).replace(" ", "%20")) }.getOrNull() ?: return@mapNotNull null
            if (u.host != base.host || u.path.isNullOrBlank() || !Regex("\\d").containsMatchIn(u.path)) return@mapNotNull null
            if (a.text().length < 6) return@mapNotNull null
            val segs = u.path.trim('/').split('/')
            val first = segs.indexOfFirst { Regex("\\d").containsMatchIn(it) }
            if (first < 0) return@mapNotNull null
            val shape = segs.take(first).joinToString("/") + "/" + segs[first].replace(Regex("[A-Za-z][A-Za-z_-]*"), "w").replace(Regex("\\d+"), "#")
            shape to a
        }
        val best = shaped.groupBy { it.first }.filter { it.value.size >= 4 }.maxByOrNull { it.value.size } ?: return emptyList()
        return best.value.map { it.second }
    }

    private val SITE_NAME = Regex("""(?i)^(www\.)?[a-z0-9-]+(\.[a-z0-9-]+)*\.(com|org|net|to|se|io|is|cc|ws|me|tv|info|xyz|si|eu|ru|ch|li|lol|gg|nz|mx|pw|ac|co|in|club|world|re|tf|unblockit\.[a-z]+|am|ag|sx|st|nu|cx|vc|bz|la|ms)$""")

    /**
     * A link that names a site rather than a torrent: text like "example.to", or a short label on
     * a link to another site whose name it matches ("Example" → example.org).
     */
    internal fun looksLikeSiteName(text: String, href: String?, baseUrl: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (SITE_NAME.matches(t)) return true
        if (href == null || t.length > 32) return false
        val host = runCatching { URI(href).host?.removePrefix("www.") }.getOrNull() ?: return false
        val baseHost = runCatching { URI(baseUrl).host?.removePrefix("www.") }.getOrNull()
        if (host == baseHost) return false
        val label = t.lowercase().replace(Regex("[^a-z0-9]"), "")
        val name = host.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9]"), "")
        return label.isNotEmpty() && (name.contains(label) || label.contains(name))
    }

    private fun readRow(row: Node, keys: List<Key>, baseUrl: String, hrefOf: (Node) -> String): Row? {
        fun abs(h: String) = if (isMagnet(h)) h else runCatching { URI(baseUrl).resolve(h.replace(" ", "%20").replace("|", "%7C")).toString() }.getOrDefault(h)
        val magnet = keys.firstOrNull { it.kind == 0 }?.let { hrefOf(it.node) }
            ?: row.descendants().firstNotNullOfOrNull { d -> (d.attr("href") ?: d.attr("data-magnet") ?: d.attr("data-clipboard-text"))?.takeIf { isMagnet(it) } }
        val torrent = (keys.firstOrNull { it.kind == 1 }?.node
            ?: row.descendants().firstOrNull { it.tag == "a" && hrefOf(it).let { h -> h.isNotEmpty() && isTorrentLink(it, h) } })?.let { abs(hrefOf(it)) }

        val cells: List<Node> = if (row.tag == "tr") row.elements.filter { it.tag == "td" || it.tag == "th" } else emptyList()
        val header = if (row.tag == "tr") headerFor(row) else null

        // ---- Title and result page ----
        val links = row.descendants().filter { it.tag == "a" }.toList()
        val keyNodes = keys.map { it.node }.toSet()
        // A magnet / .torrent link whose text is the release name (not "Magnet", an icon, …)
        // counts as the title link too: some sites (aggregators) put the name right on it.
        fun namedLink(a: Node) = a.text().trim().let { t ->
            t.length >= 10 && !Regex("(?i)^\\W*(magnet|download|torrent|get|dl)\\b|torrent file|magnet link|\\bdownload\\b").containsMatchIn(t)
        }
        val titleLink = keys.firstOrNull { it.kind == 2 }?.node ?: links
            .filter { (it !in keyNodes || namedLink(it)) && hrefOf(it).let { h -> h.isNotEmpty() && !h.startsWith("#") && ((!isMagnet(h) && !isTorrentLink(it, h)) || namedLink(it)) } }
            .filter { a -> !Regex("""(?i)(user|profile|member|uploader|cat(egory)?[=/]|browse|genre|tag[s=/]|comment|imdb\.com|tmdb|search\?|sort=|order=|page=)""").containsMatchIn(hrefOf(a)) }
            // Aggregators link each result's source site too ("1337x.to", "Nyaa"): not a title.
            .filter { a -> !looksLikeSiteName(a.text(), hrefOf(a), baseUrl) }
            .maxByOrNull { a -> (a.attr("title")?.length ?: 0).coerceAtMost(200) + a.text().length * 2 + (if (Regex("(?i)torrent|details|view|/t/|id=").containsMatchIn(hrefOf(a))) 20 else 0) }
        val nameCellText = header?.entries?.firstOrNull { it.value == Col.NAME }?.key?.let { cells.getOrNull(it) }?.let { c ->
            c.descendants().firstOrNull { it.tag == "a" && it.text().length > 3 }?.text() ?: c.text()
        }
        var title = listOfNotNull(
            titleLink?.text()?.takeIf { it.length >= 3 && !looksLikeSiteName(it, null, baseUrl) },
            titleLink?.attr("title")?.takeIf { it.length >= 3 && !it.startsWith("View", true) && !looksLikeSiteName(it, null, baseUrl) },
            nameCellText?.takeIf { it.length >= 3 && !looksLikeSiteName(it, null, baseUrl) },
            magnet?.let { magnetName(it) },
            torrent?.let { fileNameOf(it) },
        ).firstOrNull()?.trim() ?: return null
        title = title.removePrefix("Download ").removeSuffix(" torrent").removeSuffix(" Torrent").trim()
        // Shortened on the page ("Some.Long.Name ..."): the magnet's own name is the full one.
        if (title.endsWith("...") || title.endsWith("…")) {
            val stem = title.trimEnd('.', '…', ' ')
            magnet?.let { magnetName(it) }?.takeIf { it.startsWith(stem, ignoreCase = true) }?.let { title = it }
        }
        if (title.length < 2) return null

        // ---- Columns ----
        var size = 0L; var seeders: Int? = null; var leechers: Int? = null; var date: String? = null; var category: String? = null
        var peers: Int? = null
        fun apply(role: Col?, node: Node) {
            val t = node.text()
            when (role) {
                Col.SIZE -> if (size == 0L) size = parseSize(t)
                Col.SEED -> if (seeders == null) seeders = parseCount(t)
                Col.LEECH -> if (leechers == null) leechers = parseCount(t)
                Col.PEERS -> if (peers == null) {
                    // "12/3" or "12 | 3" in one column: seeders and leechers together.
                    Regex("""^\s*([\d,.]+[kK]?)\s*[/|:-]\s*([\d,.]+[kK]?)\s*$""").find(t)?.let { m -> seeders = parseCount(m.groupValues[1]); leechers = parseCount(m.groupValues[2]) }
                        ?: run { peers = parseCount(t) }
                }
                Col.DATE -> if (date == null) date = (node.attr("title") ?: node.descendants().firstNotNullOfOrNull { it.attr("title") ?: it.attr("datetime") })?.takeIf { looksLikeDate(it) } ?: t.takeIf { it.isNotBlank() }
                Col.CAT -> if (category == null) category = categoryText(node)
                else -> Unit
            }
        }
        if (header != null) {
            var ci = 0
            for (cell in cells) {
                val span = cell.attr("colspan")?.toIntOrNull()?.coerceIn(1, 20) ?: 1
                val role = (ci until ci + span).firstNotNullOfOrNull { header[it] }
                apply(role, cell)
                ci += span
            }
        }
        // Cells (or any element in the result) that label themselves.
        val labelled = (if (cells.isNotEmpty()) cells.asSequence() else row.descendants()).toList()
        for (el in labelled) {
            if (el.descendants().count() > 40) continue // a wrapper, not a field
            val own = el.labels()
            if (own.isBlank()) continue
            val role = roleOfAttr(own) ?: continue
            if (role == Col.NAME) continue
            val t = el.text()
            if (role in setOf(Col.SEED, Col.LEECH, Col.PEERS, Col.SNATCH, Col.FILES, Col.COMMENTS) && parseCount(t) == null) continue
            apply(role, el)
        }
        // "Seeders: 12 Leechers: 3" written out in the text (also on a stats row right below the result).
        val nextRow = if (row.tag == "tr") row.parent?.elements?.let { sib -> sib.getOrNull(sib.indexOf(row) + 1) }?.takeIf { n ->
            n.tag == "tr" && n.descendants().none { it.tag == "a" && (it.attr("href") ?: "").let { h -> isMagnet(h) || isTorrentLink(it, h) } }
        } else null
        val text = row.text() + (nextRow?.let { " " + it.text() } ?: "")
        if (seeders == null) seeders = Regex("""(?i)\b(?:seeders?|seeds?|seeding)\b\s*[:=]?\s*([\d,.]+[kK]?)""").find(text)?.groupValues?.get(1)?.let(::parseCount)
            ?: Regex("""(?i)([\d,]+)\s*(?:seeders?|seeds?)\b""").find(text)?.groupValues?.get(1)?.let(::parseCount)
            ?: Regex("""(?i)\bS\s*:\s*(\d+)\b""").find(text)?.groupValues?.get(1)?.let(::parseCount)
        if (leechers == null) leechers = Regex("""(?i)\b(?:leechers?|leeches|leechs?|peers)\b\s*[:=]?\s*([\d,.]+[kK]?)""").find(text)?.groupValues?.get(1)?.let(::parseCount)
            ?: Regex("""(?i)([\d,]+)\s*(?:leechers?|leeches|peers)\b""").find(text)?.groupValues?.get(1)?.let(::parseCount)
            ?: Regex("""(?i)\bL\s*:\s*(\d+)\b""").find(text)?.groupValues?.get(1)?.let(::parseCount)
        // Icon-labelled numbers: <i class="arrow-up"></i> 12
        if (seeders == null || leechers == null) {
            for (el in row.descendants()) {
                val l = el.labels()
                if (l.isBlank() || el.children.isNotEmpty() && el.text().isNotBlank()) continue
                val role = roleOfAttr(l) ?: continue
                if (role != Col.SEED && role != Col.LEECH) continue
                val after = followingText(el).take(20)
                val v = Regex("""^\s*([\d,]+[kK]?)""").find(after)?.groupValues?.get(1)?.let(::parseCount) ?: continue
                if (role == Col.SEED && seeders == null) seeders = v
                if (role == Col.LEECH && leechers == null) leechers = v
            }
        }
        if (seeders == null && peers != null) seeders = peers
        // Row shape: plain-number cells; seeders then leechers is by far the common order.
        if (seeders == null && cells.isNotEmpty()) {
            val known = header ?: emptyMap()
            var ci = 0
            val numeric = ArrayList<Pair<Int, Int>>() // column index, value
            for (cell in cells) {
                val span = cell.attr("colspan")?.toIntOrNull() ?: 1
                val role = known[ci]
                val t = cell.text()
                if (role == null && Regex("""^[\d,]+$""").matches(t) && cell.descendants().none { it.tag == "a" && hrefOf(it).let { h -> isTorrentLink(it, h) } }) numeric += ci to (parseCount(t) ?: 0)
                ci += span
            }
            // Use the last adjacent pair (comments/files/snatches tend to come before S/L).
            val pair = numeric.zipWithNext().lastOrNull { (a, b) -> b.first == a.first + 1 }
            if (pair != null) { seeders = pair.first.second; leechers = pair.second.second }
            else if (numeric.size == 1 && header == null) seeders = numeric[0].second
        }
        if (size == 0L) size = magnet?.let(::magnetSize)?.takeIf { it > 0 } ?: parseSize(text)
        if (category == null) category = cells.firstOrNull()?.let { c -> categoryText(c).takeIf { c.descendants().any { it.tag == "img" || it.tag == "a" && Regex("(?i)cat|browse|type|genre|section").containsMatchIn(hrefOf(it)) } } }
            ?: row.descendants().firstOrNull { it.tag == "a" && Regex("""(?i)(cat(egory)?[=/]|/browse|/type/|/genre|/section|/cat/|[?&]c\d*=)""").containsMatchIn(hrefOf(it)) }?.let { categoryText(it) }
            ?: row.descendants().firstNotNullOfOrNull { it.attr("class")?.let { c -> Regex("""(?i)\b(?:cat|category)[-_]?([a-z]+)""").find(c)?.groupValues?.get(1) } }
        if (date == null) date = row.descendants().firstNotNullOfOrNull { it.attr("datetime") ?: if (it.tag == "time") it.text() else null }

        return Row(
            title = title,
            magnet = magnet,
            torrentUrl = torrent,
            detailUrl = titleLink?.let { abs(hrefOf(it)) }?.takeIf { it.startsWith("http") },
            size = size,
            seeders = seeders,
            leechers = leechers,
            date = date?.take(40),
            category = category?.take(60),
        )
    }

    private fun roleOfAttr(labels: String): Col? {
        // Attribute words like "seeds", "td-seeders", "coll-3 leeches", "fa fa-arrow-up".
        val words = labels.replace(Regex("[_-]"), " ")
        val r = roleOf(words) ?: return null
        // Single letters only count from header text, not from class names.
        if ((r == Col.SEED || r == Col.LEECH) && !Regex("""(?i)seed|leech|arrow|peer|↑|↓|downloader|complete|\bsd\b|\bup\b|\bdown\b""").containsMatchIn(labels)) return null
        if (r == Col.PEERS && !Regex("""(?i)peer|health""").containsMatchIn(labels)) return null
        if (r == Col.NAME && !Regex("""(?i)\b(name|title)\b""").containsMatchIn(words)) return null
        return r
    }

    private fun followingText(el: Node): String {
        val p = el.parent ?: return ""
        val idx = p.children.indexOf(el)
        val sb = StringBuilder()
        for (c in p.children.drop(idx + 1)) {
            sb.append(if (c is String) c else (c as Node).text()).append(' ')
            if (sb.length > 40) break
        }
        return sb.toString()
    }

    /** Maps column index → role from the table's header row (text, icon titles, alt text, classes). */
    private fun headerFor(row: Node): Map<Int, Col>? {
        val table = row.ancestors().firstOrNull { it.tag == "table" } ?: return null
        val rows = table.descendants().filter { it.tag == "tr" && it.ancestors().firstOrNull { a -> a.tag == "table" } === table }.toList()
        val head = rows.firstOrNull { r -> r.parent?.tag == "thead" || r.elements.any { it.tag == "th" } }
            ?: rows.firstOrNull()?.takeIf { r ->
                r !== row && r.descendants().none { it.tag == "a" && (it.attr("href") ?: "").let { h -> isMagnet(h) || isTorrentLink(it, h) } } &&
                    r.elements.count { c -> roleOf(c.text()) != null } >= 2
            }
            ?: return null
        if (head === row) return null
        val map = HashMap<Int, Col>()
        var ci = 0
        for (cell in head.elements.filter { it.tag == "td" || it.tag == "th" }) {
            val span = cell.attr("colspan")?.toIntOrNull()?.coerceIn(1, 20) ?: 1
            val role = roleOf(cell.text()) ?: roleOf(cell.deepLabels().replace(Regex("[_-]"), " "))
            // A sort link's address often names the column: ?sort=seeders, &o=leechers.
                ?: cell.descendants().firstNotNullOfOrNull { a -> a.attr("href")?.let { h -> Regex("""(?i)[?&](?:sort|order|o|orderby|sortby|s)=([a-z_]+)""").find(h)?.groupValues?.get(1)?.let { roleOf(it.replace('_', ' ')) } } }
            if (role != null) {
                if (span == 1) map[ci] = role
                else {
                    // A spanning name column often covers icons too; seeders/leechers stay single.
                    for (k in ci until ci + span) if (role == Col.NAME) map[k] = Col.NAME else if (k == ci) map[k] = role
                }
            }
            ci += span
        }
        return map.takeIf { it.isNotEmpty() }
    }

    private fun categoryText(n: Node): String? {
        val t = n.text()
        val alt = n.descendants().firstNotNullOfOrNull { it.attr("alt")?.takeIf { a -> a.isNotBlank() } ?: it.attr("title")?.takeIf { a -> a.isNotBlank() } }
            ?: n.attr("title")
        return listOfNotNull(t.takeIf { it.isNotBlank() && it.length < 60 }, alt).joinToString(" ").takeIf { it.isNotBlank() }
            ?: n.descendants().firstNotNullOfOrNull { it.attr("href") }?.let { h -> Regex("""(?i)(?:cat(?:egory)?|type|genre|section)[=/]([^&/?#]+)""").find(h)?.groupValues?.get(1) }
    }

    // ======================= Values =======================

    private val SIZE = Regex("""(?i)(\d{1,3}(?:[,\s]\d{3})+(?:\.\d+)?|\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|Tio|Gio|Mio|Kio|Go|Mo|Ko|B)\b""")

    fun parseSize(text: String): Long {
        val m = SIZE.find(text) ?: return 0
        var num = m.groupValues[1].replace(" ", "")
        // "1,234.5" → thousands separator; "1,5" → decimal comma.
        num = if (num.contains('.') && num.contains(',')) num.replace(",", "") else if (Regex("""^\d{1,3}(,\d{3})+$""").matches(num)) num.replace(",", "") else num.replace(',', '.')
        val n = num.toDoubleOrNull() ?: return 0
        val unit = m.groupValues[2].uppercase()
        val bin = unit.length == 3 && unit[1] == 'I' || unit.endsWith("IO")
        val k = if (bin) 1024.0 else 1024.0 // sites mostly mean binary units even when writing "GB"
        val mult = when (unit.first()) { 'T' -> k * k * k * k; 'G' -> k * k * k; 'M' -> k * k; 'K' -> k; else -> 1.0 }
        return (n * mult).toLong()
    }

    fun parseCount(text: String): Int? {
        val t = text.trim().replace(" ", "")
        val m = Regex("""^([\d,.]+)([kK])?$""").find(t) ?: return null
        val raw = m.groupValues[1]
        if (m.groupValues[2].isNotEmpty()) return ((raw.replace(',', '.').toDoubleOrNull() ?: return null) * 1000).toInt()
        return raw.replace(",", "").replace(".", "").toIntOrNull()
    }

    private fun looksLikeDate(s: String) = Regex("""\d{4}-\d{2}-\d{2}|\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}|\b(ago|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)""", RegexOption.IGNORE_CASE).containsMatchIn(s)

    fun magnetName(m: String): String? =
        Regex("[?&]dn=([^&]+)").find(m)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }?.replace('+', ' ')?.trim()

    fun magnetSize(m: String): Long = Regex("[?&]xl=(\\d+)").find(m)?.groupValues?.get(1)?.toLongOrNull() ?: 0

    fun btih(m: String): String? = Regex("btih:([0-9a-zA-Z]+)", RegexOption.IGNORE_CASE).find(m)?.groupValues?.get(1)?.lowercase()

    private fun fileNameOf(url: String): String? {
        val path = runCatching { URI(url).path }.getOrNull() ?: url.substringBefore('?')
        val last = path.substringAfterLast('/')
        val name = runCatching { URLDecoder.decode(last, "UTF-8") }.getOrDefault(last)
        return name.removeSuffix(".torrent").takeIf { it.length > 3 && !Regex("^\\d+$").matches(it) && it.lowercase() !in setOf("download", "download.php", "dl.php", "get.php") }
    }

    /** Last resort: magnet links anywhere in the page, scripts included. */
    private fun magnetScan(html: String): List<Row> =
        Regex("""magnet:\?xt=urn:btih:[^"'<>\s\\]+(?:\\u0026[^"'<>\s\\]+)*""", RegexOption.IGNORE_CASE).findAll(html).mapNotNull { m ->
            val magnet = decode(m.value).replace("\\u0026", "&").replace("\\/", "/")
            val around = html.substring((m.range.first - 1500).coerceAtLeast(0), (m.range.last + 1500).coerceAtMost(html.length)).replace(Regex("<[^>]+>"), " ")
            Row(magnetName(magnet) ?: return@mapNotNull null, magnet, null, null, magnetSize(magnet).takeIf { it > 0 } ?: parseSize(around), null, null, null, null)
        }.distinctBy { btih(it.magnet!!) }.toList()

    // ======================= Video or not =======================

    private val VIDEO_CAT = Regex("""(?i)\b(movies?|films?|tv|television|shows?|series|episodes?|seasons?|video|videos|anime|documentar(?:y|ies)|cartoons?|animation|kids|hd|uhd|4k|sd|x264|x265|h\.?264|h\.?265|hevc|xvid|divx|bluray|blu-ray|bdrip|brrip|web-?dl|webrip|dvd|dvdrip|dvd-?r|remux|1080p|720p|2160p|480p|mp4|mkv|avi|tv shows|tvshows|miniseries|sitcoms?|concerts?|stand-?up|sports?)\b""")
    private val OTHER_CAT = Regex("""(?i)\b(music|audio|mp3|flac|lossless|aac|ogg|albums?|soundtracks?|ost|discography|audiobooks?|podcasts?|games?|gaming|pc games?|console|ps[2-5]|xbox|switch|nintendo|wii|roms?|apps?|applications?|software|programs?|windows|mac|macos|linux|android|ios|iso|books?|e-?books?|epub|pdf|mobi|comics?|magazines?|manga|images?|pictures?|wallpapers?|photos?|other|misc|plugins?|tutorials?)\b""")

    private val VIDEO_TITLE = Regex("""(?i)(\b(?:2160p|1080[pi]|720p|576p|480p|4k|uhd|x26[45]|h\.?26[45]|hevc|avc|xvid|divx|bluray|blu-ray|bdrip|brrip|bdremux|remux|web-?dl|webrip|web|hdtv|hdrip|dvdrip|dvdscr|hdcam|camrip|telesync|hdr10?|dolby ?vision|dv|10-?bit|amzn|nf|dsnp|hmax|atvp|imax|xxx)\b|\bS\d{1,2}\s?E\d{1,3}\b|\bS\d{1,2}\b.*\b(?:complete|season)|\bseason\s?\d+|\b\d{1,2}x\d{2}\b|\.(?:mkv|mp4|avi|m4v|ts|wmv|mov)\b)""")
    private val OTHER_TITLE = Regex("""(?i)(\b(?:flac|mp3|aac|alac|ogg|opus|320\s?kbps|v0|24-?bit|16-?bit|44\.1|96khz|lossless|discography|album|ep|single|vinyl|audiobook|epub|mobi|azw3|pdf|cbr|cbz|ebook|e-book|isos?|repack by|fitgirl|dodi|elamigos|codex|plaza|skidrow|gog|steam|portable|x64|x86|win(?:dows)?\s?(?:7|10|11|x64)|macos|keygen|crack(?:ed)?|patch|apk|mod apk|pre-?activated|retail|setup|installer|update v?\d)\b|\.(?:exe|msi|dmg|zip|rar|7z|iso|apk|epub|pdf|mobi|mp3|flac|m4a|m4b)$)""")

    /** true = video, false = something else, null = can't tell. */
    fun isVideo(category: String?, title: String): Boolean? {
        if (category != null) {
            val c = category.replace(Regex("[_/>|-]"), " ")
            val v = VIDEO_CAT.containsMatchIn(c)
            val o = OTHER_CAT.containsMatchIn(c)
            // "Movies > HD" yes; "Games > PC" no; "Music Video" yes; "Video Games" no.
            if (Regex("(?i)video ?games?").containsMatchIn(c)) return false
            if (Regex("(?i)music ?videos?|concert").containsMatchIn(c)) return true
            if (v && !o) return true
            if (o && !v) return false
        }
        val tv = VIDEO_TITLE.containsMatchIn(title)
        val to = OTHER_TITLE.containsMatchIn(title)
        if (tv && !to) return true
        if (to && !tv) return false
        return null
    }

    /** Newznab/Torznab category numbers: 2000s movies, 5000s TV (6000s adult is video too). */
    fun isVideoCategoryId(ids: List<Int>): Boolean? {
        if (ids.isEmpty()) return null
        if (ids.any { it in 2000..2999 || it in 5000..5999 || it in 6000..6999 || it in 102000..102999 || it in 105000..105999 }) return true
        return if (ids.any { it in 1000..1999 || it in 3000..4999 || it in 7000..8999 }) false else null
    }
}

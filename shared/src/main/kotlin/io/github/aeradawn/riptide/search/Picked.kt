package io.github.aeradawn.riptide.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * Sites set up by pointing at one result: you search the site in a browser and tap a result's
 * title; Riptide remembers where results sit on the page (the row and the title within it) and
 * reads every result the same way, with its magnet, .torrent, size and seeders.
 */
internal object Picked {
    /** What the picker found: the results page, the CSS selector of result rows, the title within a row. */
    class Spec(val pageUrl: String, val row: String, val title: String, val rows: Int, val sample: String) {
        companion object {
            fun from(json: String): Spec? = runCatching {
                val j = JSONObject(json)
                Spec(j.getString("url"), j.getString("row"), j.getString("title"), j.optInt("rows"), j.optString("sample"))
            }.getOrNull()
        }
    }

    fun pattern(spec: Spec, js: Boolean) = JSONObject().put("row", spec.row).put("title", spec.title).put("js", js).toString()

    suspend fun search(site: SiteSearch.Site, query: String): List<TorrentSearch.Result> = withContext(siteIo) {
        val p = JSONObject(site.detailPattern.ifBlank { "{}" })
        val url = site.url.replace("{query}", URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20"))
        val html = if (p.optBoolean("js")) SiteSearch.rendered(url, site.cookie) else SiteSearch.fetchFull(url, site.cookie).let {
            if (it.code == 404) throw NotFound(404)
            if (it.code >= 400) throw IllegalStateException("answered with code ${it.code}")
            it.text
        }
        val doc = Jsoup.parse(html, url)
        val rows = runCatching { doc.select(p.optString("row")) }.getOrNull().orEmpty()
        SiteSearch.note("Found ${rows.size} result rows the way you picked them on $url")
        val read = rows.mapNotNull { row ->
            val t = runCatching { row.selectFirst(p.optString("title")) }.getOrNull() ?: return@mapNotNull null
            val link = if (t.tagName() == "a") t else t.closest("a") ?: t.selectFirst("a")
            val title = listOf(t.attr("title"), t.text(), link?.attr("title").orEmpty()).filter { it.length >= 3 }.maxByOrNull { it.length }?.trim()
                ?: return@mapNotNull null
            val magnet = row.selectFirst("a[href^=magnet:]")?.attr("href")
            val torrent = row.select("a[href]").firstOrNull { a -> ResultParser.isTorrentHref(a.attr("href")) }?.absUrl("href")?.takeIf { it.isNotBlank() }
            val text = row.text()
            Triple(
                TorrentSearch.Result(
                    title = title, indexer = site.name, size = ResultParser.parseSize(text),
                    seeders = seedersIn(row), leechers = -1, published = null, category = null,
                    downloadUrl = torrent, magnet = magnet, cookie = site.cookie, video = ResultParser.isVideo(null, title),
                ),
                link?.absUrl("href")?.takeIf { it.startsWith("http") }, null,
            )
        }
        val gate = Semaphore(5)
        val detailsUntil = System.currentTimeMillis() + 40_000
        coroutineScope {
            read.mapIndexed { i, (r, details, _) ->
                async {
                    if (r.magnet != null || r.downloadUrl != null) return@async r
                    if (details == null || i >= 25) return@async null
                    gate.withPermit {
                        // Result pages, 5 at a time, for at most 40 s in all: a site behind a
                        // browser check made every one wait for the browser engine (minutes).
                        if (System.currentTimeMillis() > detailsUntil) return@withPermit null
                        waitAtMost(20_000) {
                            runCatching {
                                val d = SiteSearch.fetchFull(details, site.cookie).text
                                val m = Regex("""magnet:\?xt=urn:btih:[^"'<>\s]+""", RegexOption.IGNORE_CASE).find(d)?.value?.let(ResultParser::decode)
                                val dd = Jsoup.parse(d, details)
                                val tor = dd.select("a[href]").firstOrNull { ResultParser.isTorrentHref(it.attr("href")) }?.absUrl("href")
                                if (m == null && tor == null) null else r.copy(magnet = m, downloadUrl = tor)
                            }.getOrNull()
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** Seeders: a cell or element labelled as such, else nothing (shown as unknown). */
    private fun seedersIn(row: org.jsoup.nodes.Element): Int {
        val labelled = row.select("[class*=seed], [title*=seed i], [data-label*=seed i]").firstOrNull { it.text().trim().matches(Regex("[\\d,.]+")) }
        return labelled?.text()?.let { ResultParser.parseCount(it) } ?: -1
    }

    /**
     * Injected into the page while picking: outlines what's under the pointer and, once armed,
     * reports the tapped result's row and title selectors through `window.__riptidePick(json)`.
     */
    val SCRIPT = """
        (function () {
          if (window.__riptideInstalled) return; window.__riptideInstalled = true;
          var armed = false, shown = null, keep = 'outline';
          function esc(c) { return (window.CSS && CSS.escape) ? CSS.escape(c) : c.replace(/[^a-zA-Z0-9_-]/g, '\\${'$'}&'); }
          function cls(el) { return Array.prototype.filter.call(el.classList || [], function (c) { return !/^(active|hover|focus|selected|odd|even|alt|first|last)${'$'}/i.test(c) && !/\d{3,}/.test(c); }).slice(0, 2); }
          function part(el, withClasses) { var s = el.tagName.toLowerCase(); var c = withClasses ? cls(el) : []; if (c.length) s += '.' + c.map(esc).join('.'); return s; }
          function rowOf(el) {
            var n = el;
            while (n && n.parentElement && n.parentElement !== document.body) {
              var p = n.parentElement;
              var same = Array.prototype.filter.call(p.children, function (c) { return c.tagName === n.tagName; });
              if (same.length >= 3) return n;
              n = p;
            }
            return null;
          }
          function chain(row) {
            var parts = [part(row, false)], n = row.parentElement;
            for (var i = 0; i < 4 && n && n !== document.body; i++) {
              if (n.id && !/\d{3,}/.test(n.id)) { parts.unshift('#' + esc(n.id)); break; }
              parts.unshift(part(n, true)); n = n.parentElement;
            }
            return parts.join(' > ');
          }
          function rel(row, el) { var parts = [], n = el; while (n && n !== row) { parts.unshift(part(n, true)); n = n.parentElement; } return parts.join(' > '); }
          function mark(el) { if (shown) shown.style.outline = keep; keep = el ? el.style.outline : ''; shown = el; if (el) el.style.outline = '3px solid #ff5a7a'; }
          document.addEventListener('mouseover', function (e) { if (armed) mark(e.target); }, true);
          document.addEventListener('click', function (e) {
            if (!armed) return;
            e.preventDefault(); e.stopPropagation();
            var el = e.target; var a = el.closest ? el.closest('a') : null; var row = rowOf(a || el);
            if (!row) return;
            if (a && row.contains(a)) el = a;
            var rowSel = chain(row), titleSel = rel(row, el) || part(el, true);
            armed = false; mark(null);
            window.__riptidePick(JSON.stringify({ url: location.href, row: rowSel, title: titleSel,
              rows: document.querySelectorAll(rowSel).length, sample: (el.textContent || '').trim().slice(0, 120) }));
          }, true);
          window.__riptideArm = function () { armed = true; };
        })();
    """.trimIndent()
}

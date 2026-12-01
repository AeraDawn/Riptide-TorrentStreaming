package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Windows: loads pages in a hidden Edge (or Chrome) so sites built by JavaScript, and Cloudflare
 * checks, work like they do in a browser. One hidden browser is kept while it's in use and
 * closed after a minute idle.
 */
object WebRenderer {
    val available: Boolean get() = Cdp.findBrowser() != null

    private var browser: Cdp? = null
    private var lastUse = 0L
    private val lock = Any()

    private fun browser(): Cdp = synchronized(lock) {
        lastUse = System.currentTimeMillis()
        browser?.takeIf { it.alive } ?: Cdp.launch(File(Platform.cacheDir, "web-renderer"), headless = true).also {
            browser = it
            Thread({
                while (true) {
                    Thread.sleep(15_000)
                    synchronized(lock) {
                        if (browser !== it) return@Thread
                        if (System.currentTimeMillis() - lastUse > 60_000) { it.close(); browser = null; return@Thread }
                    }
                }
            }, "web-renderer-idle").apply { isDaemon = true }.start()
        }
    }

    /**
     * Loads [url] with [cookie], waits for scripts and any bot check to finish, and returns
     * the page as it then stands (null if no browser is available or it failed).
     */
    suspend fun render(url: String, cookie: String = "", userAgent: String? = null, timeoutMs: Long = 25_000): Rendered? = withContext(Dispatchers.IO) {
        val b = runCatching { browser() }.onFailure { e -> runCatching { TorrentEngine.note("SEARCH", "Browser engine unavailable: ${e.message}") } }.getOrNull()
            ?: return@withContext null
        val r = load(b, url, cookie, userAgent, timeoutMs)
        if (r == null || !BotCheck.isCheck(r.html) || !System.getProperty("os.name").orEmpty().startsWith("Windows")) return@withContext r
        // Still a bot check: some only pass in a real (visible) browser. Try one kept off-screen.
        runCatching { TorrentEngine.note("SEARCH", "Bot check still showing; trying again in a regular browser window (kept off-screen)") }
        val visible = runCatching { Cdp.launch(File(Platform.cacheDir, "web-renderer-visible"), headless = false, offscreen = true) }.getOrNull() ?: return@withContext r
        try { load(visible, url, cookie, null, timeoutMs + 10_000) ?: r } finally { visible.close() }
    }

    private fun load(b: Cdp, url: String, cookie: String, userAgent: String?, timeoutMs: Long): Rendered? =
        runCatching {
            val (target, session) = b.newTab()
            try {
                b.call("Network.enable", session = session)
                // Headless browsers announce themselves as "HeadlessChrome"; sites (and bot checks)
                // treat that differently, so present as the normal browser.
                val ua = userAgent ?: (b.call("Browser.getVersion").optString("userAgent")).replace("HeadlessChrome", "Chrome")
                b.call("Network.setUserAgentOverride", JSONObject().put("userAgent", ua), session)
                b.setCookies(session, url, cookie)
                b.call("Page.enable", session = session)
                b.call("Page.navigate", JSONObject().put("url", url), session)
                val began = System.currentTimeMillis()
                val deadline = began + timeoutMs
                var html = ""
                var stableSince = 0L
                var lastLen = -1
                var lastHref = ""
                var sawCheck = false
                val hrefs = mutableSetOf<String>()
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(600)
                    val ready = b.eval(session, "document.readyState") as? String
                    val href = (b.eval(session, "location.href") as? String).orEmpty()
                    html = (b.eval(session, "document.documentElement ? document.documentElement.outerHTML : ''") as? String).orEmpty()
                    // Still loading, still checking, or just moved on (check pages redirect back).
                    if (href.isNotEmpty() && href != "about:blank") hrefs += href
                    if (BotCheck.isCheck(html) || hrefs.size > 1 || Regex("(?i)check").containsMatchIn(href)) sawCheck = true
                    if (ready != "complete" || BotCheck.isCheck(html) || href != lastHref) { lastHref = href; stableSince = 0; continue }
                    if (System.currentTimeMillis() - began < 2_500) continue
                    // Done once the page has stopped changing for a moment (scripts filled it in).
                    if (html.length == lastLen) { if (stableSince == 0L) stableSince = System.currentTimeMillis() } else stableSince = 0
                    lastLen = html.length
                    if (stableSince > 0 && System.currentTimeMillis() - stableSince > 1_200) break
                }
                val finalUrl = (b.eval(session, "location.href") as? String) ?: url
                // The browser's own error page (chrome-error://, about:blank…): the site didn't load.
                if (!finalUrl.startsWith("http")) error("the page didn't load ($finalUrl)")
                val fetched = b.drainRequests(session)
                val cookies = b.cookiesFor(finalUrl)
                // Passed a site's own check page (it moved us on, and what's left isn't a check): keep all its cookies.
                Clearance.remember(finalUrl, cookies, ua, everything = sawCheck && !BotCheck.isCheck(html))
                Rendered(html, finalUrl, cookies, ua, fetched)
            } finally {
                runCatching { b.call("Target.closeTarget", JSONObject().put("targetId", target)) }
            }
        }.onFailure { e -> runCatching { TorrentEngine.note("SEARCH", "Browser engine couldn't load $url: ${e.message}") } }.getOrNull()
}

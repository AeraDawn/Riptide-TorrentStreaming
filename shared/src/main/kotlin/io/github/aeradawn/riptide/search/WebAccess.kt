package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.Prefs
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** A page loaded in a real browser engine (see each app's WebRenderer). */
class Rendered(
    val html: String,
    val finalUrl: String,
    val cookies: String,
    val userAgent: String,
    /** What the page fetched while loading (its scripts' API calls show how it searches). */
    val requests: List<String> = emptyList(),
)

/** Cookie strings ("a=1; b=2"), merged: later ones win for the same name. */
internal object Cookies {
    fun parse(s: String): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        s.split(';').map { it.trim() }.filter { '=' in it }.forEach { m[it.substringBefore('=').trim()] = it.substringAfter('=').trim() }
        return m
    }
    fun merge(vararg parts: String?): String {
        val m = LinkedHashMap<String, String>()
        parts.filterNotNull().forEach { m.putAll(parse(it)) }
        return m.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}

/**
 * Cloudflare (and similar) bot checks: once a real browser engine has passed one for a site,
 * its clearance cookie lets ordinary requests through, as long as they send the same browser
 * identity (User-Agent). Kept per site and remembered between runs until it expires.
 */
object Clearance {
    class Pass(val cookies: String, val userAgent: String, val at: Long)

    private const val LIFETIME_MS = 12 * 60 * 60 * 1000L
    private val byHost = ConcurrentHashMap<String, Pass>()
    private val prefs by lazy { runCatching { Prefs("clearance") }.getOrNull() }

    private fun host(url: String) = runCatching { URL(url).host.removePrefix("www.") }.getOrDefault(url)

    fun forUrl(url: String): Pass? {
        val h = host(url)
        val p = byHost[h] ?: prefs?.getString(h, null)?.let { s -> unseal(s) }?.let { s ->
            runCatching { JSONObject(s).let { Pass(it.getString("c"), it.getString("ua"), it.getLong("at")) } }.getOrNull()
        }?.also { byHost[h] = it }
        return p?.takeIf { System.currentTimeMillis() - it.at < LIFETIME_MS }
    }

    /** Keeps the bot-check cookies a browser got for [url], with the identity it used. */
    fun remember(url: String, cookies: String, userAgent: String, everything: Boolean = false) {
        // Normally just the bot-check cookies; [everything] for a site's own "checking your
        // browser" page, whose pass is an ordinary cookie of its choosing.
        val keep = Cookies.parse(cookies).filterKeys { k -> everything || k.startsWith("cf_") || k.startsWith("__cf") || k.startsWith("__ddg") || k == "__cfduid" }
        if (keep.isEmpty() || userAgent.isBlank()) return
        val p = Pass(keep.entries.joinToString("; ") { "${it.key}=${it.value}" }, userAgent, System.currentTimeMillis())
        val h = host(url)
        byHost[h] = p
        // A passed site check can hold all of a site's cookies, a private tracker's login among
        // them: stored sealed with the device's key (kept in memory only if it can't seal).
        val sealed = seal(JSONObject().put("c", p.cookies).put("ua", p.userAgent).put("at", p.at).toString())
        runCatching { if (sealed != null) prefs?.edit()?.putString(h, sealed)?.apply() else prefs?.edit()?.remove(h)?.apply() }
    }

    private const val SEALED = "sealed:"

    private fun seal(json: String): String? =
        io.github.aeradawn.riptide.PlatformSeal.seal(json.toByteArray())?.let { SEALED + io.github.aeradawn.riptide.Backup.B64.encode(it) }

    /** The stored pass as JSON; passes saved unsealed by earlier betas are dropped. */
    private fun unseal(stored: String): String? {
        if (!stored.startsWith(SEALED)) return null
        val bytes = runCatching { io.github.aeradawn.riptide.Backup.B64.decode(stored.removePrefix(SEALED)) }.getOrNull() ?: return null
        return io.github.aeradawn.riptide.PlatformSeal.open(bytes)?.decodeToString()
    }

    fun forget(url: String) {
        val h = host(url)
        byHost.remove(h)
        runCatching { prefs?.edit()?.remove(h)?.apply() }
    }
}

/** Bot-check pages (Cloudflare, DDoS-Guard and friends) as served instead of the real page. */
internal object BotCheck {
    private val markers = Regex(
        // Not a bare "challenge-platform": Cloudflare puts its /cdn-cgi/challenge-platform/scripts/jsd
        // script on ordinary pages too (1337x's own error page was taken for a check).
        "(?i)<title>\\s*(just a moment|attention required|checking your browser|ddos-guard|please wait|one moment|verifying)|cf-chl-|challenge-platform/h/|/cdn-cgi/challenge(?!-platform/scripts)|cf_chl_opt|ddos-guard\\.net/check|check(ing)? (your |the )?browser",
    )
    fun isCheck(html: String): Boolean = markers.containsMatchIn(html.take(60_000)) && !isBlock(html)

    /** A tab title that means a check (or block) page; read from outside so the page can't tell. */
    fun isCheckTitle(title: String): Boolean = titleMarkers.containsMatchIn(title)
    private val titleMarkers = Regex("(?i)^\\s*(just a moment|attention required|checking your browser|ddos-guard|please wait|one moment|verifying)")

    /**
     * Cloudflare's "Sorry, you have been blocked" page (the big red X, error 1005/1006/1020):
     * the site's own firewall turns this connection away. There's no check to pass; only
     * another address or network gets through.
     */
    fun isBlock(html: String): Boolean = blockMarkers.containsMatchIn(html.take(60_000))
    private val blockMarkers = Regex("(?i)sorry, you have been blocked|you are unable to access [^<]{0,80}|cf-error-code\"?>\\s*10(0[0-9]|1[0-9]|20)|error code:?\\s*10(05|06|07|08|09|12|20)\\b")
    fun isCheck(code: Int, body: ByteArray): Boolean =
        (code == 403 || code == 503 || code == 429 || code == 200) && isCheck(body.decodeToString(0, minOf(body.size, 60_000)))
}

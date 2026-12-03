package io.github.aeradawn.riptide.search

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.net.URL
import kotlin.coroutines.resume

/**
 * Android: loads pages in an off-screen WebView so sites built by JavaScript, and Cloudflare
 * checks, work like they do in a browser.
 */
object WebRenderer {
    val available: Boolean get() = runCatching { CookieManager.getInstance(); true }.getOrDefault(false)

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(url: String, cookie: String = "", userAgent: String? = null, timeoutMs: Long = 25_000): Rendered? = withContext(Dispatchers.Main) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val origin = runCatching { URL(url).let { "${it.protocol}://${it.host}" } }.getOrDefault(url)
        Cookies.parse(cookie).forEach { (k, v) -> cm.setCookie(origin, "$k=$v") }
        val wv = WebView(Platform.context)
        try {
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            if (userAgent != null) wv.settings.userAgentString = userAgent
            cm.setAcceptThirdPartyCookies(wv, true)
            // Off-screen, but laid out at a desktop-ish size so pages render their full lists.
            wv.measure(android.view.View.MeasureSpec.makeMeasureSpec(1280, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(2000, android.view.View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, 1280, 2000)
            var finished = false
            val fetched = java.util.concurrent.ConcurrentLinkedQueue<String>()
            val quiet = io.github.aeradawn.riptide.ui.QuietWeb(url).also { it.apply(wv) }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, u: String?) { finished = true }
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?) = quiet.stop(request)
                override fun shouldInterceptRequest(view: WebView?, request: android.webkit.WebResourceRequest?): android.webkit.WebResourceResponse? {
                    quiet.intercept(request)?.let { return it }
                    request?.url?.toString()?.takeIf { u -> !Regex("(?i)\\.(png|jpe?g|gif|webp|svg|css|woff2?|ttf|ico|js|mp4)(\\?|$)").containsMatchIn(u) }?.let(fetched::add)
                    return null
                }
            }
            wv.loadUrl(url)
            suspend fun html(): String = suspendCancellableCoroutine { c ->
                wv.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { v ->
                    c.resume(runCatching { JSONTokener(v).nextValue() as? String }.getOrNull().orEmpty())
                }
            }
            var page = ""
            var sawCheck = false
            val began = System.currentTimeMillis()
            withTimeoutOrNull(timeoutMs) {
                var lastLen = -1
                var stableSince = 0L
                var lastUrl = ""
                val urls = mutableSetOf<String>()
                while (true) {
                    delay(600)
                    if (!finished) continue
                    page = html()
                    val now = wv.url.orEmpty()
                    if (now.isNotEmpty()) urls += now
                    if (BotCheck.isCheck(page) || urls.size > 1 || Regex("(?i)check").containsMatchIn(now)) sawCheck = true
                    // Still checking, or just moved on (check pages redirect back when done).
                    if (BotCheck.isCheck(page) || now != lastUrl) { lastUrl = now; stableSince = 0; continue }
                    if (System.currentTimeMillis() - began < 2_500) continue
                    if (page.length == lastLen) { if (stableSince == 0L) stableSince = System.currentTimeMillis() } else stableSince = 0
                    lastLen = page.length
                    if (stableSince > 0 && System.currentTimeMillis() - stableSince > 1_200) break
                }
            }
            if (page.isEmpty()) page = withTimeoutOrNull(3_000) { runCatching { html() }.getOrNull() }.orEmpty()
            val finalUrl = wv.url ?: url
            // The browser's own error page (chrome-error://, about:blank…): the site didn't load.
            if (!finalUrl.startsWith("http")) error("the page didn't load ($finalUrl)")
            val cookies = cm.getCookie(finalUrl).orEmpty()
            val ua = wv.settings.userAgentString
            // Passed a site's own check page (it moved us on, and what's left isn't a check): keep all its cookies.
                Clearance.remember(finalUrl, cookies, ua, everything = sawCheck && !BotCheck.isCheck(page))
            Rendered(page, finalUrl, cookies, ua, fetched.toList().distinct())
        } catch (e: Exception) {
            TorrentEngine.note("SEARCH", "Browser engine couldn't load $url: ${e.message}")
            null
        } finally {
            wv.stopLoading()
            wv.destroy()
        }
    }
}

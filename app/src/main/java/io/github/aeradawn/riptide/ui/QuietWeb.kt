package io.github.aeradawn.riptide.ui

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Keeps the in-app browser on the site it was opened for: torrent sites are full of pop-ups,
 * pop-unders and scripts that redirect to ad pages. New windows are refused, navigation that
 * isn't the site itself is stopped (an address the site redirects to is let through, and then
 * counts as the site), app links (intent:, market:) are never followed, and requests to the
 * common pop-up ad networks are answered with nothing.
 */
internal class QuietWeb(start: String, private val onBlocked: (String) -> Unit = {}) {
    private val sites = java.util.Collections.synchronizedSet(HashSet<String>()).apply { site(start)?.let(::add) }

    /** Set up [wv]: no new windows, and no scripts opening them by themselves. */
    fun apply(wv: WebView) {
        wv.settings.javaScriptCanOpenWindowsAutomatically = false
        wv.settings.setSupportMultipleWindows(true)
        wv.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                onBlocked("a pop-up window")
                return false
            }
        }
    }

    /** For WebViewClient.shouldOverrideUrlLoading: true stops the navigation. */
    fun stop(request: WebResourceRequest?): Boolean {
        val r = request ?: return false
        val url = r.url?.toString() ?: return true
        if (!url.startsWith("http://") && !url.startsWith("https://")) { onBlocked(url.substringBefore(':') + ": link"); return true }
        if (!r.isForMainFrame) return false
        val s = site(url) ?: return true
        if (s in sites || s in ALWAYS) return false
        // The site's own server sending us on (a mirror, a login page): that's the site too.
        if (r.isRedirect) { sites += s; return false }
        onBlocked(s)
        return true
    }

    /** For WebViewClient.shouldInterceptRequest: an empty answer for ad networks. */
    fun intercept(request: WebResourceRequest?): WebResourceResponse? {
        val host = request?.url?.host?.lowercase() ?: return null
        if (ADS.none { host == it || host.endsWith(".$it") }) return null
        return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
    }

    /** A WebViewClient doing both, for views that need nothing else. */
    fun client() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = stop(request)
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?) = intercept(request)
    }

    companion object {
        /** example.co.uk, sub.example.org → the part a site owns. */
        fun site(url: String): String? {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
            val parts = host.split('.')
            if (parts.size <= 2) return host
            val twoLevel = parts[parts.size - 2].length <= 3 && parts.last().length == 2 // co.uk, com.au
            return parts.takeLast(if (twoLevel) 3 else 2).joinToString(".")
        }

        // Cloudflare's checks and the like.
        private val ALWAYS = setOf("cloudflare.com", "hcaptcha.com", "recaptcha.net", "google.com")

        private val ADS = listOf(
            "popads.net", "popcash.net", "propellerads.com", "onclickads.net", "onclkds.com", "adsterra.com",
            "exoclick.com", "juicyads.com", "hilltopads.net", "clickadu.com", "adcash.com", "a-ads.com",
            "trafficjunky.net", "mgid.com", "revcontent.com", "popmyads.com", "admaven.com", "ad-maven.com",
            "richpush.co", "pushame.com", "monetag.com", "galaksion.com", "clickaine.com", "adskeeper.com",
            "doubleclick.net", "googlesyndication.com", "adnxs.com", "taboola.com", "outbrain.com",
        )
    }
}

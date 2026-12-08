package io.github.aeradawn.riptide.search

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Drives the PC's own Edge or Chrome through its DevTools protocol, so Riptide can load pages
 * that need JavaScript or a bot check, and read the cookies of a site the user logs in to.
 * Each instance runs with its own profile folder, never the user's normal browser profile.
 */
internal class Cdp private constructor(private val process: Process, private val ws: WebSocket, private val listener: Listener) {

    companion object {
        /** Edge (always on Windows 10/11), then Chrome, then Chromium on Linux (for tests). */
        fun findBrowser(): File? {
            val env = { k: String -> System.getenv(k).orEmpty() }
            val candidates = listOf(
                "${env("ProgramFiles(x86)")}\\Microsoft\\Edge\\Application\\msedge.exe",
                "${env("ProgramFiles")}\\Microsoft\\Edge\\Application\\msedge.exe",
                "${env("ProgramFiles")}\\Google\\Chrome\\Application\\chrome.exe",
                "${env("ProgramFiles(x86)")}\\Google\\Chrome\\Application\\chrome.exe",
                "${env("LOCALAPPDATA")}\\Google\\Chrome\\Application\\chrome.exe",
                "/usr/bin/google-chrome", "/usr/bin/google-chrome-stable", "/usr/bin/chromium", "/usr/bin/chromium-browser",
                "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            )
            return candidates.map(::File).firstOrNull { it.isFile && it.canExecute() }
        }

        /** Starts a browser with [profile] and connects to it. [startUrl] opens in its first tab. */
        fun launch(profile: File, headless: Boolean, startUrl: String = "about:blank", offscreen: Boolean = false): Cdp {
            val exe = findBrowser() ?: throw IllegalStateException("Edge or Chrome isn't installed")
            profile.mkdirs()
            val portFile = File(profile, "DevToolsActivePort").apply { delete() }
            val args = mutableListOf(
                exe.absolutePath, "--remote-debugging-port=0", "--user-data-dir=${profile.absolutePath}",
                "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-features=Translate,msEdgeSidebarV2",
                "--disable-background-networking", "--password-store=basic",
            )
            if (headless) args += listOf("--headless=new", "--disable-gpu", "--window-size=1366,2000", "--mute-audio")
            // A real window kept out of sight: some bot checks only pass in a visible browser.
            if (offscreen) args += listOf("--window-position=-32000,-32000", "--window-size=1366,1000", "--mute-audio")
            if (System.getProperty("os.name").orEmpty().lowercase().contains("linux")) args += listOf("--no-sandbox")
            args += startUrl
            val process = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            val deadline = System.currentTimeMillis() + 20_000
            var lines: List<String> = emptyList()
            while (System.currentTimeMillis() < deadline) {
                if (portFile.isFile) lines = runCatching { portFile.readLines() }.getOrDefault(emptyList())
                if (lines.size >= 2) break
                if (!process.isAlive) throw IllegalStateException("The browser closed straight away")
                Thread.sleep(150)
            }
            if (lines.size < 2) { process.destroy(); throw IllegalStateException("The browser didn't start its debugging connection") }
            val listener = Listener()
            val ws = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI("ws://127.0.0.1:${lines[0].trim()}${lines[1].trim()}"), listener).get(10, TimeUnit.SECONDS)
            return Cdp(process, ws, listener)
        }
    }

    internal class Listener : WebSocket.Listener {
        val pending = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
        val events = java.util.concurrent.LinkedBlockingQueue<JSONObject>()
        private val buf = StringBuilder()
        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buf.append(data)
            if (last) {
                val msg = runCatching { JSONObject(buf.toString()) }.getOrNull()
                buf.setLength(0)
                if (msg != null) {
                    val id = msg.optInt("id", -1)
                    if (id >= 0) pending.remove(id)?.let { f ->
                        if (msg.has("error")) f.completeExceptionally(IllegalStateException(msg.getJSONObject("error").optString("message")))
                        else f.complete(msg.optJSONObject("result") ?: JSONObject())
                    } else {
                        events.offer(msg)
                        while (events.size > 5_000) events.poll()
                    }
                }
            }
            webSocket.request(1)
            return null
        }
        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            pending.values.forEach { it.completeExceptionally(IllegalStateException("browser connection closed")) }
            return null
        }
    }

    private val ids = AtomicInteger(1)
    private val sendLock = Any()
    val alive: Boolean get() = process.isAlive && !ws.isOutputClosed

    /** Sends a DevTools command (to a page when [session] is given) and waits for its answer. */
    fun call(method: String, params: JSONObject = JSONObject(), session: String? = null, timeoutMs: Long = 20_000): JSONObject {
        val id = ids.getAndIncrement()
        val f = CompletableFuture<JSONObject>()
        listener.pending[id] = f
        val msg = JSONObject().put("id", id).put("method", method).put("params", params)
        if (session != null) msg.put("sessionId", session)
        synchronized(sendLock) { ws.sendText(msg.toString(), true).get(10, TimeUnit.SECONDS) }
        return try { f.get(timeoutMs, TimeUnit.MILLISECONDS) } finally { listener.pending.remove(id) }
    }

    /** A new tab, attached for commands; returns (targetId, sessionId). */
    fun newTab(): Pair<String, String> {
        val target = call("Target.createTarget", JSONObject().put("url", "about:blank")).getString("targetId")
        val session = call("Target.attachToTarget", JSONObject().put("targetId", target).put("flatten", true)).getString("sessionId")
        return target to session
    }

    /**
     * Closes every tab but the first: pop-ups and pop-unders a site opened. Returns how many.
     */
    fun closeExtraTabs(): Int {
        val targets = call("Target.getTargets").optJSONArray("targetInfos") ?: JSONArray()
        val pages = (0 until targets.length()).map { targets.getJSONObject(it) }.filter { it.optString("type") == "page" }
        pages.drop(1).forEach { runCatching { call("Target.closeTarget", JSONObject().put("targetId", it.getString("targetId"))) } }
        return (pages.size - 1).coerceAtLeast(0)
    }

    /** The first page tab already open (the visible login window). */
    fun firstTab(): Pair<String, String>? {
        val targets = call("Target.getTargets").optJSONArray("targetInfos") ?: JSONArray()
        val page = (0 until targets.length()).map { targets.getJSONObject(it) }.firstOrNull { it.optString("type") == "page" } ?: return null
        val id = page.getString("targetId")
        val session = call("Target.attachToTarget", JSONObject().put("targetId", id).put("flatten", true)).getString("sessionId")
        return id to session
    }

    /**
     * Open tabs as (targetId, url, title), read from the browser side without attaching to them:
     * bot checks (Cloudflare Turnstile) fail when a debugger is attached to the page.
     */
    fun pages(): List<Triple<String, String, String>> {
        val targets = call("Target.getTargets").optJSONArray("targetInfos") ?: JSONArray()
        return (0 until targets.length()).map { targets.getJSONObject(it) }.filter { it.optString("type") == "page" }
            .map { Triple(it.getString("targetId"), it.optString("url"), it.optString("title")) }
    }

    /** Lets go of a tab attached with [firstTab] / [newTab]. */
    fun detach(session: String) {
        runCatching { call("Target.detachFromTarget", JSONObject().put("sessionId", session), timeoutMs = 3_000) }
    }

    /** Data requests (fetch / XHR / documents) a tab has made since it opened; clears them. */
    fun drainRequests(session: String): List<String> {
        val out = mutableListOf<String>()
        val keep = mutableListOf<JSONObject>()
        while (true) {
            val e = listener.events.poll() ?: break
            if (e.optString("sessionId") == session && e.optString("method") == "Network.requestWillBeSent") {
                val p = e.optJSONObject("params") ?: continue
                if (p.optString("type") in setOf("XHR", "Fetch", "Document")) p.optJSONObject("request")?.optString("url")?.let(out::add)
            } else if (e.optString("sessionId") != session) keep += e
        }
        keep.forEach(listener.events::offer)
        return out.distinct()
    }

    /** The payload of the latest call to a page binding [name] (Runtime.addBinding), if any since last asked. */
    fun takeBinding(name: String): String? {
        var found: String? = null
        val keep = mutableListOf<JSONObject>()
        while (true) {
            val e = listener.events.poll() ?: break
            val p = e.optJSONObject("params")
            if (e.optString("method") == "Runtime.bindingCalled" && p?.optString("name") == name) found = p.optString("payload")
            else keep += e
        }
        keep.takeLast(2_000).forEach(listener.events::offer)
        return found
    }

    fun eval(session: String, expression: String): Any? =
        call("Runtime.evaluate", JSONObject().put("expression", expression).put("returnByValue", true), session)
            .optJSONObject("result")?.opt("value")

    /** All cookies the browser holds for [url]'s site, as a Cookie header value. */
    fun cookiesFor(url: String): String {
        val host = runCatching { URI(url).host.removePrefix("www.") }.getOrDefault("")
        val all = call("Storage.getCookies").optJSONArray("cookies") ?: JSONArray()
        return (0 until all.length()).map { all.getJSONObject(it) }
            .filter { c -> val d = c.optString("domain").trimStart('.'); host == d || host.endsWith(".$d") || d.endsWith(".$host") || d == "www.$host" }
            .joinToString("; ") { "${it.getString("name")}=${it.getString("value")}" }
    }

    /** Sets cookies ("a=1; b=2") for [url] before loading it. */
    fun setCookies(session: String, url: String, cookie: String) {
        val list = JSONArray()
        Cookies.parse(cookie).forEach { (k, v) -> list.put(JSONObject().put("name", k).put("value", v).put("url", url)) }
        if (list.length() > 0) call("Network.setCookies", JSONObject().put("cookies", list), session)
    }

    fun close() {
        runCatching { call("Browser.close", timeoutMs = 3_000) }
        runCatching { ws.abort() }
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroy()
    }
}

package io.github.aeradawn.riptide

import java.io.File
import java.io.Writer
import java.util.concurrent.Executors

/**
 * With "Verbose log" on, every diagnostics line is also written to a file, so a long session
 * can be shared in full. verbose.log has everything; the same lines are also split by subject
 * so one can be read without wading through the rest:
 *  - app.log: what the app did (streaming, player, casting, conversion, self-test, heartbeats)
 *  - peers.log: peer connections, piece and block traffic
 *  - torrent.log: everything else libtorrent reports (trackers, DHT, torrent state)
 */
object VerboseLog {
    private const val MAX_BYTES = 50L * 1024 * 1024
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "verbose-log").apply { isDaemon = true } }
    @Volatile var dir: File? = null
    private var out: Writer? = null
    private val parts = HashMap<String, Writer>()
    private var lastPart = "app"
    private var written = 0L
    private var started = false

    val file: File? get() = dir?.let { File(it, "verbose.log") }
    val PARTS = listOf("app", "peers", "torrent")
    fun partFile(name: String): File? = dir?.let { File(it, "$name.log") }

    private val alertNames: Set<String> by lazy {
        runCatching { org.libtorrent4j.alerts.AlertType.values().map { it.name }.toSet() }.getOrDefault(emptySet())
    }

    /** Which split file a line goes to, from its tag ("12:00:00.000 TAG: ..."). */
    private fun partOf(line: String): String {
        val tag = line.substringAfter(' ', "").substringBefore(':', "")
        if (tag.isEmpty() || tag.contains(' ')) return lastPart // a continuation line (stack trace)
        if (tag !in alertNames) return "app"
        return if (tag.startsWith("PEER_") || tag.startsWith("BLOCK_") || tag.startsWith("INCOMING_") ||
            tag in setOf("PIECE_FINISHED", "UNWANTED_BLOCK", "HASH_FAILED", "LSD_PEER", "INVALID_REQUEST", "REQUEST_DROPPED")) "peers" else "torrent"
    }

    fun write(line: String) {
        val d = dir ?: return
        writer.execute {
            runCatching {
                if (out == null) {
                    // A fresh log each time the app starts (and each time it reaches the size
                    // limit). On start, the last session's log is kept as previous.log, so a
                    // crash followed by a relaunch doesn't erase the log of the crash.
                    d.mkdirs()
                    if (!started) {
                        started = true
                        File(d, "verbose.log").takeIf { it.length() > 0 }?.let { prev ->
                            File(d, "previous.log").delete(); prev.renameTo(File(d, "previous.log"))
                        }
                    }
                    File(d, "verbose.1.log").delete()
                    written = 0
                    out = java.io.FileOutputStream(File(d, "verbose.log"), false).bufferedWriter()
                    parts.values.forEach { runCatching { it.close() } }; parts.clear()
                    PARTS.forEach { parts[it] = java.io.FileOutputStream(File(d, "$it.log"), false).bufferedWriter() }
                }
                out!!.write(line); out!!.write("\n")
                lastPart = partOf(line)
                parts[lastPart]?.let { it.write(line); it.write("\n") }
                written += line.length + 1
                if (written > MAX_BYTES) {
                    // At 50 MB, start the files over.
                    out!!.close(); out = null
                    parts.values.forEach { runCatching { it.close() } }; parts.clear()
                }
            }
        }
    }

    /** The whole current log file, after writing out anything still buffered. */
    fun readAll(): String? = runCatching {
        flushNow()
        file?.takeIf { it.exists() }?.readText()
    }.getOrNull()

    /** One of the split files (app, peers, torrent), after writing out anything buffered. */
    fun readPart(name: String): String? = runCatching {
        flushNow()
        partFile(name)?.takeIf { it.exists() }?.readText()
    }.getOrNull()

    private fun flushNow() {
        writer.submit { runCatching { out?.flush() }; parts.values.forEach { runCatching { it.flush() } } }
            .get(10, java.util.concurrent.TimeUnit.SECONDS)
    }

    /** Push buffered lines to disk (called every few seconds while verbose). */
    fun flush() { writer.execute { runCatching { out?.flush() }; parts.values.forEach { runCatching { it.flush() } } } }

    /** Wait until all queued log writes and buffers have reached disk before exporting. */
    fun flushAndWait() { flushNow() }

    /** Stack of a thread, for reports of a stuck UI thread. */
    fun stackOf(t: Thread, max: Int = 40): String =
        t.stackTrace.take(max).joinToString("\n    at ", prefix = "    at ")

    /**
     * Notes in the log when the UI thread stops responding for more than 3 s, with what it
     * was doing (always on: a frozen window is the hardest thing to report otherwise).
     */
    fun watchUiThread(post: (Runnable) -> Unit, uiThread: () -> Thread?) {
        Thread({
            val pong = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            var reported = false
            while (true) {
                post(Runnable { pong.set(System.currentTimeMillis()) })
                runCatching { Thread.sleep(1000) }
                val late = System.currentTimeMillis() - pong.get()
                if (late > 3000 && !reported) {
                    reported = true
                    val t = uiThread()
                    TorrentEngine.note("FREEZE", "UI thread not responding for ${late / 1000}s, it's at:\n" + (t?.let { stackOf(it) } ?: "(unknown)"))
                } else if (late < 1500 && reported) {
                    reported = false
                    TorrentEngine.note("FREEZE", "UI thread responding again")
                }
            }
        }, "ui-watchdog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}


/**
 * Explicit public-paste export shared by the beta self-test and the regular Diagnostics screen.
 * All uploaded text is filtered here; callers must not bypass this path for public uploads.
 */
object PublicLogUploader {
    data class Result(val url: String?, val partUrls: Map<String, String>, val errors: List<String>)

    private val secretValue = Regex(
        """(?i)\b(passkey|pid|authkey|torrent_pass|apikey|api_key|rsskey|rss_key|token|access_token|auth|secret|sig|signature|cookie|password|authorization|key)=([^&\s"'<>]+)"""
    )
    private val bearer = Regex("""(?i)(\bBearer\s+)[A-Za-z0-9._~+/=-]+""")
    private val url = Regex("""(?i)\b(?:https?|udp|wss?)://[^\s"'<>]+""")
    // Not a version number ("libtorrent 2.1.0.0").
    private val ipv4 = Regex("""(?<![\w.])(?<!libtorrent )\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}(?![\w.])""")
    private val ipv6 = Regex("""\[(?:[0-9a-fA-F]{1,4}:){2,}[0-9a-fA-F:]*]""")
    private val longHex = Regex("""(?i)\b[0-9a-f]{24,}\b""")
    private val hashLabel = Regex("""(?i)\b(?:torrent|infohash|hash)(?:\s+|=|:)\s*[0-9a-f]{6,40}\b""")
    private val magnet = Regex("""(?i)\bmagnet:\?[^\s"'<>]+""")
    private val torrentHash = Regex("""(?i)(Torrent\s+)[0-9a-f]{6,}(:)""")
    private val trackerHosts = Regex("""trackers=\[[^]]*]""")
    private val trackerMessage = Regex("""Last tracker message:.*""")
    private val trackerLogLine = Regex("""^(\S+\s+TRACKER_[A-Z_]+:).*""")

    fun upload(title: String, report: (Map<String, String>) -> String, parts: Map<String, String?>): Result {
        val errors = mutableListOf<String>()
        val links = linkedMapOf<String, String>()
        parts.forEach { (name, content) ->
            if (!content.isNullOrBlank()) paste("$name.log", content, errors)?.let { links[name] = it }
        }
        val main = paste(title, report(links), errors, links.values)
        return Result(main, links, errors)
    }

    private fun sanitize(text: String, trustedUrls: Collection<String> = emptyList()): String {
        val placeholders = trustedUrls.mapIndexed { index, value -> value to "RIPTIDE_TRUSTED_LINK_$index" }.toMap()
        var safeText = text
        placeholders.forEach { (value, token) -> safeText = safeText.replace(value, token) }
        return safeText.lineSequence().joinToString("\n") { raw ->
        var line = trackerHosts.replace(raw, "trackers=[redacted]")
        line = trackerMessage.replace(line, "Last tracker message: [redacted]")
        line = torrentHash.replace(line, "$1[hash]$2")
        line = trackerLogLine.replace(line, "$1 [tracker details redacted]")
        line = magnet.replace(line, "[magnet link redacted]")
        line = hashLabel.replace(line, "torrent [hash redacted]")
        line = secretValue.replace(line, "$1=[redacted]")
        line = bearer.replace(line, "$1[redacted]")
        line = url.replace(line, "[URL redacted]")
        line = ipv4.replace(line, "[IPv4 redacted]")
        line = ipv6.replace(line, "[IPv6 redacted]")
        longHex.replace(line, "[hex redacted]")
    }.let { sanitized -> placeholders.entries.fold(sanitized) { result, (value, token) -> result.replace(token, value) } }
    }

    private fun paste(name: String, raw: String, errors: MutableList<String>, trustedUrls: Collection<String> = emptyList()): String? {
        val safe = sanitize(raw, trustedUrls)
        val full = if (name == "self-test" || name == "diagnostics") safe
            else "Riptide ${io.github.aeradawn.riptide.ui.AppVersion.name} — $name\n\n$safe"
        val sites: List<Pair<String, (String) -> String>> = listOf(
            "pastes.dev" to { t ->
                val key = org.json.JSONObject(post("https://api.pastes.dev/post", gzip(t), "text/plain; charset=utf-8", true)).getString("key")
                "https://api.pastes.dev/$key"
            },
            "paste.rs" to { t -> post("https://paste.rs/", t.toByteArray(), "text/plain; charset=utf-8").trim() },
            "dpaste.com" to { t ->
                val form = "content=" + java.net.URLEncoder.encode(t, "UTF-8") + "&syntax=text&expiry_days=30"
                post("https://dpaste.com/api/v2/", form.toByteArray(), "application/x-www-form-urlencoded").trim()
            },
        )
        for ((site, send) in sites) for (size in listOf(Int.MAX_VALUE, 8_000_000, 900_000, 400_000)) {
            if (size != Int.MAX_VALUE && full.length <= size) continue
            val t = if (full.length <= size) full else full.take(20_000) + "\n…(log trimmed to fit)…\n" + full.takeLast(size - 20_100)
            val r = runCatching { send(t) }
            val result = r.getOrNull()?.takeIf { it.startsWith("http") }
            if (result != null) return result
            errors += "$name to $site (${minOf(size, full.length) / 1000} KB): ${r.exceptionOrNull()?.message ?: r.getOrNull()?.take(80)}"
        }
        return null
    }

    private fun gzip(text: String): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bytes).use { it.write(text.toByteArray()) }
        return bytes.toByteArray()
    }

    private fun post(url: String, body: ByteArray, type: String, gzip: Boolean = false): String {
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 20_000
        connection.readTimeout = 120_000
        connection.setRequestProperty("Content-Type", type)
        if (gzip) connection.setRequestProperty("Content-Encoding", "gzip")
        connection.setFixedLengthStreamingMode(body.size)
        connection.setRequestProperty("User-Agent", "Riptide-diagnostics")
        try {
            connection.outputStream.use { it.write(body) }
            if (connection.responseCode !in 200..299) {
                error("HTTP ${connection.responseCode} ${runCatching { connection.errorStream?.bufferedReader()?.readText()?.take(120) }.getOrNull().orEmpty()}")
            }
            return connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }
}

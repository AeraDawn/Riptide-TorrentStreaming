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
 * D7: also one file per playback (play-N.log: app lines + that torrent's state lines while a stream
 * is open, ending with a one-line summary) and one per torrent (torrent-<hash8>.log: every line
 * naming it, peers included). The last few of each are kept.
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
                        // The last run's playback and torrent files go: this run numbers its own.
                        d.listFiles()?.filter { it.name.startsWith("play-") || it.name.startsWith("torrent-") }?.forEach { it.delete() }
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
                runCatching { sectionsWrite(d, line, lastPart) }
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
        writer.submit { flushAll() }.get(10, java.util.concurrent.TimeUnit.SECONDS)
    }

    private fun flushAll() {
        runCatching { out?.flush() }; parts.values.forEach { runCatching { it.flush() } }
        runCatching { playback?.w?.flush() }; torrentParts.values.forEach { runCatching { it.w.flush() } }
    }

    /** Push buffered lines to disk (called every few seconds while verbose). */
    fun flush() { writer.execute { flushAll() } }

    // ---- D7: a file per playback and per torrent (all state below is touched on the writer thread only) ----

    private const val KEEP_PLAYBACKS = 5
    private const val KEEP_TORRENTS = 6
    private const val SECTION_MAX = 20L * 1024 * 1024
    private val hexWord = Regex("""\b[0-9a-f]{6,8}\b""")

    /** A file of this run besides verbose.log and the three parts: name (no ".log") and what it holds. */
    data class Section(val name: String, val label: String)

    /** Torrents the log has seen: first 6 hex chars → (8-char hash, name). Written from any thread. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private class TorrentPart(val hash8: String, val file: File, var w: Writer, var bytes: Long = 0)
    private val torrentParts = LinkedHashMap<String, TorrentPart>() // oldest first
    private var lastTorrent: String? = null
    private var playback: Playback? = null
    private var playCount = 0
    private val endedPlaybacks = ArrayDeque<Pair<Section, String>>() // section, summary

    /** Name the torrent in its file and let lines with its short hash find it (heartbeat, stream open). */
    fun knowTorrent(hash: String, name: String) {
        if (hash.length < 8 || !TorrentEngine.verbose) return
        val h = hash.lowercase()
        // The heartbeat's status has no name (libtorrent fills it only when asked): keep a known one.
        if (name.isBlank() || name == "?") { known.putIfAbsent(h.take(6), h.take(8) to "?"); return }
        known[h.take(6)] = h.take(8) to name
    }

    /** A stream was opened (TorrentStream): a new play-N.log until [playbackEnd] or the next start. */
    fun playbackStart(hash: String, title: String) {
        val d = dir ?: return
        if (!TorrentEngine.verbose) return
        knowTorrent(hash, title)
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        writer.execute {
            runCatching {
                playback?.let { endPlayback(d, it) }
                val n = ++playCount
                val f = File(d, "play-$n.log")
                d.mkdirs()
                val w = java.io.FileOutputStream(f, false).bufferedWriter()
                w.write("Playback $n · $title (${hash.take(8)}) · opened $stamp\n\n")
                playback = Playback(n, hash.lowercase().take(8), title, stamp, f, w)
                File(d, "play-${n - KEEP_PLAYBACKS}.log").delete()
                while (endedPlaybacks.size >= KEEP_PLAYBACKS) endedPlaybacks.removeFirst()
            }
        }
    }

    /** The stream was released: the playback's summary goes into its file and the main log. */
    fun playbackEnd() {
        val d = dir ?: return
        writer.execute { runCatching { playback?.let { endPlayback(d, it) } } }
    }

    /** This run's playback and torrent files, oldest first, and a summary line per playback. */
    fun sections(): List<Pair<Section, String?>> = runCatching {
        writer.submit(java.util.concurrent.Callable<List<Pair<Section, String?>>> {
            flushAll()
            endedPlaybacks.toList() +
                listOfNotNull(playback?.let { it.section() to it.summary() + " (still open)" }) +
                torrentParts.values.map { Section("torrent-${it.hash8}", "Torrent: ${known[it.hash8.take(6)]?.second ?: "?"} (${it.hash8})") to null }
        }).get(10, java.util.concurrent.TimeUnit.SECONDS)
    }.getOrDefault(emptyList())

    fun readSection(name: String): String? = runCatching { dir?.let { File(it, "$name.log") }?.takeIf { it.exists() }?.readText() }.getOrNull()

    private fun endPlayback(d: File, p: Playback) {
        val sum = p.summary()
        runCatching { p.w.write("\n$sum\n"); p.w.close() }
        val line = "${p.lastStamp} PLAYBACK: $sum"
        runCatching { out?.write(line); out?.write("\n") }
        parts["app"]?.let { runCatching { it.write(line); it.write("\n") } }
        endedPlaybacks.addLast(p.section() to sum)
        while (endedPlaybacks.size > KEEP_PLAYBACKS) endedPlaybacks.removeFirst()
        playback = null
    }

    /** Copies a line into the current playback's file and the file of the torrent it names. */
    private fun sectionsWrite(d: File, line: String, part: String) {
        val continuation = line.substringAfter(' ', "").substringBefore(':', "").let { it.isEmpty() || it.contains(' ') }
        val hash8 = if (continuation) lastTorrent else hexWord.findAll(line).firstNotNullOfOrNull { known[it.value.take(6)]?.first }
        if (!continuation) lastTorrent = hash8
        playback?.let { p ->
            // App lines (but not another torrent's heartbeat) and this torrent's own state lines; block traffic stays out.
            val mine = if (part == "app") hash8 == null || hash8 == p.hash8 else part == "torrent" && hash8 == p.hash8
            if (mine) {
                p.see(line)
                if (p.bytes < SECTION_MAX) { p.w.write(line); p.w.write("\n"); p.bytes += line.length + 1 }
            }
        }
        if (hash8 != null) {
            val t = torrentParts[hash8] ?: run {
                val f = File(d, "torrent-$hash8.log")
                TorrentPart(hash8, f, java.io.FileOutputStream(f, false).bufferedWriter()).also {
                    it.w.write("Torrent: ${known[hash8.take(6)]?.second ?: "?"} ($hash8)\n\n")
                    torrentParts[hash8] = it
                    while (torrentParts.size > KEEP_TORRENTS) {
                        val old = torrentParts.values.firstOrNull { o -> o.hash8 != hash8 && o.hash8 != playback?.hash8 } ?: break
                        runCatching { old.w.close() }; old.file.delete(); torrentParts.remove(old.hash8)
                    }
                }
            }
            if (t.bytes > SECTION_MAX) {
                // Start this torrent's file over rather than grow without end.
                runCatching { t.w.close() }
                t.w = java.io.FileOutputStream(t.file, false).bufferedWriter()
                t.w.write("Torrent: ${known[hash8.take(6)]?.second ?: "?"} ($hash8), started over at 20 MB\n\n")
                t.bytes = 0
            }
            t.w.write(line); t.w.write("\n"); t.bytes += line.length + 1
        }
    }

    /**
     * One playback's numbers, from its PLAYER/STREAM lines: time to play, each jump's wait,
     * stalls (waits after playing started that no jump caused), time played.
     */
    internal class Playback(val n: Int, val hash8: String, val title: String, val opened: String, val file: File, val w: Writer) {
        var bytes = 0L
        var lastStamp = opened
        private var day = 0L
        private var last = -1L
        private var start = -1L
        private var firstPlay = -1L
        private var playingSince = -1L
        private var played = 0L
        private var jumpAt = -1L           // a jump (seek, skip) waiting for the player to be ready again
        private val jumpWaits = mutableListOf<Long>()
        private var stallSince = -1L
        private var stallAt = ""
        private val stalls = mutableListOf<Pair<String, Long>>()
        private var kicks = 0
        private var dropped = 0
        private var skipped = 0
        private var underrunTotal = 0
        private var maxHeat = "none"
        private val HEAT = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
        private var smooth = false

        fun section() = Section("play-$n", "Playback $n · $opened · ${title.take(60)}")

        private fun timeOf(line: String): Long? {
            if (line.length < 12 || line[2] != ':' || line[5] != ':' || line[8] != '.') return null
            val ms = runCatching {
                line.substring(0, 2).toLong() * 3_600_000 + line.substring(3, 5).toLong() * 60_000 +
                    line.substring(6, 8).toLong() * 1000 + line.substring(9, 12).toLong()
            }.getOrNull() ?: return null
            if (last >= 0 && ms + day < last - 43_200_000) day += 86_400_000 // past midnight
            return ms + day
        }

        fun see(line: String) {
            val t = timeOf(line) ?: return
            last = t; lastStamp = line.substring(0, 12)
            if (start < 0) start = t
            val body = line.substring(13)
            if (body.startsWith("STREAM: kick-start: piece ") && " only from " in body && firstPlay >= 0) kicks++
            if (!body.startsWith("PLAYER:")) return
            val b = body.lowercase()
            when {
                // Android: "jump a→b ms reason=1" (1 = seek); intro skips log their own line. Desktop: none yet.
                b.startsWith("player: jump ") && "reason=1" in b || b.startsWith("player: skipped the intro") -> {
                    if (firstPlay >= 0) { jumpAt = t; endStall(t) }
                }
                "state buffering" in b || "state=buffering" in b -> {
                    if (jumpAt >= 0 && t - jumpAt > 30_000) jumpAt = -1 // a jump that never logged "ready"
                    if (firstPlay >= 0 && jumpAt < 0 && stallSince < 0) { stallSince = t; stallAt = line.substring(0, 12) }
                }
                "state ready" in b || "state=playing" in b -> {
                    if (jumpAt >= 0) { jumpWaits += t - jumpAt; jumpAt = -1 }
                    endStall(t)
                }
            }
            // P49 (Android): "smoothness 10s: shown=.. dropped=.. skipped=.. lead=.. underruns=.. heat=.."
            if (b.startsWith("player: smoothness")) {
                smooth = true
                fun num(k: String) = Regex("\\b$k=(-?\\d+)").find(b)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                dropped += num("dropped"); skipped += num("skipped"); underrunTotal += num("underruns")
                val h = Regex("heat=(\\w+)").find(b)?.groupValues?.get(1)
                if (h != null && HEAT.indexOf(h) > HEAT.indexOf(maxHeat)) maxHeat = h
                return
            }
            if ("playing=true" in b && playingSince < 0) { playingSince = t; if (firstPlay < 0) firstPlay = t }
            if ("playing=false" in b && playingSince >= 0) { played += t - playingSince; playingSince = -1 }
        }

        private fun endStall(t: Long) {
            if (stallSince >= 0) { stalls += stallAt to (t - stallSince); stallSince = -1 }
        }

        fun summary(): String {
            fun s(ms: Long) = "%.1f s".format(java.util.Locale.US, ms / 1000.0)
            fun mins(ms: Long) = if (ms >= 60_000) "${ms / 60_000}m${(ms / 1000) % 60}s" else "${ms / 1000}s"
            val playedNow = played + if (playingSince >= 0 && last >= 0) last - playingSince else 0
            val parts = mutableListOf<String>()
            parts += if (firstPlay >= 0) "opened → playing ${s(firstPlay - start)}" else "never played"
            parts += "played ${mins(playedNow)}"
            if (jumpWaits.isNotEmpty()) parts += "${jumpWaits.size} jump(s), ready in ${jumpWaits.joinToString { s(it) }}"
            if (kicks > 0) parts += "$kicks exact kick-start(s) after playing"
            val open = if (stallSince >= 0 && last >= 0) listOf(stallAt to (last - stallSince)) else emptyList()
            val all = stalls + open
            parts += if (all.isEmpty()) "no stalls" else
                "${all.size} stall(s), ${s(all.sumOf { it.second })} total: ${all.joinToString { "${it.first} ${s(it.second)}" }}"
            if (smooth) parts += "frames: $dropped dropped, $skipped skipped · $underrunTotal audio underrun(s) · heat up to $maxHeat"
            return "Playback $n summary (${title.take(60)}): ${parts.joinToString(" · ")}"
        }
    }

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

package io.github.aeradawn.riptide.selftest

import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The self-test's pretend TV: a minimal AirPlay video receiver on this device. The app casts to
 * it with its real casting code; it answers the AirPlay commands (/play, /rate, /scrub, /stop)
 * like a TV, keeps a play clock, and fetches what it's told to play the way a TV would — the
 * file directly (with range requests), or the converted stream's playlist and segments — and
 * checks what it gets.
 */
class PretendTv {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort

    /** Every command received, e.g. "play http://…", "rate 0", "scrub 812.0", "stop". */
    val commands = CopyOnWriteArrayList<String>()
    /** What it found fetching the video, one line per check; a line starting "!" is a problem. */
    val checks = CopyOnWriteArrayList<String>()
    @Volatile var playUrl: String? = null
        private set
    @Volatile private var playing = false
    @Volatile private var basePositionSec = 0.0
    @Volatile private var since = System.currentTimeMillis()
    @Volatile var durationSec = 0.0
    @Volatile private var closed = false
    /** Converted segments it has fetched and checked. */
    @Volatile var segmentsOk = 0
        private set
    @Volatile var firstSegmentUrl: String? = null
        private set

    val positionSec: Double get() = basePositionSec + if (playing) (System.currentTimeMillis() - since) / 1000.0 else 0.0

    init {
        Thread({ while (!closed) runCatching { val s = server.accept(); Thread({ serve(s) }, "pretend-tv-conn").apply { isDaemon = true }.start() } }, "pretend-tv")
            .apply { isDaemon = true }.start()
    }

    /** Forget everything from an earlier cast, before the next test step. */
    fun reset() {
        playUrl = null
        segmentsOk = 0
        firstSegmentUrl = null
        checks.clear()
        commands.clear()
    }

    fun close() {
        closed = true
        runCatching { server.close() }
    }

    private fun setClock(position: Double, play: Boolean) {
        basePositionSec = position
        since = System.currentTimeMillis()
        playing = play
    }

    private fun serve(socket: Socket) = socket.use { s ->
        val input = BufferedInputStream(s.getInputStream())
        val out = s.getOutputStream()
        while (!closed) {
            val request = readLine(input) ?: return
            if (request.isBlank()) continue
            var length = 0
            while (true) {
                val h = readLine(input) ?: return
                if (h.isEmpty()) break
                if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
            }
            val body = ByteArray(length).also { var r = 0; while (r < length) { val n = input.read(it, r, length - r); if (n < 0) break; r += n } }.toString(Charsets.UTF_8)
            val (method, target) = request.split(' ').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
            val path = target.substringBefore('?')
            val query = target.substringAfter('?', "")
            var reply = ""
            when {
                method == "POST" && path == "/play" -> {
                    val params = body.lines().mapNotNull { l -> l.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
                    val url = params["Content-Location"].orEmpty()
                    val start = params["Start-Position"]?.toDoubleOrNull() ?: 0.0
                    commands += "play $url @${"%.3f".format(java.util.Locale.US, start)}"
                    playUrl = url
                    segmentsOk = 0
                    firstSegmentUrl = null
                    val startSec = if (durationSec > 0) start * durationSec else 0.0
                    setClock(startSec, true)
                    Thread({ watch(url, start) }, "pretend-tv-fetch").apply { isDaemon = true }.start()
                }
                method == "POST" && path == "/rate" -> {
                    val v = query.substringAfter("value=").toDoubleOrNull() ?: 1.0
                    commands += "rate ${v.toInt()}"
                    setClock(positionSec, v > 0)
                }
                method == "POST" && path == "/scrub" -> {
                    val v = query.substringAfter("position=").toDoubleOrNull() ?: 0.0
                    commands += "scrub ${"%.1f".format(java.util.Locale.US, v)}"
                    setClock(v, playing)
                }
                method == "GET" && path == "/scrub" ->
                    reply = "duration: ${"%.6f".format(java.util.Locale.US, durationSec)}\nposition: ${"%.6f".format(java.util.Locale.US, positionSec)}\n"
                method == "POST" && path == "/stop" -> { commands += "stop"; setClock(positionSec, false); playUrl = null }
                else -> commands += "$method $path"
            }
            val bytes = reply.toByteArray()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/parameters\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray())
            out.write(bytes)
            out.flush()
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    // ---------- Fetching what it's told to play, like a TV ----------

    private fun watch(url: String, startFraction: Double) {
        runCatching {
            if (url.substringBefore('?').endsWith(".m3u8")) watchHls(url) else watchFile(url, startFraction)
        }.onFailure { checks += "! fetching $url failed: ${it.message}" }
    }

    private fun open(url: String, range: String? = null): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "AppleCoreMedia/1.0 (Riptide self-test TV)")
            range?.let { setRequestProperty("Range", it) }
        }

    private fun watchFile(url: String, startFraction: Double) {
        // A TV probes the start, then reads from where it's asked to begin.
        val head = open(url, "bytes=0-65535")
        val total = head.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1
        val type = head.contentType.orEmpty()
        val n = head.inputStream.use { it.readBytes().size }
        checks += (if (head.responseCode == 206 && n == 65536) "" else "! ") + "start of file: ${head.responseCode}, $n bytes, $type, size ${total / 1_048_576} MB"
        if (total > 0) {
            val at = (total * startFraction.coerceIn(0.0, 0.95)).toLong()
            val mid = open(url, "bytes=$at-${at + 1_048_575}")
            val m = mid.inputStream.use { it.readBytes().size }
            checks += (if (mid.responseCode == 206 && m == 1_048_576) "" else "! ") + "from ${(startFraction * 100).toInt()}%: ${mid.responseCode}, ${m / 1024} KB"
        }
    }

    private fun watchHls(url: String) {
        // A live playlist: read it, then the segments, re-reading it as a TV does.
        val seen = mutableSetOf<String>()
        val deadline = System.currentTimeMillis() + 60_000
        while (playUrl == url && seen.size < 3 && System.currentTimeMillis() < deadline) {
            val c = open(url)
            val text = c.inputStream.bufferedReader().readText()
            if (!text.startsWith("#EXTM3U")) { checks += "! playlist isn't HLS (${c.contentType})"; return }
            if (seen.isEmpty()) checks += "playlist: ${c.contentType}, target duration ${Regex("#EXT-X-TARGETDURATION:(\\d+)").find(text)?.groupValues?.get(1) ?: "?"}s"
            val segs = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
            for (seg in segs) {
                if (seg in seen || seen.size >= 3) continue
                val segUrl = URL(URL(url), seg).toString()
                val bytes = open(segUrl).inputStream.use { it.readBytes() }
                seen += seg
                val problem = checkTs(bytes)
                checks += (if (problem == null) "" else "! ") + "segment $seg: ${bytes.size / 1024} KB" + (problem?.let { ", $it" } ?: ", valid MPEG-TS with H.264 video and AAC audio")
                if (problem == null) { segmentsOk++; if (firstSegmentUrl == null) firstSegmentUrl = segUrl }
            }
            Thread.sleep(1_000)
        }
    }

    /** null if [b] is an MPEG-TS segment with H.264 video and AAC audio; otherwise what's wrong. */
    private fun checkTs(b: ByteArray): String? {
        if (b.size < 188 * 10) return "too small"
        if (b.size % 188 != 0) return "not whole 188-byte packets"
        for (i in b.indices step 188) if (b[i] != 0x47.toByte()) return "lost packet sync at byte $i"
        var pmtPid = -1
        val streams = mutableSetOf<Int>()
        for (i in b.indices step 188) {
            val pid = ((b[i + 1].toInt() and 0x1F) shl 8) or (b[i + 2].toInt() and 0xFF)
            val start = b[i + 1].toInt() and 0x40 != 0
            if (!start) continue
            val hasAdapt = b[i + 3].toInt() and 0x20 != 0
            var p = i + 4 + if (hasAdapt) 1 + (b[i + 4].toInt() and 0xFF) else 0
            if (p >= i + 188) continue
            if (pid == 0 || pid == pmtPid) p += 1 + (b[p].toInt() and 0xFF) // pointer field
            if (pid == 0 && pmtPid < 0 && p + 12 < i + 188) {
                pmtPid = ((b[p + 10].toInt() and 0x1F) shl 8) or (b[p + 11].toInt() and 0xFF)
            } else if (pid == pmtPid && p + 12 < i + 188) {
                val sectionLen = ((b[p + 1].toInt() and 0x0F) shl 8) or (b[p + 2].toInt() and 0xFF)
                val infoLen = ((b[p + 10].toInt() and 0x0F) shl 8) or (b[p + 11].toInt() and 0xFF)
                var q = p + 12 + infoLen
                val end = minOf(p + 3 + sectionLen - 4, i + 188)
                while (q + 5 <= end) {
                    streams += b[q].toInt() and 0xFF
                    val esInfo = ((b[q + 3].toInt() and 0x0F) shl 8) or (b[q + 4].toInt() and 0xFF)
                    q += 5 + esInfo
                }
            }
        }
        if (pmtPid < 0) return "no programme table"
        if (0x1B !in streams) return "no H.264 video stream (types ${streams.joinToString { "0x%02X".format(it) }})"
        if (0x0F !in streams) return "no AAC audio stream (types ${streams.joinToString { "0x%02X".format(it) }})"
        return null
    }
}

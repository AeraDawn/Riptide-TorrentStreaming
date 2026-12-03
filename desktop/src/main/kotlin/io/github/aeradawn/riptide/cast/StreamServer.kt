package io.github.aeradawn.riptide.cast

import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.TorrentStream
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Tiny HTTP server that serves the video while it is still downloading: to the built-in
 * player (VLC, over 127.0.0.1) and to TVs (Chromecast / AirPlay). Byte ranges let both seek.
 */
object StreamServer {
    @Volatile private var server: ServerSocket? = null
    @Volatile var stream: TorrentStream? = null

    /** Folder of the live HLS conversion currently being served, under /hls/<id>/. */
    @Volatile private var hlsDir: java.io.File? = null
    @Volatile private var hlsId: String? = null

    fun serveHls(id: String, dir: java.io.File): String? {
        val ip = lanAddress() ?: return null
        hlsDir = dir
        hlsId = id
        return "http://$ip:${start()}/hls/$id/index.m3u8"
    }

    fun stopHls() {
        hlsDir = null
        hlsId = null
    }
    private val pool = Executors.newCachedThreadPool()
    /**
     * Counts requests from readers on this PC, one counter per reader ("lane"): the built-in
     * player, and the TV converter (?lane=convert). See [handle].
     */
    private val localGenerations = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()

    fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0)
        server = s
        Thread({
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute {
                    runCatching { handle(client) }.onFailure { TorrentEngine.debug("HTTP", "request failed: $it") }
                    runCatching { client.close() }
                }
            }
        }, "stream-server").apply { isDaemon = true }.start()
        return s.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun enc(name: String) = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** URL a TV should load, or null when this PC isn't on a local network. */
    fun urlFor(s: TorrentStream): String? {
        stream = s
        val ip = lanAddress() ?: return null
        val port = start()
        return "http://$ip:$port/v/${s.infoHash}/${s.fileIndex}/${enc(s.fileName)}"
    }

    /**
     * URL for a reader on this PC. The built-in player and the TV converter use different
     * [lane]s, so a new request from one never cuts off the other.
     */
    fun localUrlFor(s: TorrentStream, lane: String = "player"): String {
        stream = s
        return "http://127.0.0.1:${start()}/v/${s.infoHash}/${s.fileIndex}/${enc(s.fileName)}" + if (lane != "player") "?lane=$lane" else ""
    }

    fun mimeFor(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts" -> "video/mp2t"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }

    /** This PC's address on the home network (the interface that carries the default route). */
    /** Self-test only: its pretend TV runs on this PC, so serve on loopback (works offline). */
    @Volatile var loopbackForTest = false

    fun lanAddress(): String? {
        if (loopbackForTest) return "127.0.0.1"
        runCatching {
            java.net.DatagramSocket().use { s ->
                s.connect(java.net.InetAddress.getByName("192.168.1.1"), 9) // no packet is sent
                val a = s.localAddress
                if (a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress
            }
        }
        return NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }

    private const val CORS = "Access-Control-Allow-Origin: *\r\n" +
        "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
        "Access-Control-Allow-Headers: *\r\n" +
        "Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges"

    private fun serveHlsFile(out: java.io.OutputStream, method: String, parts: List<String>, range: String?) {
        val dir = hlsDir
        val name = parts.getOrNull(2).orEmpty()
        val allowed = name == "index.m3u8" ||
            (name.startsWith("seg") && name.endsWith(".ts") && name.drop(3).dropLast(3).let { it.isNotEmpty() && it.all(Char::isDigit) })
        val file = if (dir != null && parts.getOrNull(1) == hlsId && allowed) java.io.File(dir, name) else null
        if (file == null || !file.exists()) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        var bytes = file.readBytes()
        if (name.endsWith(".m3u8")) bytes = asEventPlaylist(String(bytes)).toByteArray()
        val type = if (name.endsWith(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp2t"
        var start = 0
        var end = bytes.size - 1
        val ranged = range?.startsWith("bytes=") == true && bytes.isNotEmpty()
        if (ranged) {
            val spec = range!!.removePrefix("bytes=").substringBefore(',')
            spec.substringBefore('-').toIntOrNull()?.let { start = it.coerceIn(0, bytes.size - 1) }
            spec.substringAfter('-', "").toIntOrNull()?.let { end = it.coerceIn(start, bytes.size - 1) }
        }
        val length = end - start + 1
        out.write(
            ((if (ranged) "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${bytes.size}\r\n" else "HTTP/1.1 200 OK\r\n") +
                "Content-Type: $type\r\nContent-Length: $length\r\nAccept-Ranges: bytes\r\n" +
                "Cache-Control: no-cache\r\n$CORS\r\nConnection: close\r\n\r\n").toByteArray()
        )
        if (!method.equals("HEAD", true)) out.write(bytes, start, length)
        out.flush()
    }

    /**
     * VLC writes a plain live playlist; TVs would jump to its live edge (minutes ahead, since
     * conversion runs faster than playback). Marking it EVENT and starting at 0 plays from the start.
     */
    private fun asEventPlaylist(text: String): String {
        val lines = text.lines().filter { !it.startsWith("#EXT-X-PLAYLIST-TYPE") && !it.startsWith("#EXT-X-START") }.toMutableList()
        val at = lines.indexOfFirst { it.startsWith("#EXTM3U") }.let { if (it < 0) { lines.add(0, "#EXTM3U"); 0 } else it }
        lines.add(at + 1, "#EXT-X-PLAYLIST-TYPE:EVENT")
        lines.add(at + 2, "#EXT-X-START:TIME-OFFSET=0,PRECISE=YES")
        return lines.joinToString("\n")
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 60_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val requestLine = readLine(input) ?: return
        val (method, path) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        var range: String? = null
        val headers = mutableListOf<String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            headers += line
            if (line.startsWith("range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val who = "${socket.inetAddress.hostAddress}:${socket.port}"
        TorrentEngine.debug("HTTP") { "$who → $method ${path.take(120)} | ${headers.joinToString(" | ").take(600)}" }

        // TV web players (Chromecast receivers) send CORS preflights before fetching.
        if (method.equals("OPTIONS", true)) {
            out.write(("HTTP/1.1 204 No Content\r\n$CORS\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
            return
        }
        val parts = path.removePrefix("/").substringBefore('?').split('/')
        if (parts.firstOrNull() == "hls") {
            serveHlsFile(out, method, parts, range)
            return
        }
        val s = stream
        if (s == null || parts.size < 3 || parts[0] != "v" || parts[1] != s.infoHash || parts[2] != s.fileIndex.toString()) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }

        val total = s.length
        var start = 0L
        var end = total - 1
        val ranged = range?.startsWith("bytes=") == true
        if (ranged) {
            val spec = range!!.removePrefix("bytes=").substringBefore(',')
            val a = spec.substringBefore('-')
            val b = spec.substringAfter('-', "")
            if (a.isEmpty()) {
                start = (total - (b.toLongOrNull() ?: 0)).coerceAtLeast(0)
            } else {
                start = a.toLongOrNull() ?: 0
                b.toLongOrNull()?.let { end = min(it, total - 1) }
            }
            if (start >= total || end < start) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
        }
        val length = end - start + 1
        val header = buildString {
            append(if (ranged) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${mimeFor(s.fileName)}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $length\r\n")
            if (ranged) append("Content-Range: bytes $start-$end/$total\r\n")
            append("$CORS\r\n")
            append("transferMode.dlna.org: Streaming\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray())
        TorrentEngine.debug("HTTP") { "$who ← ${header.lineSequence().first()} bytes $start-$end/$total" }
        if (method.equals("HEAD", ignoreCase = true)) return

        // A reader on this PC (the player, or the TV converter) reads through one connection at a time and opens
        // a new one to seek, without our side noticing the old one closed. Supersede the older
        // request so its thread stops waiting for pieces at the old position (and stops pulling
        // the download window back there).
        val local = socket.inetAddress.isLoopbackAddress
        val lane = path.substringAfter("lane=", "player").substringBefore('&')
        val counter = localGenerations.getOrPut(lane) { java.util.concurrent.atomic.AtomicLong() }
        val generation = if (local) counter.incrementAndGet() else 0L
        fun superseded() = local && counter.get() != generation

        s.seekTo(start)
        val began = System.currentTimeMillis()
        var ending = "done"
        val buf = ByteArray(64 * 1024)
        var pos = start
        var raf: RandomAccessFile? = null
        try {
            while (pos <= end) {
                val want = min(buf.size.toLong(), end - pos + 1).toInt()
                if (superseded()) { ending = "superseded by a newer request"; break }
                val available = s.awaitData(pos, want) { socket.isClosed || stream !== s || superseded() }
                val f = raf ?: RandomAccessFile(s.file, "r").also { raf = it }
                f.seek(pos)
                val n = f.read(buf, 0, available)
                if (n <= 0) { ending = "read returned $n at $pos"; break }
                out.write(buf, 0, n)
                pos += n
            }
            out.flush()
        } catch (e: Exception) {
            ending = e.javaClass.simpleName + ": " + e.message
            throw e
        } finally {
            runCatching { raf?.close() }
            TorrentEngine.debug("HTTP") { "$who closed after ${pos - start}B in ${System.currentTimeMillis() - began}ms ($ending)" }
        }
    }
}

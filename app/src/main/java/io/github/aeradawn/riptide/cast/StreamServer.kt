package io.github.aeradawn.riptide.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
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
 * Tiny HTTP server that lets a TV (Chromecast / AirPlay) fetch the video from this phone
 * while it is still downloading. Supports byte ranges so the TV can seek.
 */
object StreamServer {
    @Volatile private var server: ServerSocket? = null
    @Volatile var stream: TorrentStream? = null

    /** Folder of the live HLS conversion currently being served, under /hls/<id>/. */
    @Volatile private var hlsDir: java.io.File? = null
    @Volatile private var hlsId: String? = null

    fun serveHls(context: Context, id: String, dir: java.io.File): String? {
        val ip = lanAddress(context) ?: return null
        hlsDir = dir
        hlsId = id
        return "http://$ip:${start()}/hls/$id/index.m3u8"
    }

    fun stopHls() {
        hlsDir = null
        hlsId = null
    }
    private val pool = Executors.newCachedThreadPool()

    fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0)
        server = s
        Thread({
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { handle(client) }; runCatching { client.close() } }
            }
        }, "stream-server").apply { isDaemon = true }.start()
        return s.localPort
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    /** URL the TV should load, or null when the phone isn't on Wi-Fi/Ethernet. */
    fun urlFor(context: Context, s: TorrentStream): String? {
        stream = s
        val ip = lanAddress(context) ?: return null
        val port = start()
        return "http://$ip:$port/v/${s.infoHash}/${s.fileIndex}/${Uri.encode(s.fileName)}"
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

    /**
     * Self-test only: its pretend TV runs on this phone, so the video is served on the loopback
     * address and the test works without Wi-Fi. Never set for a real TV.
     */
    @Volatile var loopbackForTest = false

    private fun lanAddress(context: Context): String? {
        if (loopbackForTest) return "127.0.0.1"
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(net)
        val local = caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        if (!local) return null
        cm.getLinkProperties(net)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.let { return it.hostAddress }
        return NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }

    private const val CORS = "Access-Control-Allow-Origin: *\r\n" +
        "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
        "Access-Control-Allow-Headers: *\r\n" +
        "Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges"

    /**
     * Whether the TV hung up. socket.isClosed only notices our own close, so a request waiting
     * for a piece after the TV seeked elsewhere would keep waiting (and keep that piece urgent).
     * Checked at most once a second, by a 1 ms read: -1 means the other end closed.
     */
    private val goneChecks = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Socket, Long>())
    private fun remoteGone(socket: Socket, input: java.io.InputStream): Boolean {
        val now = System.currentTimeMillis()
        if (now - (goneChecks[socket] ?: 0L) < 1000) return false
        goneChecks[socket] = now
        val old = socket.soTimeout
        return try {
            socket.soTimeout = 1
            input.read() == -1
        } catch (_: java.net.SocketTimeoutException) {
            false
        } catch (_: Exception) {
            true
        } finally {
            runCatching { socket.soTimeout = old }
        }
    }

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
        val bytes = file.readBytes()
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
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            if (line.startsWith("range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }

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
        if (method.equals("HEAD", ignoreCase = true)) return

        s.seekTo(start)
        val buf = ByteArray(64 * 1024)
        var pos = start
        var raf: RandomAccessFile? = null
        try {
            while (pos <= end) {
                val want = min(buf.size.toLong(), end - pos + 1).toInt()
                val available = s.awaitData(pos, want) { socket.isClosed || stream !== s || remoteGone(socket, input) }
                val f = raf ?: RandomAccessFile(s.file, "r").also { raf = it }
                f.seek(pos)
                val n = f.read(buf, 0, available)
                if (n <= 0) break
                out.write(buf, 0, n)
                pos += n
            }
            out.flush()
        } finally {
            runCatching { raf?.close() }
        }
    }
}

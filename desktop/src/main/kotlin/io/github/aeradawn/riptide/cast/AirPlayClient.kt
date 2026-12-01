package io.github.aeradawn.riptide.cast

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID

/**
 * Controls an AirPlay video receiver (Apple TV, AirPlay TVs) with the AirPlay video HTTP
 * commands: /play, /rate, /scrub, /stop. The connection is kept open for the whole session,
 * as receivers stop playback when it closes.
 */
class AirPlayClient(private val host: String, private val port: Int) {
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private val sessionId = UUID.randomUUID().toString().uppercase(Locale.US)

    class Response(val code: Int, val body: String)

    @Synchronized
    private fun request(method: String, path: String, body: String? = null, contentType: String? = null): Response {
        val s = socket?.takeIf { it.isConnected && !it.isClosed } ?: Socket().also {
            it.connect(InetSocketAddress(host, port), 6000)
            it.soTimeout = 15_000
            it.keepAlive = true
            socket = it
            input = BufferedInputStream(it.getInputStream())
        }
        val bytes = body?.toByteArray() ?: ByteArray(0)
        val head = buildString {
            append("$method $path HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            append("User-Agent: MediaControl/1.0\r\n")
            append("X-Apple-Session-ID: $sessionId\r\n")
            if (contentType != null) append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n\r\n")
        }
        val out = s.getOutputStream()
        out.write(head.toByteArray())
        out.write(bytes)
        out.flush()

        val inp = input!!
        val status = readLine(inp) ?: throw IOException("AirPlay device closed the connection")
        val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        var length = 0
        while (true) {
            val line = readLine(inp) ?: break
            if (line.isEmpty()) break
            if (line.startsWith("content-length:", true)) length = line.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = inp.read(data, read, length - read)
            if (n < 0) break
            read += n
        }
        return Response(code, String(data, 0, read))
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

    /** [startFraction]: 0..1 of the video's length. */
    fun play(url: String, startFraction: Double) {
        val r = request(
            "POST", "/play",
            "Content-Location: $url\nStart-Position: ${"%.6f".format(Locale.US, startFraction)}\n",
            "text/parameters",
        )
        when (r.code) {
            200 -> Unit
            401, 403, 470 -> throw IOException(
                "The AirPlay device refused the connection. On an Apple TV, open Settings → AirPlay and HomeKit, " +
                    "set \"Allow Access\" to \"Everyone on the same network\" and turn off \"Require Password\"."
            )
            else -> throw IOException("The AirPlay device couldn't start playback (code ${r.code}).")
        }
    }

    fun setPlaying(playing: Boolean) { request("POST", "/rate?value=${if (playing) "1.000000" else "0.000000"}") }

    fun seek(seconds: Double) { request("POST", "/scrub?position=${"%.6f".format(Locale.US, seconds)}") }

    /** (positionSec, durationSec), or null if unknown. */
    fun status(): Pair<Double, Double>? {
        val r = request("GET", "/scrub")
        if (r.code != 200) return null
        val map = r.body.lines().mapNotNull { l -> l.split(':').takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val pos = map["position"]?.toDoubleOrNull() ?: return null
        val dur = map["duration"]?.toDoubleOrNull() ?: 0.0
        return pos to dur
    }

    fun stop() {
        runCatching { request("POST", "/stop") }
        runCatching { socket?.close() }
        socket = null
    }
}

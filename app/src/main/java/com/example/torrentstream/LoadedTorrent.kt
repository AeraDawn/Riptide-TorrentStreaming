package com.example.torrentstream

import org.libtorrent4j.TorrentInfo
import java.net.URLDecoder

/**
 * A parsed torrent plus its original .torrent bytes (saved for seeding after restarts)
 * and its announce URLs (read directly from the bencoded data).
 */
class LoadedTorrent(val info: TorrentInfo, val bytes: ByteArray, val trackers: List<String>) {
    companion object {
        fun from(bytes: ByteArray, extraTrackers: List<String> = emptyList()) = LoadedTorrent(
            info = TorrentInfo.bdecode(bytes),
            bytes = bytes,
            trackers = (Bencode.announceUrls(bytes) + extraTrackers).distinct(),
        )

        /** `tr=` parameters of a magnet link. */
        fun magnetTrackers(magnet: String): List<String> =
            magnet.substringAfter('?', "").split('&')
                .filter { it.startsWith("tr=") }
                .mapNotNull { runCatching { URLDecoder.decode(it.removePrefix("tr="), "UTF-8") }.getOrNull() }
    }
}

/** Just enough of a bencode reader to pull `announce` / `announce-list` out of a .torrent. */
object Bencode {
    fun announceUrls(data: ByteArray): List<String> = runCatching {
        val root = Parser(data).parse() as? Map<*, *> ?: return@runCatching emptyList()
        val out = linkedSetOf<String>()
        (root["announce"] as? ByteArray)?.let { out += String(it, Charsets.UTF_8) }
        (root["announce-list"] as? List<*>)?.forEach { tier ->
            (tier as? List<*>)?.forEach { url -> (url as? ByteArray)?.let { out += String(it, Charsets.UTF_8) } }
        }
        out.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private class Parser(private val d: ByteArray) {
        private var i = 0

        fun parse(): Any? = when (val c = d[i].toInt().toChar()) {
            'i' -> {
                i++
                val end = indexOf('e')
                val v = String(d, i, end - i, Charsets.US_ASCII).toLong()
                i = end + 1
                v
            }
            'l' -> {
                i++
                val list = mutableListOf<Any?>()
                while (d[i] != 'e'.code.toByte()) list += parse()
                i++
                list
            }
            'd' -> {
                i++
                val map = mutableMapOf<String, Any?>()
                while (d[i] != 'e'.code.toByte()) {
                    val key = String(parse() as ByteArray, Charsets.UTF_8)
                    map[key] = parse()
                }
                i++
                map
            }
            in '0'..'9' -> {
                val colon = indexOf(':')
                val len = String(d, i, colon - i, Charsets.US_ASCII).toInt()
                i = colon + 1
                val s = d.copyOfRange(i, i + len)
                i += len
                s
            }
            else -> error("Invalid bencode at $i: '$c'")
        }

        private fun indexOf(ch: Char): Int {
            var j = i
            while (d[j] != ch.code.toByte()) j++
            return j
        }
    }
}

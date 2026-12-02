package io.github.aeradawn.riptide

import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TorrentAlert
import java.util.concurrent.ConcurrentHashMap

/**
 * Verbose-log summary of block traffic. libtorrent sends an alert for every 16 KB block
 * requested and received (100k+ lines in a few minutes of streaming); instead each piece keeps
 * a tally of which peers were asked for its blocks and which delivered, written as one line
 * when the piece finishes, and shown on "still waiting for piece" lines for a slow piece.
 * Uploads and incoming requests are counted and written with each heartbeat.
 */
internal object PieceTrace {
    private class Piece(val started: Long) {
        val asked = HashMap<String, Int>()
        val got = HashMap<String, Int>()
        var timeouts = 0
    }

    private val CHATTY = setOf("DHT_LOG", "DHT_PKT", "TORRENT_LOG", "PICKER_LOG", "PEER_LOG", "PORTMAP_LOG", "LOG",
        "DHT_OUTGOING_GET_PEERS", "DHT_GET_PEERS", "DHT_REPLY", "DHT_ANNOUNCE", "DHT_STATS")
    private val pieces = ConcurrentHashMap<String, Piece>()
    private val counts = ConcurrentHashMap<AlertType, Int>()
    private val pieceRe = Regex("""piece: (\d+)""")
    private val peerRe = Regex("""peer (\S+)""")

    private fun hashOf(alert: Alert<*>): String? =
        runCatching { (alert as? TorrentAlert<*>)?.handle()?.infoHash()?.toHex() }.getOrNull()

    /** True when the alert was absorbed into a tally (nothing to log for it on its own). */
    fun take(alert: Alert<*>, type: AlertType): Boolean {
        when (type) {
            AlertType.BLOCK_DOWNLOADING, AlertType.BLOCK_FINISHED, AlertType.BLOCK_TIMEOUT -> Unit
            AlertType.BLOCK_UPLOADED, AlertType.INCOMING_REQUEST, AlertType.UNWANTED_BLOCK -> {
                counts.merge(type, 1, Int::plus); return true
            }
            else -> {
                // libtorrent's own debug logs: thousands of lines a second when verbose logging
                // is switched on (the self-test log was 4 MB of them in 3 s, pushing out the
                // test itself). Only counted.
                if (type.name in CHATTY) { counts.merge(type, 1, Int::plus); return true }
                return false
            }
        }
        val msg = runCatching { alert.message() }.getOrNull() ?: return true
        val piece = pieceRe.find(msg)?.groupValues?.get(1) ?: return type != AlertType.BLOCK_TIMEOUT
        val peer = peerRe.find(msg)?.groupValues?.get(1) ?: "?"
        val hash = hashOf(alert) ?: return true
        val p = pieces.getOrPut("$hash:$piece") { Piece(System.currentTimeMillis()) }
        synchronized(p) {
            when (type) {
                AlertType.BLOCK_DOWNLOADING -> p.asked.merge(peer, 1, Int::plus)
                AlertType.BLOCK_FINISHED -> p.got.merge(peer, 1, Int::plus)
                else -> p.timeouts++
            }
        }
        // A timed-out block is worth its own line: it's what holds a stream up.
        return type != AlertType.BLOCK_TIMEOUT
    }

    /** The PIECE_FINISHED line with the piece's tally, or null for any other alert. */
    fun finishedLine(alert: Alert<*>, type: AlertType): String? {
        if (type != AlertType.PIECE_FINISHED) return null
        val msg = runCatching { alert.message() }.getOrDefault("")
        val piece = pieceRe.find(msg)?.groupValues?.get(1) ?: return null
        val hash = hashOf(alert) ?: return null
        val p = pieces.remove("$hash:$piece") ?: return msg
        return "$msg in ${System.currentTimeMillis() - p.started}ms; ${tally(p)}"
    }

    /** What's known about a piece still downloading, for "still waiting" lines. */
    fun describe(hash: String, piece: Int): String? {
        val p = pieces["$hash:$piece"] ?: return "no blocks requested yet"
        return "first request ${System.currentTimeMillis() - p.started}ms ago; ${tally(p)}"
    }

    private fun tally(p: Piece): String = synchronized(p) {
        val got = p.got.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key}×${it.value}" }
        val waiting = p.asked.filterKeys { it !in p.got }.entries.joinToString(", ") { "${it.key}×${it.value}" }
        "blocks from ${got.ifEmpty { "nobody yet" }}" +
            (if (waiting.isNotEmpty()) "; asked but sent nothing: $waiting" else "") +
            (if (p.timeouts > 0) "; ${p.timeouts} timed out" else "")
    }

    /** Counts since the last call, and drops pieces that were abandoned long ago. */
    fun sweep(): String? {
        val old = System.currentTimeMillis() - 120_000
        pieces.entries.removeIf { it.value.started < old }
        if (counts.isEmpty()) return null
        val parts = listOf(
            AlertType.INCOMING_REQUEST to "requests from peers",
            AlertType.BLOCK_UPLOADED to "blocks uploaded",
            AlertType.UNWANTED_BLOCK to "unwanted blocks received",
        ).mapNotNull { (t, label) -> counts.remove(t)?.let { "$it $label" } } +
            counts.keys.filter { it.name in CHATTY }.mapNotNull { t -> counts.remove(t)?.let { "$it ${t.name}" } }
        return parts.joinToString(", ").ifEmpty { null }?.let { "last 5s: $it" }
    }
}

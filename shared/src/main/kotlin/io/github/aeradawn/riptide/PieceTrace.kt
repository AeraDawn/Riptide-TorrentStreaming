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
        /** When each peer was first asked for a block of this piece. */
        val firstAsked = HashMap<String, Long>()
        /** Blocks received: index → when. */
        val blocks = HashMap<Int, Long>()
        var timeouts = 0
        @Volatile var touched = started
    }

    private val CHATTY = setOf("DHT_LOG", "DHT_PKT", "TORRENT_LOG", "PICKER_LOG", "PEER_LOG", "PORTMAP_LOG", "LOG",
        "DHT_OUTGOING_GET_PEERS", "DHT_GET_PEERS", "DHT_REPLY", "DHT_ANNOUNCE", "DHT_STATS")
    private val pieces = ConcurrentHashMap<String, Piece>()
    private val counts = ConcurrentHashMap<AlertType, Int>()

    /** Blocks are read early only this long after arriving (libtorrent writes them a moment later). */
    // block_finished_alert is posted once the block has been written (libtorrent 2.1's source),
    // so a received block can be read at once.
    private const val WRITE_MARGIN_MS = 0L

    private fun hashOf(alert: Alert<*>): String? =
        runCatching { (alert as? TorrentAlert<*>)?.handle()?.infoHash()?.toHex() }.getOrNull()

    /** True when the alert was absorbed into a tally (nothing to log for it on its own). */
    fun take(alert: Alert<*>, type: AlertType): Boolean {
        when (type) {
            AlertType.BLOCK_DOWNLOADING, AlertType.BLOCK_FINISHED, AlertType.BLOCK_TIMEOUT, AlertType.REQUEST_DROPPED -> Unit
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
        // Read the alert's fields directly: formatting each block's message and searching it
        // was the costliest part of ~600 alerts a second at 5 MB/s.
        val (piece, block) = when (alert) {
            is org.libtorrent4j.alerts.BlockFinishedAlert -> alert.pieceIndex() to alert.blockIndex()
            is org.libtorrent4j.alerts.BlockDownloadingAlert -> alert.pieceIndex() to alert.blockIndex()
            is org.libtorrent4j.alerts.BlockTimeoutAlert -> alert.pieceIndex() to alert.blockIndex()
            is org.libtorrent4j.alerts.RequestDroppedAlert -> alert.getPieceIndex() to alert.getBlockIndex()
            else -> return type != AlertType.BLOCK_TIMEOUT
        }
        val peer = runCatching { (alert as org.libtorrent4j.alerts.PeerAlert<*>).endpoint().toString().removePrefix("tcp://") }.getOrDefault("?")
        val hash = hashOf(alert) ?: return true
        IndexTrace.see(hash, piece, block, type, peer) // P59
        val p = pieces.getOrPut("$hash:$piece") { Piece(System.currentTimeMillis()) }
        synchronized(p) {
            p.touched = System.currentTimeMillis()
            when (type) {
                // Withdrawn (choked, or the request was cancelled): not the peer sitting on it.
                AlertType.REQUEST_DROPPED -> p.asked.computeIfPresent(peer) { _, n -> (n - 1).takeIf { it > 0 } }.also { if (it == null) p.firstAsked.remove(peer) }
                AlertType.BLOCK_DOWNLOADING -> { p.asked.merge(peer, 1, Int::plus); p.firstAsked.putIfAbsent(peer, System.currentTimeMillis()) }
                AlertType.BLOCK_FINISHED -> {
                    p.got.merge(peer, 1, Int::plus)
                    p.blocks[block] = System.currentTimeMillis()
                }
                else -> p.timeouts++
            }
        }
        // A timed-out block is worth its own line: it's what holds a stream up.
        return type != AlertType.BLOCK_TIMEOUT
    }

    /** The PIECE_FINISHED line with the piece's tally, or null for any other alert. */
    fun finishedLine(alert: Alert<*>, type: AlertType): String? {
        if (type != AlertType.PIECE_FINISHED) return null
        val piece = runCatching { (alert as org.libtorrent4j.alerts.PieceFinishedAlert).pieceIndex() }.getOrNull() ?: return null
        val hash = hashOf(alert) ?: return null
        // Without verbose logging only the tally is dropped; the text is never needed.
        if (!TorrentEngine.verbose) { pieces.remove("$hash:$piece"); return null }
        val msg = runCatching { alert.message() }.getOrDefault("")
        val p = pieces.remove("$hash:$piece") ?: return msg
        return "$msg in ${System.currentTimeMillis() - p.started}ms; ${tally(p)}"
    }

    /**
     * How many blocks of [piece] in a row, from [from], have arrived and had time to be written:
     * what the reader can use before the whole piece is in and checked.
     */
    fun readyBlocks(hash: String, piece: Int, from: Int): Int {
        val p = pieces["$hash:$piece"] ?: return 0
        val before = System.currentTimeMillis() - WRITE_MARGIN_MS
        synchronized(p) {
            var i = from
            while ((p.blocks[i] ?: Long.MAX_VALUE) <= before) i++
            return i - from
        }
    }

    /**
     * Peers that were asked for blocks of [piece] over [quietMs] ago and haven't sent any of
     * them: they hold the piece up (the rest of it can't be asked of anyone else meanwhile).
     */
    fun stalledPeers(hash: String, piece: Int, quietMs: Long, minAsked: Int): List<Pair<String, Int>> {
        val p = pieces["$hash:$piece"] ?: return emptyList()
        val before = System.currentTimeMillis() - quietMs
        synchronized(p) {
            return p.asked.filter { (peer, n) -> n >= minAsked && peer !in p.got && (p.firstAsked[peer] ?: Long.MAX_VALUE) <= before }.map { it.key to it.value }
        }
    }

    /** A piece that failed its check: the blocks read early from it were wrong; forget them. */
    fun failed(hash: String, piece: Int) { pieces["$hash:$piece"]?.let { synchronized(it) { it.blocks.clear() } } }

    /**
     * Forget everything about [hash]'s pieces: its downloaded data was deleted (or the torrent
     * is being added afresh). A half-downloaded piece's record otherwise outlived its data for
     * up to 2 minutes, and early reads served the deleted blocks' places on disk (zeros) as
     * if they were there: a self-test "starting cold" right after playing the same episode
     * fed the player garbage instead of the file's header.
     */
    fun forget(hash: String) { pieces.keys.removeIf { it.startsWith("$hash:") } }

    /** Forget every torrent's pieces (all downloads deleted). */
    fun forgetAll() = pieces.clear()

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
    fun prune() {
        // Pieces nothing has happened to for 2 minutes (one still being waited on keeps its record).
        val old = System.currentTimeMillis() - 120_000
        pieces.entries.removeIf { it.value.touched < old }
    }

    fun sweep(): String? {
        prune()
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

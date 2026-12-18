package io.github.aeradawn.riptide

import org.libtorrent4j.alerts.AlertType
import java.util.concurrent.ConcurrentHashMap

/**
 * P59 (owner 12-18): a block-by-block trace of the bytes the player needs right after a jump: the
 * header, the index, a seek or a resume. GoT 4K took 11.6 s for a 17-block MKV index with 31 peers
 * sending 4 MB/s, and the log couldn't say why. Lines go into the playback's own log (STREAM tag, no
 * other torrent named): one when it starts, one every 5 s while it runs, a summary when all is in.
 * Verbose logging only.
 */
internal object IndexTrace {
    /** How far from the read spot is traced (an index runs to the file's end; 4 MB at most). */
    private const val SPAN = 2L * 1024 * 1024
    private const val INDEX_SPAN = 4L * 1024 * 1024
    private const val BLOCK = 16 * 1024

    private class Block {
        var askedAt = 0L
        var firstPeer = ""
        val peers = LinkedHashSet<String>()
        var doneAt = 0L
        var donePeer = ""
        var timeouts = 0
        var drops = 0
    }

    private class Trace(
        val stream: TorrentStream,
        val label: String,
        val hash: String,
        val first: Long, // global block numbers (torrent offset / 16 KB)
        val last: Long,
        val pieceLength: Long,
    ) {
        val since = System.currentTimeMillis()
        val blocks = HashMap<Long, Block>()
        var ourAsks = 0
        var ourAskedBlocks = 0
        var readWaits = 0
        var readWaitMs = 0L
        /** Blocks that came in for anything else of this torrent meanwhile: piece → count. */
        val elsewhere = HashMap<Int, Int>()
        var lastTick = since
        fun done() = (first..last).all { blocks[it]?.doneAt?.let { t -> t > 0 } == true }
    }

    @Volatile private var trace: Trace? = null
    private val lock = Any()

    /** A read starts at [position] of [s]'s file. */
    fun start(s: TorrentStream, position: Long, indexRead: Boolean) {
        if (!TorrentEngine.verbose) return
        val (offset, pieceLength) = s.traceBase()
        val to = minOf(s.length, position + if (indexRead) INDEX_SPAN else SPAN)
        if (to <= position) return
        val label = when {
            indexRead -> "index"
            position < 2L * 1024 * 1024 -> "header"
            else -> "seek"
        }
        // Blocks already here aren't traced (a header already in showed "0/128 in, 128 never asked").
        val from = position + s.traceReady(position, to - position)
        synchronized(lock) {
            trace?.let { finish(it, "another read started") }
            if (from >= to) {
                trace = null
                TorrentEngine.debug("STREAM") { "trace $label: all ${(to - position) / 1024} KB from ${position / 1024} KB already here (P59)" }
                return
            }
            val t = Trace(s, label, s.infoHash.lowercase(), (offset + from) / BLOCK, (offset + to - 1) / BLOCK, pieceLength)
            trace = t
            TorrentEngine.debug("STREAM") {
                "trace $label: ${t.last - t.first + 1} blocks from ${from / 1024} KB (${(to - from) / 1024} KB), " +
                    "pieces ${(t.first * BLOCK / pieceLength)}..${(t.last * BLOCK / pieceLength)} (P59)"
            }
        }
    }

    /** The stream closed or moved on. */
    fun stop(s: TorrentStream, why: String) { synchronized(lock) { trace?.takeIf { it.stream === s }?.let { finish(it, why) } } }

    /** Riptide asked peers for [count] blocks from [fromBlock] of [piece]. */
    fun asked(hash: String, piece: Int, fromBlock: Int, count: Int) {
        val t = trace ?: return
        if (!t.hash.equals(hash, true)) return
        val g = piece * t.pieceLength / BLOCK + fromBlock
        if (g > t.last || g + count - 1 < t.first) return
        synchronized(lock) { t.ourAsks++; t.ourAskedBlocks += count }
    }

    /** The player waited [ms] for [piece]. */
    fun readWait(hash: String, piece: Int, ms: Long) {
        val t = trace ?: return
        if (!t.hash.equals(hash, true)) return
        val p0 = t.first * BLOCK / t.pieceLength
        val p1 = t.last * BLOCK / t.pieceLength
        if (piece < p0 || piece > p1) return
        synchronized(lock) { t.readWaits++; t.readWaitMs += ms }
    }

    /** A block alert (from [PieceTrace.take]). */
    fun see(hash: String, piece: Int, block: Int, type: AlertType, peer: String) {
        val t = trace ?: return
        if (!t.hash.equals(hash, true)) return
        val g = piece * t.pieceLength / BLOCK + block
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (trace !== t) return
            if (g !in t.first..t.last) {
                if (type == AlertType.BLOCK_FINISHED) t.elsewhere.merge(piece, 1, Int::plus)
                return
            }
            val b = t.blocks.getOrPut(g) { Block() }
            when (type) {
                AlertType.BLOCK_DOWNLOADING -> { if (b.askedAt == 0L) { b.askedAt = now; b.firstPeer = peer }; b.peers += peer }
                AlertType.BLOCK_FINISHED -> if (b.doneAt == 0L) { b.doneAt = now; b.donePeer = peer }
                AlertType.BLOCK_TIMEOUT -> b.timeouts++
                AlertType.REQUEST_DROPPED -> b.drops++
                else -> {}
            }
            if (type == AlertType.BLOCK_FINISHED && t.done()) finish(t, null)
        }
    }

    /** Every heartbeat (5 s): progress of a trace still running. */
    fun tick() {
        synchronized(lock) { tickLocked() }
    }

    private fun tickLocked() {
        val t = trace ?: return
        val now = System.currentTimeMillis()
        if (now - t.lastTick < 4000) return
        t.lastTick = now
        val n = t.last - t.first + 1
        val done = t.blocks.values.count { it.doneAt > 0 }
        val asked = t.blocks.values.count { it.askedAt > 0 && it.doneAt == 0L }
        TorrentEngine.debug("STREAM") {
            "trace ${t.label} +${(now - t.since) / 1000}s: $done/$n in, $asked on order, ${n - done - asked} never asked; " +
                "our asks ${t.ourAsks}; meanwhile ${elsewhereText(t)} (P59)"
        }
        // Nothing for a minute: give up (the player went elsewhere without a seek).
        if (now - t.since > 60_000) finish(t, "still not in after 60 s")
    }

    private fun elsewhereText(t: Trace): String {
        if (t.elsewhere.isEmpty()) return "no other blocks came in"
        val total = t.elsewhere.values.sum()
        val top = t.elsewhere.entries.sortedByDescending { it.value }.take(3).joinToString(", ") { "piece ${it.key} ${it.value}" }
        return "$total other blocks (${total * BLOCK / 1048576} MB) came in: $top"
    }

    private fun finish(t: Trace, why: String?) {
        if (trace === t) trace = null
        val now = System.currentTimeMillis()
        val n = t.last - t.first + 1
        val done = t.blocks.values.filter { it.doneAt > 0 }
        val s = { ms: Long -> "%.1f s".format(java.util.Locale.US, ms / 1000.0) }
        val head = "trace ${t.label} " + (if (why == null) "all ${n} blocks in after ${s(now - t.since)}" else "ended ($why): ${done.size}/$n in after ${s(now - t.since)}")
        val firstIn = done.minOfOrNull { it.doneAt }?.let { "first in +${s(it - t.since)}" } ?: "none in"
        val neverAsked = (t.first..t.last).count { (t.blocks[it]?.askedAt ?: 0L) == 0L }
        val waits = done.filter { it.askedAt > 0 }.map { it.doneAt - it.askedAt }.sorted()
        val median = waits.getOrNull(waits.size / 2)?.let { "median ask→in ${s(it)}" } ?: "no ask→in times"
        val timeouts = t.blocks.values.sumOf { it.timeouts }
        val drops = t.blocks.values.sumOf { it.drops }
        val multi = t.blocks.values.count { it.peers.size > 1 }
        TorrentEngine.debug("STREAM") {
            "$head; $firstIn, $median; $neverAsked never asked; $multi asked of several peers; $timeouts timeouts, $drops dropped; " +
                "our asks ${t.ourAsks} (${t.ourAskedBlocks} blocks); player waited ${t.readWaits}x, ${s(t.readWaitMs)}; meanwhile ${elsewhereText(t)} (P59)"
        }
        // By peer: who held the blocks and how long they took.
        val byPeer = t.blocks.values.filter { it.doneAt > 0 && it.askedAt > 0 }.groupBy { it.donePeer }
        if (byPeer.isNotEmpty()) TorrentEngine.debug("STREAM") {
            "trace ${t.label} by peer: " + byPeer.entries.sortedByDescending { it.value.size }.take(6).joinToString("; ") { (peer, bs) ->
                "$peer ${bs.size} block${if (bs.size == 1) "" else "s"}, avg ${s(bs.sumOf { it.doneAt - it.askedAt } / bs.size)}"
            }
        }
        // The slowest blocks: who was asked first, when, and when (and from whom) they came.
        val slow = (t.first..t.last).mapNotNull { g -> t.blocks[g]?.let { g to it } }
            .sortedByDescending { (_, b) -> (if (b.doneAt > 0) b.doneAt else now) - (if (b.askedAt > 0) b.askedAt else t.since) }.take(3)
        if (slow.isNotEmpty()) TorrentEngine.debug("STREAM") {
            "trace ${t.label} slowest: " + slow.joinToString("; ") { (g, b) ->
                "block ${g - t.first} asked +${if (b.askedAt > 0) s(b.askedAt - t.since) else "never"} of ${b.firstPeer.ifEmpty { "-" }}" +
                    (if (b.peers.size > 1) " (+${b.peers.size - 1} more)" else "") +
                    (if (b.doneAt > 0) ", in +${s(b.doneAt - t.since)} from ${b.donePeer}" else ", not in") +
                    (if (b.timeouts + b.drops > 0) ", ${b.timeouts} timeouts ${b.drops} dropped" else "")
            }
        }
    }
}

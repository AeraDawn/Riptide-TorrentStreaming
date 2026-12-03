package io.github.aeradawn.riptide

import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * One file inside a torrent, exposed as a byte range that can be read while it downloads.
 *
 * Reads block until the piece covering the requested position is available. Whenever the
 * read position enters a new piece, the next few MB are given piece deadlines so libtorrent
 * fetches them from peers first (readahead). Seeking simply moves that window.
 */
class TorrentStream(
    private val handle: TorrentHandle,
    ti: TorrentInfo,
    val fileIndex: Int,
    val infoHash: String,
    saveDir: File,
) {
    private val files = ti.files()
    private val pieceLength = ti.pieceLength().toLong()
    private val fileOffset = files.fileOffset(fileIndex) // offset within the whole torrent

    val fileName: String = files.fileName(fileIndex)
    val length: Long = files.fileSize(fileIndex)
    val file = File(saveDir, files.filePath(fileIndex))

    private val firstPiece = pieceAt(0)
    private val lastPiece = pieceAt(max(0, length - 1))
    private val windowPieces = (Settings.current.readaheadMb * 1024L * 1024 / pieceLength).toInt().coerceIn(2, 128)

    @Volatile private var windowStart = -1
    @Volatile private var windowEnd = -1
    /** Once the whole file is on disk there's nothing to prioritise; reads skip all of it. */
    @Volatile private var completeCached = false
    @Volatile private var lastResume = 0L
    @Volatile private var completeCheckedAt = 0L
    /**
     * Whether the whole file is here. Asked on every read, so the full check (one call into
     * libtorrent per piece) runs at most once a second; once true it stays true.
     */
    private fun complete(): Boolean {
        if (completeCached) return true
        val now = System.currentTimeMillis()
        if (now - completeCheckedAt < 1_000) return false
        completeCheckedAt = now
        return isComplete().also { if (it) completeCached = true }
    }
    @Volatile private var released = false
    val isReleased: Boolean get() = released
    @Volatile var readPosition = 0L
        private set

    /** Pieces covering the first few MB: the header plus the first seconds of video. */
    private val headPieces = (HEAD_BYTES / pieceLength).toInt().coerceIn(2, 24)

    // ---- MKV index held back (Android): play from the first frames, fetch the index after ----
    /**
     * An MKV whose seek index isn't here yet: the player starts without it (the header it sees
     * hides the pointer), and the index is fetched once playing is steady, at exactly where the
     * header says it is. Until then the end of the file isn't fetched, so it doesn't compete
     * with the start. [revealIndex] lets the player see it again (it reloads to use it).
     */
    @Volatile var indexHidden: Boolean = hideMkvIndex && !complete() &&
        (fileName.endsWith(".mkv", true) || fileName.endsWith(".webm", true))
        private set
    @Volatile private var indexFetching = false
    /** Where the index starts in the file (from the header), once known. */
    @Volatile private var indexAt = -1L

    /** Fetch the index now (once playing is steady, or straight away when it's needed). */
    fun fetchIndex() {
        if (indexFetching || released) return
        indexFetching = true
        val from = if (indexAt >= 0) pieceAt(indexAt) else lastPiece - ((TAIL_BYTES / pieceLength).toInt().coerceIn(1, 4) - 1)
        runCatching {
            for ((k, p) in (from.coerceAtLeast(firstPiece)..lastPiece).withIndex()) if (!handle.havePiece(p)) handle.setPieceDeadline(p, 200 + k * 100)
        }
        TorrentEngine.debug("STREAM") { "fetching the seek index: pieces $from..$lastPiece" + if (indexAt >= 0) " (index at byte $indexAt)" else "" }
    }

    /** The index's pieces are all here. */
    fun indexReady(): Boolean = runCatching {
        val from = if (indexAt >= 0) pieceAt(indexAt) else lastPiece
        (from.coerceAtLeast(firstPiece)..lastPiece).all { handle.havePiece(it) }
    }.getOrDefault(false)

    /** Show the player the real header again (it then reloads to read the index). */
    fun revealIndex() = synchronized(this) {
        if (!indexHidden) return@synchronized
        indexHidden = false
        cuesDecided = false
        cuesPatch = null
        fetchIndex()
    }

    init {
        // Fast start: fetch the very start of the file before anything else, in order, with
        // tight deadlines so libtorrent asks several peers for them at once.
        if (!complete()) {
            prioritizeHead()
            prioritizeTail()
        }
        TorrentEngine.debug("STREAM") { "opened $fileName: ${length}B, pieces $firstPiece..$lastPiece of ${pieceLength}B, window $windowPieces pieces, complete=$completeCached, file=${file.absolutePath} exists=${file.exists()}" }
    }

    /** Containers keep their index at the start; the first frames follow right after. */
    private fun prioritizeHead() {
        val end = min(lastPiece, firstPiece + headPieces - 1)
        for ((i, piece) in (firstPiece..end).withIndex()) {
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, i * 40)
        }
    }

    /** MKV seek indexes and many MP4 headers sit at the end of the file: fetch it early too. */
    private fun prioritizeTail() {
        if (!Settings.current.prioritizeEdges) return
        if (indexHidden && !indexFetching) return // held back until playing is steady
        val tailPieces = (TAIL_BYTES / pieceLength).toInt().coerceIn(1, 4)
        for (k in 0 until tailPieces) {
            val piece = lastPiece - k
            if (piece <= firstPiece + headPieces - 1) break
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 300 + k * 100)
        }
    }

    /**
     * Forget the deadlines of the window we're leaving, but keep the file's start and end (the
     * player keeps going back to its header and index there) and anything else that's queued.
     * Clearing everything on each jump made players that hop between header, index and the
     * play position (VLC with MKV) restart all three, so none of them finished on large pieces.
     */
    private val resetDeadline = runCatching {
        handle.javaClass.methods.firstOrNull { it.name == "resetPieceDeadline" && it.parameterCount == 1 }
    }.getOrNull()

    private fun leaveWindow() {
        if (windowStart < 0) return
        val reset = resetDeadline
        if (reset == null) { handle.clearPieceDeadlines(); windowStart = -1; return }
        val keepHead = firstPiece..min(lastPiece, firstPiece + headPieces - 1)
        val keepTail = max(firstPiece, lastPiece - 3)..lastPiece
        for (piece in windowStart..windowEnd) {
            if (piece in keepHead || piece in keepTail || handle.havePiece(piece)) continue
            runCatching { reset.invoke(handle, piece) }
        }
        windowStart = -1
    }

    private fun pieceAt(filePos: Long): Int = ((fileOffset + filePos) / pieceLength).toInt()

    /**
     * Stream internals for the player's file-details readout: the piece being read, what's
     * ready ahead of it, how much of the file is here, and what the downloader is focused on.
     * Native calls: call off the main thread.
     */
    fun debugInfo(): List<String> = runCatching {
        if (released || !handle.isValid) return emptyList()
        val st = handle.status()
        val at = pieceAt(readPosition)
        var ahead = at
        val limit = min(lastPiece, at + 512)
        while (ahead <= limit && handle.havePiece(ahead)) ahead++
        val readyPieces = ahead - at
        var have = 0
        val total = lastPiece - firstPiece + 1
        // Counting every piece of a long film is cheap (a bitfield check each).
        for (p in firstPiece..lastPiece) if (handle.havePiece(p)) have++
        val kb = pieceLength / 1024
        val avail = runCatching { (handle.javaClass.getMethod("pieceAvailability").invoke(handle) as? IntArray)?.getOrNull(at) }.getOrNull()
        listOf(
            "piece ${at - firstPiece + 1}/$total (#$at, $kb KB) · byte ${readPosition / 1048576} MB",
            "ready ahead: $readyPieces piece${if (readyPieces == 1) "" else "s"} (${readyPieces * kb / 1024} MB)" + (avail?.let { " · $it peers have it" } ?: ""),
            "file here: $have/$total pieces (${have * 100 / total.coerceAtLeast(1)}%)",
            (if (focused) "focus: pieces $focusAround–${min(lastPiece, focusAround + windowPieces - 1)}, rest paused" else "focus: off, downloading in order") +
                " · window $windowPieces",
            "peers ${st.numPeers()} (${st.numSeeds()} seeds) · ↓ ${formatBytes(st.downloadRate().toLong())}/s ↑ ${formatBytes(st.uploadRate().toLong())}/s",
            "${st.state().name.lowercase().replace('_', ' ')} · torrent ${(st.progress() * 100).toInt()}% · ${infoHash.take(8)}",
        )
    }.getOrDefault(emptyList())

    /** Called when the player opens the stream at a position (start or seek). */
    fun seekTo(position: Long) {
        readPosition = position
        TorrentEngine.debug("STREAM") { "seek to $position (piece ${pieceAt(position)}), window $windowStart..$windowEnd" }
        if (complete()) return
        // Already reading from here (the player reopens at the same place, e.g. after reading
        // a header): keep the deadlines that are set.
        val piece = pieceAt(position)
        if (windowStart >= 0 && piece in windowStart..windowEnd) { moveWindow(piece); return }
        leaveWindow()
        moveWindow(piece)
        // Opening (or re-reading the header) still needs the file's ends; keep them queued.
        if (pieceAt(position) <= firstPiece + headPieces) prioritizeHead()
        prioritizeTail()
    }

    /**
     * The viewer jumped to [fraction] (0..1) of the video: request the pieces there right away,
     * before the player gets round to asking for them. The exact byte isn't known yet (bitrate
     * varies), so the window starts a little before the estimate and the first pieces get the
     * tightest deadlines. The player's own read moves it to the exact place moments later.
     */
    /**
     * [expect] off the caller's thread. Quick successive jumps (scrubbing, pressing skip
     * repeatedly) only act on the latest one, in order, on one background thread.
     */
    fun expectSoon(fraction: Double) {
        pendingExpect = fraction
        expectRunner.execute {
            val f = pendingExpect ?: return@execute
            pendingExpect = null
            runCatching { expect(f) }
        }
    }
    @Volatile private var pendingExpect: Double? = null

    fun expect(fraction: Double) {
        if (released || !handle.isValid || complete()) return
        val estimate = (length * fraction.coerceIn(0.0, 1.0)).toLong()
        val margin = (length / 100).coerceAtMost(pieceLength * (windowPieces / 3).coerceAtLeast(1))
        val start = pieceAt((estimate - margin).coerceAtLeast(0))
        TorrentEngine.debug("STREAM") { "jump to ${(fraction * 100).toInt()}% (≈byte $estimate, piece ${pieceAt(estimate)}): requesting from piece $start" }
        leaveWindow()
        val end = min(lastPiece, start + windowPieces - 1)
        val centre = pieceAt(estimate)
        for (piece in start..end) {
            // Pieces nearest the estimate first, then outwards.
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 50 + kotlin.math.abs(piece - centre) * 80)
        }
        windowStart = start
        windowEnd = end
        prioritizeTail()
        if (!nearbyReady(start)) { setFocus(false, start); setFocus(true, start) }
    }

    private fun moveWindow(start: Int) {
        if (start == windowStart) return
        val end = min(lastPiece, start + windowPieces - 1)
        // Moving forward through the window (normal playback): only the pieces that just came
        // into it need a deadline, plus a refresh of the next few. A jump re-issues them all.
        val sliding = windowStart in 0..start && start <= windowEnd
        val from = if (sliding) maxOf(start, windowEnd + 1) else start
        windowStart = start
        windowEnd = end
        if (sliding) for (piece in start..min(end, start + 2)) if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 150 + (piece - start) * 120)
        for (piece in from..end) {
            if (!handle.havePiece(piece)) {
                if (focused) runCatching { handle.piecePriority(piece, org.libtorrent4j.Priority.TOP_PRIORITY) }
                handle.setPieceDeadline(piece, 150 + (piece - start) * 120)
            }
        }
    }

    /**
     * Focus: while the player is waiting on a piece, the rest of this file drops to the lowest priority,
     * so every peer's request queue holds only what's needed now. (Otherwise, with large pieces
     * and a fast swarm, peers were kept busy with the rest of the episode — tens of MB/s — while
     * the piece the player needed waited half a minute.) Lifted again once the pieces around the
     * play position are in, so the rest downloads in the background.
     */
    @Volatile private var focused = false
    private var unfocused: Array<org.libtorrent4j.Priority>? = null
    private val focusLock = Any()

    private fun setFocus(on: Boolean, around: Int): Unit = synchronized(focusLock) {
        if (on == focused || released || !handle.isValid) return
        runCatching {
            val prios = handle.piecePriorities()
            if (on) {
                unfocused = prios.copyOf()
                val keepHead = firstPiece..min(lastPiece, firstPiece + headPieces - 1)
                val keepTail = if (indexHidden && !indexFetching) IntRange.EMPTY else max(firstPiece, lastPiece - 1)..lastPiece
                val keepNear = around..min(lastPiece, around + windowPieces - 1)
                // A few missing pieces elsewhere in the file keep downloading slowly: with
                // nothing at all left to download, libtorrent counts the torrent finished, tells
                // peers it's upload-only and the seeds hang up (self-test log: 38 peers to 0 in
                // 3 s). (Before, the rest stayed at low priority whenever the focus was near the
                // end of the file, which is where an MKV reads first: its index piece then took
                // 31 s while the rest of the episode downloaded.)
                val kept = { p: Int -> p in keepHead || p in keepTail || p in keepNear }
                val spare = ((keepNear.last + 1 until lastPiece) + ((firstPiece + 1) until around))
                    .asSequence().filter { !kept(it) && !handle.havePiece(it) && prios[it] != org.libtorrent4j.Priority.IGNORE }.take(4).toSet()
                // Leave the first and last piece alone: they may be shared with neighbouring files.
                for (p in (firstPiece + 1) until lastPiece) {
                    if (kept(p)) prios[p] = org.libtorrent4j.Priority.TOP_PRIORITY
                    // Paused outright: at low priority peers' request queues still filled with
                    // the rest of the film, and the piece the player needed waited behind them
                    // (self-test log: piece 0 not even requested for 3 s, then 16 s to arrive,
                    // while 34 MB of other pieces came in). With only needed pieces wanted,
                    // libtorrent also enters end-game and asks a second peer for a slow block.
                    else if (prios[p] != org.libtorrent4j.Priority.IGNORE && !handle.havePiece(p))
                        prios[p] = if (p in spare) org.libtorrent4j.Priority.LOW else org.libtorrent4j.Priority.IGNORE
                }
                handle.prioritizePieces(prios)
                focused = true
                focusAround = around
                watchFocus()
                TorrentEngine.debug("STREAM") { "focus on pieces $around..${keepNear.last} (rest of $fileName paused)" }
            } else {
                unfocused?.let { saved ->
                    for (p in (firstPiece + 1) until lastPiece) if (p < saved.size) prios[p] = saved[p]
                    handle.prioritizePieces(prios)
                }
                unfocused = null
                focused = false
                TorrentEngine.debug("STREAM") { "focus lifted; $fileName downloads in the background again" }
            }
        }.onFailure { TorrentEngine.debug("STREAM") { "focus change failed: $it" } }
        Unit
    }

    @Volatile private var focusAround = 0

    /**
     * Lifts focus without waiting for the player's next read: once the pieces around the play
     * position are in (the player may have a full buffer and not read for a while), if the
     * torrent ever counts as finished (so seeds aren't dropped), or after 90 s at the most.
     */
    @Volatile private var focusGen = 0

    private fun watchFocus() {
        val since = System.currentTimeMillis()
        val gen = ++focusGen
        Thread({
            while (focused && !released && gen == focusGen) {
                runCatching { Thread.sleep(200) }
                if (!focused || released || gen != focusGen) break
                val done = runCatching {
                    nearbyReady(focusAround, 8) || handle.status().isFinished ||
                        System.currentTimeMillis() - since > 90_000
                }.getOrDefault(true)
                if (done) { setFocus(false, focusAround); break }
            }
        }, "stream-focus").apply { isDaemon = true }.start()
    }

    /**
     * The pieces from [piece] for some seconds of playback are all here ([count] pieces; more
     * to lift focus than to need it, so it doesn't flip on and off with every read).
     */
    private fun nearbyReady(piece: Int, count: Int = 3): Boolean =
        (piece..min(lastPiece, piece + min(windowPieces, count) - 1)).all { handle.havePiece(it) }

    /**
     * Wait until data at [position] exists on disk and return how many bytes (≤ [maxLen])
     * can be read from there without crossing into a piece that may not be downloaded yet.
     */
    fun awaitData(position: Long, maxLen: Int, isClosed: () -> Boolean): Int {
        readPosition = position
        val piece = pieceAt(position)
        // The player parses an MKV's index a few bytes per read; checking libtorrent on each of
        // those made reading 300 KB of index take 5-7 s. A piece once here stays here.
        if (piece == lastHadPiece) {
            val end = (piece + 1) * pieceLength - fileOffset
            return min(maxLen.toLong(), min(end, length) - position).toInt()
        }
        if (!complete()) {
            moveWindow(piece)
            // The player is waiting on this exact piece right now: make it the most urgent.
            if (!handle.havePiece(piece)) {
                // After a jump focus is set around the estimated spot; if the player reads from
                // outside it (it often starts a little earlier), move it to where the player is.
                if (focused && piece !in focusAround..min(lastPiece, focusAround + windowPieces - 1)) setFocus(false, piece)
                setFocus(true, piece)
                handle.setPieceDeadline(piece, 0)
                // A paused torrent (e.g. seeding was stopped) would never deliver it.
                val now = System.currentTimeMillis()
                if (now - lastResume > 5_000) { lastResume = now; runCatching { handle.resume() } }
                // Blocks already on disk can be read before the whole piece is in: with big
                // pieces (16 MB in the self-test's Breaking Bad) the player otherwise waited for
                // all of one to read its first few KB (21 s to start, 20 s to seek).
                val inPiece = fileOffset + position - piece.toLong() * pieceLength
                val early = if (Settings.current.partialPieces) ({ readyInPiece(piece, inPiece) > 0 }) else null
                TorrentEngine.awaitPiece(handle, piece, early) { isClosed() || released }
                if (!handle.havePiece(piece)) {
                    val ready = readyInPiece(piece, inPiece)
                    if (ready > 0) {
                        if (piece != lastEarlyPiece) { lastEarlyPiece = piece; TorrentEngine.debug("STREAM") { "reading piece $piece before it's complete (${ready / 1024} KB ready from here)" } }
                        val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
                        return min(min(maxLen.toLong(), ready), min(pieceEndInFile, length) - position).toInt()
                    }
                }
            }
            if (focused && nearbyReady(piece, 8)) setFocus(false, piece)
        }
        if (complete() || handle.havePiece(piece)) lastHadPiece = piece
        val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
        return min(maxLen.toLong(), min(pieceEndInFile, length) - position).toInt()
    }

    @Volatile private var lastEarlyPiece = -1
    @Volatile private var lastHadPiece = -1
    private var queueMisses = 0
    private var missNoted = false

    /**
     * How many bytes from [offset] (within [piece]) are already written to disk, block after
     * block with none missing, while the piece as a whole is still downloading. libtorrent
     * writes each 16 KB block as it arrives and reports which are written ("finished"). Read by
     * name, so a libtorrent4j difference can only turn early reads off, never break streaming.
     */
    private fun readyInPiece(piece: Int, offset: Long): Long = runCatching {
        val queue = DownloadQueue.of(handle) ?: return 0L
        val blocks = queue[piece] ?: run {
            // Once per session, after ~6 s of asking: the piece being waited on isn't in the queue.
            if (++queueMisses == 50 && !missNoted) { missNoted = true; TorrentEngine.note("STREAM", "download queue has no entry for piece $piece (it has ${queue.size}: ${queue.keys.take(8)})") }
            return 0L
        }
        val block = 16 * 1024
        var i = (offset / block).toInt()
        if (i >= blocks.size || !blocks[i]) return 0L
        while (i < blocks.size && blocks[i]) i++
        i.toLong() * block - offset
    }.getOrDefault(0L)

    /** libtorrent's download queue: for each piece being downloaded, which blocks are on disk. */
    private object DownloadQueue {
        @Volatile private var broken = false
        private val methods = java.util.concurrent.ConcurrentHashMap<String, java.lang.reflect.Method>()
        private fun call(o: Any, vararg names: String): Any? {
            for (n in names) {
                val key = o.javaClass.name + "." + n
                val m = methods[key] ?: o.javaClass.methods.firstOrNull { it.name == n && it.parameterCount == 0 }?.also { methods[key] = it } ?: continue
                return m.invoke(o)
            }
            return null
        }

        fun of(handle: org.libtorrent4j.TorrentHandle): Map<Int, BooleanArray>? {
            if (broken) return null
            return try {
                val q = call(handle, "getDownloadQueue", "downloadQueue") as? Iterable<*> ?: return null.also { fail("no download queue") }
                q.mapNotNull { pp ->
                    pp ?: return@mapNotNull null
                    val idx = (call(pp, "pieceIndex", "piece_index", "index") as? Number)?.toInt() ?: return@mapNotNull null
                    val list = blocksOf(pp) ?: return@mapNotNull null
                    idx to BooleanArray(list.size) { b -> finished(list[b]?.let { call(it, "state", "getState", "get_state", "blockState") }) }
                }.toMap().also { describe(it, q) }
            } catch (e: Throwable) { fail(e.toString()); null }
        }

        /**
         * A piece's blocks. libtorrent4j's PartialPieceInfo only has counts, so they're read from
         * the swig object under it (get_blocks, a vector that may or may not be a Java list).
         */
        private fun blocksOf(pp: Any): List<Any?>? {
            val raw = call(pp, "blocks", "getBlocks") ?: call(pp, "swig")?.let { call(it, "get_blocks", "getBlocks", "blocks") } ?: return null
            return when (raw) {
                is Array<*> -> raw.toList()
                is Iterable<*> -> raw.toList()
                else -> {
                    val n = (call(raw, "size") as? Number)?.toInt() ?: return null
                    val get = raw.javaClass.methods.firstOrNull { it.name == "get" && it.parameterCount == 1 } ?: return null
                    List(n) { i -> get.invoke(raw, i) }
                }
            }
        }

        /** A block's state: an enum or name ("FINISHED") or libtorrent's number (3 = finished). */
        private fun finished(state: Any?): Boolean = when (state) {
            null -> false
            is Number -> state.toInt() == 3
            else -> state.toString().contains("FINISHED", true) || state.toString() == "3" ||
                ((runCatching { state.javaClass.getMethod("swig").invoke(state) }.getOrNull() as? Number)?.toInt() == 3)
        }

        @Volatile private var described = 0

        /**
         * The first few times the queue isn't empty: what it holds and how its entries read, so a
         * log shows whether early reads can work on this libtorrent4j (and if not, why).
         */
        private fun describe(map: Map<Int, BooleanArray>, raw: Iterable<*>) {
            val items = raw.toList()
            if (described >= 3 || items.isEmpty()) return
            described++
            val pp = items.first()
            val sw = pp?.let { call(it, "swig") }
            val blocks = pp?.let { runCatching { blocksOf(it) }.getOrNull() }
            val firstBlock = blocks?.firstOrNull()
            val state = firstBlock?.let { call(it, "state", "getState", "get_state", "blockState") }
            fun methods(o: Any?) = o?.javaClass?.methods?.filter { it.parameterCount == 0 && it.declaringClass != Any::class.java }?.joinToString(",") { it.name } ?: "-"
            TorrentEngine.note("STREAM",
                "download queue: ${items.size} entries, ${map.size} read; " +
                    map.entries.take(4).joinToString { (p, b) -> "#$p ${b.count { it }}/${b.size} on disk" } +
                    " | entry ${pp?.javaClass?.simpleName} [${methods(pp)}] index=${pp?.let { call(it, "pieceIndex", "piece_index", "index") }}" +
                    " swig ${sw?.javaClass?.simpleName} [${methods(sw)}] blocks=${blocks?.size} block ${firstBlock?.javaClass?.simpleName} [${methods(firstBlock)}] state=${state?.javaClass?.simpleName}:$state")
        }

        private fun fail(why: String) {
            broken = true
            TorrentEngine.note("STREAM", "Reading pieces early is off: libtorrent's download queue couldn't be read ($why)")
        }
    }

    @Volatile private var lastProgress = 0f

    data class Stats(
        val downloadRate: Int,
        val uploadRate: Int,
        val peers: Int,
        val fileProgress: Float,
        val bufferedAheadBytes: Long,
        val state: String = "",
        val tracker: String? = null,
    )

    fun stats(): Stats {
        if (released || !handle.isValid) return Stats(0, 0, 0, 0f, 0)
        val st = handle.status()
        // havePiece() is bounds-safe; the raw piece bitfield can be empty and crash natively.
        var ahead = pieceAt(readPosition)
        val limit = min(lastPiece, ahead + 256)
        if (completeCached) ahead = lastPiece + 1 else while (ahead <= limit && handle.havePiece(ahead)) ahead++
        val bufferedEnd = min(length, ahead.toLong() * pieceLength - fileOffset)
        val wanted = st.totalWanted()
        return Stats(
            downloadRate = st.downloadRate(),
            uploadRate = st.uploadRate(),
            peers = st.numPeers(),
            // While focused, most of the file isn't "wanted", which would inflate the figure.
            fileProgress = if (focused) lastProgress else (if (wanted > 0) st.totalWantedDone().toFloat() / wanted else 0f).also { lastProgress = it },
            bufferedAheadBytes = max(0, bufferedEnd - readPosition),
            state = runCatching { st.state().name.lowercase().replace('_', ' ') }.getOrDefault(""),
            tracker = TorrentEngine.trackerMessage(infoHash),
        )
    }

    /** Which parts of the file are downloaded, sampled into [segments] slots (for the seek bar). */
    fun pieceMap(segments: Int = 120): BooleanArray {
        if (released || !handle.isValid || length <= 0) return BooleanArray(segments)
        if (completeCached) return BooleanArray(segments) { true }
        return BooleanArray(segments) { i ->
            val pos = ((i + 0.5) / segments * length).toLong().coerceIn(0, length - 1)
            runCatching { handle.havePiece(pieceAt(pos)) }.getOrDefault(false)
        }
    }

    companion object {
        /** Hold back MKV seek indexes (set by the Android app, whose player can reload to use them). */
        @Volatile var hideMkvIndex = false

        /** Runs [expectSoon] jumps one at a time, for every stream. */
        private val expectRunner = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "stream-expect").apply { isDaemon = true } }
        private const val HEAD_BYTES = 6L * 1024 * 1024
        private const val TAIL_BYTES = 2L * 1024 * 1024
    }

    private var cuesDecided = false
    private var cuesPatch: MkvCues.Patch? = null

    /**
     * The seek index added for MKVs that lack one, decided once for this stream so every read
     * sees the same file layout. (Deciding per read went wrong: a first read while the torrent
     * was still being checked saw "incomplete" and no index, later reads saw the index, and the
     * player got a file whose layout changed under it, so resuming and skipping broke.)
     */
    fun seekIndexPatch(): MkvCues.Patch? = synchronized(this) {
        if (!cuesDecided) {
            // Right after the app starts the torrent is re-checked, and until that finishes
            // libtorrent reports no pieces at all. Wait for the check (it takes a few seconds).
            val t0 = System.currentTimeMillis()
            val deadline = t0 + 15_000
            while (!released && handle.isValid && System.currentTimeMillis() < deadline && isChecking()) Thread.sleep(100)
            val t1 = System.currentTimeMillis()
            cuesPatch = if (indexHidden) hiddenIndexPatch() else MkvCues.patchFor(file, isComplete())
            cuesDecided = true
            val t2 = System.currentTimeMillis()
            if (t2 - t0 > 2_000) TorrentEngine.note("STREAM", "Opening $fileName took ${(t2 - t0) / 1000}s (waiting for the torrent check ${(t1 - t0) / 1000}s, seek index ${(t2 - t1) / 1000}s${if (cuesPatch != null) ", index built" else ""})")
        }
        cuesPatch
    }

    /** The header patch hiding the index; reads the header first (waiting for it if needed). */
    private fun hiddenIndexPatch(): MkvCues.Patch? {
        var got = 0L
        val want = min(length, 256L * 1024)
        while (got < want && !released) got += awaitData(got, (want - got).toInt()) { released }.coerceAtLeast(0)
        val found = MkvCues.hideIndex(file)
        if (found == null) {
            // Nothing to hide (the index comes first, or isn't pointed to): fetch the end as before.
            indexHidden = false
            prioritizeTail()
            return null
        }
        indexAt = found.second
        TorrentEngine.debug("STREAM") { "$fileName: playing without the seek index for now (it's at byte $indexAt, piece ${pieceAt(indexAt)}); fetched once playing is steady" }
        return found.first
    }

    private fun isChecking(): Boolean = runCatching {
        val st = handle.status().state()
        st == org.libtorrent4j.TorrentStatus.State.CHECKING_FILES || st == org.libtorrent4j.TorrentStatus.State.CHECKING_RESUME_DATA
    }.getOrDefault(false)

    /** One line for the verbose log: where reading is, and what's downloaded around it. */
    fun debugState(): String {
        if (released || !handle.isValid) return "stream $fileName: released"
        val p = pieceAt(readPosition)
        var have = 0
        var firstMissing = -1
        for (i in p..min(lastPiece, p + windowPieces - 1)) {
            if (handle.havePiece(i)) have++ else if (firstMissing < 0) firstMissing = i
        }
        return "stream $fileName: read=$readPosition/$length piece=$p window=$windowStart..$windowEnd have=$have/$windowPieces firstMissing=$firstMissing " +
            "head=${(firstPiece..min(lastPiece, firstPiece + headPieces - 1)).count { handle.havePiece(it) }}/$headPieces tail=${handle.havePiece(lastPiece)} complete=$completeCached"
    }

    /** True once every piece of this file is downloaded. */
    fun isComplete(): Boolean = completeCached || (!released && handle.isValid && (firstPiece..lastPiece).all { handle.havePiece(it) })

    /**
     * Get the start of another file in this torrent ready (the next episode), quietly, so
     * playing it next starts at once. Does nothing for files already downloaded.
     */
    fun prefetchOther(index: Int) {
        if (released || !handle.isValid) return
        runCatching {
            val f = handle.torrentFile()?.files() ?: return
            if (index !in 0 until f.numFiles() || index == fileIndex) return
            if (handle.filePriority(index) == org.libtorrent4j.Priority.IGNORE) handle.filePriority(index, org.libtorrent4j.Priority.LOW)
            val first = ((f.fileOffset(index)) / pieceLength).toInt()
            val last = ((f.fileOffset(index) + minOf(f.fileSize(index), HEAD_BYTES) - 1) / pieceLength).toInt()
            for (p in first..last) if (!handle.havePiece(p)) handle.setPieceDeadline(p, 60_000 + (p - first) * 2_000)
        }
    }

    fun release() {
        if (focused) { released = false; setFocus(false, 0) }
        released = true
        if (handle.isValid) handle.clearPieceDeadlines()
    }

}

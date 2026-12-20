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

    // D7: this stream's lines also go to their own play-N.log (verbose only).
    init { VerboseLog.playbackStart(infoHash, fileName) }
    val length: Long = files.fileSize(fileIndex)
    val file = File(saveDir, files.filePath(fileIndex))

    /**
     * P59: how many 16 KB blocks from [fromBlock] of [piece] still lie inside this file (0 if none).
     * Asks never run past its end: in a season pack the rest of the last piece is the next episode
     * (GoT 4K 12-18: 64 blocks asked for a 17-block index, 47 of them the next episode's).
     */
    /** For [IndexTrace]: where the file starts in the torrent, and the piece size. */
    internal fun traceBase(): Pair<Long, Long> = fileOffset to pieceLength

    /** P59 trace: bytes already readable in order from [pos], up to [cap] (blocks here aren't traced). */
    internal fun traceReady(pos: Long, cap: Long): Long = runCatching { readyAhead(pos, cap) }.getOrDefault(0L)

    /** Whether [h] is this stream's torrent. */
    internal fun handleIs(h: TorrentHandle): Boolean = h === handle || runCatching { h.infoHash().toHex() == infoHash }.getOrDefault(false)

    internal fun blocksInFile(piece: Int, fromBlock: Int): Int {
        val at = piece.toLong() * pieceLength + fromBlock.toLong() * BLOCK
        val end = fileOffset + length
        if (at >= end || at + BLOCK <= fileOffset) return 0
        return ((end - at + BLOCK - 1) / BLOCK).toInt().coerceAtLeast(0)
    }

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
    /**
     * Where the player reads the video (not the index at the end): kick-start measures its 16 MB
     * from here. From the read position, reading the index looked like "16 MB here" (it's near the
     * end of the file) and lifted focus, so the whole file downloaded instead (owner log 12-09 09:02).
     */
    @Volatile private var playPosition = 0L
    /** The exact index bytes are all on disk: reads there skip libtorrent (see awaitData). */
    @Volatile private var indexHere = false

    private fun inIndex(pos: Long) = indexRange?.let { pos in it } == true

    /**
     * Pieces covering the first few MB: the header plus the first seconds of video. Counted
     * from where the file really starts and ends in them: at least 2 whole pieces put 32 MB
     * at top priority with 16 MB pieces, to get 6 MB.
     */
    private val headPieces = (pieceAt(min(length, HEAD_BYTES) - 1) - firstPiece + 1).coerceIn(1, 24)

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

    // Declared before init (which reads them): Kotlin runs initialisers in file order.
    /**
     * Fetching an index by its exact bytes needs block requests (Riptide's libtorrent4j) and
     * reading blocks before their piece is complete ("Play pieces as they arrive").
     */
    private val exactRanges get() = TorrentEngine.canRequestBlocks && Settings.current.partialPieces

    private enum class Mp4Tail { LOOKING, NONE, EXACT, PIECES }

    /**
     * What an MP4 needs from the end of the file. Its index (moov) is usually a few MB, but at
     * the end it meant whole pieces there (16-32 MB) at top priority before the first frame.
     * LOOKING: reading the box headers to find it; NONE: it's at the start; EXACT: fetching
     * just its bytes; PIECES: as before (not an MP4, no block requests, or not found).
     */
    @Volatile private var mp4Tail: Mp4Tail =
        if (!completeCached && exactRanges && listOf(".mp4", ".m4v", ".mov").any { fileName.endsWith(it, true) }) Mp4Tail.LOOKING
        else Mp4Tail.PIECES

    /** The index's exact bytes in the file (MP4 moov or MKV Cues), once known. */
    @Volatile private var indexRange: LongRange? = null

    /**
     * Kick-start (P19), first half: an MKV whose index is fetched by its exact bytes gets only
     * the header bytes that point to the index, then the index, with everything else asleep.
     * Then playing starts and focus keeps just the next [KICK_AHEAD] bytes wanted.
     */
    @Volatile private var kickIndex = false


    /** Fetch the index now (once playing is steady, or straight away when it's needed). */
    fun fetchIndex() {
        if (indexFetching || released) return
        indexFetching = true
        // Just the index's own bytes (its size is in its header), not the 16-32 MB of pieces
        // around it; the whole pieces only if that doesn't work out.
        if (indexAt >= 0 && exactRanges) {
            Thread({ fetchMkvIndexExactly() }, "mkv-index").apply { isDaemon = true }.start()
            return
        }
        // P38: asked for before the header step ran (resume, cast): find it in the header first.
        if (indexAt < 0 && exactRanges && !complete() && (fileName.endsWith(".mkv", true) || fileName.endsWith(".webm", true))) {
            Thread({ findIndexThenFetch() }, "mkv-index").apply { isDaemon = true }.start()
            return
        }
        fetchIndexPieces()
    }

    /**
     * P38: the index's place read from the header (usually on disk already), then only its bytes,
     * not the 16-32 MB piece around it (GoT 4K resume: 13.6 s for piece 5160, owner log 12-10 01:01).
     */
    private fun findIndexThenFetch() {
        val want = min(length, 256L * 1024)
        var step = min(want, 16L * 1024)
        while (!released) {
            if (awaitBytes(0, step.toInt(), 5_000) == null) break
            val r = MkvCues.hideIndex(file, if (step >= want) Long.MAX_VALUE else step)
            val found = r.found
            if (found != null) {
                indexAt = found.second
                TorrentEngine.debug("STREAM") { "$fileName: seek index at byte $indexAt (from the header), fetching just its bytes" }
                fetchMkvIndexExactly()
                return
            }
            if (!r.needMore || step >= want) break
            step = min(want, step * 4)
        }
        if (!released) fetchIndexPieces()
    }

    private fun fetchIndexPieces() {
        val from = if (indexAt >= 0) pieceAt(indexAt) else lastPiece - ((TAIL_BYTES / pieceLength).toInt().coerceIn(1, 4) - 1)
        runCatching {
            for ((k, p) in (from.coerceAtLeast(firstPiece)..lastPiece).withIndex()) if (!handle.havePiece(p)) handle.setPieceDeadline(p, 200 + k * 100)
        }
        TorrentEngine.debug("STREAM") { "fetching the seek index: pieces $from..$lastPiece" + if (indexAt >= 0) " (index at byte $indexAt)" else "" }
    }

    /** The index's pieces are all here (or, when its exact bytes are known, those bytes). */
    fun indexReady(): Boolean = indexRange?.let { r -> runCatching { bytesReady(r.first, r.last - r.first + 1) }.getOrDefault(false) } ?: runCatching {
        val from = if (indexAt >= 0) pieceAt(indexAt) else lastPiece
        (from.coerceAtLeast(firstPiece)..lastPiece).all { handle.havePiece(it) }
    }.getOrDefault(false)

    /** Show the player the real header again (it then reloads to read the index). */
    /**
     * True when the phone's player was handed the header without the index and something else
     * (the TV converter) revealed it: the player still can't seek until it reloads.
     */
    @Volatile var playerMissingIndex = false

    fun revealIndex(forOther: Boolean = false) = synchronized(this) {
        if (!indexHidden) return@synchronized
        if (forOther) playerMissingIndex = true
        indexHidden = false
        // P34: revealed before the header/index step ran (resume, cast): that step never ends the
        // kick-start's index mode, so every focus slept the whole file and the window never moved
        // (owner log 12-09 21:49, GoT S02E07 resumed at 53%: stalls after each seek). Under this
        // lock the step can't be running, so kickIndex still set means it never will.
        if (kickIndex) {
            kickIndex = false
            // P44: a resume still needs the header and index, but only their exact bytes, then only
            // the bytes from the resume spot on. Whole head pieces here meant 50 MB from the start of
            // the file (plus the 33 MB index piece) came in with the resume spot, 25 s each
            // (owner log 12-15 04:13). Their pieces stay wanted (block requests are taken) but
            // libtorrent's picker skips them; the player's reads ask for the blocks it needs.
            // The torrent may be gone already (part file recovery re-adds it): libtorrent throws
            // "invalid torrent handle" and that crashed the player (owner 12-10 00:43).
            if (!released && handle.isValid) runCatching {
                resumeTailFrom = max(firstPiece, lastPiece - ((TAIL_BYTES / pieceLength).toInt().coerceIn(1, 4) - 1))
                resumeStart = true
                TorrentEngine.setExactOnly(handle, (headerRange() + (resumeTailFrom..lastPiece)).distinct().toIntArray())
                TorrentEngine.debug("STREAM") { "resume: header ${headerRange()} and end $resumeTailFrom..$lastPiece by exact bytes only, then the resume spot" }
            }
        }
        cuesDecided = false
        cuesPatch = null
        fetchIndex()
    }

    init {
        // Fast start: fetch the very start of the file before anything else, in order, with
        // tight deadlines so libtorrent asks several peers for them at once.
        if (!complete()) {
            kickIndex = indexHidden && exactRanges
            // Kick-start: the header comes by its exact blocks (hiddenIndexPatch), not as whole pieces.
            if (!kickIndex) prioritizeHead()
            prioritizeTail() // held back for an MP4 while its index is looked for
            if (mp4Tail == Mp4Tail.LOOKING) Thread({ locateMp4Index() }, "mp4-index").apply { isDaemon = true }.start()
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
        // P66: the index's place is known: its exact bytes are fetched, no whole pieces from the end.
        if (indexRange != null) return
        // An MP4 whose index is being looked for, was found at the start, or is being fetched
        // byte by byte: nothing to fetch from the end as whole pieces.
        if (mp4Tail != Mp4Tail.PIECES) return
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

    /**
     * Called when the player opens the stream at a position (start or seek). [reopen]: the one
     * reader (the phone's player) closed and opened again, so it moved: its first read for a
     * missing piece moves the focus, it isn't a second reader. P43: resuming GoT at 71%, the player
     * read 2 KB of header, then the index at the end, then the resume spot; the last two counted as
     * second readers, focus stayed on the header piece and four 33 MB pieces came in together, 25 s
     * each, while only the resume spot was needed (owner log 12-15 04:13).
     */
    fun seekTo(position: Long, reopen: Boolean = false) {
        lastSeekAt = System.currentTimeMillis()
        if (reopen) { focusReadAt = 0L; jumpReadPending = true; jumpAskedAt = lastSeekAt }
        readPosition = position
        if (!inIndex(position)) playPosition = position
        TorrentEngine.debug("STREAM") { "seek to $position (piece ${pieceAt(position)}), window $windowStart..$windowEnd" }
        if (complete()) return
        // Already reading from here (the player reopens at the same place, e.g. after reading
        // a header): keep the deadlines that are set.
        val piece = pieceAt(position)
        // P59 fix 1: reading the index: the header's pieces sleep until the player comes back.
        val indexRead = inIndex(position) || position >= length - INDEX_TAIL
        if (indexRead) sleepHeadForIndex() else afterIndex(position)
        IndexTrace.start(this, position, indexRead)
        if (windowStart >= 0 && piece in windowStart..windowEnd) { moveWindow(piece); return }
        leaveWindow()
        moveWindow(piece)
        // Opening (or re-reading the header) still needs the file's ends; keep them queued.
        // P59: not while resuming: the header comes by exact bytes then, and a deadline on its
        // piece fetched all 32 MB of it at top urgency ahead of the index and the resume spot.
        if (pieceAt(position) <= firstPiece + headPieces && !resumeStart) prioritizeHead()
        prioritizeTail()
    }

    /**
     * P59 (owner 12-18): a read outside the index. Playing from the start: the header is the first
     * frames, so its pieces wake at top priority. Resuming (or any read elsewhere): they stay asleep;
     * the first frames are at the resume spot, and that's what the kick-start fetches first.
     */
    private fun afterIndex(position: Long) {
        if (sleptForIndex.isEmpty()) return
        if (!resumeStart && pieceAt(position) <= firstPiece + headPieces - 1) { wakeHead(); return }
        if (resumeStart && pieceAt(position) <= firstPiece + headPieces - 1) return // still reading the header's exact bytes
        TorrentEngine.debug("STREAM") { "index: in; header pieces stay asleep, the first frames are at ${position / 1048576} MB (P59)" }
        asleepUntilLift.putAll(sleptForIndex)
        sleptForIndex.clear()
    }

    /** P59: header pieces kept asleep through a resume; back as they were when focus lifts or the stream closes. */
    private val asleepUntilLift = java.util.concurrent.ConcurrentHashMap<Int, org.libtorrent4j.Priority>()

    private fun wakeAfterResume() {
        if (asleepUntilLift.isEmpty()) return
        for ((p, pr) in asleepUntilLift) runCatching { if (handle.isValid && !handle.havePiece(p)) handle.piecePriority(p, pr) }
        asleepUntilLift.clear()
    }

    /** P59 fix 1: head pieces asleep while the index comes in: piece → its priority before. */
    private val sleptForIndex = java.util.concurrent.ConcurrentHashMap<Int, org.libtorrent4j.Priority>()

    /**
     * P59 fix 1 (GoT 4K 12-18): the header's pieces had deadlines from the open, so libtorrent fetched
     * the whole 32 MB first piece at top urgency while the 17-block index waited behind it in every
     * peer's queue (11.6 s). While the player reads the index, they sleep (no deadline, priority 0;
     * exact asks still reach them) and wake when it reads anywhere else.
     */
    private fun sleepHeadForIndex() = runCatching {
        if (complete() || !handle.isValid) return@runCatching
        val end = min(lastPiece, firstPiece + headPieces - 1)
        val idx = indexRange?.let { pieceAt(it.first)..pieceAt(it.last) } ?: (pieceAt(max(0, length - INDEX_TAIL))..lastPiece)
        val slept = mutableListOf<Int>()
        for (p in firstPiece..end) if (p !in idx && !sleptForIndex.containsKey(p) && !handle.havePiece(p)) {
            sleptForIndex[p] = handle.piecePriority(p)
            runCatching { resetDeadline?.invoke(handle, p) }
            handle.piecePriority(p, org.libtorrent4j.Priority.IGNORE)
            slept += p
        }
        if (slept.isNotEmpty()) TorrentEngine.debug("STREAM") { "index: header pieces ${slept.first()}..${slept.last()} asleep while the index comes in (P59)" }
    }

    /** P59 fix 1: the player reads past the index: the header's pieces as they were. */
    private fun wakeHead() {
        if (sleptForIndex.isEmpty()) return
        val woke = sleptForIndex.keys.sorted()
        for ((p, pr) in sleptForIndex) runCatching { if (handle.isValid) handle.piecePriority(p, pr) }
        sleptForIndex.clear()
        TorrentEngine.debug("STREAM") { "index: header pieces ${woke.first()}..${woke.last()} awake again (P59)" }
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
        // Reads at the old spot no longer mean someone plays there (owner log 12-09 10:12: the
        // player's real spot became a "second reader" and focus stayed on the old one).
        focusReadAt = 0L
        jumpReadPending = true
        jumpAskedAt = System.currentTimeMillis()
        pendingExpect = fraction
        expectRunner.execute {
            val f = pendingExpect ?: return@execute
            pendingExpect = null
            runCatching { expect(f) }
        }
    }
    @Volatile private var pendingExpect: Double? = null
    @Volatile private var jumpAskedAt = 0L
    @Volatile private var lastSeekAt = 0L
    /** P29: the first missing-piece read after a jump is the player's real spot: it moves the focus. */
    @Volatile private var jumpReadPending = false

    fun expect(fraction: Double) {
        if (released || !handle.isValid || complete()) return
        val estimate = (length * fraction.coerceIn(0.0, 1.0)).toLong()
        val margin = (length / 100).coerceAtMost(pieceLength * (windowPieces / 3).coerceAtLeast(1))
        val start = pieceAt((estimate - margin).coerceAtLeast(0))
        TorrentEngine.debug("STREAM") { "jump to ${(fraction * 100).toInt()}% (≈byte $estimate, piece ${pieceAt(estimate)}): requesting from piece $start" }
        leaveWindow()
        val end = min(lastPiece, start + windowPieces - 1)
        val centre = pieceAt(estimate)
        // Only the kick-start range: pieces past it stay asleep until the 16 MB is in.
        for (piece in start..min(end, kickEnd(start))) {
            // Pieces nearest the estimate first, then outwards.
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 50 + kotlin.math.abs(piece - centre) * 80)
        }
        windowStart = start
        windowEnd = end
        prioritizeTail()
        // The player may already be reading near the estimate (it often starts ~10 MB earlier):
        // focus there, not on the estimate (owner log 12-09 10:12, piece 1520 vs 1540).
        // P29: however far off the estimate is (GoT, 32 MB pieces: 160 MB, owner log 12-09 12:12).
        val readerHere = lastSeekAt >= jumpAskedAt
        val around = if (readerHere) pieceAt(playPosition) else start
        // P62: checked under the focus lock. This runs on its own thread: the player's read set focus
        // on the seek piece just after the check, then this lifted it and ran the kick-start again
        // (Beta 9 self-test 12-18, 50% jump: "lifted and needed again at once" 3 ms after it was set).
        synchronized(focusLock) {
            if (focused && focusAround == around) return
            if (!nearbyReady(around)) { setFocus(false, around); setFocus(true, around) }
        }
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
        if (sliding) for (piece in start..min(end, start + 2)) if (!handle.havePiece(piece) && piece != seekExactPiece && (!focused || piece <= kickLast)) handle.setPieceDeadline(piece, 150 + (piece - start) * 120)
        for (piece in from..end) {
            // Focused (kick-start): pieces past the next 16 MB stay asleep, no deadline either.
            if (!handle.havePiece(piece) && piece != seekExactPiece && (!focused || piece <= kickLast)) {
                if (focused) runCatching {
                    handle.piecePriority(piece, org.libtorrent4j.Priority.TOP_PRIORITY)
                    focusApplied?.let { if (piece < it.size) it[piece] = org.libtorrent4j.Priority.TOP_PRIORITY }
                }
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
    /** What focus set each piece to: a piece changed since (a Download, a cancel) keeps that change. */
    private var focusApplied: Array<org.libtorrent4j.Priority>? = null
    private val focusLock = Any()
    /** P44: resuming: reads of the header or the file's end (index) want only their exact bytes. */
    @Volatile private var resumeStart = false
    @Volatile private var resumeTailFrom = Int.MAX_VALUE
    private fun headerRange() = firstPiece..pieceAt(min(length, headerBytes) - 1)
    /** P44: [p] is the header's or the index's while a resume starts: exact bytes only, no kick-start. */
    private fun resumeEnd(p: Int) = resumeStart && (p in headerRange() || p >= resumeTailFrom)

    private fun setFocus(on: Boolean, around: Int): Unit = synchronized(focusLock) {
        if (on == focused || released || !handle.isValid) return
        runCatching {
            val prios = handle.piecePriorities()
            if (on) {
                // P54: needed again right after it was lifted, on the same piece: keep it this time
                // until that piece is really in (see watchFocus).
                val nowMs = System.currentTimeMillis()
                stickyFocus = around == liftedAround && nowMs - liftedAt < 3_000
                if (stickyFocus && !stickyLogged) {
                    stickyLogged = true
                    TorrentEngine.debug("STREAM") { "Focus on piece $around was lifted and needed again at once: kept until it's in (P54)" }
                }
                unfocused = prios.copyOf()
                // Kick-start (P19): wanted is only what the player needs next. Whole head pieces
                // only when blocks can't be read early (then the header needs its whole piece).
                val keepHead = if (exactRanges) IntRange.EMPTY else firstPiece..min(lastPiece, firstPiece + headPieces - 1)
                // P46: not once the index fetched by its exact bytes is here: the last two 32 MB pieces
                // came in whole during a resume's kick-start and took ~46 MB of 60 from the seek piece
                // (10.7 s stall, owner log 12-15 20:47).
                val indexDone = indexRange != null && indexReady()
                // P66: nor once the index's place is known: only its own bytes are fetched (indexPieces below);
                // the second-to-last piece came in whole, 18 MB for a 269 KB index (owner log 12-18 11:27).
                val keepTail = if (indexDone || indexRange != null || (indexHidden && !indexFetching) || mp4Tail != Mp4Tail.PIECES) IntRange.EMPTY else max(firstPiece, lastPiece - 1)..lastPiece
                // Pieces holding an index being fetched by exact bytes: wanted (libtorrent
                // won't take block requests for a piece it isn't downloading), but at low
                // priority, so libtorrent doesn't go after the rest of them first. Once the
                // index is here they sleep like the rest.
                val indexPieces = indexRange?.takeIf { !indexReady() }?.let { pieceAt(it.first)..pieceAt(it.last) } ?: IntRange.EMPTY
                // While the header and index come in, the header's piece the same way.
                val headerPieces = if (kickIndex) firstPiece..pieceAt(min(length, headerBytes) - 1) else IntRange.EMPTY
                // The next 16 MB from the play position (not whole windows, no spare pieces: 7
                // pieces, 112-234 MB, were wanted while the player needed a few MB, owner logs
                // 12-09). The torrent can't count as finished meanwhile: some of these are missing,
                // and focus lifts once they're in.
                // P44: at the header or the index while resuming: just that piece, by exact bytes
                // (they stay in the exact-only set); the first read anywhere else is the resume spot,
                // and from there on it's the usual kick-start.
                val atEnd = resumeEnd(around)
                if (resumeStart && !atEnd) {
                    resumeStart = false
                    // Header and index pieces back to normal (asleep now, whole later), or they'd only
                    // ever come by the player's reads and the torrent would never finish.
                    if (seekExactPiece < 0) TorrentEngine.setExactOnly(handle, IntArray(0))
                    TorrentEngine.debug("STREAM") { "resume: header and index done, now only the bytes from piece $around on" }
                }
                kickLast = if (atEnd) around else kickEnd(around)
                val keepNear = if (kickIndex) IntRange.EMPTY else around..kickLast
                val now = System.currentTimeMillis()
                // P45 (owner 12-15, every resume or seek to a spot not here yet): all else asleep; the
                // seek piece from the play position to its end first, by exact bytes at top priority;
                // then the pieces up to the run-ahead point; then focus lifts (normal). The spots kept
                // from just before (P42) are gone: the run-ahead from the new spot covers a player
                // looking back a little and playing on. Before, the pieces after the seek piece
                // were wanted at once. Wanted, they filled every peer's queue first and the exact asks waited behind
                // them: 1 MB/s for the seek piece at 8 MB/s down, stall 2 s after a resume (owner log 12-15 15:31).
                // P65 (owner 12-18): only for big pieces, where the seek piece is seconds of video. With small ones
                // (Night/Charade 0.5 MB) the hold slept 31 pieces for 1-3 s at every start and seek for nothing.
                val hold = if (!atEnd && pieceLength >= HOLD_MIN_PIECE && seekExactFrom(around) >= 0 && around < kickLast) (around + 1)..kickLast else IntRange.EMPTY
                val kept = { p: Int -> p !in hold && (p in keepHead || p in keepTail || p in keepNear) }
                // First and last piece too: if shared with a neighbouring file, lifting focus
                // gives it back its priority.
                for (p in firstPiece..lastPiece) {
                    if (kept(p)) prios[p] = org.libtorrent4j.Priority.TOP_PRIORITY
                    // Paused outright: at low priority peers' request queues still filled with
                    // the rest of the film, and the piece the player needed waited behind them
                    // (self-test log: piece 0 not even requested for 3 s, then 16 s to arrive,
                    // while 34 MB of other pieces came in). With only needed pieces wanted,
                    // libtorrent also enters end-game and asks a second peer for a slow block.
                    else if (prios[p] != org.libtorrent4j.Priority.IGNORE && !handle.havePiece(p))
                        prios[p] = if (p in indexPieces || p in headerPieces) org.libtorrent4j.Priority.LOW else org.libtorrent4j.Priority.IGNORE
                }
                handle.prioritizePieces(prios)
                focusApplied = prios.copyOf()
                focused = true
                // While the player waits (starting, after a seek): more peers for this torrent.
                TorrentEngine.boostConnections(handle, true)
                focusAround = around
                focusPos = if (pieceAt(playPosition) == around) playPosition else max(0L, around.toLong() * pieceLength - fileOffset)
                watchFocus()
                // P26c: in a big seek piece, only the bytes from the play position on (libtorrent's
                // picker leaves the piece alone; Riptide asks for the bytes ahead), not the whole
                // piece: a 50% seek needed 3.8 MB but waited for all 16 MB (owner log 12-09 10:02).
                if (!atEnd) startSeekExact(around)
                heldAfterSeek = hold
                heldCrossed = -1
                heldSince = now
                heldReadyTo = 0L
                heldGrewAt = now
                // Seek piece not taken by exact bytes after all: wanted again at once.
                if (!hold.isEmpty()) wakeHeld(seekExactPiece != around)
                for (p in keepNear) if (!handle.havePiece(p) && p != seekExactPiece && p !in heldAfterSeek) handle.setPieceDeadline(p, (p - around) * 120)
                TorrentEngine.debug("STREAM") {
                    if (kickIndex) "kick-start: only the header and index of $fileName, the rest asleep"
                    else "kick-start: pieces $around..$kickLast (next ${kickAhead / 1048576} MB), rest of $fileName asleep"
                }
            } else {
                // P26c: the rest of the seek piece fills in now (needed for its check and for seeding).
                if (seekExactPiece >= 0) { TorrentEngine.setExactOnly(handle, IntArray(0)); seekExactPiece = -1 }
                heldAfterSeek = IntRange.EMPTY
                // P44: lifted (closed, or 90 s) before the resume spot was reached: header and index pieces back to normal.
                if (resumeStart) { resumeStart = false; TorrentEngine.setExactOnly(handle, IntArray(0)) }
                unfocused?.let { saved ->
                    val applied = focusApplied
                    for (p in firstPiece..lastPiece) {
                        if (p >= saved.size) continue
                        // Changed by something else while focused: leave that change in place.
                        if (applied != null && p < applied.size && prios[p] != applied[p]) continue
                        prios[p] = saved[p]
                    }
                    handle.prioritizePieces(prios)
                }
                unfocused = null
                focusApplied = null
                focusSpots.clear()
                focused = false
                wakeHead(); wakeAfterResume() // P59: the header's pieces fill in with the rest
                TorrentEngine.boostConnections(handle, false)
                liftedAround = focusAround; liftedAt = System.currentTimeMillis(); stickyFocus = false
                TorrentEngine.debug("STREAM") { "focus lifted; $fileName downloads in the background again" }
            }
        }.onFailure { TorrentEngine.debug("STREAM") { "focus change failed: $it" } }
        Unit
    }

    @Volatile private var focusAround = 0
    /**
     * P54: focus lifted and set again on the same piece every ~1 s for 16 s while the player read
     * the index at the end of an MKV whose index place wasn't known (Arcane, owner log 12-17 09:15):
     * each time the asks started over. [stickyFocus] keeps it until the piece is in.
     */
    @Volatile private var liftedAround = -1
    @Volatile private var liftedAt = 0L
    @Volatile private var stickyFocus = false
    @Volatile private var stickyLogged = false
    /**
     * P29: where the focused reader is. With two readers (cast + converter) [playPosition] follows
     * whichever read last, so the other spot looked covered and focus flipped every 0.2 s (owner log 12-09 12:13).
     */
    @Volatile private var focusPos = 0L
    /** P30: readers waiting on a piece inside the focus right now (focus isn't lifted under them). */
    private val waitingInFocus = java.util.concurrent.atomic.AtomicInteger()
    /**
     * P32: bytes kept wanted ahead of the player: 0.5% of the file, 16-64 MB (about 15 s of an
     * episode). 16 MB was 2.5 s of a 4K GoT episode: it ran dry at 3.2 s, 6.5 s stall (owner log 12-09 15:51).
     */
    private val kickAhead get() = (length / 200).coerceIn(KICK_AHEAD, KICK_AHEAD_MAX)
    /** Last piece of the kick-start range (the next [kickAhead] bytes) while focused. */
    @Volatile private var kickLast = -1
    /** P26c: the seek piece being fetched by exact bytes from the play position, or -1. */
    @Volatile private var seekExactPiece = -1
    /** P45: kick-start pieces after the exact seek piece, asleep until its rest is nearly in. */
    @Volatile private var heldAfterSeek = IntRange.EMPTY
    @Volatile private var heldSince = 0L
    /** P50: the held piece after the seek piece already opened to exact asks, or -1. */
    @Volatile private var heldCrossed = -1

    /**
     * P50: with less than [KICK_ASK] of the seek piece [sp] left ahead of [at], the next (held)
     * piece is wanted but left to Riptide's exact asks, like the seek piece: the pump's asks then
     * run on into it in read order, while libtorrent still doesn't fill peers' queues with it.
     */
    private fun crossIntoHeld(sp: Int, at: Long): Unit = synchronized(focusLock) {
        val next = sp + 1
        if (heldCrossed == next || next !in heldAfterSeek || released || !handle.isValid) return
        val pieceEnd = (sp + 1L) * pieceLength - fileOffset
        if (pieceEnd - at >= KICK_ASK) return
        heldCrossed = next
        runCatching {
            if (handle.havePiece(next)) return@runCatching
            TorrentEngine.setExactOnly(handle, intArrayOf(sp, next))
            handle.piecePriority(next, org.libtorrent4j.Priority.TOP_PRIORITY)
            focusApplied?.let { if (next < it.size) it[next] = org.libtorrent4j.Priority.TOP_PRIORITY }
            TorrentEngine.debug("STREAM") { "kick-start: ${(pieceEnd - at) / 1048576} MB of piece $sp left, piece $next's bytes asked for in order too (P50)" }
        }
        Unit
    }

    /** P45: how far the seek piece is readable from the play position, and when that last grew. */
    @Volatile private var heldReadyTo = 0L
    @Volatile private var heldGrewAt = 0L

    /**
     * P45: [wake] false only logs the hold. True: the held pieces are wanted again (TOP, deadlines
     * in order), once the seek piece is in from the play position to its end, or it stopped
     * coming in for [SEEK_HOLD_STUCK_MS].
     */
    private fun wakeHeld(wake: Boolean): Unit = synchronized(focusLock) {
        val held = heldAfterSeek
        if (held.isEmpty()) return
        if (!wake) {
            TorrentEngine.debug("STREAM") { "kick-start: piece $seekExactPiece from the play position first, pieces ${held.first}..${held.last} asleep until it's in (P45)" }
            return
        }
        heldAfterSeek = IntRange.EMPTY
        if (!focused || released || !handle.isValid) return
        runCatching {
            val prios = handle.piecePriorities()
            for (p in held) if (!handle.havePiece(p)) prios[p] = org.libtorrent4j.Priority.TOP_PRIORITY
            handle.prioritizePieces(prios)
            // Ours, not "changed by something else" when focus lifts.
            focusApplied?.let { a -> for (p in held) if (p < a.size) a[p] = prios[p] }
            for (p in held) if (!handle.havePiece(p)) handle.setPieceDeadline(p, (p - held.first + 1) * 120)
            TorrentEngine.debug("STREAM") { "kick-start: pieces ${held.first}..${held.last} wanted again after ${System.currentTimeMillis() - heldSince} ms (P45)" }
        }.onFailure { TorrentEngine.debug("STREAM") { "waking held pieces failed: $it" } }
        Unit
    }

    /**
     * P26c: where in the file the seek piece [around] is fetched from by exact bytes, or -1: with
     * block requests, not an index's piece; any piece size and the head too since P45 (owner 12-15). Also in its first MB:
     * GoT 49% seek 304 KB into a 32 MB piece waited 4 s for libtorrent's picker (owner log 12-09 15:20).
     */
    private fun seekExactFrom(around: Int): Long {
        if (kickIndex || !exactRanges) return -1
        if (pieceAt(playPosition) != around || handle.havePiece(around)) return -1
        if (indexRange?.let { around in pieceAt(it.first)..pieceAt(it.last) } == true) return -1
        return playPosition
    }

    /** P26c: start fetching the seek piece [around] by exact bytes, if it qualifies (focus on). */
    private fun startSeekExact(around: Int): Unit = synchronized(focusLock) {
        if (seekExactPiece >= 0 || released) return
        val exactFrom = seekExactFrom(around)
        if (exactFrom < 0) return
        seekExactPiece = around
        TorrentEngine.setExactOnly(handle, intArrayOf(around))
        runCatching { resetDeadline?.invoke(handle, around) }
        askSeekExact(exactFrom)
        TorrentEngine.debug("STREAM") { "kick-start: piece $around only from ${exactFrom / 1048576} MB into the file (exact bytes ahead, P26c)" }
    }

    /** P26c: the next [SEEK_EXACT_AHEAD] bytes from [from], to the end of the seek piece. */
    private fun askSeekExact(from: Long) {
        val piece = seekExactPiece
        if (piece < 0 || pieceAt(from) != piece) return
        val pieceEnd = (piece + 1L) * pieceLength - fileOffset
        askFor(from, min(min(length, pieceEnd), from + SEEK_EXACT_AHEAD))
    }
    /** When a read last landed in the focus range (another reader there keeps it in place). */
    @Volatile private var focusReadAt = 0L
    /**
     * Second spots added to the focus, as piece ranges. A reader moving on inside its own spot is
     * the same spot: with 0.5 MB pieces it was re-added (and logged) every piece (owner log 12-09 10:12).
     */
    private val focusSpots = java.util.concurrent.CopyOnWriteArrayList<IntRange>()

    private fun inFocusSpot(piece: Int) = focusSpots.any { piece in it }

    /** Wanted while focused, without moving the focus: a second reader's next 16 MB from [piece]. */
    private fun addToFocus(piece: Int): Unit = synchronized(focusLock) {
        if (!focused || released || !handle.isValid) return
        runCatching {
            if (inFocusSpot(piece)) return@runCatching
            val last = kickEnd(piece)
            focusSpots.add(piece..last)
            for (p in piece..last) if (!handle.havePiece(p)) {
                handle.piecePriority(p, org.libtorrent4j.Priority.TOP_PRIORITY)
                focusApplied?.let { if (p < it.size) it[p] = org.libtorrent4j.Priority.TOP_PRIORITY }
                handle.setPieceDeadline(p, (p - piece) * 120)
            }
            TorrentEngine.debug("STREAM") { "kick-start: also pieces $piece..$last (second reader), focus stays at $focusAround..$kickLast" }
        }
        Unit
    }

    /** Last piece of the [KICK_AHEAD] bytes from [around] (from the read position when it's in that piece). */
    private fun kickEnd(around: Int): Int {
        val from = if (pieceAt(playPosition) == around) playPosition else max(0L, around.toLong() * pieceLength - fileOffset)
        return min(lastPiece, pieceAt(min(length - 1, from + kickAhead - 1)))
    }

    /** Bytes readable in order from [pos] (whole pieces, then blocks already written), up to [cap]. */
    private fun readyAhead(pos: Long, cap: Long = kickAhead): Long {
        val stop = min(length, pos + cap)
        if (complete()) return stop - pos
        var at = pos
        while (at < stop) {
            val p = pieceAt(at)
            if (handle.havePiece(p)) { at = (p + 1L) * pieceLength - fileOffset; continue }
            at += readyInPiece(p, fileOffset + at - p.toLong() * pieceLength)
            break
        }
        return min(at, stop) - pos
    }

    /** The next [KICK_AHEAD] bytes (or up to the end of the file) are all readable. */
    private fun kickCovered(pos: Long): Boolean = runCatching { readyAhead(pos) >= min(length, pos + kickAhead) - pos }.getOrDefault(true)

    /** P61: false until the first kick-start after opening is in (the pump asks [KICK_ASK] until then). */
    @Volatile private var startedUp = false
    @Volatile private var kickCheckedAt = 0L
    @Volatile private var lastPump = 0L

    /** Read-ahead fell below 16 MB (playing on, or a seek): sleep the rest again (P19). Once a second at most. */
    private fun kickIfShort(piece: Int) {
        if (focused || kickIndex || released) return
        val now = System.currentTimeMillis()
        if (now - kickCheckedAt < 1_000) return
        kickCheckedAt = now
        if (!complete() && !kickCovered(playPosition)) setFocus(true, piece)
    }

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
                val now = System.currentTimeMillis()
                // Kick-start: awake again once the next 16 MB is in (not during the header/index step).
                val done = runCatching {
                    // P30: not while a reader waits inside the focus, nor in its first second: during a cast
                    // focus lifted and came back every 0.2 s on the same piece (owner log 12-09 15:21).
                    val waiting = waitingInFocus.get() > 0 || now - since < 1_000
                    val covered = kickCovered(focusPos) && (!stickyFocus || handle.havePiece(focusAround))
                    (!waiting && !kickIndex && covered) || (!waiting && handle.status().isFinished) || now - since > 90_000
                }.getOrDefault(true)
                if (done) {
                    // P61: the first run-ahead after opening is in: from here on the pump asks by rate.
                    if (!kickIndex && !resumeStart) startedUp = true
                    setFocus(false, focusAround); break
                }
                // Keep asking for the first missing block ahead, so the 16 MB fills in order
                // from the fastest peers, not in whatever order libtorrent picks inside a piece.
                // P45: every 0.25 s and up to 8 MB ahead for the whole kick-start, so the run-ahead fills
                // in read order: with the next two pieces both wanted, the one after the player's came
                // in as fast and the player waited 8 s on its piece (owner log 12-15 19:56).
                val holding = !heldAfterSeek.isEmpty()
                if (!kickIndex && now - lastPump >= 250) runCatching {
                    lastPump = now
                    val at = focusPos + readyAhead(focusPos)
                    if (at < length) {
                        val p = pieceAt(at)
                        val block = ((fileOffset + at - p.toLong() * pieceLength) / (16 * 1024)).toInt()
                        // Spread over the peers by speed, in read order, 8 MB ahead. P50: also past the seek
                        // piece's end while the next pieces sleep (exact bytes work on sleeping pieces).
                        // Stopping at its end, a 4K resume read up to the end of a 32 MB piece just as it
                        // came in, and only then was the next one asked for: 3.9 s stall (owner log
                        // 12-17 08:40). Whole pieces still wake only as P45 says.
                        // P60 (owner self-test 12-18): about 2 s of what the torrent is really getting
                        // (1-8 MB), not a fixed 8 MB. Peers send requests in the order they get them: with
                        // one peer sending 1 MB/s, 8 MB of asks queued 8 s ahead of the block the player
                        // waited on (Night 14% jump 22 s, piece 469 13/32 blocks for 7 s while 473..508 came).
                        // P61: the full 8 MB while starting: the rate is ~0 then, so 2 s of it was the 1 MB floor
                        // and open→playing went from 2.0 s (Beta 4) to 6.3 s (Night, self-test 12-18).
                        val rate = runCatching { handle.status().downloadPayloadRate().toLong() }.getOrDefault(0L)
                        // P64 (owner 12-18: the fast path by default, extra measures only when things go wrong): the full
                        // 8 MB, as Beta 4. Only a slow swarm (under 1.5 MB/s once playing) gets P60's 2 s of its rate: asking
                        // by rate everywhere capped the rate itself (Night peaked at 4-7 MB/s with 25 peers, 10-14 MB/s in Beta 4/9).
                        val slowSwarm = startedUp && rate < SLOW_SWARM_RATE
                        val ahead = if (!slowSwarm) KICK_ASK else (rate * ASK_AHEAD_MS / 1000).coerceIn(ASK_AHEAD_MIN, KICK_ASK)
                        val blocks = ((min(length - at, ahead) + 16 * 1024 - 1) / (16 * 1024)).toInt()
                        // P62: not while the player still waits on the seek piece: with 0.5 MB pieces "0 MB left"
                        // was true at once and the next piece went to TOP 0.2 s in (Beta 9 self-test 12-18).
                        if (holding && p == seekExactPiece && at - focusPos >= ASK_AHEAD_MIN) crossIntoHeld(p, at)
                        // P46: every peer, not the 8 fastest: with the seek piece by exact bytes the only
                        // thing wanted, these asks are all the peers get, and 8 peers' worth fell from
                        // 13 MB/s to 0.6 MB/s while playback stalled 10 s after skipping the intro (owner
                        // log 12-17 04:01). Each block still goes to the peer that should send it soonest.
                        TorrentEngine.requestBlocks(handle, p, block, blocks, KICK_PEERS)
                        if (p == seekExactPiece) askSeekExact(at)
                    }
                    if (holding) {
                        // Owner (12-15): the seek piece's bytes ahead first, then the next pieces at top
                        // priority up to the run-ahead point (focus lifts there: normal streaming).
                        // So wake once the seek piece is in from the play position to its end, or if
                        // nothing more of it came for a while (stuck: don't hold the rest back forever).
                        val sp = seekExactPiece
                        val pieceEnd = if (sp < 0) 0L else min(length, (sp + 1L) * pieceLength - fileOffset)
                        val readyTo = if (sp < 0) 0L else focusPos + readyAhead(focusPos, pieceEnd - focusPos)
                        if (readyTo > heldReadyTo) { heldReadyTo = readyTo; heldGrewAt = now }
                        // P66: also once 8 MB are in past the play position. Waiting for a 32 MB piece's end held the next
                        // piece 13.9 s, then the player waited on it from nothing (9.2 s stall, owner log 12-18 11:27).
                        if (sp < 0 || readyTo >= pieceEnd || readyTo - focusPos >= HOLD_WAKE_AHEAD || now - heldGrewAt > SEEK_HOLD_STUCK_MS) wakeHeld(true)
                    }
                }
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
        val range = indexRange
        val inExactIndex = range != null && position in range
        if (!inExactIndex) { playPosition = position; kickIfShort(piece) }
        if (focused && piece in focusAround..kickLast) {
            focusReadAt = System.currentTimeMillis()
            if (!inExactIndex) focusPos = position
        }
        // The player parses the index a few bytes per read: once its exact bytes are all on disk,
        // read them straight away. Asking libtorrent on each read (havePiece, block requests) made
        // 505 KB of index take 22.7 s (owner log 12-09 09:02).
        if (inExactIndex && (indexHere || indexReady().also { indexHere = it })) {
            readEarly += piece
            return min(maxLen.toLong(), range!!.last + 1 - position).toInt()
        }
        // The player parses an MKV's index a few bytes per read; checking libtorrent on each of
        // those made reading 300 KB of index take 5-7 s. A piece once here stays here.
        if (piece == lastHadPiece) {
            val end = (piece + 1) * pieceLength - fileOffset
            return min(maxLen.toLong(), min(end, length) - position).toInt()
        }
        if (!complete()) {
            // Reading inside an index being fetched by its exact bytes: no window or deadlines
            // there (those would make libtorrent fetch the whole 16 MB pieces around it).
            // Kick-start header/index step: just the blocks asked for, no window or focus.
            if (!inExactIndex && !kickIndex) moveWindow(piece)
            // The player is waiting on this exact piece right now: make it the most urgent.
            if (!handle.havePiece(piece)) {
                // After a jump focus is set around the estimated spot; if the player reads from
                // outside it (it often starts a little earlier), move it to where the player is.
                if (!inExactIndex && !kickIndex) {
                    // Two readers (the TV converter reads two spots at once) moved focus back and
                    // forth on every read (owner log 12-09 09:20). If the focus range was read
                    // from in the last 1.5 s, someone still plays there: add this spot instead.
                    val now = System.currentTimeMillis()
                    // A read inside a second spot is that reader, not a move (owner log 12-09 10:08:
                    // the player's 2.4 s wait at the MP4 index moved the focus off the start).
                    // P29: the first read after a jump is the player's real spot, not a second reader
                    // (GoT 49% seek: focus stayed on the estimate, 6.1 s; owner log 12-09 12:12).
                    if (focused && piece !in focusAround..kickLast && !inFocusSpot(piece)) {
                        // Only a read outside the focus uses it up: the old reader's last reads at the
                        // old spot took it, and the player became a "second reader" (GoT 14%, owner log 12-09 15:20).
                        val afterJump = jumpReadPending && now - jumpAskedAt < 5_000
                        jumpReadPending = false
                        // P32: the piece right after the focus is the player moving on, not a second
                        // reader (GoT: piece 974 after 973 was "also pieces 974 (second reader)").
                        val movingOn = piece == kickLast + 1
                        if (!afterJump && !movingOn && now - focusReadAt < 1_500) addToFocus(piece) else setFocus(false, piece)
                    } else if (focused && piece != focusAround && piece in focusAround..kickLast && !inFocusSpot(piece) &&
                        jumpReadPending && now - jumpAskedAt < 5_000) {
                        // P63: the jump's focus starts at the estimate's margin, before the player's spot (Charade
                        // 14%: pieces 538..569, the player at 565). Its pieces had the earlier deadlines and the player's
                        // came 3.3 s late at 4 MB/s (self-test 12-18 11:10). Start the focus at the player's piece.
                        jumpReadPending = false
                        setFocus(false, piece)
                    }
                    setFocus(true, piece)
                    // Focus may have been set at a jump before the player's exact spot was known.
                    if (focused && piece == focusAround && !resumeEnd(piece)) startSeekExact(piece)
                    if (piece != seekExactPiece) handle.setPieceDeadline(piece, 0)
                }
                // A paused torrent (e.g. seeding was stopped) would never deliver it.
                // Route resumes through the engine so Wi-Fi-only and user-pause policies win.
                val now = System.currentTimeMillis()
                if (now - lastResume > 5_000) {
                    lastResume = now
                    TorrentEngine.resumeStreamIfAllowed(infoHash, handle)
                }
                // Blocks already on disk can be read before the whole piece is in: with big
                // pieces (16 MB in the self-test's Breaking Bad) the player otherwise waited for
                // all of one to read its first few KB (21 s to start, 20 s to seek).
                val inPiece = fileOffset + position - piece.toLong() * pieceLength
                val early = if (Settings.current.partialPieces) ({ readyInPiece(piece, inPiece) > 0 }) else null
                val waitsInFocus = focused && piece in focusAround..kickLast
                if (waitsInFocus) waitingInFocus.incrementAndGet()
                try {
                    TorrentEngine.awaitPiece(handle, piece, early, fromBlock = (inPiece / (16 * 1024)).toInt()) { isClosed() || released }
                } finally {
                    if (waitsInFocus) waitingInFocus.decrementAndGet()
                }
                // Waiting on the focus counts as reading it (a long wait isn't "nobody plays here").
                if (focused && piece in focusAround..kickLast) focusReadAt = System.currentTimeMillis()
                if (!handle.havePiece(piece)) {
                    val ready = readyInPiece(piece, inPiece)
                    if (ready > 0) {
                        if (piece != lastEarlyPiece && piece != prevEarlyPiece) { prevEarlyPiece = lastEarlyPiece; lastEarlyPiece = piece; TorrentEngine.debug("STREAM") { "reading piece $piece before it's complete (${ready / 1024} KB ready from here)" } }
                        readEarly += piece
                        val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
                        return min(min(maxLen.toLong(), ready), min(pieceEndInFile, length) - position).toInt()
                    }
                }
            }
            // Focus lifts in watchFocus once the next 16 MB is in.
        }
        if (complete() || handle.havePiece(piece)) lastHadPiece = piece
        val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
        return min(maxLen.toLong(), min(pieceEndInFile, length) - position).toInt()
    }

    // ---- Data read before its piece was checked ----
    /** Pieces the player has read from before they were complete and checked. */
    private val readEarly = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    private val badRead = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * [piece] failed its hash check. If the player already read some of it early, what it has
     * (perhaps the index) may be wrong: [takeBadRead] tells it to load again from where it is.
     */
    fun onPieceFailed(piece: Int) {
        if (readEarly.remove(piece)) {
            badRead.set(true)
            TorrentEngine.note("STREAM", "$fileName: piece $piece failed its check after the player read part of it; the player reloads")
        }
    }

    /** True once after a piece the player read early failed its check. */
    fun takeBadRead(): Boolean = badRead.getAndSet(false)

    // ---- Exact index ranges: MP4 moov, MKV Cues (state declared near the top) ----
    /**
     * Block requests for file bytes [from, to). Their pieces must be wanted (libtorrent takes
     * no requests for a piece it isn't downloading, and focus pauses most of the file): a
     * paused one goes to low priority, so it's requestable without being fetched whole first.
     */
    private fun askFor(from: Long, to: Long) {
        runCatching {
            for (p in pieceAt(from)..pieceAt(to - 1)) {
                if (!handle.havePiece(p) && handle.piecePriority(p) == org.libtorrent4j.Priority.IGNORE) handle.piecePriority(p, org.libtorrent4j.Priority.LOW)
            }
        }
        TorrentEngine.requestRange(handle, fileOffset + from, fileOffset + to, pieceLength)
    }

    /** Whether all of [pos, pos + len) can be read now (pieces checked, or blocks written). */
    private fun bytesReady(pos: Long, len: Long): Boolean {
        if (complete()) return true
        val end = min(length, pos + len)
        var p = pos
        while (p < end) {
            val piece = pieceAt(p)
            val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
            val upTo = min(end, pieceEndInFile)
            if (!handle.havePiece(piece) && readyInPiece(piece, fileOffset + p - piece * pieceLength) < upTo - p) return false
            p = upTo
        }
        return true
    }

    /** Asks for [pos, pos + len) by blocks and waits for it, at most [timeoutMs]; the bytes or null. */
    private fun awaitBytes(pos: Long, len: Int, timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var asked = 0L
        while (!released) {
            if (bytesReady(pos, len.toLong())) {
                return runCatching {
                    java.io.RandomAccessFile(file, "r").use { f -> ByteArray(len).also { f.seek(pos); f.readFully(it) } }
                }.getOrNull()
            }
            val now = System.currentTimeMillis()
            if (now > deadline) return null
            if (now - asked >= 1_000) { asked = now; askFor(pos, pos + len) }
            Thread.sleep(100)
        }
        return null
    }

    /**
     * Fetches [r] by blocks until it's all here. Past [fallbackMs], also as whole pieces with
     * deadlines (peers that ignore block requests still get it there).
     */
    private fun fetchExactly(r: LongRange, what: String, fallbackMs: Long = 20_000) {
        val t0 = System.currentTimeMillis()
        var asked = 0L
        var fellBack = false
        TorrentEngine.debug("STREAM") { "$fileName: fetching just the $what, bytes ${r.first}..${r.last} (${(r.last - r.first + 1) / 1024} KB)" }
        while (!released && !bytesReady(r.first, r.last - r.first + 1)) {
            val now = System.currentTimeMillis()
            if (now - asked >= 1_000) { asked = now; askFor(r.first, r.last + 1) }
            if (!fellBack && now - t0 > fallbackMs) {
                fellBack = true
                TorrentEngine.debug("STREAM") { "$fileName: the $what is slow by blocks; asking for its pieces too" }
                runCatching { for ((k, p) in (pieceAt(r.first)..pieceAt(r.last)).withIndex()) if (!handle.havePiece(p)) handle.setPieceDeadline(p, 200 + k * 100) }
            }
            Thread.sleep(150)
        }
        if (!released) TorrentEngine.debug("STREAM") { "$fileName: $what here after ${System.currentTimeMillis() - t0}ms" }
    }

    /**
     * Walks an MP4's top-level boxes (each starts with its size and type) from the start of the
     * file to find its index (moov). Before the video data (mdat): it comes with the head,
     * nothing else to fetch. After it: just its bytes. Anything unexpected (a fragmented MP4, a
     * damaged header, a slow header): back to fetching the end of the file as before.
     */
    private fun locateMp4Index() {
        val t0 = System.currentTimeMillis()
        val found = runCatching { findMoov() }.getOrNull()
        if (released) return
        when {
            found == null -> {
                mp4Tail = Mp4Tail.PIECES
                prioritizeTail()
                TorrentEngine.debug("STREAM") { "$fileName: MP4 index not found from its headers; fetching the end of the file as before" }
            }
            found.isEmpty() -> {
                mp4Tail = Mp4Tail.NONE
                TorrentEngine.debug("STREAM") { "$fileName: MP4 index is at the start (found in ${System.currentTimeMillis() - t0}ms); nothing to fetch from the end" }
            }
            else -> {
                indexRange = found
                mp4Tail = Mp4Tail.EXACT
                TorrentEngine.debug("STREAM") { "$fileName: MP4 index at byte ${found.first}, ${(found.last - found.first + 1) / 1024} KB (found in ${System.currentTimeMillis() - t0}ms)" }
                fetchExactly(found, "MP4 index")
            }
        }
    }

    /** The moov box's bytes; [LongRange.EMPTY] when it comes before the video data; null if not found. */
    private fun findMoov(): LongRange? {
        var at = 0L
        var sawMdat = false
        var steps = 0
        while (at + 8 <= length && steps++ < 64) {
            val n = min(16L, length - at).toInt()
            // After the video data, the index is (nearly always) the last box: ask for all of the
            // end now, with its header, instead of the header first and the rest after it
            // (owner log 12-09 10:08: 2.4 s for the header, then 2.7 s for 2.3 MB).
            if (sawMdat && length - at <= MP4_TAIL_GUESS) askFor(at, length)
            // The first header comes with the head (fetched first anyway); later ones are one
            // block each, asked for directly.
            val h = awaitBytes(at, n, if (at == 0L) 20_000 else 10_000) ?: return null
            val size32 = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            if (!type.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == ' ' || it == '\u00A9' }) return null
            val size = when (size32) {
                1L -> if (n < 16) return null else (8 until 16).fold(0L) { a, i -> (a shl 8) or (h[i].toLong() and 0xFF) }
                0L -> length - at
                else -> size32
            }
            if (size < 8 || at + size > length) return null
            when (type) {
                "moov" -> return if (sawMdat) at until at + size else LongRange.EMPTY
                "mdat" -> sawMdat = true
                "moof" -> return null // fragmented: its index works differently
            }
            at += size
        }
        return null
    }

    /** The MKV index (Cues): its exact size from its own header at [indexAt], then just those bytes. */
    private fun fetchMkvIndexExactly() {
        val at = indexAt
        // Usually the index runs to (near) the end: ask for all of it with its header, rather
        // than waiting ~1 s for the 12-byte header first (P17).
        if (length - at <= 2L * 1024 * 1024) askFor(at, length)
        val h = awaitBytes(at, min(12L, length - at).toInt(), 10_000)
        val r = h?.let { cuesRange(it, at) }
        if (r == null) {
            TorrentEngine.debug("STREAM") { "$fileName: MKV index header not read; fetching its pieces as before" }
            fetchIndexPieces()
            return
        }
        // The index usually runs to (near) the end, and the player reads on to the end of the
        // file after it (tags): fetch and treat that whole tail as the index (asked for above).
        val whole = if (length - r.first <= 2L * 1024 * 1024) r.first until length else r
        indexRange = whole
        fetchExactly(whole, "MKV index")
        // Here while playing (kick-start focus on): its pieces sleep now, like the rest.
        if (focused && !kickIndex && !released) sleepPieces(pieceAt(whole.first)..pieceAt(whole.last))
    }

    private fun sleepPieces(pieces: IntRange) = synchronized(focusLock) {
        if (!focused) return@synchronized
        runCatching {
            for (p in pieces) if (p !in focusAround..kickLast && !handle.havePiece(p)) {
                handle.piecePriority(p, org.libtorrent4j.Priority.IGNORE)
                focusApplied?.let { if (p < it.size) it[p] = org.libtorrent4j.Priority.IGNORE }
            }
        }
    }

    /** From the bytes at [at]: the Cues element's range (ID 0x1C53BB6B, then its size). */
    private fun cuesRange(h: ByteArray, at: Long): LongRange? {
        if (h.size < 5 || (h[0].toInt() and 0xFF) != 0x1C || (h[1].toInt() and 0xFF) != 0x53 || (h[2].toInt() and 0xFF) != 0xBB || (h[3].toInt() and 0xFF) != 0x6B) return null
        val s0 = h[4].toInt() and 0xFF
        var len = 1
        while (len <= 8 && s0 and (0x80 shr (len - 1)) == 0) len++
        if (len > 8 || h.size < 4 + len) return null
        var size = (s0 and (0xFF shr len)).toLong()
        for (i in 1 until len) size = (size shl 8) or (h[4 + i].toLong() and 0xFF)
        val end = at + 4 + len + size
        if (size <= 0 || end > length) return null
        return at until end
    }

    @Volatile private var lastEarlyPiece = -1
    @Volatile private var prevEarlyPiece = -1
    @Volatile private var lastHadPiece = -1

    /**
     * How many bytes from [offset] (within [piece]) are already written to disk, block after
     * block with none missing, while the piece as a whole is still downloading. libtorrent
     * writes each 16 KB block as it arrives and reports which are written ("finished"). Read by
     * name, so a libtorrent4j difference can only turn early reads off, never break streaming.
     */
    private fun readyInPiece(piece: Int, offset: Long): Long = runCatching {
        // From libtorrent's block-finished alerts (its download queue can't be read through
        // libtorrent4j): the run of blocks from [offset] that arrived and have been written.
        val block = 16 * 1024
        val n = PieceTrace.readyBlocks(infoHash, piece, (offset / block).toInt())
        if (n <= 0) 0L else ((offset / block) + n) * block - offset
    }.getOrDefault(0L)

    @Volatile private var lastProgress = 0f

    data class Stats(
        val downloadRate: Int,
        val uploadRate: Int,
        val peers: Int,
        val fileProgress: Float,
        val bufferedAheadBytes: Long,
        val state: String = "",
        val tracker: String? = null,
        /** For the stats light ([StreamLight]): file size, seek index here, whole file here. */
        val fileLength: Long = 0,
        val indexReady: Boolean = false,
        val complete: Boolean = false,
    )

    fun stats(): Stats {
        if (released || !handle.isValid) return Stats(0, 0, 0, 0f, 0)
        val st = handle.status()
        // havePiece() is bounds-safe; the raw piece bitfield can be empty and crash natively.
        var ahead = pieceAt(readPosition)
        // P53: far enough to tell when a slow swarm has buffered enough to play to the end (GBs for a remux).
        val limit = min(lastPiece, ahead + 2048)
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
            fileLength = length,
            // Read-only checks of pieces already here (cheap); no effect on what's fetched.
            indexReady = completeCached || indexReady(),
            complete = completeCached || ahead > lastPiece && isComplete(),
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
        /**
         * How long the first read waits for an MKV's index before playing without it (P5). With
         * kick-start nothing else competes, so it normally arrives in a second or two; playing
         * without it means a reload later (8.6 s freeze, owner log 12-09 08:20).
         */
        private const val INDEX_FIRST_WAIT_MS = 10_000L
        /** Kick-start: read-ahead kept wanted while everything else sleeps (P19). */
        private const val KICK_AHEAD = 16L * 1024 * 1024
        private const val KICK_AHEAD_MAX = 64L * 1024 * 1024
        /** An MP4 index found this close to the end is asked for whole with its header (P27). */
        private const val MP4_TAIL_GUESS = 8L * 1024 * 1024
        /** P26c: bytes asked for ahead of the play position in the seek piece, each second. */
        private const val SEEK_EXACT_AHEAD = 4L * 1024 * 1024
        /** P45: asked for ahead of the first missing byte, every 0.25 s while focused. */
        private const val KICK_ASK = 8L * 1024 * 1024
        /** P60: the pump asks this long's worth of the torrent's download rate ahead, at least [ASK_AHEAD_MIN]. */
        private const val ASK_AHEAD_MS = 2000L
        /** P64: below this (once playing) the swarm counts as slow and the pump asks by rate (P60). */
        private const val SLOW_SWARM_RATE = 1536L * 1024
        /** P65: the seek piece's followers are held (P45) only when pieces are at least this big. */
        private const val HOLD_MIN_PIECE = 4L * 1024 * 1024
        /** P66: the held pieces wake once this much is in from the play position, even if the seek piece isn't all in. */
        private const val HOLD_WAKE_AHEAD = KICK_ASK
        /** P62: readable bytes ahead of the player before the next held piece opens to exact asks. */
        private const val ASK_AHEAD_MIN = 1L * 1024 * 1024
        private const val BLOCK = 16L * 1024
        /** P59: a read this close to the file's end is an index read (MKV Cues, MP4 moov at the end). */
        private const val INDEX_TAIL = 4L * 1024 * 1024
        /** P46: peers those asks are spread over (all of them, in practice). */
        private const val KICK_PEERS = 64
        /** P45: the pieces after the seek piece wake if nothing more of it came in for this long. */
        private const val SEEK_HOLD_STUCK_MS = 4_000L
        /** Header parts past this are left to the player (a Tags element after the video, say). */
        private const val HEADER_MAX = 32L * 1024 * 1024
        /** P31: fonts this big or more are skipped before playing. */
        private const val FONT_SKIP_MIN = 256L * 1024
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

    /**
     * Kick-start (P19): while the header and index come in, nothing else downloads; then
     * playing starts with only the next 16 MB wanted.
     */
    private fun hiddenIndexPatch(): MkvCues.Patch? {
        if (kickIndex) { setFocus(true, firstPiece); markExactOnly() }
        try { return headerAndIndex() } finally { endKickIndex() }
    }

    /**
     * Header and index step: their pieces are wanted (so block requests are taken and peers stay)
     * but libtorrent's own picker skips them (riptide.6), so only the exact bytes asked for come in,
     * not the other 16-32 MB of each piece.
     */
    private fun markExactOnly() {
        if (!kickIndex || released) return
        val header = firstPiece..pieceAt(min(length, headerBytes) - 1)
        val index = if (indexAt >= 0) pieceAt(indexAt)..lastPiece else IntRange.EMPTY
        TorrentEngine.setExactOnly(handle, (header + index).distinct().toIntArray())
        TorrentEngine.debug("STREAM") { "kick-start: pieces ${(header + index).distinct()} exact bytes only" }
    }

    /**
     * P31: set by the Android player's data source: an MKV's fonts are skipped while they download
     * (it hands them to libass once they're in). Off for VLC (Windows), which reads them itself.
     */
    @Volatile var skipFonts = false
    /** P31: the Attachments element (fonts), when it's skipped before playing; null if not. */
    @Volatile private var attachments: LongRange? = null
    @Volatile private var fontsOnDisk = false
    @Volatile private var fontWatch = false

    /**
     * P31: the Attachments element to skip while its bytes aren't all here: the data source
     * writes [MkvCues.SKIPPED_ID] over its ID and reads its body without waiting. Null once they're in.
     */
    fun fontSkip(): LongRange? {
        val a = attachments ?: return null
        if (fontsOnDisk) return null
        if (bytesReady(a.first, a.last + 1 - a.first)) { fontsOnDisk = true; return null }
        return a
    }

    /**
     * P31: playing has begun: fetch the skipped fonts now, and hand them to [onFonts] once they're
     * in (written as files under [dir], so the player can add them again after a reload).
     */
    fun fetchSkippedFonts(dir: File, onFonts: (List<File>) -> Unit) {
        val a = attachments ?: return
        if (fontWatch) return
        fontWatch = true
        Thread({
            var asked = 0L
            while (!released && handle.isValid) {
                if (bytesReady(a.first, a.last + 1 - a.first)) break
                val now = System.currentTimeMillis()
                // Asked again every 5 s: libtorrent drops requests for a piece focus has paused.
                if (now - asked > 5_000) { asked = now; askFor(a.first, a.last + 1) }
                runCatching { Thread.sleep(500) }
            }
            if (released) return@Thread
            fontsOnDisk = true
            val fonts = MkvCues.attachedFonts(file, a.first)
            val files = fonts.mapNotNull { (name, bytes) ->
                runCatching {
                    dir.mkdirs()
                    File(dir, name.replace(Regex("[^A-Za-z0-9._ -]"), "_")).also { it.writeBytes(bytes) }
                }.getOrNull()
            }
            TorrentEngine.debug("STREAM") { "fonts here: ${files.size} added to the subtitles (${(a.last + 1 - a.first) / 1024} KB)" }
            if (files.isNotEmpty()) onFonts(files)
        }, "stream-fonts").apply { isDaemon = true }.start()
    }

    /** Header bytes fetched with the index (256 KB, or to the end of the header parts, P23). */
    @Volatile private var headerBytes = 256L * 1024

    /**
     * P23: the rest of the header, fetched by exact bytes alongside the index. Anime MKVs carry
     * fonts there: 3.7 MB of One Piece header took 2.7 s after the index was in (owner log 12-09
     * 09:21). Step 1: the few bytes at each part's start (its size); step 2: up to the last part's end.
     */
    private inner class HeaderFetch(parts: List<Long>, private val from: Long, private val attachAt: Long) {
        private val starts = parts.filter { it < min(length, HEADER_MAX) }
        private var end = -1L
        /** P31: the fonts' bytes, not fetched (or waited for) before playing; empty if not skipped. */
        private var skip = LongRange.EMPTY
        init {
            for (p in starts) if (!bytesReady(p, 12)) askFor(p, min(length, p + 12))
        }

        /** True once the whole header is on disk (or there's nothing more to fetch). */
        fun ready(): Boolean {
            if (released) return true
            if (end < 0) {
                if (!starts.all { bytesReady(it, min(12L, length - it)) }) return false
                end = min(min(length, HEADER_MAX), starts.maxOfOrNull { MkvCues.elementEnd(file, it) ?: (it + 12) } ?: 0L)
                // P31: fonts (One Piece: 3.6 MB, 11 s to open on a slow swarm, owner log 12-09 15:17)
                // come after playing starts; the player skips them meanwhile (see [fontSkip]).
                // Its start may be in the bytes already read (One Piece: a few KB in, owner log 12-09 15:46):
                // only its ID and size are needed (fetched in step 1).
                val attachEnd = if (skipFonts && attachAt >= 0) MkvCues.elementEnd(file, attachAt) ?: -1L else -1L
                if (attachEnd - attachAt >= FONT_SKIP_MIN && attachEnd <= end) {
                    skip = (attachAt + 12) until attachEnd
                    attachments = attachAt until attachEnd
                    TorrentEngine.debug("STREAM") { "kick-start: fonts (${(attachEnd - attachAt) / 1024} KB) skipped until playing" }
                }
                if (end > from) {
                    TorrentEngine.debug("STREAM") { "kick-start: header to byte $end (${(end - from - (if (skip.isEmpty()) 0L else max(0L, min(end, skip.last + 1) - max(from, skip.first)))) / 1024} KB more) with the index" }
                    headerBytes = max(headerBytes, end)
                    markExactOnly()
                    if (skip.isEmpty()) askFor(from, end)
                    else {
                        if (skip.first > from) askFor(from, skip.first)
                        if (end > max(from, skip.last + 1)) askFor(max(from, skip.last + 1), end)
                    }
                }
            }
            if (end <= from) return true
            if (skip.isEmpty()) return bytesReady(from, end - from)
            val after = max(from, skip.last + 1)
            return (skip.first <= from || bytesReady(from, skip.first - from)) && (end <= after || bytesReady(after, end - after))
        }
    }

    private fun endKickIndex() {
        if (!kickIndex) return
        TorrentEngine.setExactOnly(handle, IntArray(0))
        kickIndex = false
        if (released) return
        setFocus(false, firstPiece)
        readPosition = 0
        playPosition = 0
        prioritizeHead()
        setFocus(true, firstPiece)
    }

    /** The header patch hiding the index; reads the header first (waiting for it if needed). */
    private fun headerAndIndex(): MkvCues.Patch? {
        var got = 0L
        val want = min(length, 256L * 1024)
        // The index's pointer is in the first few KB: look as each step arrives (16, 64, 256 KB)
        // instead of after all 256 KB, which took ~4 s on a slow start (P17).
        var step = min(want, 16L * 1024)
        var found: Pair<MkvCues.Patch, Long>?
        var r = MkvCues.Hidden.NONE
        while (true) {
            while (got < step && !released) got += awaitData(got, (step - got).toInt()) { released }.coerceAtLeast(0)
            if (released) return null
            r = MkvCues.hideIndex(file, if (got >= want) Long.MAX_VALUE else got)
            if (!r.needMore || got >= want) { found = r.found; break }
            step = min(want, step * 4)
        }
        if (found == null) {
            // Nothing to hide (the index comes first, or isn't pointed to): fetch the end as before.
            indexHidden = false
            prioritizeTail()
            return null
        }
        indexAt = found.second
        markExactOnly()
        val parts = r.parts
        // Index first (P5): its exact bytes are small, so ask for them now and give them a
        // moment. Arrived → the player gets the real index from the start, and a later seek or
        // cast doesn't need a reload (which stuttered). Not yet → play without it, as before;
        // the fetch carries on, so revealing it later is quick.
        if (exactRanges) {
            fetchIndex()
            // The rest of the header asked for at the same time, but not waited for: by exact
            // bytes alone 3.6 MB took 10 s (owner log 12-09 09:52, One Piece: 11 s to open). What
            // has come in by the time the index is here saves the player that much.
            val header = HeaderFetch(parts, got, r.attachments)
            val until = System.currentTimeMillis() + INDEX_FIRST_WAIT_MS
            while (!released && System.currentTimeMillis() < until && !(indexRange != null && indexReady())) { header.ready(); Thread.sleep(50) }
            if (!released && indexRange != null && indexReady()) {
                indexHidden = false
                TorrentEngine.debug("STREAM") { "$fileName: seek index fetched before playing (byte $indexAt)" }
                return MkvCues.patchFor(file, isComplete())
            }
        }
        TorrentEngine.debug("STREAM") { "$fileName: playing without the seek index for now (it's at byte $indexAt, piece ${pieceAt(indexAt)}); fetched once playing is steady" }
        return found.first
    }

    private fun isChecking(): Boolean = runCatching {
        val st = handle.status().state()
        st == org.libtorrent4j.TorrentStatus.State.CHECKING_FILES || st == org.libtorrent4j.TorrentStatus.State.CHECKING_RESUME_DATA
    }.getOrDefault(false)

    /**
     * P52 (storage limit smaller than the video): what the storage window may free. [pieces]: the
     * pieces wholly inside this file (the first and last are kept: they can hold other files'
     * bytes, and they hold the header and often the index). [keep]: never freed: header, index,
     * [backBytes] behind and [aheadBytes] ahead of where playback is, and second readers' spots.
     */
    internal class WindowInfo(val pieces: IntRange, val keep: Set<Int>, val playPiece: Int, val aheadEnd: Int)

    internal fun windowInfo(backBytes: Long, aheadBytes: Long): WindowInfo {
        val keep = HashSet<Int>()
        keep += firstPiece; keep += lastPiece
        keep += headerRange()
        indexRange?.let { keep += pieceAt(it.first)..pieceAt(it.last) }
        val pos = playPosition.coerceIn(0, max(0, length - 1))
        val aheadEnd = pieceAt(min(length - 1, pos + aheadBytes))
        keep += pieceAt(max(0, pos - backBytes))..aheadEnd
        focusSpots.forEach { keep += it }
        return WindowInfo((firstPiece + 1)..(lastPiece - 1), keep, pieceAt(pos), aheadEnd)
    }

    /** P52: the bytes of [piece] within this file, as file offsets (empty if none). */
    internal fun pieceFileRange(piece: Int): LongRange {
        val start = max(0L, piece * pieceLength - fileOffset)
        val end = min(length, (piece + 1L) * pieceLength - fileOffset)
        return start until end
    }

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
        IndexTrace.stop(this, "stream closed")
        wakeHead(); wakeAfterResume()
        VerboseLog.playbackEnd()
        if ((kickIndex || seekExactPiece >= 0) && handle.isValid) { TorrentEngine.setExactOnly(handle, IntArray(0)); seekExactPiece = -1 }
        if (focused) { released = false; setFocus(false, 0) }
        released = true
        // Only this file's deadlines: the next episode's prefetch (same torrent) keeps its own.
        if (handle.isValid) {
            val reset = resetDeadline
            if (reset == null) handle.clearPieceDeadlines() else for (p in firstPiece..lastPiece) runCatching { reset.invoke(handle, p) }
        }
    }

}

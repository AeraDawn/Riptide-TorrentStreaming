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
    @Volatile private var completeCached = false
    @Volatile private var lastResume = 0L
    private fun complete(): Boolean = completeCached || isComplete().also { if (it) completeCached = true }
    fun isComplete(): Boolean = completeCached || (!released && handle.isValid && (firstPiece..lastPiece).all { handle.havePiece(it) })
    @Volatile private var released = false
    @Volatile var readPosition = 0L
        private set

    /** Pieces covering the first few MB: the header plus the first seconds of video. */
    private val headPieces = (HEAD_BYTES / pieceLength).toInt().coerceIn(2, 24)

    init {
        // Fast start: fetch the very start of the file before anything else, in order, with
        // tight deadlines so libtorrent asks several peers for them at once.
        if (!complete()) {
            prioritizeHead()
            prioritizeTail()
        }
        TorrentEngine.debug("STREAM") { "opened ${fileName}: ${length}B, pieces $firstPiece..$lastPiece of ${pieceLength}B, window $windowPieces pieces, complete=${completeCached}, file=${file.absolutePath} exists=${file.exists()}" }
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
        val tailPieces = (TAIL_BYTES / pieceLength).toInt().coerceIn(1, 4)
        for (k in 0 until tailPieces) {
            val piece = lastPiece - k
            if (piece <= firstPiece + headPieces - 1) break
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 300 + k * 100)
        }
    }

    private fun pieceAt(filePos: Long): Int = ((fileOffset + filePos) / pieceLength).toInt()

    /** Called when the player opens the stream at a position (start or seek). */
    fun seekTo(position: Long) {
        readPosition = position
        TorrentEngine.debug("STREAM") { "seek to $position (piece ${pieceAt(position)}), window $windowStart..$windowEnd" }
        if (complete()) return
        // Already reading from here (the player reopens at the same place, or a second
        // connection reads nearby): keep the deadlines that are set.
        val piece = pieceAt(position)
        if (windowStart >= 0 && piece in windowStart..windowEnd) { moveWindow(piece); return }
        handle.clearPieceDeadlines()
        windowStart = -1
        moveWindow(pieceAt(position))
        // Opening (or re-reading the header) still needs the file's ends; keep them queued.
        if (pieceAt(position) <= firstPiece + headPieces) prioritizeHead()
        prioritizeTail()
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
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 150 + (piece - start) * 120)
        }
    }

    /**
     * Wait until data at [position] exists on disk and return how many bytes (≤ [maxLen])
     * can be read from there without crossing into a piece that may not be downloaded yet.
     */
    fun awaitData(position: Long, maxLen: Int, isClosed: () -> Boolean): Int {
        readPosition = position
        val piece = pieceAt(position)
        if (!complete()) {
            moveWindow(piece)
            // The player is waiting on this exact piece right now: make it the most urgent.
            if (!handle.havePiece(piece)) {
                handle.setPieceDeadline(piece, 0)
                // A paused torrent (e.g. seeding was stopped) would never deliver it.
                val now = System.currentTimeMillis()
                if (now - lastResume > 5_000) { lastResume = now; runCatching { handle.resume() } }
                TorrentEngine.awaitPiece(handle, piece) { isClosed() || released }
            }
        }
        val pieceEndInFile = (piece + 1) * pieceLength - fileOffset
        return min(maxLen.toLong(), min(pieceEndInFile, length) - position).toInt()
    }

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
        while (ahead <= limit && handle.havePiece(ahead)) ahead++
        val bufferedEnd = min(length, ahead.toLong() * pieceLength - fileOffset)
        val wanted = st.totalWanted()
        return Stats(
            downloadRate = st.downloadRate(),
            uploadRate = st.uploadRate(),
            peers = st.numPeers(),
            fileProgress = if (wanted > 0) st.totalWantedDone().toFloat() / wanted else 0f,
            bufferedAheadBytes = max(0, bufferedEnd - readPosition),
            state = runCatching { st.state().name.lowercase().replace('_', ' ') }.getOrDefault(""),
            tracker = TorrentEngine.trackerMessage(infoHash),
        )
    }

    /** Which parts of the file are downloaded, sampled into [segments] slots (for the seek bar). */
    fun pieceMap(segments: Int = 120): BooleanArray {
        if (released || !handle.isValid || length <= 0) return BooleanArray(segments)
        return BooleanArray(segments) { i ->
            val pos = ((i + 0.5) / segments * length).toLong().coerceIn(0, length - 1)
            runCatching { handle.havePiece(pieceAt(pos)) }.getOrDefault(false)
        }
    }

    companion object {
        private const val HEAD_BYTES = 6L * 1024 * 1024
        private const val TAIL_BYTES = 2L * 1024 * 1024
    }

    /** One line for the verbose log: where reading is, and what's downloaded around it. */
    fun debugState(): String {
        if (released || !handle.isValid) return "stream ${fileName}: released"
        val p = pieceAt(readPosition)
        var have = 0
        var firstMissing = -1
        for (i in p..min(lastPiece, p + windowPieces - 1)) {
            if (handle.havePiece(i)) have++ else if (firstMissing < 0) firstMissing = i
        }
        return "stream ${fileName}: read=$readPosition/$length piece=$p window=$windowStart..$windowEnd have=$have/$windowPieces firstMissing=$firstMissing " +
            "head=${(firstPiece..min(lastPiece, firstPiece + headPieces - 1)).count { handle.havePiece(it) }}/$headPieces tail=${handle.havePiece(lastPiece)} complete=$completeCached"
    }

    fun release() {
        released = true
        if (handle.isValid) handle.clearPieceDeadlines()
    }

}

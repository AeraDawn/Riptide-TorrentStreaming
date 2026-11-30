package com.example.torrentstream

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
    @Volatile private var released = false
    @Volatile var readPosition = 0L
        private set

    init {
        // Containers keep their index at the start (and for many MP4s, the end), so the
        // player needs those pieces before it can begin playing.
        handle.setPieceDeadline(firstPiece, 0)
        if (Settings.current.prioritizeEdges) {
            if (lastPiece != firstPiece) handle.setPieceDeadline(lastPiece, 500)
            if (lastPiece - 1 > firstPiece) handle.setPieceDeadline(lastPiece - 1, 600)
        }
    }

    private fun pieceAt(filePos: Long): Int = ((fileOffset + filePos) / pieceLength).toInt()

    /** Called when the player opens the stream at a position (start or seek). */
    fun seekTo(position: Long) {
        readPosition = position
        handle.clearPieceDeadlines()
        windowStart = -1
        moveWindow(pieceAt(position))
    }

    private fun moveWindow(start: Int) {
        if (start == windowStart) return
        windowStart = start
        val end = min(lastPiece, start + windowPieces - 1)
        for ((i, piece) in (start..end).withIndex()) {
            if (!handle.havePiece(piece)) handle.setPieceDeadline(piece, 150 + i * 120)
        }
    }

    /**
     * Wait until data at [position] exists on disk and return how many bytes (≤ [maxLen])
     * can be read from there without crossing into a piece that may not be downloaded yet.
     */
    fun awaitData(position: Long, maxLen: Int, isClosed: () -> Boolean): Int {
        readPosition = position
        val piece = pieceAt(position)
        moveWindow(piece)
        TorrentEngine.awaitPiece(handle, piece) { isClosed() || released }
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

    fun release() {
        released = true
        if (handle.isValid) handle.clearPieceDeadlines()
    }

}

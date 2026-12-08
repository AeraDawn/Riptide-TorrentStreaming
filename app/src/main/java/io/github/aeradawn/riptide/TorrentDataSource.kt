package io.github.aeradawn.riptide

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Media3 DataSource that reads a torrent file straight off disk, blocking on pieces that
 * haven't arrived yet. ExoPlayer runs reads on its loader thread and interrupts that
 * thread on seek/stop, which ends any wait.
 */
@UnstableApi
class TorrentDataSource(private val stream: TorrentStream) : BaseDataSource(false) {

    private var uri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var position = 0L
    private var bytesRemaining = 0L
    @Volatile private var closed = false
    /** Seek index added on the fly for MKVs that lack one (see [MkvCues]). */
    private var patch: MkvCues.Patch? = null
    private val virtualLength get() = stream.length + (patch?.extra ?: 0L)

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        closed = false
        transferInitializing(dataSpec)

        patch = stream.seekIndexPatch()
        position = dataSpec.position
        if (position > virtualLength) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            virtualLength - position
        }
        stream.seekTo(realOffset(position))
        TorrentEngine.debug("SOURCE") { "open ${dataSpec.uri.lastPathSegment} at $position len=${dataSpec.length} → $bytesRemaining (virtual ${virtualLength}, patch=${patch != null})" }
        opened = System.currentTimeMillis(); readTotal = 0

        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val want = min(length.toLong(), bytesRemaining).toInt()
        val p = patch
        val read: Int
        if (p != null && position >= p.insertAt && position < p.insertAt + p.extra) {
            // Inside the added index.
            val from = (position - p.insertAt).toInt()
            read = min(want, p.cues.size - from)
            System.arraycopy(p.cues, from, buffer, offset, read)
        } else {
            val real = realOffset(position)
            // Don't read across the point where the index is inserted.
            val cap = if (p != null && position < p.insertAt) min(want.toLong(), p.insertAt - position).toInt() else want
            val available = stream.awaitData(real, cap) { closed }
            val file = raf ?: RandomAccessFile(stream.file, "r").also { raf = it }
            file.seek(real)
            read = file.read(buffer, offset, available)
            if (read <= 0) throw IOException("Unexpected end of file at $real")
            // The Segment size in the header grows by the inserted bytes.
            if (p != null && p.headerPatch.isNotEmpty()) {
                for (i in p.headerPatch.indices) {
                    val at = p.headerPatchAt + i - real
                    if (at in 0 until read) buffer[offset + at.toInt()] = p.headerPatch[i]
                }
            }
        }

        position += read
        readTotal += read
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    private fun realOffset(virtual: Long): Long {
        val p = patch ?: return virtual
        return if (virtual < p.insertAt) virtual else virtual - p.extra
    }

    override fun getUri(): Uri? = uri

    private var opened = 0L
    private var readTotal = 0L

    override fun close() {
        if (!closed && opened > 0) TorrentEngine.debug("SOURCE") { "close at $position after ${readTotal}B in ${System.currentTimeMillis() - opened}ms" }
        closed = true
        try {
            raf?.close()
        } finally {
            raf = null
            if (uri != null) {
                uri = null
                transferEnded()
            }
        }
    }

    class Factory(private val stream: TorrentStream) : DataSource.Factory {
        override fun createDataSource(): DataSource = TorrentDataSource(stream)
    }
}

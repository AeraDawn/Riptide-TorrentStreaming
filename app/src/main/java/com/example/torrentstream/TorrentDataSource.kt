package com.example.torrentstream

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

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        closed = false
        transferInitializing(dataSpec)

        position = dataSpec.position
        if (position > stream.length) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            stream.length - position
        }
        stream.seekTo(position)

        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val want = min(length.toLong(), bytesRemaining).toInt()
        val available = stream.awaitData(position, want) { closed }

        val file = raf ?: RandomAccessFile(stream.file, "r").also { raf = it }
        file.seek(position)
        val read = file.read(buffer, offset, available)
        if (read <= 0) throw IOException("Unexpected end of file at $position")

        position += read
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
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

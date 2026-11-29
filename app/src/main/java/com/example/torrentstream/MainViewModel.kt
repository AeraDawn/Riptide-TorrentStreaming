package com.example.torrentstream

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.TorrentInfo

data class FileEntry(val index: Int, val path: String, val size: Long, val playable: Boolean)

sealed interface UiState {
    data object Idle : UiState
    data class Loading(val message: String) : UiState
    data class Files(
        val name: String,
        val files: List<FileEntry>,
        val isPrivate: Boolean,
        val trackers: List<String>,
        val opening: Int? = null,
    ) : UiState
    data class Error(val message: String) : UiState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow<UiState>(UiState.Idle)
    val state = _state.asStateFlow()

    private val _playEvents = Channel<Unit>(Channel.BUFFERED)
    val playEvents = _playEvents.receiveAsFlow()

    private var info: LoadedTorrent? = null

    fun openMagnet(link: String) {
        val magnet = link.trim()
        if (!magnet.startsWith("magnet:?")) {
            _state.value = UiState.Error("That doesn't look like a magnet link")
            return
        }
        load("Fetching torrent info from peers…") { TorrentEngine.fetchMetadata(magnet) }
    }

    fun openTorrentFile(uri: Uri) {
        load("Reading torrent file…") {
            withContext(Dispatchers.IO) {
                val bytes = getApplication<Application>().contentResolver
                    .openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Couldn't open the file")
                TorrentEngine.parseTorrentFile(bytes)
            }
        }
    }

    private fun load(message: String, block: suspend () -> LoadedTorrent) {
        viewModelScope.launch {
            _state.value = UiState.Loading(message)
            try {
                val t = block()
                info = t
                _state.value = UiState.Files(
                    name = t.info.name(),
                    files = listFiles(t.info),
                    isPrivate = TorrentEngine.isPrivate(t),
                    // Hosts only: announce URLs on private trackers contain your passkey.
                    trackers = t.trackers.mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.distinct(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = UiState.Error(e.message ?: e.toString())
            }
        }
    }

    fun play(entry: FileEntry) {
        val ti = info ?: return
        val current = _state.value as? UiState.Files ?: return
        viewModelScope.launch {
            _state.value = current.copy(opening = entry.index)
            try {
                TorrentEngine.openStream(ti, entry.index)
                if (Settings.current.keepSeeding) SeedService.start(getApplication())
                _playEvents.send(Unit)
                _state.value = current.copy(opening = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = UiState.Error(e.message ?: e.toString())
            }
        }
    }

    fun clearDownloads() {
        viewModelScope.launch(Dispatchers.IO) { TorrentEngine.clearDownloads() }
        info = null
        _state.value = UiState.Idle
    }

    private fun listFiles(ti: TorrentInfo): List<FileEntry> {
        val fs = ti.files()
        return (0 until fs.numFiles())
            .map { i -> FileEntry(i, fs.filePath(i), fs.fileSize(i), isPlayable(fs.fileName(i))) }
            .filterNot { it.path.startsWith(".pad") || it.path.contains("/.pad/") }
            .sortedWith(compareByDescending<FileEntry> { it.playable }.thenByDescending { it.size })
    }

    private fun isPlayable(name: String) =
        name.substringAfterLast('.', "").lowercase() in MEDIA_EXTENSIONS

    companion object {
        private val MEDIA_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "ts", "avi", "3gp", "flv",
            "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav",
        )
    }
}

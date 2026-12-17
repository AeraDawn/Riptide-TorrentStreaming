package io.github.aeradawn.riptide

/** Live view of every torrent the app is downloading or seeding (Settings → Transfers). */
object Transfers {
    data class Transfer(
        val hash: String,
        val name: String,
        val state: String,
        /** Of the files being downloaded, 0..1. */
        val progress: Float,
        val downRate: Int,
        val upRate: Int,
        val downloaded: Long,
        val wanted: Long,
        val uploaded: Long,
        val peers: Int,
        val seeds: Int,
        /** Seconds until downloaded, or null when not downloading. */
        val etaSeconds: Long?,
        val paused: Boolean,
        val pinned: Boolean,
        val streaming: Boolean,
        /** Shared from the cache (passive seeding): nothing is being downloaded for it. */
        val fromCache: Boolean = false,
        /** The files it's downloading or sharing (name, bytes here, file size). */
        val files: List<Triple<String, Long, Long>> = emptyList(),
        /** Where it comes from: its tracker's host (T2). */
        val source: String = "",
        val isPrivate: Boolean = false,
    ) {
        /** "tracker.example · Private" */
        val sourceLabel: String get() = "$source · ${if (isPrivate) "Private" else "Public"}"
        val ratio: Double get() = if (downloaded > 0) uploaded.toDouble() / downloaded else 0.0
        val finished: Boolean get() = wanted > 0 && downloaded >= wanted
    }

    /** Torrents paused from the Transfers screen. */
    private val userPaused = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun list(): List<Transfer> {
        val streaming = TorrentEngine.currentStream?.infoHash
        return TorrentEngine.managedTorrents().mapNotNull { (hash, th) ->
            val st = runCatching { th.status() }.getOrNull() ?: return@mapNotNull null
            // The torrent being played: counted by its files, not by the pieces wanted right now.
            // While the player waits (kick-start) only the next ~16 MB is wanted, then the whole
            // file again: progress jumped 83% → 45% → 3% and the label flipped Streaming/Seeding
            // as focus came and went (owner log 12-12 05:29).
            val byFile = if (hash == streaming) wantedFiles(th) else null
            val wanted = byFile?.second ?: st.totalWanted()
            val done = byFile?.first ?: st.totalWantedDone()
            val down = st.downloadRate()
            val paused = hash in userPaused || TorrentStore.isDone(hash)
            Transfer(
                hash = hash,
                name = runCatching { st.name() }.getOrNull()?.ifBlank { null } ?: hash.take(8),
                state = when {
                    paused -> "Paused"
                    hash == streaming && done < wanted -> "Streaming"
                    else -> runCatching { st.state().name }.getOrDefault("").let { s ->
                        when (s) {
                            "DOWNLOADING" -> "Downloading"
                            "SEEDING", "FINISHED" -> "Seeding"
                            "CHECKING_FILES", "CHECKING_RESUME_DATA" -> "Checking"
                            "DOWNLOADING_METADATA" -> "Getting info"
                            else -> s.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                        }
                    }
                },
                progress = if (wanted > 0) (done.toFloat() / wanted).coerceIn(0f, 1f) else 0f,
                downRate = if (paused) 0 else down,
                upRate = if (paused) 0 else st.uploadRate(),
                downloaded = done,
                wanted = wanted,
                uploaded = maxOf(TorrentStore.uploaded(hash), st.totalUpload()),
                peers = st.numPeers(),
                seeds = st.numSeeds(),
                etaSeconds = if (!paused && down > 0 && done < wanted) (wanted - done) / down else null,
                paused = paused,
                pinned = DownloadPins.isPinnedTorrent(hash),
                streaming = hash == streaming,
                fromCache = wanted == 0L && hash != streaming,
                files = filesOf(th),
                source = TorrentEngine.sourceOf(hash),
                isPrivate = TorrentEngine.isPrivateHash(hash),
            )
        }.sortedWith(compareByDescending<Transfer> { it.streaming }.thenByDescending { it.downRate + it.upRate }.thenBy { it.name.lowercase() })
    }

    /**
     * Files of [th] it's downloading or sharing: any with data on this device, and any it's set
     * to download; largest share first.
     */
    // Looked up once (getMethods() copies the whole list on every call; this runs every second).
    private val progressMethod by lazy { org.libtorrent4j.TorrentHandle::class.java.methods.firstOrNull { it.name == "fileProgress" && it.parameterCount == 0 } }
    private val prioritiesMethod by lazy { org.libtorrent4j.TorrentHandle::class.java.methods.firstOrNull { it.name == "filePriorities" && it.parameterCount == 0 } }

    /**
     * P47: bytes done and wanted, by the files set to download for the torrent being streamed. Kick-start
     * wants only a few pieces, so libtorrent says "finished" every few seconds while it streams (owner log
     * 12-17 05:14: ~15 flips in 2 min); the seeding clock and ratio must not start from that.
     * Every other torrent: libtorrent's own wanted/done.
     */
    fun completion(hash: String, th: org.libtorrent4j.TorrentHandle, st: org.libtorrent4j.TorrentStatus): Pair<Long, Long> =
        (if (hash == TorrentEngine.currentStream?.infoHash) wantedFiles(th) else null) ?: (st.totalWantedDone() to st.totalWanted())

    /** Really finished (P47): its wanted files are all here, not just the pieces a kick-start wants right now. */
    fun isFinished(hash: String, th: org.libtorrent4j.TorrentHandle, st: org.libtorrent4j.TorrentStatus): Boolean {
        if (hash != TorrentEngine.currentStream?.infoHash) return st.isFinished
        val (done, wanted) = wantedFiles(th) ?: return st.isFinished
        return wanted > 0 && done >= wanted
    }

    /** Bytes here and total size of the files set to download (file priorities, which focus leaves alone); null if unknown. */
    private fun wantedFiles(th: org.libtorrent4j.TorrentHandle): Pair<Long, Long>? = runCatching {
        val fs = th.torrentFile()?.files() ?: return null
        val have = progressMethod?.invoke(th) as? LongArray ?: return null
        val prios = prioritiesMethod?.invoke(th) as? Array<*> ?: return null
        var got = 0L
        var size = 0L
        for (i in 0 until fs.numFiles()) {
            if ((prios.getOrNull(i) as? org.libtorrent4j.Priority ?: org.libtorrent4j.Priority.IGNORE) == org.libtorrent4j.Priority.IGNORE) continue
            got += have.getOrNull(i) ?: 0L
            size += fs.fileSize(i)
        }
        if (size > 0) got.coerceAtMost(size) to size else null
    }.getOrNull()

    private fun filesOf(th: org.libtorrent4j.TorrentHandle): List<Triple<String, Long, Long>> = runCatching {
        val fs = th.torrentFile()?.files() ?: return emptyList()
        // Looked up by name: the exact overloads differ between libtorrent4j versions.
        val have = progressMethod?.invoke(th) as? LongArray
        val prios = runCatching { prioritiesMethod?.invoke(th) as? Array<*> }.getOrNull()
        (0 until fs.numFiles()).mapNotNull { i ->
            val got = have?.getOrNull(i) ?: 0L
            val wanted = (prios?.getOrNull(i) as? org.libtorrent4j.Priority)?.let { it != org.libtorrent4j.Priority.IGNORE } ?: false
            if (got <= 0 && !wanted) null else Triple(fs.filePath(i).substringAfterLast('/'), got, fs.fileSize(i))
        }.sortedByDescending { it.second }
    }.getOrDefault(emptyList())

    fun isUserPaused(hash: String) = hash in userPaused

    fun pause(hash: String) {
        userPaused += hash
        TorrentEngine.managedTorrents()[hash]?.pause()
    }

    fun resume(hash: String) {
        userPaused -= hash
        TorrentStore.load(hash)?.let { t -> TorrentStore.files(hash).firstOrNull()?.toIntOrNull()?.let { TorrentStore.remember(t, it) } } // clears "done"
        TorrentEngine.managedTorrents()[hash]?.resume()
    }
}

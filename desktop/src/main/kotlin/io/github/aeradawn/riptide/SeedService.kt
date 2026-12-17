package io.github.aeradawn.riptide

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Keeps torrents downloading/seeding in the background until each one reaches the
 * configured ratio or seeding time: what private trackers expect to avoid hit-and-runs.
 * On Windows this runs while the app is open (the window can be minimised to the tray).
 */
object SeedService {
    private var passiveTick = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val lastSessionUpload = mutableMapOf<String, Long>()

    /** One-line summary for the sidebar and tray, or null when nothing is sharing. */
    val status = MutableStateFlow<String?>(null)

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            if (!CrashLog.previousRunCrashed) { TorrentEngine.restoreSaved(); TorrentEngine.seedCached() }
            loop()
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        status.value = null
        TorrentEngine.stopAll()
    }

    private suspend fun CoroutineScope.loop() {
        while (isActive) {
            val s = Settings.current
            val now = System.currentTimeMillis()
            val streamingHash = TorrentEngine.currentStream?.infoHash
            var active = 0
            var seeding = 0
            var up = 0L
            var down = 0L

            for ((hash, th) in TorrentEngine.managedTorrents()) {
                // Never stopped: sharing the cache, or a private torrent with "seed private forever" (T2).
                val passive = s.sharesCache || (s.seedPrivateForever && TorrentEngine.isPrivateHash(hash))
                if (TorrentStore.isDone(hash) && !passive) continue
                val st = runCatching { th.status() }.getOrNull() ?: continue
                val sessionUp = st.totalUpload()
                val prev = lastSessionUpload[hash] ?: 0L
                if (sessionUp >= prev) TorrentStore.addUploaded(hash, sessionUp - prev)
                lastSessionUpload[hash] = sessionUp

                // P47: by its files, not libtorrent's "finished" (a kick-start's few pieces in).
                if (Transfers.isFinished(hash, th, st)) {
                    val start = TorrentStore.seedStart(hash) ?: now.also { TorrentStore.setSeedStart(hash, it) }
                    val ratio = TorrentStore.uploaded(hash).toDouble() / max(1L, Transfers.completion(hash, th, st).first)
                    val ratioMet = s.seedRatio > 0 && ratio >= s.seedRatio
                    val timeMet = s.seedHours > 0 && now - start >= s.seedHours * 3_600_000L
                    if ((ratioMet || timeMet) && hash != streamingHash && !passive) {
                        th.pause()
                        TorrentStore.markDone(hash)
                        if (s.deleteAfterSeeding && !(s.keepDownloads && DownloadPins.isPinnedTorrent(hash))) TorrentEngine.deleteData(hash)
                        continue
                    }
                    seeding++
                }
                active++
                up += st.uploadRate()
                down += st.downloadRate()
            }
            runCatching { TorrentEngine.enforceStorageLimit(keepHash = streamingHash) }
            // Passive seeding: pick up anything newly cached every few minutes.
            if (s.sharesCache && ++passiveTick % 60 == 0) runCatching { TorrentEngine.seedCached() }

            if (active == 0 && streamingHash == null) {
                status.value = null
                job = null
                return
            }
            status.value = buildString {
                append("$active torrent${if (active == 1) "" else "s"}")
                if (seeding > 0) append(" ($seeding seeding)")
                append(" · ↑ ${formatBytes(up)}/s · ↓ ${formatBytes(down)}/s")
            }
            delay(5_000)
        }
    }
}

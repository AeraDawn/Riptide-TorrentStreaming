package io.github.aeradawn.riptide

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Keeps torrents downloading/seeding in the background until each one reaches the
 * configured ratio or seeding time — what private trackers expect to avoid hit-and-runs.
 */
class SeedService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val lastSessionUpload = mutableMapOf<String, Long>()
    // Null until the first poll, so a recreated service reapplies the engine's network policy.
    private var networkPaused: Boolean? = null
    private var offWifiPolls = 0
    private var passiveTick = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            TorrentEngine.stopAll()
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("Starting…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (job == null) {
            job = scope.launch {
                // After a crash, don't automatically resume torrents: if resuming is what
                // crashes, that would crash the app again on every launch.
                if (!CrashLog.previousRunCrashed) { TorrentEngine.restoreSaved(); TorrentEngine.seedCached() }
                loop()
            }
        }
        return START_NOT_STICKY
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

                // Persist upload across restarts (status totals reset when re-added).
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

            // Wi-Fi only: pause on mobile data, pick up again on Wi-Fi. Apply the policy
            // on the first poll too: the service may have been recreated while the engine lives on.
            val unmetered = TorrentEngine.onUnmeteredNetwork()
            // Only after ~10 s off Wi-Fi: a Wi-Fi blip of a few seconds (no active network) paused
            // everything and the playing torrent lost all its peers (back after ~6 s). Wi-Fi back: at once.
            offWifiPolls = if (s.wifiOnly && !unmetered) offWifiPolls + 1 else 0
            val blocked = s.wifiOnly && (offWifiPolls >= 3 || (TorrentEngine.networkPaused && !unmetered))
            if (blocked != networkPaused) {
                networkPaused = blocked
                val policy = when {
                    !s.wifiOnly -> "disabled"
                    blocked -> "paused (network is metered or unavailable)"
                    else -> "allowed (unmetered network)"
                }
                TorrentEngine.note("NETWORK", "Wi-Fi-only policy: $policy")
                TorrentEngine.setNetworkPaused(blocked)
            }

            if (active == 0 && streamingHash == null) {
                stopSelf()
                return
            }
            val text = buildString {
                append("$active torrent${if (active == 1) "" else "s"}")
                if (seeding > 0) append(" ($seeding seeding)")
                append(" · ↑ ${formatBytes(up)}/s · ↓ ${formatBytes(down)}/s")
            }
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
            delay(5_000)
        }
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Seeding", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 0, Intent(this, SeedService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Riptide")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop sharing", stop)
            .build()
    }

    // Android 15 caps dataSync foreground services at ~6h/day.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "seeding"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "stop"

        fun start() = start(Platform.context)

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SeedService::class.java))
        }
    }
}

package io.github.aeradawn.riptide

import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * All-time totals of data downloaded and uploaded (across app restarts), for the
 * Downloads screen. Counted from the torrent session's own totals every few seconds.
 */
object LifetimeStats {
    @Volatile var downloaded = 0L
        private set
    @Volatile var uploaded = 0L
        private set
    val ratio: Double get() = if (downloaded > 0) uploaded.toDouble() / downloaded else 0.0

    private var file: File? = null
    private var lastDown = 0L
    private var lastUp = 0L
    private var started = false

    @Synchronized
    fun start(store: File, totals: () -> Pair<Long, Long>) {
        if (started) return
        started = true
        file = store
        runCatching {
            val j = JSONObject(store.readText())
            downloaded = j.optLong("downloaded")
            uploaded = j.optLong("uploaded")
        }
        thread(isDaemon = true, name = "lifetime-stats") {
            var sinceSave = 0
            while (true) {
                Thread.sleep(5_000)
                runCatching {
                    val (d, u) = totals()
                    // The session's counters start at 0 each launch; only count what's new.
                    val dd = if (d >= lastDown) d - lastDown else d
                    val du = if (u >= lastUp) u - lastUp else u
                    lastDown = d; lastUp = u
                    if (dd > 0 || du > 0) {
                        downloaded += dd; uploaded += du
                        if (++sinceSave >= 3) { save(); sinceSave = 0 }
                    }
                }
            }
        }
    }

    @Synchronized
    fun save() {
        val f = file ?: return
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("downloaded", downloaded).put("uploaded", uploaded).toString())
            tmp.renameTo(f) || run { f.writeText(tmp.readText()); tmp.delete() }
        }
    }

    fun reset() { downloaded = 0; uploaded = 0; save() }
}

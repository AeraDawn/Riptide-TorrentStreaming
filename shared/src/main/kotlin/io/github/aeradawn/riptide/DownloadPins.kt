package io.github.aeradawn.riptide

import org.json.JSONArray
import java.io.File

/**
 * Videos you chose to download (an episode, a season, a show or a film), as "hash:fileIndex".
 * With "Keep downloads" on (Settings → Storage), their torrents are never deleted to stay
 * under the storage limit, and aren't deleted after seeding.
 */
object DownloadPins {
    private val pins = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var loaded = false
    private val file get() = File(TorrentEngine.saveDir.absoluteFile.parentFile ?: TorrentEngine.saveDir, "downloads-pinned.json")

    /** Bumped on every change, so screens can refresh. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    private fun ensure() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching { val a = JSONArray(file.readText()); for (i in 0 until a.length()) pins += a.getString(i) }
            loaded = true
        }
    }

    private fun save() {
        runCatching { file.writeText(JSONArray(pins.toList()).toString()) }
        version.value++
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    fun isPinned(hash: String, index: Int): Boolean { ensure(); return "$hash:$index" in pins }
    fun hashes(): Set<String> { ensure(); return pins.map { it.substringBefore(':') }.toSet() }
    fun files(hash: String): List<Int> { ensure(); return pins.filter { it.startsWith("$hash:") }.mapNotNull { it.substringAfter(':').toIntOrNull() } }
    fun all(): Set<String> { ensure(); return pins.toSet() }
    fun isPinnedTorrent(hash: String): Boolean { ensure(); return pins.any { it.startsWith("$hash:") } }

    fun pin(videos: List<VideoEntity>) { ensure(); videos.forEach { pins += "${it.infoHash}:${it.fileIndex}" }; save() }
    fun unpin(videos: List<VideoEntity>) { ensure(); videos.forEach { pins -= "${it.infoHash}:${it.fileIndex}" }; save() }

    /**
     * Cancel/remove downloads: unpin [videos] and stop the torrent fetching whatever of them is
     * still missing (also when they were part of a bigger batch).
     */
    suspend fun cancel(videos: List<VideoEntity>) {
        unpin(videos)
        for ((hash, vs) in videos.groupBy { it.infoHash }) {
            runCatching { TorrentEngine.stopDownloading(hash, vs.map { it.fileIndex }) }
                .onFailure { TorrentEngine.note("APP", "Couldn't stop downloading ${hash.take(8)}: ${it.message}") }
        }
    }
    fun forgetTorrent(hash: String) { ensure(); if (pins.removeIf { it.startsWith("$hash:") }) save() }

    /** Download [videos] in the background and keep them. */
    suspend fun download(videos: List<VideoEntity>) {
        if (videos.isEmpty()) return
        pin(videos)
        for ((hash, vs) in videos.groupBy { it.infoHash }) {
            runCatching { TorrentEngine.downloadFiles(hash, vs.map { it.fileIndex }) }
                .onFailure { TorrentEngine.note("APP", "Couldn't start downloading ${hash.take(8)}: ${it.message}") }
        }
    }
}

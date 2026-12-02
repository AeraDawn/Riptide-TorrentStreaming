package io.github.aeradawn.riptide

/**
 * Prepare episodes ahead (Settings → Streaming; off by default): while an episode plays, the
 * start and end of the next unwatched episodes are downloaded in the background, so they begin
 * almost at once. How many: a number of episodes (3 by default), the rest of the season, or
 * every unwatched episode of the show. Which files have been prepared is kept here, for the
 * space they take (Settings → Storage).
 */
object PrepareAhead {
    private val prefs by lazy { Prefs("prepared") }

    /** Prepared files, as "hash:fileIndex". */
    fun entries(): Set<String> = prefs.getStringSet("files", emptySet()).orEmpty()

    private fun save(set: Set<String>) = prefs.edit().putStringSet("files", set).apply()

    /** Called once the video ([hash], [fileIndex]) has a good start. */
    suspend fun afterStart(hash: String, fileIndex: Int) {
        val mode = Settings.current.prepareAhead
        if (mode == "OFF") return
        val current = Library.videoAt(hash, fileIndex) ?: return
        if (current.episode == null) return // a film: nothing comes next
        val order = compareBy<VideoEntity>({ it.season ?: 0 }, { it.episode ?: 0 })
        // One copy of each unwatched episode (the one in this torrent when there are several).
        val unwatched = Library.videosOf(listOf(current.mediaId))
            .filter { it.episode != null && !it.watched && !(it.infoHash == hash && it.fileIndex == fileIndex) }
            .groupBy { (it.season ?: 0) to it.episode }.values
            .map { copies -> copies.firstOrNull { it.infoHash == hash } ?: copies.first() }
            .sortedWith(order)
        val after = unwatched.filter { order.compare(it, current) > 0 }
        val targets = when (mode) {
            "SEASON" -> after.filter { it.season == current.season }
            "SHOW" -> after + unwatched.filter { order.compare(it, current) < 0 }
            else -> after.take(Settings.current.prepareCount.coerceAtLeast(1))
        }
        // Forget prepared files that have since been watched or removed.
        val keep = Library.videosOf(listOf(current.mediaId)).filter { !it.watched }.map { "${it.infoHash}:${it.fileIndex}" }.toSet()
        val set = entries().filter { e -> e in keep || !e.startsWith(hash) }.toMutableSet()
        var pieces = 0
        for (v in targets) {
            pieces += runCatching { TorrentEngine.prepareFile(v.infoHash, v.fileIndex) }.getOrDefault(0)
            set += "${v.infoHash}:${v.fileIndex}"
        }
        save(set)
        if (targets.isNotEmpty()) TorrentEngine.note("APP", "Preparing ${targets.size} episode${if (targets.size == 1) "" else "s"} ahead ($pieces piece${if (pieces == 1) "" else "s"} to fetch)")
    }

    /** Prepared episodes and the bytes they take on disk (for loaded torrents). */
    fun usage(): Pair<Int, Long> {
        val e = entries()
        return e.size to runCatching { TorrentEngine.preparedBytes(e) }.getOrDefault(0L)
    }

    /** Forget the list (the pieces stay until the cache is cleaned up). */
    fun forget() = save(emptySet())
}

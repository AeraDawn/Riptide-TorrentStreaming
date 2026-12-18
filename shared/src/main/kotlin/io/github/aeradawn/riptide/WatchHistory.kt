package io.github.aeradawn.riptide

import java.util.concurrent.ConcurrentHashMap

/**
 * What you've watched of a title, kept after its torrents are gone: watched marks, where you
 * stopped, when you last played. Saved whenever videos leave the library (a torrent removed,
 * the whole title removed) and put back on the matching episode or film when a torrent for it
 * is added again, whatever torrent that is.
 *
 * Keyed by the title's IMDb id (or its detected name when it was never matched), then by
 * "season:episode" for an episode or "film" for a film.
 */
object WatchHistory {

    data class Mark(val watched: Boolean, val positionMs: Long, val durationMs: Long, val lastPlayedAt: Long)

    private val file get() = java.io.File(Platform.dataDir, "watch-history.json")

    private val marks: ConcurrentHashMap<String, ConcurrentHashMap<String, Mark>> by lazy {
        val map = ConcurrentHashMap<String, ConcurrentHashMap<String, Mark>>()
        runCatching {
            val j = org.json.JSONObject(SafeFiles.readable(file)?.readText() ?: return@runCatching)
            for (title in j.keys()) {
                val o = j.getJSONObject(title)
                val inner = ConcurrentHashMap<String, Mark>()
                for (k in o.keys()) {
                    val m = o.getJSONObject(k)
                    inner[k] = Mark(m.optBoolean("w"), m.optLong("p"), m.optLong("d"), m.optLong("t"))
                }
                map[title] = inner
            }
        }
        map
    }

    internal fun titleKey(m: MediaEntity): String = m.imdbId ?: ("name:" + NameParser.normalize(m.detectedTitle.ifBlank { m.title }))

    internal fun videoKey(m: MediaEntity, v: VideoEntity): String? = when {
        m.kind == Kind.MOVIE -> "film"
        v.episode != null -> "${v.season ?: 1}:${v.episode}"
        else -> null
    }

    /** Keeps what's been watched of these videos (about to leave the library). */
    fun remember(m: MediaEntity?, videos: Collection<VideoEntity>) {
        if (m == null) return
        val inner = marks.getOrPut(titleKey(m)) { ConcurrentHashMap() }
        var changed = false
        for (v in videos) {
            if (!v.watched && v.positionMs <= 0 && v.lastPlayedAt <= 0) continue
            val k = videoKey(m, v) ?: continue
            val old = inner[k]
            // Another copy of the same episode may have been further along: keep the newest.
            if (old != null && old.lastPlayedAt > v.lastPlayedAt && !(v.watched && !old.watched)) continue
            inner[k] = Mark(v.watched || (old?.watched == true && v.positionMs <= 0), v.positionMs, v.durationMs, maxOf(v.lastPlayedAt, old?.lastPlayedAt ?: 0))
            changed = true
        }
        if (changed) save()
    }

    /** A watched mark kept for an episode no torrent has now (for its greyed row). */
    fun mark(m: MediaEntity, season: Int, episode: Int): Mark? = marks[titleKey(m)]?.get("$season:$episode")

    /**
     * Puts kept marks back on [mediaId]'s videos that have none of their own (a torrent added
     * again). Run once the episodes have their final numbers (after matching).
     */
    suspend fun restore(mediaId: Long) {
        val dao = Library.dao
        val m = dao.mediaNow(mediaId) ?: return
        val inner = marks[titleKey(m)] ?: m.imdbId?.let { _ ->
            // Kept before it was matched, under its name.
            marks["name:" + NameParser.normalize(m.detectedTitle.ifBlank { m.title })]
        } ?: return
        if (inner.isEmpty()) return
        var latest = 0L
        libraryBatch {
            for (v in dao.videosForNow(mediaId)) {
                if (v.watched || v.positionMs > 0) continue
                val k = videoKey(m, v) ?: continue
                val mark = inner[k] ?: continue
                dao.saveProgress(v.infoHash, v.fileIndex, if (mark.watched) 0 else mark.positionMs, mark.durationMs, mark.watched, mark.lastPlayedAt)
                latest = maxOf(latest, mark.lastPlayedAt)
            }
            if (latest > m.lastPlayedAt) dao.touchMedia(mediaId, latest)
        }
    }

    /** H7: every kept mark, title → (video key → mark), for Drive sync. */
    internal fun all(): Map<String, Map<String, Mark>> = marks.mapValues { (_, inner) -> HashMap(inner) }

    /** H7: a mark from another device, for a video this library doesn't have ([mark] null: forget it). */
    internal fun put(title: String, key: String, mark: Mark?) {
        if (mark == null) {
            if (marks[title]?.remove(key) == null) return
        } else {
            marks.getOrPut(title) { ConcurrentHashMap() }[key] = mark
        }
        save()
    }

    private fun save() {
        runCatching {
            val j = org.json.JSONObject()
            for ((title, inner) in marks) {
                if (inner.isEmpty()) continue
                val o = org.json.JSONObject()
                for ((k, mk) in inner) o.put(k, org.json.JSONObject().put("w", mk.watched).put("p", mk.positionMs).put("d", mk.durationMs).put("t", mk.lastPlayedAt))
                j.put(title, o)
            }
            SafeFiles.write(file, j.toString())
        }
    }
}

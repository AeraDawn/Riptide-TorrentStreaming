package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The same episode (or film) added more than once, from different torrents.
 *
 * For each episode one copy is kept, chosen in this order: from the torrent that covers the
 * most of the show (a season pack beats single episodes), the one you've watched or started,
 * the one already downloaded, then the newest torrent. Removing duplicates then:
 *  - removes torrents none of whose videos are kept (and their downloaded data);
 *  - hides the extra copies inside torrents that are kept for other episodes.
 * Watched marks and resume points move to the kept copy.
 */
object Duplicates {
    data class Plan(
        /** Whole torrents to remove (hash to name). */
        val torrents: List<Pair<String, String>>,
        /** Extra copies to hide inside torrents that stay. */
        val hidden: List<VideoEntity>,
        /** Kept video for each removed copy (to carry over watched/progress). */
        val keeperOf: Map<VideoEntity, VideoEntity>,
    ) {
        val isEmpty get() = torrents.isEmpty() && hidden.isEmpty()
        val copies get() = keeperOf.size
    }

    private fun key(v: VideoEntity): String? = when {
        v.episode != null -> "${v.mediaId}:${v.season ?: 0}:${v.episode}"
        else -> null // films and extras: handled per media below
    }

    /** Which copy of each episode to keep, for one show/film or (mediaId = null) the whole library. */
    fun keepers(videos: List<VideoEntity>, torrents: List<TorrentEntity>, usage: Map<String, Long> = emptyMap()): Map<String, VideoEntity> {
        val added = torrents.associate { it.infoHash to it.addedAt }
        // How much of each show each torrent covers.
        val coverage = videos.filter { it.episode != null }.groupBy { it.mediaId to it.infoHash }.mapValues { it.value.size }
        return videos.filter { it.episode != null }.groupBy { key(it)!! }.mapValues { (_, copies) ->
            copies.maxWith(
                compareBy<VideoEntity>(
                    { coverage[it.mediaId to it.infoHash] ?: 0 },
                    { if (it.watched || it.positionMs > 0) 1 else 0 },
                    { usage[it.infoHash] ?: 0L },
                    { added[it.infoHash] ?: 0L },
                )
            )
        }
    }

    /** The copies to show: one per episode, plus everything that isn't an episode. */
    fun visible(videos: List<VideoEntity>, torrents: List<TorrentEntity>): List<VideoEntity> {
        val keep = keepers(videos, torrents).values.toSet()
        return videos.filter { it.episode == null || it in keep }
    }

    suspend fun plan(mediaId: Long? = null): Plan = withContext(Dispatchers.IO) {
        val dao = Library.dao
        val all = dao.allVideosNow()
        val torrents = dao.allTorrentsNow()
        val usage = runCatching { TorrentEngine.diskUsage() }.getOrDefault(emptyMap())
        val keep = keepers(all, torrents, usage)
        val keptSet = keep.values.toSet()
        val dupes = all.filter { v -> v.episode != null && v !in keptSet && (mediaId == null || v.mediaId == mediaId) }
        val keeperOf = dupes.associateWith { keep.getValue(key(it)!!) }
        // Torrents left with nothing to keep (none of their videos kept, and no other videos).
        val byTorrent = all.groupBy { it.infoHash }
        val dupeSet = dupes.toSet()
        val removable = byTorrent.filter { (_, vs) -> vs.all { it in dupeSet } }.keys
        val names = torrents.associate { it.infoHash to it.name }
        Plan(
            torrents = removable.map { it to (names[it] ?: it.take(8)) },
            hidden = dupes.filter { it.infoHash !in removable },
            keeperOf = keeperOf,
        )
    }

    suspend fun apply(plan: Plan) = withContext(Dispatchers.IO) {
        val dao = Library.dao
        // Carry over watched marks and resume points first.
        for ((copy, keeper) in plan.keeperOf) {
            val fresh = dao.video(keeper.infoHash, keeper.fileIndex) ?: continue
            if (copy.watched && !fresh.watched) dao.setWatched(fresh.infoHash, fresh.fileIndex, true)
            else if (!fresh.watched && copy.positionMs > fresh.positionMs) {
                dao.saveProgress(fresh.infoHash, fresh.fileIndex, copy.positionMs, copy.durationMs, false, maxOf(copy.lastPlayedAt, fresh.lastPlayedAt))
            }
        }
        for (v in plan.hidden) dao.deleteVideo(v.infoHash, v.fileIndex)
        for ((hash, _) in plan.torrents) Library.removeTorrent(hash)
        TorrentEngine.note("APP", "Removed duplicates: ${plan.torrents.size} torrent(s), ${plan.hidden.size} extra cop${if (plan.hidden.size == 1) "y" else "ies"}")
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    fun describe(p: Plan): String = buildList {
        if (p.torrents.isNotEmpty()) add("${p.torrents.size} torrent${if (p.torrents.size == 1) "" else "s"} with nothing else in them will be removed (with their downloads)")
        if (p.hidden.isNotEmpty()) add("${p.hidden.size} extra cop${if (p.hidden.size == 1) "y" else "ies"} in other torrents will be hidden")
    }.joinToString("; ") + "."
}

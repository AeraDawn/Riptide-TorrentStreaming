package io.github.aeradawn.riptide

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** The library: torrents grouped into movies and shows, with metadata and watch progress. */
object Library {
    lateinit var dao: LibraryDao
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The whole library as one shared stream each: the Shows, Films and Anime pages (and the
    // details and storage screens) each ran their own copies of these queries, so one change
    // re-read the library up to nine times. Kept running 5 s after the last screen goes, so
    // switching pages doesn't restart them.
    val media: kotlinx.coroutines.flow.StateFlow<List<MediaEntity>?> by lazy {
        dao.allMedia().stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)
    }
    val videos: kotlinx.coroutines.flow.StateFlow<List<VideoEntity>> by lazy {
        dao.allVideos().stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    }
    val torrents: kotlinx.coroutines.flow.StateFlow<List<TorrentEntity>> by lazy {
        dao.allTorrents().stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    /** Media ids currently being looked up (for loading shimmer). */
    val matching = MutableStateFlow<Set<Long>>(emptySet())

    fun init() {
        dao = openLibraryDao()
        scope.launch { runCatching { reparseEpisodes() }; runCatching { findAnime() } }
        // Anime episode pictures: fetched in the background from when a show is in the library
        // (added, matched or found to be anime), not only while its page is open (A4).
        scope.launch {
            dao.allMedia()
                .map { l -> l.filter { it.anime && it.kind == Kind.SHOW && it.imdbId != null }.map { Triple(it.imdbId!!, it.title, it.year) }.toSet() }
                .distinctUntilChanged()
                .collect { shows -> shows.forEach { (id, title, year) -> AnimeStills.ensure(id, title, year) } }
        }
    }

    /**
     * Videos added before the file-name reader understood a numbering (anime "Title - 01",
     * "[Group] Title 01", "第01話"…) were filed as extra videos: read their names again, and
     * turn a "movie" made of numbered episodes into a show. Runs once per reader version
     * (v3: anime episodes numbered like a resolution, "One Piece - 480", were left out).
     */
    private suspend fun reparseEpisodes() {
        val prefs = Prefs("library")
        val done = prefs.getInt("reparse", 0)
        if (done >= 3) return
        if (done == 1) {
            // The first pass turned "movies" into shows but kept their movie match (e.g. a Death
            // Note pack matched to the 2006 film): look those up again as shows.
            for (m in dao.allMediaNow().filter { it.kind == Kind.SHOW && it.imdbId != null && it.matchState != MatchState.MANUAL }) {
                val ok = runCatching { Metadata.details(m.imdbId!!, Kind.SHOW) }.isSuccess
                if (!ok) {
                    dao.updateMedia(m.copy(imdbId = null, posterUrl = null, backdropUrl = null, overview = null, matchState = MatchState.PENDING))
                    autoMatch(m.id)
                    TorrentEngine.note("APP", "Looked up ${m.title} again as a show")
                }
            }
            prefs.edit().putInt("reparse", 2).apply()
        }
        val all = dao.allVideosNow()
        for ((mediaId, vids) in all.groupBy { it.mediaId }) {
            val found = vids.filter { it.episode == null }.mapNotNull { v ->
                NameParser.parse(v.path).takeIf { it.episode != null }?.let { v to it }
            }
            if (found.isEmpty()) continue
            val m = dao.mediaNow(mediaId) ?: continue
            if (m.kind == Kind.MOVIE && found.size + vids.count { it.episode != null } < 2) continue
            libraryBatch { found.forEach { (v, p) -> dao.updateVideo(v.copy(season = p.season ?: 1, episode = p.episode)) } }
            if (m.kind == Kind.MOVIE) {
                // It was matched as a film: look it up again as a show.
                dao.updateMedia(m.copy(kind = Kind.SHOW, imdbId = null, posterUrl = null, backdropUrl = null, overview = null, matchState = MatchState.PENDING))
                autoMatch(mediaId)
            } else {
                val id = m.imdbId
                if (id != null) runCatching { fetchEpisodes(mediaId, Metadata.details(id, Kind.SHOW)) }
            }
            TorrentEngine.note("APP", "Recognised ${found.size} episode${if (found.size == 1) "" else "s"} of ${m.title}")
        }
        prefs.edit().putInt("reparse", 3).apply()
    }

    /**
     * Marks animation that AniList knows as anime, with its Japanese title; the English title
     * replaces a romaji one ("Shingeki no Kyojin" → "Attack on Titan"). Only checked for titles
     * in the Animation genre, so nothing else waits on AniList.
     */
    internal suspend fun withAnime(m: MediaEntity, genres: List<String>, detected: String): MediaEntity {
        if (genres.none { it.equals("Animation", true) || it.equals("Anime", true) }) return m.copy(anime = false, nativeTitle = null)
        val a = Metadata.animeInfo(m.title, m.year)
            ?: detected.takeIf { NameParser.normalize(it) != NameParser.normalize(m.title) }?.let { Metadata.animeInfo(it, m.year) }
            ?: return m.copy(anime = false, nativeTitle = null)
        // The Japanese title in romaji ("Shingeki no Kyojin"), not Japanese script.
        return m.copy(anime = true, nativeTitle = a.romaji ?: a.native, title = a.english ?: m.title)
    }

    /** Once: find the anime among what's already in the library. */
    private suspend fun findAnime() {
        val prefs = Prefs("library")
        // v2: Japanese titles in romaji (v1 stored Japanese script), so anime is looked up again.
        if (prefs.getInt("anime", 0) >= 2) return
        for (m in dao.allMediaNow().filter { it.imdbId != null && it.genreList.any { g -> g.equals("Animation", true) } }) {
            val u = runCatching { withAnime(m, m.genreList, m.detectedTitle) }.getOrNull() ?: continue
            if (u.anime) { dao.updateMedia(u); TorrentEngine.note("APP", "${u.title} is anime (${u.nativeTitle})") }
        }
        prefs.edit().putInt("anime", 2).apply()
    }

    private const val MIN_EPISODE_BYTES = 30L * 1024 * 1024

    /** Add a torrent to the library and return the movie/show it belongs to. */
    /**
     * Adds [t] to the library. [into]: the show it was searched for (from a show's missing
     * episodes): it joins that show, whatever its name looks like.
     */
    suspend fun add(t: LoadedTorrent, into: Long? = null): Long = withContext(Dispatchers.IO) {
        val hash = TorrentStore.hashOf(t.info)
        val fs = t.info.files()
        val files = (0 until fs.numFiles())
            .map { Triple(it, fs.filePath(it), fs.fileSize(it)) }
            .filter { (_, path, _) ->
                NameParser.isVideo(path) && !path.contains("/.pad/") &&
                    !Regex("""(?i)\bsample\b""").containsMatchIn(path.substringAfterLast('/'))
            }
        if (files.isEmpty()) throw IOException("This torrent doesn't contain any video files.")
        TorrentStore.saveTorrent(t)

        val torrentName = t.info.name()
        val tp = NameParser.parse(torrentName)
        val parsed = files.associateWith { NameParser.parse(it.second) }
        // Searched for a show's missing episodes: it's that show's, even a single file named
        // only by its number ("One Piece - 1085.mkv").
        val intoShow = into?.let { dao.mediaNow(it) }?.takeIf { it.kind == Kind.SHOW }
        // A lone file counts too when its episode is clearly marked ("[SubsPlease] One Piece - 1117" was
        // matched to the 1999 film "One Piece!"), but not a bare trailing number ("[Grp] Ocean's 11").
        val isShow = intoShow != null || tp.season != null || tp.marked ||
            parsed.values.any { it.episode != null && (it.season != null || it.marked || files.size > 1) }
        val kind = if (isShow) Kind.SHOW else Kind.MOVIE
        val largest = files.maxBy { it.third }
        val main = parsed.getValue(largest)
        val title = tp.title.ifBlank { main.title }
        val year = tp.year ?: main.year
        val now = System.currentTimeMillis()

        // Another season pack of a show already in the library joins that show.
        val norm = NameParser.normalize(title)
        // Shows too only by year when both have one: "One Piece" (1999) and "One Piece" (2023)
        // are different shows (a first season can air the year after the show's year).
        val existing = intoShow ?: dao.allMediaNow().firstOrNull {
            it.kind == kind && (NameParser.normalize(it.detectedTitle) == norm || NameParser.normalize(it.title) == norm) &&
                (year == null || it.year == null || (if (kind == Kind.SHOW) kotlin.math.abs(it.year - year) <= 1 else it.year == year))
        }
        val mediaId = existing?.id ?: dao.insertMedia(
            MediaEntity(kind = kind, title = title, detectedTitle = title, year = year, addedAt = now)
        )

        dao.upsertTorrent(TorrentEntity(hash, torrentName, t.info.totalSize(), TorrentEngine.isPrivate(t), now))
        io.github.aeradawn.riptide.sync.SyncManager.requestSync(5_000)
        val keep = if (isShow) files.filter { it.third >= MIN_EPISODE_BYTES || it == largest }
        else files.filter { it.third >= largest.third / 4 }
        dao.insertVideos(keep.map { f ->
            val p = parsed.getValue(f)
            VideoEntity(
                infoHash = hash,
                fileIndex = f.first,
                path = f.second,
                size = f.third,
                mediaId = mediaId,
                season = if (isShow) p.season ?: tp.season ?: (if (p.episode != null) 1 else null) else null,
                episode = if (isShow) p.episode else null,
            )
        })

        val knownId = existing?.imdbId
        if (existing != null && kind == Kind.MOVIE) runCatching { WatchHistory.restore(existing.id) }
        if (existing != null && knownId != null) {
            scope.launch { runCatching { fetchEpisodes(existing.id, Metadata.details(knownId, existing.kind)) } }
        } else if (Settings.current.autoMatch) {
            scope.launch { autoMatch(mediaId) }
        }
        mediaId
    }

    /** Look up artwork and details by the detected title. */
    suspend fun autoMatch(mediaId: Long): Boolean {
        val m = dao.mediaNow(mediaId) ?: return false
        matching.update { it + mediaId }
        return try {
            val best = Metadata.bestMatch(m.detectedTitle, m.kind, m.year)
            if (best == null) {
                dao.updateMedia(m.copy(matchState = MatchState.UNMATCHED))
                false
            } else {
                applyMatch(mediaId, best.id, best.kind, manual = false)
                true
            }
        } catch (e: Exception) {
            false
        } finally {
            matching.update { it - mediaId }
        }
    }

    /** Match items that haven't been identified. With [onlyNew], skip ones already tried. */
    fun matchAllPending(onlyNew: Boolean = false) {
        scope.launch {
            dao.allMediaNow()
                .filter { it.imdbId == null && (!onlyNew || it.matchState == MatchState.PENDING) }
                .forEach { autoMatch(it.id) }
        }
    }

    /** Re-fetch details and ratings for everything already matched. */
    fun refreshAll() {
        scope.launch {
            dao.allMediaNow().forEach { m ->
                val id = m.imdbId ?: return@forEach
                matching.update { it + m.id }
                runCatching { applyMatch(m.id, id, m.kind, manual = m.matchState == MatchState.MANUAL) }
                matching.update { it - m.id }
            }
        }
    }

    /**
     * Apply a match ([id] is an IMDb id). If another library item already has this match,
     * the two are merged and the surviving id is returned.
     */
    suspend fun applyMatch(mediaId: Long, id: String, kind: String, manual: Boolean): Long = withContext(Dispatchers.IO) {
        // Newly identified items can now pick up their watched state from the sync services.
        io.github.aeradawn.riptide.sync.SyncManager.requestSync(15_000)
        val d = Metadata.details(id, kind)
        val r = runCatching { Metadata.ratings(id) }.getOrNull()
        val m = dao.mediaNow(mediaId) ?: return@withContext mediaId
        val updated = m.copy(
            kind = kind,
            imdbId = id,
            title = d.title,
            year = d.year ?: m.year,
            overview = d.overview,
            posterUrl = d.posterUrl,
            backdropUrl = d.backdropUrl,
            genres = d.genres.joinToString(","),
            runtimeMin = d.runtimeMin,
            trailerKey = d.trailerKey,
            awards = d.awards,
            imdbRating = r?.imdb ?: d.imdbRating,
            rottenTomatoes = r?.rottenTomatoes ?: m.rottenTomatoes,
            metacritic = r?.metacritic ?: m.metacritic,
            matchState = if (manual) MatchState.MANUAL else MatchState.MATCHED,
        )
            .let { withAnime(it, d.genres, m.detectedTitle) }
        val dup = dao.findByImdb(id, kind, mediaId)
        val targetId = if (dup != null) {
            dao.moveVideos(mediaId, dup.id)
            dao.deleteMedia(mediaId)
            dao.updateMedia(updated.copy(id = dup.id, addedAt = minOf(dup.addedAt, m.addedAt), lastPlayedAt = maxOf(dup.lastPlayedAt, m.lastPlayedAt)))
            dup.id
        } else {
            dao.updateMedia(updated)
            mediaId
        }
        if (kind == Kind.SHOW) fetchEpisodes(targetId, d) else runCatching { WatchHistory.restore(targetId) }
        targetId
    }

    private suspend fun fetchEpisodes(mediaId: Long, d: Metadata.Details): Unit = fillEpisodes(mediaId, d.episodes)

    /**
     * Gives a show's episodes their names, summaries and pictures from its listing (and
     * numbers anime episodes counted straight through by season). Run when it's matched, when
     * torrents join it, and whenever its page has the listing: a listing that didn't come at
     * match time (long anime) is filled in later instead of staying blank until a re-match.
     * Writes only what changed.
     */
    suspend fun fillEpisodes(mediaId: Long, episodes: List<Metadata.Episode>): Unit = withContext(Dispatchers.IO) {
        if (episodes.isEmpty()) return@withContext
        // Anime is often numbered straight through ("- 87"), not by season: an episode 1 number
        // the show's first season doesn't have is counted through the seasons in order instead.
        val inOrder = episodes.filter { it.season > 0 }.sortedWith(compareBy({ it.season }, { it.episode }))
        val byKey = episodes.associateBy { it.season to it.episode }
        val videos = dao.videosForNow(mediaId).filter { it.episode != null }
        val shifts = if (dao.mediaNow(mediaId)?.anime == true) AnimeOrder.shifts(videos, inOrder.map { it.title }) else emptyMap()
        libraryBatch {
            videos.forEach { v0 ->
                var v = v0
                val season = v.season ?: 1
                val shifted = shifts[v.infoHash]?.let { AnimeOrder.shifted(it, v) }
                if (shifted != null) {
                    inOrder.getOrNull(shifted - 1)?.let { e -> v = v.copy(season = e.season, episode = e.episode) }
                } else if (season == 1 && (1 to v.episode!!) !in byKey) {
                    inOrder.getOrNull(v.episode!! - 1)?.let { e -> v = v.copy(season = e.season, episode = e.episode) }
                }
                byKey[(v.season ?: 1) to v.episode!!]?.let { e ->
                    v = v.copy(episodeTitle = e.title, episodeOverview = e.overview, stillUrl = e.stillUrl ?: v.stillUrl)
                }
                if (v != v0) dao.updateVideo(v)
            }
        }
        // Episodes added again after their torrents were removed: watched marks and resume points back.
        runCatching { WatchHistory.restore(mediaId) }
    }

    /** [fillEpisodes] from a show's page listing. */
    suspend fun fillEpisodesFromGuide(mediaId: Long, guide: List<EpisodeGuide.Entry>): Unit =
        fillEpisodes(mediaId, guide.map { Metadata.Episode(it.season, it.episode, it.title, it.overview, it.stillUrl) })

    /** Remove a movie/show, its torrents (if nothing else uses them) and downloaded data. */
    suspend fun remove(mediaId: Long) = withContext(Dispatchers.IO) {
        val vids = dao.videosForNow(mediaId)
        WatchHistory.remember(dao.mediaNow(mediaId), vids)
        val hashes = vids.map { it.infoHash }.distinct()
        dao.deleteVideosFor(mediaId)
        dao.deleteMedia(mediaId)
        for (hash in hashes) {
            if (dao.videoCount(hash) == 0) {
                TorrentEngine.deleteData(hash)
                TorrentStore.deleteTorrentFile(hash)
                dao.deleteTorrent(hash)
            }
        }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /**
     * Remove one torrent (removed on another device); drops shows/movies left with nothing,
     * unless [keepTitles] (the other device only took the torrent out of a title it kept).
     */
    suspend fun removeTorrent(hash: String, keepTitles: Boolean = false) = withContext(Dispatchers.IO) {
        val gone = dao.allVideosNow().filter { it.infoHash == hash }
        val mediaIds = gone.map { it.mediaId }.distinct()
        for ((id, vs) in gone.groupBy { it.mediaId }) WatchHistory.remember(dao.mediaNow(id), vs)
        libraryBatch {
            dao.deleteVideosOfTorrent(hash)
            if (!keepTitles) for (id in mediaIds) if (dao.videosForNow(id).isEmpty()) dao.deleteMedia(id)
        }
        TorrentEngine.deleteData(hash)
        TorrentStore.deleteTorrentFile(hash)
        dao.deleteTorrent(hash)
    }

    /** Finished once the end credits start (when known), otherwise near the end (92%). */
    fun countsAsWatched(positionMs: Long, durationMs: Long, creditsStartMs: Long? = null): Boolean =
        durationMs > 0 && (if (creditsStartMs != null) positionMs >= creditsStartMs - 2_000 else positionMs >= durationMs * 0.92)

    suspend fun saveProgress(video: VideoEntity, positionMs: Long, durationMs: Long, creditsStartMs: Long? = null) {
        if (durationMs <= 0 || TestHooks.noSave) return
        val now = System.currentTimeMillis()
        // Finished once the end credits start (when known), otherwise near the end.
        val watched = countsAsWatched(positionMs, durationMs, creditsStartMs)
        // One write, not three (the desktop rewrites its whole library file per change).
        libraryBatch {
            dao.saveProgress(video.infoHash, video.fileIndex, if (watched) 0 else positionMs, durationMs, watched || video.watched, now)
            dao.touchTorrent(video.infoHash, now)
            dao.touchMedia(video.mediaId, now)
        }
        // H2: the sitting this save belongs to, for the watch history viewer.
        runCatching { PlayLog.record(video, dao.mediaNow(video.mediaId), positionMs, durationMs) }
        // Just finished: sync soon. Otherwise only resume points changed (Drive): no rush.
        io.github.aeradawn.riptide.sync.SyncManager.requestSync(if (watched && !video.watched) 3_000 else 60_000)
    }

    /** Mark one video watched or not (and tell the sync services). */
    suspend fun setWatched(video: VideoEntity, watched: Boolean) {
        if (TestHooks.noSave) return // the player during a self-test
        dao.setWatched(video.infoHash, video.fileIndex, watched)
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /** Mark several videos watched or not (multi-select). */
    suspend fun setWatched(videos: Collection<VideoEntity>, watched: Boolean) = withContext(Dispatchers.IO) {
        libraryBatch { videos.forEach { dao.setWatched(it.infoHash, it.fileIndex, watched) } }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /** Mark every video of these shows/movies watched or not (multi-select). */
    suspend fun setMediaWatched(mediaIds: Collection<Long>, watched: Boolean) =
        setWatched(mediaIds.flatMap { dao.videosForNow(it) }, watched)

    /**
     * Take these videos out of the library (multi-select). A show or movie left with nothing is
     * removed too, and a torrent nothing uses any more is deleted with its downloaded data.
     */
    suspend fun removeVideos(videos: Collection<VideoEntity>) = withContext(Dispatchers.IO) {
        for ((id, vs) in videos.groupBy { it.mediaId }) WatchHistory.remember(dao.mediaNow(id), dao.videosForNow(id).filter { v -> vs.any { it.key == v.key } })
        libraryBatch {
            videos.forEach { dao.deleteVideo(it.infoHash, it.fileIndex) }
            for (id in videos.map { it.mediaId }.distinct()) if (dao.videosForNow(id).isEmpty()) dao.deleteMedia(id)
        }
        for (hash in videos.map { it.infoHash }.distinct()) {
            if (dao.videoCount(hash) == 0) {
                TorrentEngine.deleteData(hash)
                TorrentStore.deleteTorrentFile(hash)
                dao.deleteTorrent(hash)
            }
        }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /**
     * Add a show or film from its listing alone, with no torrent yet: its page lists every
     * season and episode greyed out, ready to find torrents for. Returns its library id (the
     * existing one if it's already in the library).
     */
    private val addTitleLock = kotlinx.coroutines.sync.Mutex()

    suspend fun addTitle(r: Metadata.SearchResult): Long = addTitleLock.withLock { addTitleLocked(r) }

    private suspend fun addTitleLocked(r: Metadata.SearchResult): Long = withContext(Dispatchers.IO) {
        dao.findByImdb(r.id, r.kind, -1L)?.let { return@withContext it.id }
        val id = dao.insertMedia(
            MediaEntity(kind = r.kind, title = r.title, detectedTitle = r.title, year = r.year, posterUrl = r.posterUrl, addedAt = System.currentTimeMillis())
        )
        runCatching { applyMatch(id, r.id, r.kind, manual = true) }.getOrDefault(id)
    }

    /** The torrents a show or film's videos come from: hash, name, how many of its videos, bytes. */
    data class SourceTorrent(val hash: String, val name: String, val videos: Int, val bytes: Long)

    suspend fun torrentsOf(mediaId: Long): List<SourceTorrent> = withContext(Dispatchers.IO) {
        dao.videosForNow(mediaId).groupBy { it.infoHash }.map { (hash, vs) ->
            SourceTorrent(hash, dao.torrent(hash)?.name ?: hash.take(8), vs.size, vs.sumOf { it.size })
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * Take one torrent's videos out of a show or film (the show stays, its other torrents too;
     * episodes only that torrent had show as missing again). The torrent and its downloads are
     * deleted when nothing else in the library uses it.
     */
    suspend fun removeTorrentFrom(mediaId: Long, hash: String) = withContext(Dispatchers.IO) {
        val gone = dao.videosForNow(mediaId).filter { it.infoHash == hash }
        WatchHistory.remember(dao.mediaNow(mediaId), gone)
        libraryBatch { gone.forEach { dao.deleteVideo(hash, it.fileIndex) } }
        if (dao.videoCount(hash) == 0) {
            // Other devices remove it too: tell them to keep the title (only the torrent went).
            runCatching { io.github.aeradawn.riptide.sync.SyncStore.let { it.putSet(KEEP_TITLE, it.set(KEEP_TITLE) + hash) } }
            TorrentEngine.deleteData(hash)
            TorrentStore.deleteTorrentFile(hash)
            dao.deleteTorrent(hash)
        }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /** Torrents taken out of a title that stays (see removeTorrentFrom): sync keeps the title elsewhere. */
    internal const val KEEP_TITLE = "drive.keepTitleRemovals"

    /** All the videos of these shows/movies. */
    suspend fun videosOf(mediaIds: Collection<Long>): List<VideoEntity> = withContext(Dispatchers.IO) { mediaIds.flatMap { dao.videosForNow(it) } }

    /** Mark every episode of a season watched or not. */
    suspend fun setSeasonWatched(mediaId: Long, season: Int, watched: Boolean) {
        libraryBatch {
            dao.videosForNow(mediaId).filter { it.season == season && it.episode != null }
                .forEach { dao.setWatched(it.infoHash, it.fileIndex, watched) }
        }
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
    }

    /** The library's video for file [index] of torrent [hash], if any. */
    suspend fun videoAt(hash: String, index: Int): VideoEntity? = withContext(Dispatchers.IO) { dao.video(hash, index) }

    /** The video after [current] for the same show (next episode), if any. */
    suspend fun nextAfter(current: VideoEntity): VideoEntity? {
        if (current.episode == null) return null
        // The next episode number (skipping other copies of this one), preferring the same torrent.
        val all = dao.videosForNow(current.mediaId).filter { it.episode != null }
        val after = all.filter { compareValuesBy(it, current, { it.season ?: 0 }, { it.episode }) > 0 }
        val next = after.minWithOrNull(compareBy({ it.season ?: 0 }, { it.episode })) ?: return null
        val copies = after.filter { it.season == next.season && it.episode == next.episode }
        return copies.firstOrNull { it.infoHash == current.infoHash }
            ?: Duplicates.keepers(copies, dao.allTorrentsNow()).values.firstOrNull() ?: next
    }
}

/** Adding torrents from anywhere (button, shared magnet link, opened .torrent file). */
object AddController {
    sealed interface State {
        data object Idle : State
        data class Working(val message: String) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()

    /** Emits the library id of each newly added item, so the UI can open it. */
    private val _added = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val added = _added.asSharedFlow()

    fun reset() {
        _state.value = State.Idle
    }

    fun addMagnet(link: String) {
        val magnet = link.trim()
        if (!magnet.startsWith("magnet:?")) {
            _state.value = State.Failed("That doesn't look like a magnet link.")
            return
        }
        run("Finding the torrent on the network…") { TorrentEngine.fetchMetadata(magnet) }
    }

    /** A .torrent file picked or dropped by the user; [read] loads it (platform file APIs). */
    fun addFile(name: String, read: () -> ByteArray?) {
        run("Reading $name…") {
            withContext(Dispatchers.IO) {
                val bytes = runCatching { read() }.getOrNull() ?: throw IOException("Couldn't open $name.")
                TorrentEngine.parseTorrentFile(bytes)
            }
        }
    }

    /** A .torrent fetched from somewhere else (e.g. torrent search). */
    fun addBytes(bytes: ByteArray, label: String) {
        run("Adding $label…") { withContext(Dispatchers.IO) { TorrentEngine.parseTorrentFile(bytes) } }
    }

    /**
     * Adds in the background without opening the add sheet or the show page, so torrent search
     * can keep adding. Waits until the torrent is in the library; returns its show/film id.
     */
    suspend fun addQuietly(magnet: String? = null, bytes: ByteArray? = null, into: Long? = null): Long {
        val t = when {
            bytes != null -> withContext(Dispatchers.IO) { TorrentEngine.parseTorrentFile(bytes) }
            magnet != null && magnet.trim().startsWith("magnet:?") -> TorrentEngine.fetchMetadata(magnet.trim())
            else -> throw IOException("That doesn't look like a torrent.")
        }
        val id = Library.add(t, into)
        if (Settings.current.autoRemoveDuplicates) runCatching {
            val plan = Duplicates.plan(id)
            if (!plan.isEmpty) Duplicates.apply(plan)
        }
        return id
    }

    private fun run(message: String, load: suspend () -> LoadedTorrent) {
        scope.launch {
            _state.value = State.Working(message)
            try {
                val t = load()
                _state.value = State.Working("Adding to your library…")
                val id = Library.add(t)
                if (Settings.current.autoRemoveDuplicates) runCatching {
                    val plan = Duplicates.plan(id)
                    if (!plan.isEmpty) Duplicates.apply(plan)
                }
                _state.value = State.Idle
                _added.emit(id)
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: e.toString())
            }
        }
    }
}

/** Starting playback of a library video. */
object Playback {
    val preparing = MutableStateFlow<String?>(null) // "hash:index" being opened
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The video showing in the player (hash, file index), or null when it's closed (Windows; Android uses an activity). */
    val nowPlaying = MutableStateFlow<Pair<String, Int>?>(null)

    fun close() { nowPlaying.value = null }

    fun play(video: VideoEntity) {
        val key = "${video.infoHash}:${video.fileIndex}"
        if (preparing.value != null) return
        scope.launch {
            preparing.value = key
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(video.infoHash) }
                    ?: throw IOException("The .torrent file for this item is missing. Remove it and add it again.")
                TorrentEngine.openStream(t, video.fileIndex)
                if (Settings.current.keepSeeding) SeedService.start()
                Platform.openPlayer(video.infoHash, video.fileIndex)
            } catch (e: Exception) {
                errors.emit(e.message ?: e.toString())
            } finally {
                preparing.value = null
            }
        }
    }
}

/** Identifies a video across the app: its torrent and file. */
val VideoEntity.key: String get() = "$infoHash:$fileIndex"

package com.example.torrentstream

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The library: torrents grouped into movies and shows, with metadata and watch progress. */
object Library {
    private lateinit var db: LibraryDb
    val dao: LibraryDao get() = db.dao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Media ids currently being looked up (for loading shimmer). */
    val matching = MutableStateFlow<Set<Long>>(emptySet())

    fun init(context: Context) {
        db = Room.databaseBuilder(context, LibraryDb::class.java, "library.db")
            .fallbackToDestructiveMigration()
            .build()
    }

    private const val MIN_EPISODE_BYTES = 30L * 1024 * 1024

    /** Add a torrent to the library and return the movie/show it belongs to. */
    suspend fun add(t: LoadedTorrent): Long = withContext(Dispatchers.IO) {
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
        val isShow = tp.season != null || parsed.values.any { it.episode != null && (it.season != null || files.size > 1) }
        val kind = if (isShow) Kind.SHOW else Kind.MOVIE
        val largest = files.maxBy { it.third }
        val main = parsed.getValue(largest)
        val title = tp.title.ifBlank { main.title }
        val year = tp.year ?: main.year
        val now = System.currentTimeMillis()

        // Another season pack of a show already in the library joins that show.
        val norm = NameParser.normalize(title)
        val existing = dao.allMediaNow().firstOrNull {
            it.kind == kind && (NameParser.normalize(it.detectedTitle) == norm || NameParser.normalize(it.title) == norm) &&
                (kind == Kind.SHOW || year == null || it.year == null || it.year == year)
        }
        val mediaId = existing?.id ?: dao.insertMedia(
            MediaEntity(kind = kind, title = title, detectedTitle = title, year = year, addedAt = now)
        )

        dao.upsertTorrent(TorrentEntity(hash, torrentName, t.info.totalSize(), TorrentEngine.isPrivate(t), now))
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

        if (existing?.tmdbId != null) {
            scope.launch { runCatching { fetchEpisodes(existing.id, existing.tmdbId) } }
        } else if (Settings.current.autoMatch && Metadata.hasTmdb()) {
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
                applyMatch(mediaId, best.tmdbId, best.kind, manual = false)
                true
            }
        } catch (e: Exception) {
            false
        } finally {
            matching.update { it - mediaId }
        }
    }

    /** Match every item that hasn't been matched yet (e.g. after adding an API key). */
    fun matchAllPending() {
        scope.launch {
            dao.allMediaNow().filter { it.tmdbId == null }.forEach { autoMatch(it.id) }
        }
    }

    /** Re-fetch details and ratings for everything already matched. */
    fun refreshAll() {
        scope.launch {
            dao.allMediaNow().filter { it.tmdbId != null }.forEach { m ->
                matching.update { it + m.id }
                runCatching { applyMatch(m.id, m.tmdbId!!, m.kind, manual = m.matchState == MatchState.MANUAL) }
                matching.update { it - m.id }
            }
        }
    }

    /**
     * Apply a TMDB match. If another library item already has this match, the two are merged
     * and the surviving id is returned.
     */
    suspend fun applyMatch(mediaId: Long, tmdbId: Int, kind: String, manual: Boolean): Long = withContext(Dispatchers.IO) {
        val d = Metadata.details(tmdbId, kind)
        val r = d.imdbId?.let { runCatching { Metadata.ratings(it) }.getOrNull() }
        val m = dao.mediaNow(mediaId) ?: return@withContext mediaId
        val updated = m.copy(
            kind = kind,
            tmdbId = tmdbId,
            title = d.title,
            year = d.year,
            overview = d.overview,
            tagline = d.tagline,
            posterUrl = d.posterUrl,
            backdropUrl = d.backdropUrl,
            genres = d.genres.joinToString(","),
            runtimeMin = d.runtimeMin,
            tmdbRating = d.tmdbRating,
            imdbId = d.imdbId,
            trailerKey = d.trailerKey,
            imdbRating = r?.imdb ?: m.imdbRating,
            rottenTomatoes = r?.rottenTomatoes ?: m.rottenTomatoes,
            metacritic = r?.metacritic ?: m.metacritic,
            matchState = if (manual) MatchState.MANUAL else MatchState.MATCHED,
        )
        val dup = dao.findByTmdb(tmdbId, kind, mediaId)
        val targetId = if (dup != null) {
            dao.moveVideos(mediaId, dup.id)
            dao.deleteMedia(mediaId)
            dao.updateMedia(updated.copy(id = dup.id, addedAt = minOf(dup.addedAt, m.addedAt), lastPlayedAt = maxOf(dup.lastPlayedAt, m.lastPlayedAt)))
            dup.id
        } else {
            dao.updateMedia(updated)
            mediaId
        }
        if (kind == Kind.SHOW) runCatching { fetchEpisodes(targetId, tmdbId) }
        targetId
    }

    private suspend fun fetchEpisodes(mediaId: Long, tmdbId: Int) {
        val videos = dao.videosForNow(mediaId)
        for (season in videos.mapNotNull { it.season }.distinct()) {
            val eps = runCatching { Metadata.season(tmdbId, season) }.getOrNull() ?: continue
            videos.filter { it.season == season && it.episode != null }.forEach { v ->
                eps.firstOrNull { it.episode == v.episode }?.let { e ->
                    dao.updateVideo(v.copy(episodeTitle = e.title, episodeOverview = e.overview, stillUrl = e.stillUrl))
                }
            }
        }
    }

    /** Remove a movie/show, its torrents (if nothing else uses them) and downloaded data. */
    suspend fun remove(mediaId: Long) = withContext(Dispatchers.IO) {
        val hashes = dao.videosForNow(mediaId).map { it.infoHash }.distinct()
        dao.deleteVideosFor(mediaId)
        dao.deleteMedia(mediaId)
        for (hash in hashes) {
            if (dao.videoCount(hash) == 0) {
                TorrentEngine.deleteData(hash)
                TorrentStore.deleteTorrentFile(hash)
                dao.deleteTorrent(hash)
            }
        }
    }

    suspend fun saveProgress(video: VideoEntity, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val now = System.currentTimeMillis()
        val watched = positionMs >= durationMs * 0.92
        dao.saveProgress(video.infoHash, video.fileIndex, if (watched) 0 else positionMs, durationMs, watched || video.watched, now)
        dao.touchTorrent(video.infoHash, now)
        dao.touchMedia(video.mediaId, now)
    }

    /** The video after [current] for the same show (next episode), if any. */
    suspend fun nextAfter(current: VideoEntity): VideoEntity? {
        if (current.episode == null) return null
        val all = dao.videosForNow(current.mediaId).filter { it.episode != null }
            .sortedWith(compareBy({ it.season ?: 0 }, { it.episode }))
        val i = all.indexOfFirst { it.infoHash == current.infoHash && it.fileIndex == current.fileIndex }
        return all.getOrNull(i + 1)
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

    fun addFile(context: Context, uri: Uri) {
        val app = context.applicationContext
        run("Reading torrent file…") {
            withContext(Dispatchers.IO) {
                val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IOException("Couldn't open the file.")
                TorrentEngine.parseTorrentFile(bytes)
            }
        }
    }

    private fun run(message: String, load: suspend () -> LoadedTorrent) {
        scope.launch {
            _state.value = State.Working(message)
            try {
                val t = load()
                _state.value = State.Working("Adding to your library…")
                val id = Library.add(t)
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

    fun play(context: Context, video: VideoEntity) {
        val key = "${video.infoHash}:${video.fileIndex}"
        if (preparing.value != null) return
        val app = context.applicationContext
        scope.launch {
            preparing.value = key
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(video.infoHash) }
                    ?: throw IOException("The .torrent file for this item is missing. Remove it and add it again.")
                TorrentEngine.openStream(t, video.fileIndex)
                if (Settings.current.keepSeeding) SeedService.start(app)
                context.startActivity(
                    Intent(context, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_HASH, video.infoHash)
                        .putExtra(PlayerActivity.EXTRA_INDEX, video.fileIndex)
                )
            } catch (e: Exception) {
                errors.emit(e.message ?: e.toString())
            } finally {
                preparing.value = null
            }
        }
    }
}

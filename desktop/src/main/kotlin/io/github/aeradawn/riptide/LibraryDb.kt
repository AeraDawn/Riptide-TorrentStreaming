package io.github.aeradawn.riptide

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Kind {
    const val MOVIE = "MOVIE"
    const val SHOW = "SHOW"
}

object MatchState {
    const val PENDING = "PENDING"     // not looked up yet
    const val MATCHED = "MATCHED"     // matched automatically
    const val MANUAL = "MANUAL"       // chosen by the user
    const val UNMATCHED = "UNMATCHED" // looked up, nothing found
}

/** A .torrent in the library. */
data class TorrentEntity(
    val infoHash: String,
    val name: String,
    val totalSize: Long,
    val isPrivate: Boolean,
    val addedAt: Long,
    val lastPlayedAt: Long = 0,
)

/** A movie or a show. Several torrents (e.g. season packs) can point to the same show. */
data class MediaEntity(
    val id: Long = 0,
    val kind: String,
    val title: String,
    /** Title as parsed from the torrent name; used to group torrents of the same show. */
    val detectedTitle: String,
    val year: Int? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val overview: String? = null,
    val tagline: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    /** Comma-separated genre names. */
    val genres: String = "",
    val runtimeMin: Int? = null,
    val tmdbRating: Double? = null,
    val imdbRating: String? = null,
    val rottenTomatoes: String? = null,
    val metacritic: String? = null,
    val trailerKey: String? = null,
    val matchState: String = MatchState.PENDING,
    val addedAt: Long,
    val lastPlayedAt: Long = 0,
    val awards: String? = null,
    /** Anime (found on AniList): shown in the Anime tab when that's on. */
    val anime: Boolean = false,
    /** The original (Japanese) title of an anime, shown under the English one on its page. */
    val nativeTitle: String? = null,
) {
    val genreList: List<String> get() = genres.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

/** A playable video file inside a torrent. */
data class VideoEntity(
    val infoHash: String,
    val fileIndex: Int,
    val path: String,
    val size: Long,
    val mediaId: Long,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val episodeOverview: String? = null,
    val stillUrl: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watched: Boolean = false,
    val lastPlayedAt: Long = 0,
) {
    val fileName: String get() = path.substringAfterLast('/')
    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val label: String
        get() = when {
            season != null && episode != null -> "S$season · E$episode"
            episode != null -> "Episode $episode"
            else -> fileName
        }
}


/**
 * The library, kept in memory and saved to library.json. Same queries as the phone's
 * database, so the screens work unchanged; every change updates the flows the UI watches.
 */
class LibraryDao(private val file: File) {
    private val lock = Any()
    private val media = MutableStateFlow<List<MediaEntity>>(emptyList())
    private val videos = MutableStateFlow<List<VideoEntity>>(emptyList())
    private val torrents = MutableStateFlow<List<TorrentEntity>>(emptyList())
    private var nextId = 1L

    init { load() }

    // ---------- media ----------
    fun allMedia(): Flow<List<MediaEntity>> = media.map { l -> l.sortedByDescending { it.addedAt } }
    suspend fun allMediaNow(): List<MediaEntity> = media.value
    fun media(id: Long): Flow<MediaEntity?> = media.map { l -> l.firstOrNull { it.id == id } }.distinctUntilChanged()
    suspend fun mediaNow(id: Long): MediaEntity? = media.value.firstOrNull { it.id == id }
    suspend fun findByImdb(imdbId: String, kind: String, exceptId: Long): MediaEntity? =
        media.value.firstOrNull { it.imdbId == imdbId && it.kind == kind && it.id != exceptId }
    suspend fun insertMedia(m: MediaEntity): Long = edit {
        val id = if (m.id != 0L) m.id else nextId++
        nextId = maxOf(nextId, id + 1)
        media.value = media.value + m.copy(id = id)
        id
    }
    suspend fun updateMedia(m: MediaEntity) = edit { media.value = media.value.map { if (it.id == m.id) m else it } }
    suspend fun deleteMedia(id: Long) = edit { media.value = media.value.filter { it.id != id } }
    suspend fun touchMedia(id: Long, now: Long) = edit { media.value = media.value.map { if (it.id == id) it.copy(lastPlayedAt = now) else it } }

    // ---------- videos ----------
    private fun sorted(l: List<VideoEntity>) = l.sortedWith(compareBy<VideoEntity>({ it.season ?: -1 }, { it.episode ?: -1 }, { it.path }))
    fun allVideos(): Flow<List<VideoEntity>> = videos.map { sorted(it) }
    suspend fun allVideosNow(): List<VideoEntity> = videos.value
    fun videosFor(mediaId: Long): Flow<List<VideoEntity>> = videos.map { l -> sorted(l.filter { it.mediaId == mediaId }) }.distinctUntilChanged()
    suspend fun videosForNow(mediaId: Long): List<VideoEntity> = sorted(videos.value.filter { it.mediaId == mediaId })
    suspend fun video(hash: String, index: Int): VideoEntity? = videos.value.firstOrNull { it.infoHash == hash && it.fileIndex == index }
    fun videoFlow(hash: String, index: Int): Flow<VideoEntity?> =
        videos.map { l -> l.firstOrNull { it.infoHash == hash && it.fileIndex == index } }.distinctUntilChanged()
    suspend fun insertVideos(v: List<VideoEntity>) = edit {
        val have = videos.value.map { it.infoHash to it.fileIndex }.toHashSet()
        videos.value = videos.value + v.filter { (it.infoHash to it.fileIndex) !in have }
    }
    suspend fun updateVideo(v: VideoEntity) = edit {
        videos.value = videos.value.map { if (it.infoHash == v.infoHash && it.fileIndex == v.fileIndex) v else it }
    }
    suspend fun moveVideos(from: Long, to: Long) = edit { videos.value = videos.value.map { if (it.mediaId == from) it.copy(mediaId = to) else it } }
    suspend fun saveProgress(hash: String, index: Int, pos: Long, dur: Long, watched: Boolean, now: Long) = edit {
        videos.value = videos.value.map {
            if (it.infoHash == hash && it.fileIndex == index) it.copy(positionMs = pos, durationMs = dur, watched = watched, lastPlayedAt = now) else it
        }
    }
    suspend fun setWatched(hash: String, index: Int, watched: Boolean) = edit {
        videos.value = videos.value.map { if (it.infoHash == hash && it.fileIndex == index) it.copy(watched = watched, positionMs = 0) else it }
    }
    suspend fun deleteVideosFor(mediaId: Long) = edit { videos.value = videos.value.filter { it.mediaId != mediaId } }
    suspend fun deleteVideosOfTorrent(hash: String) = edit { videos.value = videos.value.filter { it.infoHash != hash } }
    suspend fun deleteVideo(hash: String, index: Int) = edit { videos.value = videos.value.filter { !(it.infoHash == hash && it.fileIndex == index) } }
    suspend fun videoCount(hash: String): Int = videos.value.count { it.infoHash == hash }

    // ---------- torrents ----------
    suspend fun upsertTorrent(t: TorrentEntity) = edit { torrents.value = torrents.value.filter { it.infoHash != t.infoHash } + t }
    fun allTorrents(): Flow<List<TorrentEntity>> = torrents
    suspend fun allTorrentsNow(): List<TorrentEntity> = torrents.value
    suspend fun torrent(hash: String): TorrentEntity? = torrents.value.firstOrNull { it.infoHash == hash }
    suspend fun deleteTorrent(hash: String) = edit { torrents.value = torrents.value.filter { it.infoHash != hash } }
    suspend fun touchTorrent(hash: String, now: Long) = edit { torrents.value = torrents.value.map { if (it.infoHash == hash) it.copy(lastPlayedAt = now) else it } }

    // ---------- persistence ----------
    private fun <T> edit(block: () -> T): T = synchronized(lock) {
        block().also { if (batching > 0) dirty = true else save() }
    }

    // Changes made inside [batch] are written once at its end: each save rewrites the whole
    // library file (with an fsync), so marking a season watched wrote it once per episode.
    private var batching = 0
    private var dirty = false

    suspend fun <T> batch(block: suspend () -> T): T {
        synchronized(lock) { batching++ }
        try {
            return block()
        } finally {
            synchronized(lock) {
                batching--
                if (batching == 0 && dirty) { dirty = false; save() }
            }
        }
    }

    private fun save() {
        val o = JSONObject()
            .put("version", 2)
            .put("nextId", nextId)
            .put("media", JSONArray(media.value.map { it.toJson() }))
            .put("videos", JSONArray(videos.value.map { it.toJson() }))
            .put("torrents", JSONArray(torrents.value.map { it.toJson() }))
        SafeFiles.write(file, o.toString())
    }

    private fun load() {
        val src = SafeFiles.readable(file) ?: return
        runCatching {
            val o = JSONObject(src.readText())
            nextId = o.optLong("nextId", 1)
            fun <T> arr(name: String, f: (JSONObject) -> T): List<T> {
                val a = o.optJSONArray(name) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { j -> runCatching { f(j) }.getOrNull() } }
            }
            media.value = arr("media", ::mediaFrom)
            videos.value = arr("videos", ::videoFrom)
            torrents.value = arr("torrents", ::torrentFrom)
            nextId = maxOf(nextId, (media.value.maxOfOrNull { it.id } ?: 0) + 1)
        }.onFailure {
            // Keep a copy of a damaged file rather than silently losing the library.
            runCatching { file.copyTo(File(file.parentFile, "library-damaged-${System.currentTimeMillis()}.json")) }
        }
    }
}

private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
private fun JSONObject.int(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
private fun JSONObject.dbl(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null

private fun MediaEntity.toJson() = JSONObject()
    .put("id", id).put("kind", kind).put("title", title).put("detectedTitle", detectedTitle)
    .put("year", year).put("tmdbId", tmdbId).put("imdbId", imdbId).put("overview", overview).put("tagline", tagline)
    .put("posterUrl", posterUrl).put("backdropUrl", backdropUrl).put("genres", genres).put("runtimeMin", runtimeMin)
    .put("tmdbRating", tmdbRating).put("imdbRating", imdbRating).put("rottenTomatoes", rottenTomatoes)
    .put("metacritic", metacritic).put("trailerKey", trailerKey).put("matchState", matchState)
    .put("addedAt", addedAt).put("lastPlayedAt", lastPlayedAt).put("awards", awards).put("anime", anime).put("nativeTitle", nativeTitle)

private fun mediaFrom(j: JSONObject) = MediaEntity(
    id = j.getLong("id"), kind = j.getString("kind"), title = j.getString("title"),
    detectedTitle = j.optString("detectedTitle", j.getString("title")),
    year = j.int("year"), tmdbId = j.int("tmdbId"), imdbId = j.str("imdbId"), overview = j.str("overview"),
    tagline = j.str("tagline"), posterUrl = j.str("posterUrl"), backdropUrl = j.str("backdropUrl"),
    genres = j.optString("genres", ""), runtimeMin = j.int("runtimeMin"), tmdbRating = j.dbl("tmdbRating"),
    imdbRating = j.str("imdbRating"), rottenTomatoes = j.str("rottenTomatoes"), metacritic = j.str("metacritic"),
    trailerKey = j.str("trailerKey"), matchState = j.optString("matchState", MatchState.PENDING),
    addedAt = j.optLong("addedAt"), lastPlayedAt = j.optLong("lastPlayedAt"), awards = j.str("awards"), anime = j.optBoolean("anime"), nativeTitle = j.str("nativeTitle"),
)

private fun VideoEntity.toJson() = JSONObject()
    .put("infoHash", infoHash).put("fileIndex", fileIndex).put("path", path).put("size", size).put("mediaId", mediaId)
    .put("season", season).put("episode", episode).put("episodeTitle", episodeTitle).put("episodeOverview", episodeOverview)
    .put("stillUrl", stillUrl).put("positionMs", positionMs).put("durationMs", durationMs).put("watched", watched)
    .put("lastPlayedAt", lastPlayedAt)

private fun videoFrom(j: JSONObject) = VideoEntity(
    infoHash = j.getString("infoHash"), fileIndex = j.getInt("fileIndex"), path = j.getString("path"),
    size = j.optLong("size"), mediaId = j.getLong("mediaId"), season = j.int("season"), episode = j.int("episode"),
    episodeTitle = j.str("episodeTitle"), episodeOverview = j.str("episodeOverview"), stillUrl = j.str("stillUrl"),
    positionMs = j.optLong("positionMs"), durationMs = j.optLong("durationMs"), watched = j.optBoolean("watched"),
    lastPlayedAt = j.optLong("lastPlayedAt"),
)

private fun TorrentEntity.toJson() = JSONObject()
    .put("infoHash", infoHash).put("name", name).put("totalSize", totalSize).put("isPrivate", isPrivate)
    .put("addedAt", addedAt).put("lastPlayedAt", lastPlayedAt)

private fun torrentFrom(j: JSONObject) = TorrentEntity(
    infoHash = j.getString("infoHash"), name = j.getString("name"), totalSize = j.optLong("totalSize"),
    isPrivate = j.optBoolean("isPrivate"), addedAt = j.optLong("addedAt"), lastPlayedAt = j.optLong("lastPlayedAt"),
)

/** The library store on Windows: a JSON file in the app's data folder. */
internal fun openLibraryDao(): LibraryDao = LibraryDao(java.io.File(Platform.dataDir, "library.json"))

/** Several library changes as one write. */
internal suspend fun <T> libraryBatch(block: suspend () -> T): T = Library.dao.batch(block)

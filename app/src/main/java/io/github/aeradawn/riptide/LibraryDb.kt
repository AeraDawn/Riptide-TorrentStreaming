package io.github.aeradawn.riptide

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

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
@Entity(tableName = "torrents")
data class TorrentEntity(
    @PrimaryKey val infoHash: String,
    val name: String,
    val totalSize: Long,
    val isPrivate: Boolean,
    val addedAt: Long,
    val lastPlayedAt: Long = 0,
)

/** A movie or a show. Several torrents (e.g. season packs) can point to the same show. */
@Entity(tableName = "media")
data class MediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
@Entity(
    tableName = "videos",
    primaryKeys = ["infoHash", "fileIndex"],
    indices = [Index("mediaId")],
)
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

@Dao
interface LibraryDao {
    @Query("SELECT * FROM media ORDER BY addedAt DESC")
    fun allMedia(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media")
    suspend fun allMediaNow(): List<MediaEntity>

    @Query("SELECT * FROM media WHERE id = :id")
    fun media(id: Long): Flow<MediaEntity?>

    @Query("SELECT * FROM media WHERE id = :id")
    suspend fun mediaNow(id: Long): MediaEntity?

    @Query("SELECT * FROM media WHERE imdbId = :imdbId AND kind = :kind AND id != :exceptId LIMIT 1")
    suspend fun findByImdb(imdbId: String, kind: String, exceptId: Long): MediaEntity?

    @Insert
    suspend fun insertMedia(m: MediaEntity): Long

    @Update
    suspend fun updateMedia(m: MediaEntity)

    @Query("DELETE FROM media WHERE id = :id")
    suspend fun deleteMedia(id: Long)

    @Query("UPDATE media SET lastPlayedAt = :now WHERE id = :id")
    suspend fun touchMedia(id: Long, now: Long)

    @Query("SELECT * FROM videos ORDER BY season, episode, path")
    fun allVideos(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos")
    suspend fun allVideosNow(): List<VideoEntity>

    @Query("SELECT * FROM videos WHERE mediaId = :mediaId ORDER BY season, episode, path")
    fun videosFor(mediaId: Long): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE mediaId = :mediaId ORDER BY season, episode, path")
    suspend fun videosForNow(mediaId: Long): List<VideoEntity>

    @Query("SELECT * FROM videos WHERE infoHash = :hash AND fileIndex = :index")
    suspend fun video(hash: String, index: Int): VideoEntity?

    @Query("SELECT * FROM videos WHERE infoHash = :hash AND fileIndex = :index")
    fun videoFlow(hash: String, index: Int): Flow<VideoEntity?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVideos(v: List<VideoEntity>)

    @Update
    suspend fun updateVideo(v: VideoEntity)

    @Query("UPDATE videos SET mediaId = :to WHERE mediaId = :from")
    suspend fun moveVideos(from: Long, to: Long)

    @Query(
        "UPDATE videos SET positionMs = :pos, durationMs = :dur, watched = :watched, lastPlayedAt = :now " +
            "WHERE infoHash = :hash AND fileIndex = :index"
    )
    suspend fun saveProgress(hash: String, index: Int, pos: Long, dur: Long, watched: Boolean, now: Long)

    @Query("UPDATE videos SET watched = :watched, positionMs = 0 WHERE infoHash = :hash AND fileIndex = :index")
    suspend fun setWatched(hash: String, index: Int, watched: Boolean)

    @Query("DELETE FROM videos WHERE mediaId = :mediaId")
    suspend fun deleteVideosFor(mediaId: Long)

    @Query("DELETE FROM videos WHERE infoHash = :hash")
    suspend fun deleteVideosOfTorrent(hash: String)

    @Query("DELETE FROM videos WHERE infoHash = :hash AND fileIndex = :index")
    suspend fun deleteVideo(hash: String, index: Int)

    @Query("SELECT COUNT(*) FROM videos WHERE infoHash = :hash")
    suspend fun videoCount(hash: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTorrent(t: TorrentEntity)

    @Query("SELECT * FROM torrents")
    fun allTorrents(): Flow<List<TorrentEntity>>

    @Query("SELECT * FROM torrents")
    suspend fun allTorrentsNow(): List<TorrentEntity>

    @Query("SELECT * FROM torrents WHERE infoHash = :hash")
    suspend fun torrent(hash: String): TorrentEntity?

    @Query("DELETE FROM torrents WHERE infoHash = :hash")
    suspend fun deleteTorrent(hash: String)

    @Query("UPDATE torrents SET lastPlayedAt = :now WHERE infoHash = :hash")
    suspend fun touchTorrent(hash: String, now: Long)
}

@Database(entities = [TorrentEntity::class, MediaEntity::class, VideoEntity::class], version = 3, exportSchema = false)
abstract class LibraryDb : RoomDatabase() {
    abstract fun dao(): LibraryDao
}

/** v2: awards text from Cinemeta. Keeps existing libraries. */
val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE media ADD COLUMN awards TEXT")
    }
}

/** v3: anime flag and original title. */
val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE media ADD COLUMN anime INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE media ADD COLUMN nativeTitle TEXT")
    }
}

/** The library store on Android: a Room database. */
private lateinit var libraryDb: LibraryDb

internal fun openLibraryDao(): LibraryDao = androidx.room.Room.databaseBuilder(Platform.context, LibraryDb::class.java, "library.db")
    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
    // Only a downgrade (an older beta installed over a newer one) may start the library over.
    // A missing upgrade migration must fail loudly in testing, never wipe someone's library.
    .fallbackToDestructiveMigrationOnDowngrade()
    .build()
    .also { libraryDb = it }
    .dao()

/** Several library changes as one: all or none of them happen, in a single write. */
internal suspend fun <T> libraryBatch(block: suspend () -> T): T = libraryDb.withTransaction(block)

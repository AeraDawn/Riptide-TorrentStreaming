package io.github.aeradawn.riptide.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The watch-history services the library can sync with. */
enum class Service(val key: String, val title: String) {
    SIMKL("simkl", "Simkl"),
    TRAKT("trakt", "Trakt"),
    DRIVE("drive", "Google Drive"),
}

/**
 * Items are identified across devices by IMDb id:
 *  - a movie is "tt0111161"
 *  - an episode is "tt0944947/1/2" (season 1, episode 2)
 */
object SyncKey {
    fun movie(imdb: String) = imdb
    fun episode(imdb: String, season: Int, episode: Int) = "$imdb/$season/$episode"
    /** imdb, season, episode (season/episode null for movies). */
    fun parse(key: String): Triple<String, Int?, Int?> {
        val p = key.split('/')
        return Triple(p[0], p.getOrNull(1)?.toIntOrNull(), p.getOrNull(2)?.toIntOrNull())
    }
}

/** Where a video is in its playback, for resume-anywhere (Drive only). */
data class Progress(val positionMs: Long, val durationMs: Long, val at: Long)

/** One remote service. A sync run calls fetchWatched, then push/progress, then finish. */
internal interface Remote {
    /**
     * Watched keys on the service, limited to [universe] (what the library holds).
     * Returns null when [allowCached] and the service reports nothing changed since [marker].
     */
    suspend fun fetchWatched(universe: Set<String>, allowCached: Boolean): Set<String>?
    suspend fun push(add: Set<String>, remove: Set<String>)
    /** Merge playback positions; returns the remote ones that are newer than ours. */
    suspend fun syncProgress(local: Map<String, Progress>): Map<String, Progress> = emptyMap()
    /** Change marker to store after a successful run (e.g. the service's last-activity time). */
    val marker: String? get() = null
    suspend fun finish() {}
}

class SignInNeeded(message: String) : Exception(message)

/** Persistent sync state: credentials, client ids and the snapshots used to work out changes. */
internal object SyncStore {
    private lateinit var prefs: android.content.SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    }

    fun get(key: String): String = prefs.getString(key, "").orEmpty()
    fun put(key: String, value: String?) = prefs.edit().putString(key, value ?: "").apply()
    fun getLong(key: String): Long = prefs.getLong(key, 0)
    fun putLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()

    fun set(key: String): Set<String> = runCatching {
        val a = JSONArray(prefs.getString(key, "[]"))
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrDefault(emptySet())

    fun putSet(key: String, value: Set<String>) = prefs.edit().putString(key, JSONArray(value.toList()).toString()).apply()

    /** Forget everything about a service (sign-out). Client ids are kept. */
    fun clearSession(s: Service) {
        val e = prefs.edit()
        listOf("token", "refresh", "expires", "remote", "local", "universe", "marker", "lastSync", "lastError", "signedIn", "user", "torrents")
            .forEach { e.remove("${s.key}.$it") }
        e.apply()
    }

    fun json(o: JSONObject) = o.toString()
}

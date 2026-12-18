package io.github.aeradawn.riptide.sync

import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.VideoEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps "watched" (and, for Drive, resume positions) the same across devices. Drive also carries
 * the library (TorrentSync), settings (SettingsSync) and everything else personal (ExtrasSync, H7).
 *
 * Each run compares three things per service: what the library has now, what it had after the
 * last run, and what the service has. Changes made here are sent; changes made elsewhere are
 * applied here. If the same item changed in both places, this device's change wins.
 */
object SyncManager {
    data class DeviceCode(
        val service: Service,
        val userCode: String,
        val url: String,
        val displayUrl: String,
        val deviceCode: String,
        var intervalSec: Int,
        val expiresAt: Long,
    )

    data class Status(
        val signedIn: Boolean,
        val syncing: Boolean = false,
        val lastSync: Long = 0,
        val message: String? = null,
        val error: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    @Volatile private var initialized = false
    internal var appVersion = "1.0"

    private val _status = MutableStateFlow<Map<Service, Status>>(emptyMap())
    val status = _status.asStateFlow()

    /** A sign-in code waiting to be entered on the service's website. */
    private val _pending = MutableStateFlow<DeviceCode?>(null)
    val pending = _pending.asStateFlow()

    fun init() {
        SyncStore.init()
        appVersion = io.github.aeradawn.riptide.Platform.appVersion
        initialized = true
        refreshStatus()
    }

    /** Google Drive: keep settings the same on every device (per-device options excepted). */
    var syncSettings: Boolean
        get() = SyncStore.get("drive.syncSettings") != "0"
        set(v) { SyncStore.put("drive.syncSettings", if (v) "1" else "0"); if (v) requestSync(500) }

    /** Google Drive: also keep the library's torrents the same on every device. */
    var syncTorrents: Boolean
        get() = SyncStore.get("drive.syncTorrents") != "0"
        set(v) { SyncStore.put("drive.syncTorrents", if (v) "1" else "0"); if (v) requestSync(500) }

    fun isSignedIn(s: Service) = SyncStore.get("${s.key}.signedIn") == "1"
    val anySignedIn get() = Service.entries.any { isSignedIn(it) }

    fun clientId(s: Service) = SyncStore.get("${s.key}.clientId")
    fun setClientId(s: Service, v: String) = SyncStore.put("${s.key}.clientId", v.trim())
    fun traktSecret() = SyncStore.get("trakt.clientSecret")
    fun setTraktSecret(v: String) = SyncStore.put("trakt.clientSecret", v.trim())

    private fun refreshStatus(override: Pair<Service, Status>? = null) {
        _status.value = Service.entries.associateWith { s ->
            if (override?.first == s) override.second
            else Status(
                signedIn = isSignedIn(s),
                lastSync = SyncStore.getLong("${s.key}.lastSync"),
                message = SyncStore.get("${s.key}.lastError").ifBlank { null },
                error = SyncStore.get("${s.key}.lastError").isNotBlank(),
            )
        }
    }

    private fun setStatus(s: Service, st: Status) {
        _status.value = _status.value + (s to st)
    }

    // ---------- Sign-in ----------

    private var signInJob: Job? = null

    /** Simkl/Trakt: get a code to type in on their website, then wait for approval. */
    fun startSignIn(s: Service) {
        signInJob?.cancel()
        signInJob = scope.launch {
            try {
                setStatus(s, Status(signedIn = false, message = "Getting a sign-in code…"))
                val code = when (s) {
                    Service.SIMKL -> Simkl.startDeviceCode()
                    Service.TRAKT -> Trakt.startDeviceCode()
                    Service.DRIVE -> return@launch
                }
                _pending.value = code
                setStatus(s, Status(signedIn = false, message = "Waiting for you to enter the code…"))
                while (System.currentTimeMillis() < code.expiresAt) {
                    delay(code.intervalSec * 1000L)
                    val done = when (s) {
                        Service.SIMKL -> Simkl.poll(code)
                        Service.TRAKT -> Trakt.poll(code)
                        Service.DRIVE -> false
                    }
                    if (done) {
                        _pending.value = null
                        note("Signed in to ${s.title}")
                        refreshStatus()
                        syncNow(s)
                        return@launch
                    }
                }
                throw IllegalStateException("The code expired. Try signing in again.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _pending.value = null
                setStatus(s, Status(signedIn = false, message = friendly(e), error = true))
            }
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        _pending.value = null
        refreshStatus()
    }

    /** Drive: called after Google's consent screen (or immediately if already granted). */
    fun driveSignedIn() {
        SyncStore.put("drive.signedIn", "1")
        note("Signed in to Google Drive")
        refreshStatus()
        scope.launch { syncNow(Service.DRIVE) }
    }

    fun signOut(s: Service) {
        SyncStore.clearSession(s)
        if (s == Service.DRIVE) ExtrasSync.reset()
        refreshStatus()
    }

    // ---------- Running ----------

    private var debounce: Job? = null

    /** Schedule a sync soon (batches rapid changes, like marking a whole season). */
    fun requestSync(delayMs: Long = 4_000) {
        if (!initialized || !anySignedIn) return
        debounce?.cancel()
        debounce = scope.launch {
            delay(delayMs)
            for (s in Service.entries) if (isSignedIn(s)) syncNow(s)
        }
    }

    fun syncAllNow() {
        scope.launch { for (s in Service.entries) if (isSignedIn(s)) syncNow(s, force = true) }
    }

    suspend fun syncNow(s: Service, force: Boolean = false) = mutex.withLock {
        if (!isSignedIn(s)) return@withLock
        setStatus(s, Status(signedIn = true, syncing = true, lastSync = SyncStore.getLong("${s.key}.lastSync"), message = "Syncing…"))
        try {
            val remote = when (s) {
                Service.SIMKL -> Simkl.RemoteImpl()
                Service.TRAKT -> Trakt.RemoteImpl()
                Service.DRIVE -> Drive.RemoteImpl()
            }
            // Library first, so torrents added elsewhere get their watched state in this same run.
            val libraryNote = if (s == Service.DRIVE && (syncTorrents || syncSettings)) TorrentSync { Drive.token() }.run(torrents = syncTorrents, settings = syncSettings) else null
            // H7: favourites, watch history, every watched episode and resume point, show settings…
            // after the torrents (so new ones get their marks) and before watched.json (so it sees them).
            val extrasNote = if (s == Service.DRIVE) runCatching { TorrentSync { Drive.token() }.runExtras() }
                .onFailure { note("Google Drive: extras sync failed: ${it.message}") }.getOrNull() else null
            val extra = listOfNotNull(libraryNote, extrasNote).takeIf { it.isNotEmpty() }?.joinToString(", ")
            val summary = run(s, remote, force).let { w -> extra?.let { n -> if (w == "Up to date") n.replaceFirstChar { it.uppercase() } else "$w, $n" } ?: w }
            SyncStore.putLong("${s.key}.lastSync", System.currentTimeMillis())
            SyncStore.put("${s.key}.lastError", null)
            note("${s.title}: $summary")
            refreshStatus(s to Status(signedIn = true, lastSync = System.currentTimeMillis(), message = summary))
        } catch (e: SignInNeeded) {
            SyncStore.put("${s.key}.signedIn", null)
            SyncStore.put("${s.key}.lastError", e.message)
            note("${s.title}: ${e.message}")
            refreshStatus()
        } catch (e: Exception) {
            val msg = friendly(e)
            SyncStore.put("${s.key}.lastError", msg)
            note("${s.title} sync failed: ${e.message}")
            refreshStatus()
        }
    }

    private class Entry(val key: String, val videos: List<VideoEntity>, val main: List<VideoEntity>) {
        val watched get() = main.any { it.watched }
    }

    /** The library as sync keys. Only items identified with an IMDb id can sync. */
    private suspend fun localEntries(): Map<String, Entry> {
        val media = Library.dao.allMediaNow().filter { !it.imdbId.isNullOrBlank() }.associateBy { it.id }
        val videos = Library.dao.allVideosNow().groupBy { it.mediaId }
        val out = HashMap<String, Entry>()
        for ((id, m) in media) {
            val vs = videos[id].orEmpty()
            if (vs.isEmpty()) continue
            val imdb = m.imdbId!!
            if (m.kind == Kind.MOVIE) {
                val main = listOf(vs.maxBy { it.size })
                out[SyncKey.movie(imdb)] = Entry(SyncKey.movie(imdb), vs, main)
            } else {
                vs.filter { it.season != null && it.episode != null }.groupBy { it.season!! to it.episode!! }.forEach { (se, list) ->
                    val k = SyncKey.episode(imdb, se.first, se.second)
                    out[k] = Entry(k, list, list)
                }
            }
        }
        return out
    }

    private suspend fun run(s: Service, remote: Remote, force: Boolean): String {
        val local = localEntries()
        val universe = local.keys
        val lastRemote = SyncStore.set("${s.key}.remote")
        val lastLocal = SyncStore.set("${s.key}.local")
        val lastUniverse = SyncStore.set("${s.key}.universe")
        val nowWatched = local.values.filter { it.watched }.map { it.key }.toSet()

        val localAdds = nowWatched - lastLocal
        val localRemoves = (lastLocal intersect universe) - nowWatched
        val newKeys = universe - lastUniverse

        val fetched = remote.fetchWatched(universe, allowCached = !force && newKeys.isEmpty())
        val remoteNow = fetched ?: (lastRemote intersect universe)
        val remoteAdds = remoteNow - lastRemote
        val remoteRemoves = (lastRemote intersect universe) - remoteNow

        // Send our changes (only what the service doesn't already reflect).
        val toAdd = localAdds - remoteNow
        val toRemove = localRemoves intersect remoteNow
        remote.push(toAdd, toRemove)

        // Apply theirs, except where we changed the same item.
        val markHere = (remoteAdds - localRemoves).filter { local[it]?.watched == false }
        val clearHere = (remoteRemoves - localAdds).filter { local[it]?.watched == true }
        for (k in markHere) local[k]?.let { e -> e.main.forEach { Library.dao.setWatched(it.infoHash, it.fileIndex, true) } }
        for (k in clearHere) local[k]?.let { e -> e.videos.forEach { Library.dao.setWatched(it.infoHash, it.fileIndex, false) } }

        // Resume positions (Drive keeps them; the trackers only track watched).
        var resumed = 0
        if (s == Service.DRIVE) {
            val progress = local.values.mapNotNull { e ->
                val v = e.main.filter { it.lastPlayedAt > 0 }.maxByOrNull { it.lastPlayedAt } ?: return@mapNotNull null
                if (e.watched || v.positionMs <= 0) null else e.key to Progress(v.positionMs, v.durationMs, v.lastPlayedAt)
            }.toMap()
            val newer = remote.syncProgress(progress)
            for ((k, p) in newer) {
                val e = local[k] ?: continue
                if (e.watched || k in markHere) continue
                val v = e.main.first()
                Library.dao.saveProgress(v.infoHash, v.fileIndex, p.positionMs, p.durationMs, false, p.at)
                resumed++
            }
        }
        remote.finish()

        val finalRemote = ((remoteNow + toAdd) - toRemove) intersect universe
        SyncStore.putSet("${s.key}.remote", finalRemote)
        SyncStore.putSet("${s.key}.local", ((nowWatched + markHere) - clearHere.toSet()) intersect universe)
        SyncStore.putSet("${s.key}.universe", universe)
        remote.marker?.let { SyncStore.put("${s.key}.marker", it) }

        val parts = listOfNotNull(
            (toAdd.size + toRemove.size).takeIf { it > 0 }?.let { "sent $it change${if (it == 1) "" else "s"}" },
            (markHere.size + clearHere.size).takeIf { it > 0 }?.let { "updated $it here" },
            resumed.takeIf { it > 0 }?.let { "$it resume point${if (it == 1) "" else "s"}" },
        )
        return if (parts.isEmpty()) "Up to date" else parts.joinToString(", ").replaceFirstChar { it.uppercase() }
    }

    private fun friendly(e: Exception): String = when {
        e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.ConnectException -> "No connection. Will retry later."
        e is Http.HttpError && e.code in 500..599 -> "The service is having trouble (${e.code}). Will retry later."
        io.github.aeradawn.riptide.Platform.describeError(e) != null -> io.github.aeradawn.riptide.Platform.describeError(e)!!
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun note(msg: String) = runCatching { TorrentEngine.note("SYNC", msg) }
}

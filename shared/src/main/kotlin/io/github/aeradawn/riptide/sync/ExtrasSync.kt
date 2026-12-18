package io.github.aeradawn.riptide.sync

import io.github.aeradawn.riptide.DownloadPins
import io.github.aeradawn.riptide.Favorites
import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.NameParser
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.PlayLog
import io.github.aeradawn.riptide.SafeFiles
import io.github.aeradawn.riptide.ShowPrefs
import io.github.aeradawn.riptide.ShowPrefsStore
import io.github.aeradawn.riptide.SubtitlePicks
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.VideoEntity
import io.github.aeradawn.riptide.WatchHistory
import io.github.aeradawn.riptide.libraryBatch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * H7 (owner 12-18): everything personal travels with Drive, in extras.json in the app folder:
 * watched episodes and resume points (also for titles no torrent has here, and titles without an
 * IMDb id: keyed by name + season:episode), the watch history's sittings, favourites, each show's
 * video choices, subtitle picks and pinned downloads.
 *
 * Per item, like the watched sync: what changed here since the last run is sent, what changed
 * elsewhere is applied here; if both changed, this device wins. A removal is kept on Drive as
 * a tombstone (no value) so it doesn't come back from another device. An item missing on Drive
 * is sent again, never taken as removed (a lost file must not wipe every device).
 */
internal object ExtrasSync {
    const val FILE = "extras.json"
    /** Tombstones older than this are dropped from Drive. */
    private const val TOMBSTONE_KEEP_MS = 180L * 24 * 3_600_000

    /** What each part looked like after the last good run (to tell what changed here). */
    private val lastFile get() = File(Platform.dataDir, "sync-extras.json")

    /** Set while applying Drive's changes, so the stores' own change hooks don't schedule a sync. */
    @Volatile private var applying = false

    /** A store changed here: sync soon (Drive only does anything with it). */
    fun changed() {
        if (applying) return
        runCatching { SyncManager.requestSync(10_000) }
    }

    /** Signed out of Drive: the next sign-in starts fresh (Drive's copy wins where both have an item). */
    fun reset() { runCatching { lastFile.delete() } }

    private abstract class Part(val name: String, val label: String) {
        /** Key → value as canonical JSON (or "1" for plain set members). */
        abstract suspend fun snapshot(): Map<String, String>
        /** Applies Drive's [puts] and [removes]; returns how many changed here. */
        abstract suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int
        /** First run on this device, both have the item and they differ: keep this device's? */
        open fun keepLocal(mine: String, theirs: String) = false
    }

    private val favorites = object : Part("favorites", "favourite") {
        override suspend fun snapshot() = Favorites.syncKeys().associateWith { "1" }
        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            Favorites.syncApply(puts.keys, removes)
            return puts.size + removes.size
        }
    }

    private val showPrefs = object : Part("showPrefs", "show setting") {
        override suspend fun snapshot() = ShowPrefsStore.syncAll().mapValues { canon(it.value) }
        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            for ((k, v) in puts) ShowPrefsStore.set(k, ShowPrefs.fromJson(JSONObject(v)))
            for (k in removes) ShowPrefsStore.set(k, ShowPrefs())
            return puts.size + removes.size
        }
    }

    private val subtitles = object : Part("subtitles", "subtitle pick") {
        override suspend fun snapshot() = SubtitlePicks.syncAll().mapValues { canon(it.value) }
        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            SubtitlePicks.syncApply(puts.mapValues { JSONObject(it.value) }, removes)
            return puts.size + removes.size
        }
    }

    /** Pinned downloads: applied only for torrents in this library (tried again each run until they are). */
    private val pins = object : Part("pins", "download") {
        override suspend fun snapshot() = DownloadPins.all().associateWith { "1" }
        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            val videos = Library.dao.allVideosNow().associateBy { "${it.infoHash}:${it.fileIndex}" }
            val pin = puts.keys.mapNotNull { videos[it] }
            val unpin = removes.mapNotNull { videos[it] }
            if (pin.isNotEmpty()) DownloadPins.download(pin)
            if (unpin.isNotEmpty()) DownloadPins.cancel(unpin)
            return pin.size + unpin.size
        }
    }

    /** The watch history page's sittings. */
    private val sessions = object : Part("sessions", "history entr") {
        override suspend fun snapshot() = PlayLog.all().associate { PlayLog.syncKey(it) to canon(PlayLog.toJson(it)) }
        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            PlayLog.syncApply(puts.values.map { PlayLog.fromJson(JSONObject(it)) }, removes)
            return puts.size + removes.size
        }
        // A sitting still open here may have run on longer than Drive's copy.
        override fun keepLocal(mine: String, theirs: String) = JSONObject(mine).optLong("b") > JSONObject(theirs).optLong("b")
    }

    /**
     * Watched marks and resume points, per episode or film: "<title key>|<season:episode or film>",
     * the title key as [WatchHistory] has it (IMDb id, else "name:" + the normalized name). From the
     * library and from what [WatchHistory] kept of videos no longer here. Put on the library's
     * videos when it has them, else kept in [WatchHistory] (shown greyed, restored when added).
     */
    private val watched = object : Part("watched", "watched/resume mark") {
        override suspend fun snapshot(): Map<String, String> {
            val out = HashMap<String, String>()
            for ((t, inner) in WatchHistory.all()) for ((k, m) in inner) out["$t|$k"] = markJson(m.watched, m.positionMs, m.durationMs, m.lastPlayedAt)
            // The library's own state wins over what was kept from earlier copies.
            for ((key, copies) in libraryIndex(aliases = false)) {
                val latest = copies.maxBy { it.lastPlayedAt }
                val w = copies.any { it.watched }
                if (!w && latest.positionMs <= 0 && latest.lastPlayedAt <= 0) continue
                out[key] = markJson(w, if (w) 0 else latest.positionMs, latest.durationMs, copies.maxOf { it.lastPlayedAt })
            }
            return out
        }

        override suspend fun apply(puts: Map<String, String>, removes: Set<String>): Int {
            val index = libraryIndex(aliases = true)
            var n = 0
            libraryBatch {
                for ((key, v) in puts) {
                    val o = JSONObject(v)
                    val w = o.optBoolean("w"); val p = o.optLong("p"); val d = o.optLong("d"); val t = o.optLong("t")
                    val here = index[key]
                    if (here.isNullOrEmpty()) {
                        WatchHistory.put(key.substringBeforeLast('|'), key.substringAfterLast('|'), WatchHistory.Mark(w, p, d, t))
                    } else {
                        for (vid in here) Library.dao.saveProgress(vid.infoHash, vid.fileIndex, if (w) 0 else p, d, w, t)
                        Library.dao.touchMedia(here.first().mediaId, maxOf(t, Library.dao.mediaNow(here.first().mediaId)?.lastPlayedAt ?: 0))
                    }
                    n++
                }
            }
            // Only what WatchHistory kept is forgotten: a title rematched elsewhere changes its key,
            // and that mustn't clear this library's marks.
            for (key in removes) WatchHistory.put(key.substringBeforeLast('|'), key.substringAfterLast('|'), null)
            return n
        }

        override fun keepLocal(mine: String, theirs: String) = JSONObject(mine).optLong("t") > JSONObject(theirs).optLong("t")
    }

    private val parts = listOf(watched, sessions, favorites, showPrefs, subtitles, pins)

    /**
     * The library's videos by "<title key>|<video key>". Films: only the biggest file (not a sample
     * or extra). [aliases]: also under the title's name, for marks sent before it was matched.
     */
    private suspend fun libraryIndex(aliases: Boolean): Map<String, List<VideoEntity>> {
        val dao = Library.dao
        val media = dao.allMediaNow().associateBy { it.id }
        val out = HashMap<String, MutableList<VideoEntity>>()
        for ((mid, vs) in dao.allVideosNow().groupBy { it.mediaId }) {
            val m = media[mid] ?: continue
            val titles = linkedSetOf(WatchHistory.titleKey(m))
            if (aliases) titles += "name:" + NameParser.normalize(m.detectedTitle.ifBlank { m.title })
            val use = if (m.kind == Kind.MOVIE) listOf(vs.maxBy { it.size }) else vs
            for (v in use) {
                val k = WatchHistory.videoKey(m, v) ?: continue
                for (t in titles) out.getOrPut("$t|$k") { mutableListOf() } += v
            }
        }
        return out
    }

    private fun markJson(w: Boolean, p: Long, d: Long, t: Long) = canon(JSONObject().put("w", w).put("p", p).put("d", d).put("t", t))

    /** JSON with its keys sorted, so the same item reads the same on every device. */
    fun canon(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canon(v.opt(it)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.opt(it)) }
        null, JSONObject.NULL -> "null"
        is String -> JSONObject.quote(v)
        is Number -> JSONObject.numberToString(v)
        else -> v.toString()
    }

    /** A value read from Drive, in the same form [Part.snapshot] gives. */
    private fun norm(v: String): String = if (v.startsWith("{")) runCatching { canon(JSONObject(v)) }.getOrDefault(v) else v

    class Result(val upload: JSONObject?, val note: String?, internal val last: JSONObject)

    /**
     * One round: [remote] is extras.json on Drive (null: none yet). Applies Drive's changes here and
     * returns what to upload (null: Drive is up to date). Call [commit] once the upload worked.
     */
    suspend fun merge(remote: JSONObject?): Result {
        val doc = remote ?: JSONObject()
        val all = doc.optJSONObject("parts") ?: JSONObject().also { doc.put("parts", it) }
        // No file on Drive: like a first run (send everything, remove nothing).
        val lastAll = if (remote == null) null else readLast()
        val now = System.currentTimeMillis()
        var dirty = remote == null
        val notes = ArrayList<String>()
        val newLast = JSONObject()
        for (part in parts) {
            val rem = all.optJSONObject(part.name) ?: JSONObject().also { all.put(part.name, it) }
            val mine = part.snapshot()
            val last = lastAll?.optJSONObject(part.name)?.let { o -> o.keys().asSequence().toList().associateWith { o.getString(it) } }
            fun theirs(k: String): String? = rem.optJSONObject(k)?.takeIf { it.has("v") }?.let { norm(it.getString("v")) }
            fun send(k: String, v: String?) {
                rem.put(k, JSONObject().put("t", now).apply { if (v != null) put("v", v) })
                dirty = true
            }

            val sent = HashSet<String>()
            if (last == null) {
                for ((k, v) in mine) {
                    val r = theirs(k)
                    if (!rem.has(k) || (r != null && r != v && part.keepLocal(v, r))) { send(k, v); sent += k }
                }
            } else {
                for (k in mine.keys + last.keys) if (mine[k] != last[k]) { send(k, mine[k]); sent += k }
            }

            val puts = HashMap<String, String>()
            val removes = HashSet<String>()
            for (k in rem.keys().asSequence().toList()) {
                if (k in sent) continue
                val r = theirs(k)
                if (r == mine[k]) continue
                if (r == null) { if (k in mine) removes += k } else puts[k] = r
            }
            // Ours but not on Drive (and not changed here): send it again rather than drop it.
            for ((k, v) in mine) if (k !in sent && !rem.has(k)) send(k, v)

            if (puts.isNotEmpty() || removes.isNotEmpty()) {
                applying = true
                try {
                    val n = part.apply(puts, removes)
                    if (n > 0) notes += "$n ${part.label}${plural(part.label, n)}"
                } catch (e: Exception) {
                    TorrentEngine.note("SYNC", "Drive: couldn't apply ${part.name}: ${e.message}")
                } finally { applying = false }
            }

            // Old tombstones go (every device has long since seen them).
            for (k in rem.keys().asSequence().toList()) {
                val e = rem.optJSONObject(k) ?: continue
                if (!e.has("v") && now - e.optLong("t") > TOMBSTONE_KEEP_MS) { rem.remove(k); dirty = true }
            }
            newLast.put(part.name, JSONObject(part.snapshot()))
        }
        val upload = if (dirty) doc.put("version", 1).put("updated", now) else null
        val note = notes.takeIf { it.isNotEmpty() }?.joinToString(", ", "updated ")
        return Result(upload, note, newLast)
    }

    /** After a good upload (or none needed): remember this run's state. */
    fun commit(r: Result) { runCatching { SafeFiles.write(lastFile, r.last.toString()) } }

    private fun readLast(): JSONObject? = runCatching { JSONObject(SafeFiles.readable(lastFile)?.readText() ?: return null) }.getOrNull()

    private fun plural(label: String, n: Int) = when {
        n == 1 -> if (label.endsWith("entr")) "y" else ""
        label.endsWith("entr") -> "ies"
        else -> "s"
    }
}

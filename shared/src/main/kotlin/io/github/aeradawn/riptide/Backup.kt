package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backup to a single file: the library's torrents (with any manual matches), settings, and
 * watch history (watched marks and resume points). Restoring adds what's missing and brings
 * back progress; nothing already in the library is removed.
 */
object Backup {
    data class Summary(val torrents: Int, val watched: Int, val settings: Boolean)

    fun fileName(): String = "riptide-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"

    suspend fun export(): Pair<ByteArray, Summary> = withContext(Dispatchers.IO) {
        val dao = Library.dao
        val videos = dao.allVideosNow()
        val mediaById = dao.allMediaNow().associateBy { it.id }
        val torrents = JSONArray()
        for (t in dao.allTorrentsNow()) {
            val lt = TorrentStore.load(t.infoHash) ?: continue
            val o = JSONObject().put("hash", t.infoHash).put("name", t.name).put("added", t.addedAt)
                .put("torrent", B64.encode(lt.bytes))
            val media = videos.firstOrNull { it.infoHash == t.infoHash }?.let { mediaById[it.mediaId] }
            if (media != null && media.matchState == MatchState.MANUAL && !media.imdbId.isNullOrBlank()) {
                o.put("imdb", media.imdbId).put("kind", media.kind)
            }
            torrents.put(o)
        }
        val history = JSONArray()
        for (v in videos) {
            if (!v.watched && v.positionMs <= 0) continue
            history.put(
                JSONObject().put("hash", v.infoHash).put("file", v.fileIndex).put("watched", v.watched)
                    .put("position", v.positionMs).put("duration", v.durationMs).put("at", v.lastPlayedAt)
            )
        }
        val doc = JSONObject()
            .put("app", "Riptide").put("format", 1).put("exported", System.currentTimeMillis())
            .put("version", io.github.aeradawn.riptide.ui.AppVersion.name)
            .put("settings", JSONObject(Settings.current.toJson()))
            .put("platform", io.github.aeradawn.riptide.sync.SettingsSync.platform)
            .put("torrents", torrents)
            .put("history", history)
        doc.toString(1).toByteArray() to Summary(torrents.length(), history.length(), true)
    }

    /** Restore from [bytes]; returns what was brought back. */
    suspend fun import(bytes: ByteArray): Summary = withContext(Dispatchers.IO) {
        val doc = runCatching { JSONObject(bytes.decodeToString()) }.getOrNull()
        require(doc != null && doc.optString("app") == "Riptide") { "That isn't a Riptide backup file." }
        val dao = Library.dao

        // Settings: everything except options that belong to this device (storage, network…).
        var settingsDone = false
        doc.optJSONObject("settings")?.let { theirs ->
            // Appearance only comes along from a backup made on the same kind of device.
            val sync = io.github.aeradawn.riptide.sync.SettingsSync
            val samePlatform = doc.optString("platform", sync.platform) == sync.platform
            val look = if (samePlatform) JSONObject().apply { sync.appearance.forEach { k -> if (theirs.has(k)) put(k, theirs.get(k)) } } else null
            val mine = sync.combine(JSONObject(Settings.current.toJson()), theirs, look)
            Settings.update(AppSettings.fromJson(mine.toString()))
            settingsDone = true
        }

        // Torrents not in the library yet.
        val have = dao.allTorrentsNow().map { it.infoHash }.toSet()
        var added = 0
        val list = doc.optJSONArray("torrents") ?: JSONArray()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (o.optString("hash") in have) continue
            runCatching {
                val t = LoadedTorrent.from(B64.decode(o.getString("torrent")))
                val mediaId = Library.add(t)
                val imdb = o.optString("imdb")
                if (imdb.startsWith("tt")) runCatching { Library.applyMatch(mediaId, imdb, o.optString("kind", Kind.SHOW), true) }
                added++
            }.onFailure { TorrentEngine.note("APP", "Backup: couldn't add ${o.optString("name")}: ${it.message}") }
        }

        // Watch history: watched marks and resume points (the furthest one wins).
        var restored = 0
        val history = doc.optJSONArray("history") ?: JSONArray()
        for (i in 0 until history.length()) {
            val h = history.optJSONObject(i) ?: continue
            val v = dao.video(h.optString("hash"), h.optInt("file")) ?: continue
            val watched = h.optBoolean("watched")
            val pos = h.optLong("position")
            if (watched && !v.watched) { dao.setWatched(v.infoHash, v.fileIndex, true); restored++ }
            else if (!watched && !v.watched && pos > v.positionMs) {
                dao.saveProgress(v.infoHash, v.fileIndex, pos, h.optLong("duration"), false, h.optLong("at"))
                restored++
            }
        }
        TorrentEngine.note("APP", "Restored a backup: $added torrent(s), $restored watched/progress mark(s)")
        io.github.aeradawn.riptide.sync.SyncManager.requestSync()
        Summary(added, restored, settingsDone)
    }

    fun describe(s: Summary, exported: Boolean): String = buildString {
        append(if (exported) "Saved " else "Restored ")
        append("${s.torrents} torrent${if (s.torrents == 1) "" else "s"}, ")
        append("${s.watched} watched/progress mark${if (s.watched == 1) "" else "s"}")
        if (s.settings) append(" and settings")
        append(".")
    }

    /** Base64 without platform APIs (works on Android 7 and on the desktop). */
    internal object B64 {
        private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        fun encode(b: ByteArray): String {
            val sb = StringBuilder((b.size + 2) / 3 * 4)
            var i = 0
            while (i < b.size) {
                val n = (b[i].toInt() and 255 shl 16) or ((if (i + 1 < b.size) b[i + 1].toInt() and 255 else 0) shl 8) or (if (i + 2 < b.size) b[i + 2].toInt() and 255 else 0)
                sb.append(A[n shr 18 and 63]).append(A[n shr 12 and 63])
                sb.append(if (i + 1 < b.size) A[n shr 6 and 63] else '=').append(if (i + 2 < b.size) A[n and 63] else '=')
                i += 3
            }
            return sb.toString()
        }
        fun decode(s: String): ByteArray {
            val clean = s.filter { it in A || it == '=' }
            val out = java.io.ByteArrayOutputStream(clean.length * 3 / 4)
            var i = 0
            while (i + 3 < clean.length) {
                val c = IntArray(4) { k -> clean[i + k].let { ch -> if (ch == '=') -1 else A.indexOf(ch) } }
                val n = (c[0] shl 18) or (c[1] shl 12) or ((if (c[2] < 0) 0 else c[2]) shl 6) or (if (c[3] < 0) 0 else c[3])
                out.write(n shr 16 and 255)
                if (c[2] >= 0) out.write(n shr 8 and 255)
                if (c[3] >= 0) out.write(n and 255)
                i += 4
            }
            return out.toByteArray()
        }
    }
}

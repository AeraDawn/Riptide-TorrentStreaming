package io.github.aeradawn.riptide.sync

import io.github.aeradawn.riptide.Kind
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.LoadedTorrent
import io.github.aeradawn.riptide.MatchState
import io.github.aeradawn.riptide.TorrentStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Library sync through Google Drive's hidden app folder: every .torrent in the library is
 * stored there (torrent-<infohash>.torrent) with a small index, so adding a torrent on one
 * device adds it on the others, and removing it removes it everywhere. Manual matches
 * ("Fix match") travel with it.
 *
 * Works like the watched sync: what changed here since the last run is sent, what changed
 * elsewhere is applied here.
 */
internal class TorrentSync(private val token: suspend () -> String) {
    private val api = "https://www.googleapis.com/drive/v3/files"
    private val upload = "https://www.googleapis.com/upload/drive/v3/files"
    private var auth = ""
    private fun h() = mapOf("Authorization" to "Bearer $auth")

    private fun ok(r: Http.Response): Http.Response {
        if (r.code == 401) throw SignInNeeded("Sign in to Google Drive again")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        return r
    }

    /** name -> file id, for files in the app folder whose name starts with [prefix]. */
    private fun list(prefix: String): Map<String, String> {
        val out = HashMap<String, String>()
        var page: String? = null
        do {
            val q = Http.enc("name contains '$prefix'")
            val url = "$api?spaces=appDataFolder&q=$q&pageSize=1000&fields=" + Http.enc("nextPageToken,files(id,name)") +
                (page?.let { "&pageToken=" + Http.enc(it) } ?: "")
            val j = JSONObject(ok(Http.request("GET", url, h())).body)
            val files = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                if (f.getString("name").startsWith(prefix)) out[f.getString("name")] = f.getString("id")
            }
            page = j.optString("nextPageToken").ifBlank { null }
        } while (page != null)
        return out
    }

    private fun download(id: String): ByteArray = ok(Http.request("GET", "$api/$id?alt=media", h())).raw

    private fun create(name: String, bytes: ByteArray, mime: String): String {
        val boundary = "ts" + System.nanoTime()
        val meta = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
        val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
            "--$boundary\r\nContent-Type: $mime\r\n\r\n").toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
        val r = ok(Http.request("POST", "$upload?uploadType=multipart&fields=id", h(), body, "multipart/related; boundary=$boundary"))
        return JSONObject(r.body).getString("id")
    }

    private fun update(id: String, bytes: ByteArray, mime: String) {
        ok(Http.request("PATCH", "$upload/$id?uploadType=media", h(), bytes, mime))
    }

    private fun delete(id: String) {
        val r = Http.request("DELETE", "$api/$id", h())
        if (r.code != 404) ok(r)
    }

    /** Runs one sync; returns a short summary, or null if nothing changed. */
    suspend fun run(torrents: Boolean = true, settings: Boolean = true): String? {
        auth = token()
        val settingsNote = if (settings) runCatching { syncSettings() }.onFailure {
            io.github.aeradawn.riptide.TorrentEngine.note("SYNC", "Settings sync failed: ${it.message}")
        }.getOrNull() else null
        if (!torrents) return settingsNote
        val files = list("torrent-")
        val indexId = list("library-index.json")["library-index.json"]
        val index = indexId?.let { runCatching { JSONObject(download(it).decodeToString()) }.getOrNull() } ?: JSONObject()
        val entries = index.optJSONObject("torrents") ?: JSONObject().also { index.put("torrents", it) }
        var dirty = indexId == null

        val dao = Library.dao
        val localTorrents = dao.allTorrentsNow().associateBy { it.infoHash }
        val local = localTorrents.keys
        val last = SyncStore.set("drive.torrents")
        val remoteLive = entries.keys().asSequence().filter { entries.optJSONObject(it)?.optBoolean("removed") == false }.toSet()

        var sent = 0; var got = 0; var gone = 0

        // Added here: upload.
        for (hash in local - last) {
            if (hash in remoteLive && "torrent-$hash.torrent" in files) continue
            val t = TorrentStore.load(hash) ?: continue
            val name = "torrent-$hash.torrent"
            files[name]?.let { update(it, t.bytes, "application/x-bittorrent") } ?: create(name, t.bytes, "application/x-bittorrent")
            entries.put(hash, entryFor(hash, localTorrents[hash]?.name.orEmpty(), localTorrents[hash]?.addedAt ?: System.currentTimeMillis()))
            dirty = true; sent++
        }
        // Removed here: remove from Drive (and so from the other devices).
        for (hash in last - local) {
            if (hash !in remoteLive) continue
            files["torrent-$hash.torrent"]?.let { delete(it) }
            val keep = hash in SyncStore.set(Library.KEEP_TITLE)
            entries.put(hash, (entries.optJSONObject(hash) ?: JSONObject()).put("removed", true).put("keepTitle", keep).put("at", System.currentTimeMillis()))
            if (keep) SyncStore.putSet(Library.KEEP_TITLE, SyncStore.set(Library.KEEP_TITLE) - hash)
            dirty = true; sent++
        }
        // Added elsewhere: download into the library.
        val failed = HashSet<String>()
        for (hash in remoteLive - local - (last - local)) {
            val id = files["torrent-$hash.torrent"] ?: continue
            try {
                val t = LoadedTorrent.from(download(id))
                val mediaId = Library.add(t)
                val e = entries.optJSONObject(hash)
                val imdb = e?.optString("imdb").orEmpty()
                if (e?.optBoolean("manual") == true && imdb.startsWith("tt")) {
                    runCatching { Library.applyMatch(mediaId, imdb, e.optString("kind", Kind.SHOW), true) }
                }
                got++
            } catch (e: Exception) {
                failed += hash
                io.github.aeradawn.riptide.TorrentEngine.note("SYNC", "Couldn't add synced torrent ${hash.take(8)}: ${e.message}")
            }
        }
        // Removed elsewhere: remove here.
        for (hash in (last intersect local) - remoteLive) {
            if (entries.optJSONObject(hash)?.optBoolean("removed") != true) continue
            Library.removeTorrent(hash, keepTitles = entries.optJSONObject(hash)?.optBoolean("keepTitle") == true)
            gone++
        }
        // Keep manual matches up to date.
        for (hash in local intersect remoteLive) {
            val e = entries.optJSONObject(hash) ?: continue
            val fresh = entryFor(hash, e.optString("name"), e.optLong("added"))
            if (fresh.optString("imdb") != e.optString("imdb") || fresh.optBoolean("manual") != e.optBoolean("manual")) {
                entries.put(hash, fresh); dirty = true
            }
        }

        if (dirty) {
            index.put("version", 1).put("updated", System.currentTimeMillis())
            val bytes = index.toString().toByteArray()
            if (indexId == null) create("library-index.json", bytes, "application/json") else update(indexId, bytes, "application/json")
        }
        val nowLocal = Library.dao.allTorrentsNow().map { it.infoHash }.toSet()
        SyncStore.putSet("drive.torrents", nowLocal - failed)

        val parts = listOfNotNull(
            sent.takeIf { it > 0 }?.let { "sent $it torrent${if (it == 1) "" else "s"}" },
            got.takeIf { it > 0 }?.let { "added $it from other devices" },
            gone.takeIf { it > 0 }?.let { "removed $it" },
        )
        return (parts + listOfNotNull(settingsNote)).takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /** settings.json in the app folder; see [SettingsSync]. */
    private fun syncSettings(): String? {
        val id = list("settings.json")["settings.json"]
        val remote = id?.let { runCatching { JSONObject(download(it).decodeToString()) }.getOrNull() }
        val (upload, note) = SettingsSync.merge(remote)
        if (upload != null) {
            val bytes = upload.toString().toByteArray()
            if (id == null) create("settings.json", bytes, "application/json") else update(id, bytes, "application/json")
        }
        return note
    }

    /** H7: extras.json in the app folder (watched/resume, history, favourites…); see [ExtrasSync]. */
    suspend fun runExtras(): String? {
        auth = token()
        val id = list(ExtrasSync.FILE)[ExtrasSync.FILE]
        // There but unreadable: stop, rather than take it as empty and send everything over it.
        val remote = id?.let { JSONObject(download(it).decodeToString()) }
        val r = ExtrasSync.merge(remote)
        r.upload?.let { doc ->
            val bytes = doc.toString().toByteArray()
            if (id == null) create(ExtrasSync.FILE, bytes, "application/json") else update(id, bytes, "application/json")
        }
        ExtrasSync.commit(r)
        return r.note
    }

    private suspend fun entryFor(hash: String, name: String, added: Long): JSONObject {
        val o = JSONObject().put("name", name).put("added", added).put("removed", false).put("at", System.currentTimeMillis())
        val media = Library.dao.allVideosNow().firstOrNull { it.infoHash == hash }?.let { Library.dao.mediaNow(it.mediaId) }
        if (media != null && media.matchState == MatchState.MANUAL && !media.imdbId.isNullOrBlank()) {
            o.put("imdb", media.imdbId).put("kind", media.kind).put("manual", true)
        }
        return o
    }
}

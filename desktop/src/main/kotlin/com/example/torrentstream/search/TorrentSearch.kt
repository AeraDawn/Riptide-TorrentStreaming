package com.example.torrentstream.search

import com.example.torrentstream.AddController
import com.example.torrentstream.Settings
import com.example.torrentstream.sync.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Torrent search through the user's own Jackett or Prowlarr. Those tools manage the sites
 * (public or private, with the user's own logins) and expose one search API; each of their
 * indexers can be switched off here.
 */
object TorrentSearch {
    data class Indexer(val id: String, val name: String, val private: Boolean)

    data class Result(
        val title: String,
        val indexer: String,
        val size: Long,
        val seeders: Int,
        val leechers: Int,
        val published: String?,
        val category: String?,
        /** .torrent download (through Jackett/Prowlarr), preferred: keeps private-tracker passkeys. */
        val downloadUrl: String?,
        val magnet: String?,
    )

    private val s get() = Settings.current
    val configured: Boolean get() = s.searchUrl.isNotBlank() && s.searchApiKey.isNotBlank()
    private val base get() = s.searchUrl.trim().trimEnd('/')
    private val prowlarr get() = s.searchBackend == "PROWLARR"
    private fun disabled() = s.searchDisabled.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun get(url: String): String {
        val r = Http.request("GET", url, headers = if (prowlarr) mapOf("X-Api-Key" to s.searchApiKey.trim()) else emptyMap())
        if (r.code == 401 || r.code == 403) throw IllegalStateException("${if (prowlarr) "Prowlarr" else "Jackett"} rejected the API key.")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        return r.body
    }

    /** The indexers (sites) set up in Jackett/Prowlarr. */
    suspend fun indexers(): List<Indexer> = withContext(Dispatchers.IO) {
        if (prowlarr) {
            val a = JSONArray(get("$base/api/v1/indexer"))
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("enable", true) }.map {
                Indexer(it.getInt("id").toString(), it.optString("name"), it.optString("privacy") == "private")
            }
        } else {
            val a = JSONArray(get("$base/api/v2.0/indexers?configured=true&apikey=${Http.enc(s.searchApiKey.trim())}"))
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Indexer(it.getString("id"), it.optString("name"), it.optString("type") == "private")
            }
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun search(query: String): List<Result> = withContext(Dispatchers.IO) {
        val off = disabled()
        val enabled = indexers().filter { it.id !in off }
        if (enabled.isEmpty()) return@withContext emptyList()
        val q = Http.enc(query.trim())
        val cats = if (s.searchVideoOnly) listOf(2000, 5000) else emptyList() // Movies, TV
        val results = if (prowlarr) {
            val url = "$base/api/v1/search?query=$q&type=search&limit=200" +
                enabled.joinToString("") { "&indexerIds=${it.id}" } + cats.joinToString("") { "&categories=$it" }
            val a = JSONArray(get(url))
            (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
                Result(
                    title = j.optString("title"),
                    indexer = j.optString("indexer"),
                    size = j.optLong("size"),
                    seeders = j.optInt("seeders"),
                    leechers = j.optInt("leechers"),
                    published = j.optString("publishDate").takeIf { it.isNotBlank() },
                    category = j.optJSONArray("categories")?.optJSONObject(0)?.optString("name"),
                    downloadUrl = j.optString("downloadUrl").takeIf { it.isNotBlank() },
                    magnet = j.optString("magnetUrl").takeIf { it.startsWith("magnet:") },
                )
            }
        } else {
            val url = "$base/api/v2.0/indexers/all/results?apikey=${Http.enc(s.searchApiKey.trim())}&Query=$q" +
                enabled.joinToString("") { "&Tracker%5B%5D=${Http.enc(it.id)}" } + cats.joinToString("") { "&Category%5B%5D=$it" }
            val a = JSONObject(get(url)).optJSONArray("Results") ?: JSONArray()
            (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
                Result(
                    title = j.optString("Title"),
                    indexer = j.optString("Tracker"),
                    size = j.optLong("Size"),
                    seeders = j.optInt("Seeders"),
                    leechers = j.optInt("Peers") - j.optInt("Seeders"),
                    published = j.optString("PublishDate").takeIf { it.isNotBlank() },
                    category = j.optString("CategoryDesc").takeIf { it.isNotBlank() },
                    downloadUrl = j.optString("Link").takeIf { it.startsWith("http") },
                    magnet = j.optString("MagnetUri").takeIf { it.startsWith("magnet:") },
                )
            }
        }
        results.filter { it.seeders >= s.searchMinSeeders }.sortedByDescending { it.seeders }
    }

    /** Add a result to the library: the .torrent if available (some indexers redirect to a magnet). */
    suspend fun add(r: Result) = withContext(Dispatchers.IO) {
        val url = r.downloadUrl
        if (url != null) {
            var target = url
            repeat(5) {
                val c = URL(target).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 60_000
                if (prowlarr) c.setRequestProperty("X-Api-Key", s.searchApiKey.trim())
                try {
                    val code = c.responseCode
                    if (code in 300..399) {
                        val loc = c.getHeaderField("Location").orEmpty()
                        if (loc.startsWith("magnet:")) { AddController.addMagnet(loc); return@withContext }
                        target = URL(URL(target), loc).toString()
                    } else if (code in 200..299) {
                        val bytes = c.inputStream.use { it.readBytes() }
                        if (bytes.isNotEmpty() && bytes[0] == 'd'.code.toByte()) { AddController.addBytes(bytes, r.title); return@withContext }
                        val text = bytes.decodeToString().trim()
                        if (text.startsWith("magnet:")) { AddController.addMagnet(text); return@withContext }
                        return@repeat
                    } else return@repeat
                } finally {
                    c.disconnect()
                }
            }
        }
        r.magnet?.let { AddController.addMagnet(it); return@withContext }
        throw IllegalStateException("Couldn't download this torrent from ${r.indexer}.")
    }
}

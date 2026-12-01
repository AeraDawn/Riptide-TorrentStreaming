package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Metadata with no setup: Cinemeta (Stremio's public IMDb-based catalog) provides artwork,
 * summaries, genres, IMDb ratings, trailers and episode lists without any API key.
 * OMDb is optional (free key by email) and adds Rotten Tomatoes and Metacritic scores.
 */
object Metadata {

    private const val CINEMETA = "https://v3-cinemeta.strem.io"

    data class SearchResult(
        /** IMDb id, e.g. "tt3718778". */
        val id: String,
        val kind: String,
        val title: String,
        val year: Int?,
        val posterUrl: String?,
        /** Search rank, higher is better. */
        val rank: Double,
    )

    data class Episode(val season: Int, val episode: Int, val title: String, val overview: String?, val stillUrl: String?)

    data class Details(
        val id: String,
        val kind: String,
        val title: String,
        val year: Int?,
        val overview: String?,
        val posterUrl: String?,
        val backdropUrl: String?,
        val genres: List<String>,
        val runtimeMin: Int?,
        val imdbRating: String?,
        val awards: String?,
        val trailerKey: String?,
        val episodes: List<Episode>,
    )

    data class Ratings(val imdb: String?, val rottenTomatoes: String?, val metacritic: String?)

    fun hasOmdb() = Settings.current.omdbKey.isNotBlank()

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" && it != "N/A" }

    private fun encode(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    private fun cinemetaType(kind: String) = if (kind == Kind.SHOW) "series" else "movie"

    /** Cinemeta gives small posters in lists; ask for the sharper size. */
    private fun sharpen(url: String?) = url?.replace("/poster/small/", "/poster/medium/")

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException(if (code == 404) "Not found." else "Metadata service error (HTTP $code).")
            return conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    }

    suspend fun search(query: String, kind: String?, year: Int?): List<SearchResult> = withContext(Dispatchers.IO) {
        val kinds = if (kind == null) listOf(Kind.MOVIE, Kind.SHOW) else listOf(kind)
        kinds.flatMap { k ->
            val json = JSONObject(httpGet("$CINEMETA/catalog/${cinemetaType(k)}/top/search=${encode(query)}.json"))
            val metas = json.optJSONArray("metas") ?: JSONArray()
            (0 until metas.length()).mapNotNull { i ->
                val m = metas.getJSONObject(i)
                val id = m.str("imdb_id") ?: m.str("id")?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
                SearchResult(
                    id = id,
                    kind = k,
                    title = m.str("name") ?: return@mapNotNull null,
                    year = m.str("releaseInfo")?.take(4)?.toIntOrNull(),
                    posterUrl = sharpen(m.str("poster")),
                    rank = 100.0 - i * 3,
                )
            }
        }.let { list ->
            // Cinemeta search has no year filter: put same-year results first.
            if (year == null) list else list.sortedByDescending { if (it.year == year) 1 else 0 }
        }
    }

    /** Best automatic match: exact title and year win, then search rank. */
    suspend fun bestMatch(title: String, kind: String, year: Int?): SearchResult? {
        val results = search(title, kind, year)
        val norm = NameParser.normalize(title)
        return results.maxByOrNull { r ->
            var score = r.rank
            if (NameParser.normalize(r.title) == norm) score += 200
            if (year != null && r.year == year) score += 150
            if (year != null && r.year != null && kotlin.math.abs(r.year - year) == 1) score += 50
            score
        }
    }

    suspend fun details(id: String, kind: String): Details = withContext(Dispatchers.IO) {
        val m = JSONObject(httpGet("$CINEMETA/meta/${cinemetaType(kind)}/$id.json")).optJSONObject("meta")
            ?: throw IOException("No details found for this title.")
        val genres = (m.optJSONArray("genres") ?: m.optJSONArray("genre"))?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
        }.orEmpty()
        val trailer = m.optJSONArray("trailers")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.str("type") == "Trailer" }?.str("source")
                ?: a.optJSONObject(0)?.str("source")
        } ?: m.optJSONArray("trailerStreams")?.optJSONObject(0)?.str("ytId")
        val videos = m.optJSONArray("videos") ?: JSONArray()
        val episodes = (0 until videos.length()).mapNotNull { i ->
            val v = videos.getJSONObject(i)
            val season = v.optInt("season", -1)
            val ep = v.optInt("episode", v.optInt("number", -1))
            if (season < 0 || ep < 0) return@mapNotNull null
            Episode(
                season = season,
                episode = ep,
                title = v.str("name") ?: v.str("title") ?: "Episode $ep",
                overview = v.str("overview") ?: v.str("description"),
                stillUrl = v.str("thumbnail"),
            )
        }
        Details(
            id = id,
            kind = kind,
            title = m.str("name") ?: "Untitled",
            year = (m.str("year") ?: m.str("releaseInfo"))?.take(4)?.toIntOrNull(),
            overview = m.str("description"),
            posterUrl = sharpen(m.str("poster")),
            backdropUrl = m.str("background"),
            genres = genres,
            runtimeMin = m.str("runtime")?.let { Regex("""(\d+)""").find(it)?.value?.toIntOrNull() },
            imdbRating = m.str("imdbRating"),
            awards = m.str("awards"),
            trailerKey = trailer,
            episodes = episodes,
        )
    }

    /** Optional: Rotten Tomatoes / Metacritic via OMDb. */
    suspend fun ratings(imdbId: String): Ratings? = withContext(Dispatchers.IO) {
        val key = Settings.current.omdbKey.trim()
        if (key.isEmpty()) return@withContext null
        val j = JSONObject(httpGet("https://www.omdbapi.com/?apikey=${encode(key)}&i=${encode(imdbId)}"))
        if (j.optString("Response") == "False") return@withContext null
        val list = j.optJSONArray("Ratings") ?: JSONArray()
        var rt: String? = null
        var mc: String? = null
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            when (r.str("Source")) {
                "Rotten Tomatoes" -> rt = r.str("Value")
                "Metacritic" -> mc = r.str("Value")?.substringBefore('/')
            }
        }
        Ratings(imdb = j.str("imdbRating"), rottenTomatoes = rt, metacritic = mc ?: j.str("Metascore"))
    }
}

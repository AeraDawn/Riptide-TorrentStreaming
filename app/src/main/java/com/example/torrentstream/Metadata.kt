package com.example.torrentstream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * TMDB (artwork, summaries, episodes, trailers, search) and OMDb (IMDb / Rotten Tomatoes /
 * Metacritic ratings). Both need a free API key, entered in Settings.
 */
object Metadata {

    data class SearchResult(
        val tmdbId: Int,
        val kind: String,
        val title: String,
        val year: Int?,
        val overview: String,
        val posterUrl: String?,
        val popularity: Double,
        val rating: Double?,
    )

    data class Details(
        val tmdbId: Int,
        val kind: String,
        val title: String,
        val year: Int?,
        val overview: String?,
        val tagline: String?,
        val posterUrl: String?,
        val backdropUrl: String?,
        val genres: List<String>,
        val runtimeMin: Int?,
        val tmdbRating: Double?,
        val imdbId: String?,
        val trailerKey: String?,
    )

    data class Episode(val season: Int, val episode: Int, val title: String, val overview: String?, val stillUrl: String?)

    data class Ratings(val imdb: String?, val rottenTomatoes: String?, val metacritic: String?)

    fun hasTmdb() = Settings.current.tmdbKey.isNotBlank()
    fun hasOmdb() = Settings.current.omdbKey.isNotBlank()

    private fun poster(path: String?) = path?.let { "https://image.tmdb.org/t/p/w500$it" }
    private fun backdrop(path: String?) = path?.let { "https://image.tmdb.org/t/p/w1280$it" }
    private fun still(path: String?) = path?.let { "https://image.tmdb.org/t/p/w400$it" }

    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" && it != "N/A" }

    private fun encode(v: String) = URLEncoder.encode(v, "UTF-8")

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val body = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                val msg = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                throw IOException(
                    when (code) {
                        401 -> "The API key was rejected. Check it in Settings → Metadata."
                        404 -> "Not found."
                        else -> "HTTP $code ${msg.orEmpty()}".trim()
                    }
                )
            }
            return conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun tmdb(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val key = Settings.current.tmdbKey.trim()
        if (key.isEmpty()) throw IOException("Add a TMDB API key in Settings → Metadata.")
        // v4 "read access tokens" are long JWTs sent as a header; v3 keys are 32-char query params.
        val bearer = key.length > 40
        val query = (if (bearer) params else params + ("api_key" to key))
            .entries.joinToString("&") { "${it.key}=${encode(it.value)}" }
        val headers = if (bearer) mapOf("Authorization" to "Bearer $key") else emptyMap()
        return JSONObject(httpGet("https://api.themoviedb.org/3$path?$query", headers))
    }

    suspend fun search(query: String, kind: String?, year: Int?): List<SearchResult> = withContext(Dispatchers.IO) {
        val kinds = if (kind == null) listOf(Kind.MOVIE, Kind.SHOW) else listOf(kind)
        kinds.flatMap { k ->
            val params = mutableMapOf("query" to query, "include_adult" to "false")
            if (year != null) params[if (k == Kind.MOVIE) "year" else "first_air_date_year"] = year.toString()
            val json = tmdb(if (k == Kind.MOVIE) "/search/movie" else "/search/tv", params)
            val results = json.optJSONArray("results") ?: JSONArray()
            (0 until results.length()).map { i ->
                val r = results.getJSONObject(i)
                val date = r.str(if (k == Kind.MOVIE) "release_date" else "first_air_date")
                SearchResult(
                    tmdbId = r.getInt("id"),
                    kind = k,
                    title = r.str(if (k == Kind.MOVIE) "title" else "name") ?: "Untitled",
                    year = date?.take(4)?.toIntOrNull(),
                    overview = r.str("overview").orEmpty(),
                    posterUrl = poster(r.str("poster_path")),
                    popularity = r.optDouble("popularity", 0.0),
                    rating = r.optDouble("vote_average", 0.0).takeIf { it > 0 },
                )
            }
        }.sortedByDescending { it.popularity }
    }

    /** Best automatic match: exact title and year win, then popularity. */
    suspend fun bestMatch(title: String, kind: String, year: Int?): SearchResult? {
        var results = search(title, kind, year)
        if (results.isEmpty() && year != null) results = search(title, kind, null)
        val norm = NameParser.normalize(title)
        return results.maxByOrNull { r ->
            var score = r.popularity.coerceAtMost(100.0)
            if (NameParser.normalize(r.title) == norm) score += 200
            if (year != null && r.year == year) score += 150
            if (year != null && r.year != null && kotlin.math.abs(r.year - year) == 1) score += 50
            score
        }
    }

    suspend fun details(tmdbId: Int, kind: String): Details = withContext(Dispatchers.IO) {
        val movie = kind == Kind.MOVIE
        val j = tmdb(if (movie) "/movie/$tmdbId" else "/tv/$tmdbId", mapOf("append_to_response" to "videos,external_ids"))
        val genres = j.optJSONArray("genres")?.let { a -> (0 until a.length()).mapNotNull { a.getJSONObject(it).str("name") } }.orEmpty()
        val runtime = if (movie) j.optInt("runtime", 0).takeIf { it > 0 }
        else j.optJSONArray("episode_run_time")?.let { if (it.length() > 0) it.optInt(0) else null }
        val imdb = j.str("imdb_id") ?: j.optJSONObject("external_ids")?.str("imdb_id")
        val videos = j.optJSONObject("videos")?.optJSONArray("results")
        val trailer = videos?.let { v ->
            val list = (0 until v.length()).map { v.getJSONObject(it) }.filter { it.str("site") == "YouTube" }
            (list.firstOrNull { it.str("type") == "Trailer" && it.optBoolean("official") }
                ?: list.firstOrNull { it.str("type") == "Trailer" }
                ?: list.firstOrNull { it.str("type") == "Teaser" })?.str("key")
        }
        Details(
            tmdbId = tmdbId,
            kind = kind,
            title = j.str(if (movie) "title" else "name") ?: "Untitled",
            year = j.str(if (movie) "release_date" else "first_air_date")?.take(4)?.toIntOrNull(),
            overview = j.str("overview"),
            tagline = j.str("tagline"),
            posterUrl = poster(j.str("poster_path")),
            backdropUrl = backdrop(j.str("backdrop_path")),
            genres = genres,
            runtimeMin = runtime,
            tmdbRating = j.optDouble("vote_average", 0.0).takeIf { it > 0 },
            imdbId = imdb,
            trailerKey = trailer,
        )
    }

    suspend fun season(tmdbId: Int, season: Int): List<Episode> = withContext(Dispatchers.IO) {
        val j = tmdb("/tv/$tmdbId/season/$season")
        val eps = j.optJSONArray("episodes") ?: JSONArray()
        (0 until eps.length()).map { i ->
            val e = eps.getJSONObject(i)
            Episode(
                season = season,
                episode = e.optInt("episode_number"),
                title = e.str("name") ?: "Episode ${e.optInt("episode_number")}",
                overview = e.str("overview"),
                stillUrl = still(e.str("still_path")),
            )
        }
    }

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

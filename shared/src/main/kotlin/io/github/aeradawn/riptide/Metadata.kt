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

    data class Episode(val season: Int, val episode: Int, val title: String, val overview: String?, val stillUrl: String?, val released: String? = null)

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

    private fun httpGet(url: String, readMs: Int = 20_000): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = readMs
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
        val direct = scored(search(title, kind, year), listOf(title), year)
        if (direct != null && direct.second >= 200) return direct.first
        // Anime and other foreign titles are often named in romaji or the original language
        // ("Shingeki no Kyojin"): ask AniList for the other names and search those too.
        val alt = runCatching { animeTitles(title) }.getOrNull()
        if (alt != null) {
            val names = listOfNotNull(alt.english, alt.romaji, alt.native).distinct()
            val results = names.flatMap { n -> runCatching { search(n, kind, alt.year ?: year) }.getOrDefault(emptyList()) }
            scored(results, names + title, alt.year ?: year)?.takeIf { it.second >= 200 || direct == null }?.let { return it.first }
        }
        return direct?.first
    }

    private fun scored(results: List<SearchResult>, names: List<String>, year: Int?): Pair<SearchResult, Double>? {
        val norms = names.map { NameParser.normalize(it) }.toSet()
        return results.map { r ->
            var score = r.rank
            if (NameParser.normalize(r.title) in norms) score += 200
            if (year != null && r.year == year) score += 150
            if (year != null && r.year != null && kotlin.math.abs(r.year - year) == 1) score += 50
            r to score
        }.maxByOrNull { it.second }
    }

    data class AnimeTitles(val english: String?, val romaji: String?, val native: String?, val year: Int?, val synonyms: List<String> = emptyList())

    /**
     * An anime's English and Japanese titles, when AniList has one that is really this title
     * (one of its names is [title], and the year is within one of [year]). Null otherwise, so
     * western animation that happens to share a word with an anime isn't taken for one.
     */
    suspend fun animeInfo(title: String, year: Int?): AnimeTitles? {
        val a = runCatching { animeTitles(title) }.getOrNull() ?: return null
        val want = NameParser.normalize(title)
        val names = listOfNotNull(a.english, a.romaji, a.native) + a.synonyms
        if (names.none { NameParser.normalize(it) == want }) return null
        if (year != null && a.year != null && kotlin.math.abs(a.year - year) > 1) return null
        return a
    }

    /** AniList (public, no key): the English/romaji names of an anime called [query] in any of them. */
    private suspend fun animeTitles(query: String): AnimeTitles? = withContext(Dispatchers.IO) {
        val gql = JSONObject()
            .put("query", "query(\$q:String){Media(search:\$q,type:ANIME){title{english romaji native} synonyms startDate{year}}}")
            .put("variables", JSONObject().put("q", query))
        val c = java.net.URL("https://graphql.anilist.co").openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "application/json")
        c.outputStream.use { it.write(gql.toString().toByteArray()) }
        if (c.responseCode != 200) return@withContext null
        val media = JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("data")?.optJSONObject("Media") ?: return@withContext null
        val t = media.optJSONObject("title") ?: return@withContext null
        val syn = media.optJSONArray("synonyms")?.let { s -> (0 until s.length()).mapNotNull { s.optString(it).takeIf { n -> n.isNotBlank() } } }.orEmpty()
        AnimeTitles(t.str("english"), t.str("romaji"), t.str("native"), media.optJSONObject("startDate")?.optInt("year")?.takeIf { it > 0 }, syn)
    }

    suspend fun details(id: String, kind: String): Details = withContext(Dispatchers.IO) {
        // Long anime listings are over a megabyte (One Piece): more time, and a second try.
        val url = "$CINEMETA/meta/${cinemetaType(kind)}/$id.json"
        val body = runCatching { httpGet(url, 45_000) }.getOrElse { e -> if (e.message == "Not found.") throw e; kotlinx.coroutines.delay(2_000); httpGet(url, 60_000) }
        val m = JSONObject(body).optJSONObject("meta")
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
                released = v.str("released") ?: v.str("firstAired"),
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

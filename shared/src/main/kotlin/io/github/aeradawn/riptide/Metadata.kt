package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
        /** IMDb rating and genres, when the source gives them (catalogue browsing, F2). */
        val rating: Double? = null,
        val genres: List<String> = emptyList(),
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

    // Typeahead answers by kind + query, so typing back over a word is instant (F2).
    private val suggestCache = object : LinkedHashMap<String, List<SearchResult>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SearchResult>>?) = size > 100
    }

    /** A cached answer for this query, or null; lets the search box show it without waiting. */
    fun cachedSuggest(query: String, kind: String?): List<SearchResult>? =
        synchronized(suggestCache) { suggestCache["${kind ?: ""}|${query.trim().lowercase()}"] }

    /**
     * Fast search as you type (F2): IMDb's suggestion endpoint, built for typeahead (keyless but
     * unofficial), films and shows in one call, ~8 results. Same tt ids as Cinemeta, so pages open
     * the same way. Falls back to Cinemeta [search] if IMDb fails or has nothing usable.
     */
    suspend fun suggest(query: String, kind: String?): List<SearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        val key = "${kind ?: ""}|$q"
        synchronized(suggestCache) { suggestCache[key] }?.let { return@withContext it }
        val found = runCatching { imdbSuggest(q, kind) }.getOrDefault(emptyList())
            .ifEmpty { search(q, kind, null) }
        if (found.isNotEmpty()) synchronized(suggestCache) { suggestCache[key] = found }
        found
    }

    private fun imdbSuggest(q: String, kind: String?): List<SearchResult> {
        val json = JSONObject(httpGet("https://v3.sg.media-imdb.com/suggestion/x/${encode(q)}.json", readMs = 8_000))
        val d = json.optJSONArray("d") ?: return emptyList()
        return (0 until d.length()).mapNotNull { i ->
            val m = d.optJSONObject(i) ?: return@mapNotNull null
            val id = m.str("id")?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            // Only films and series; people, episodes, games and the like are dropped.
            val k = when (m.str("qid")) {
                "movie", "tvMovie" -> Kind.MOVIE
                "tvSeries", "tvMiniSeries" -> Kind.SHOW
                else -> return@mapNotNull null
            }
            if (kind != null && k != kind) return@mapNotNull null
            SearchResult(
                id = id,
                kind = k,
                title = m.str("l") ?: return@mapNotNull null,
                year = m.optInt("y", 0).takeIf { it > 0 },
                // Full-size images are huge: ask IMDb's image server for a 300 px wide one.
                posterUrl = m.optJSONObject("i")?.str("imageUrl")?.replace("._V1_.", "._V1_QL75_UX300_."),
                rank = 100.0 - i * 3,
            )
        }
    }

    /** Genres Cinemeta's catalogues take, for browsing (F2). */
    val browseGenres = listOf(
        "Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy",
        "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western",
    )

    /** Where the next page of [browse] starts: results to skip; for "newest", the year being walked. */
    data class BrowseCursor(val skip: Int = 0, val year: Int? = null)

    data class BrowsePage(val results: List<SearchResult>, val next: BrowseCursor?)

    /**
     * A page of Cinemeta's catalogue (F2): [sort] "POPULAR" (its "top" list), "RATING" (IMDb
     * rating) or "NEWEST" (by year, this year first, walking back a year when one runs out).
     * [genre] is asked of Cinemeta, except for "newest", whose year list takes no genre: there
     * it's filtered here. Year and rating limits are left to the caller (Cinemeta has none).
     */
    suspend fun browse(kind: String, genre: String?, sort: String, cursor: BrowseCursor = BrowseCursor()): BrowsePage = withContext(Dispatchers.IO) {
        val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val year = cursor.year ?: thisYear
        val (catalog, extra) = when (sort) {
            "RATING" -> "imdbRating" to listOfNotNull(genre?.let { "genre=${encode(it)}" })
            "NEWEST" -> "year" to listOf("genre=$year")
            else -> "top" to listOfNotNull(genre?.let { "genre=${encode(it)}" })
        }
        val parts = extra + listOfNotNull(cursor.skip.takeIf { it > 0 }?.let { "skip=$it" })
        val url = "$CINEMETA/catalog/${cinemetaType(kind)}/$catalog" + (if (parts.isEmpty()) "" else "/" + parts.joinToString("&")) + ".json"
        val metas = JSONObject(httpGet(url)).optJSONArray("metas") ?: JSONArray()
        val list = (0 until metas.length()).mapNotNull { i ->
            val m = metas.optJSONObject(i) ?: return@mapNotNull null
            val id = m.str("imdb_id") ?: m.str("id")?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            val g = (m.optJSONArray("genres") ?: m.optJSONArray("genre"))?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            SearchResult(
                id = id, kind = kind, title = m.str("name") ?: return@mapNotNull null,
                year = m.str("releaseInfo")?.take(4)?.toIntOrNull(), posterUrl = sharpen(m.str("poster")),
                rank = 100.0 - (cursor.skip + i) * 0.1, rating = m.str("imdbRating")?.toDoubleOrNull(), genres = g,
            )
        }
        val shown = if (sort == "NEWEST" && genre != null) list.filter { it.genres.isEmpty() || genre in it.genres } else list
        val next = when {
            metas.length() > 0 -> cursor.copy(skip = cursor.skip + metas.length(), year = cursor.year)
            sort == "NEWEST" && year > 1950 -> BrowseCursor(0, year - 1)
            else -> null
        }
        BrowsePage(shown, next)
    }

    suspend fun search(query: String, kind: String?, year: Int?): List<SearchResult> = withContext(Dispatchers.IO) {
        val kinds = if (kind == null) listOf(Kind.MOVIE, Kind.SHOW) else listOf(kind)
        // Both kinds at once, not one after the other (F2: two round trips was the slow part).
        kotlinx.coroutines.coroutineScope { kinds.map { k -> async { searchKind(query, k) } }.awaitAll() }.flatten().let { list ->
            // Cinemeta search has no year filter: put same-year results first.
            if (year == null) list else list.sortedByDescending { if (it.year == year) 1 else 0 }
        }
    }

    private fun searchKind(query: String, k: String): List<SearchResult> {
        val json = JSONObject(httpGet("$CINEMETA/catalog/${cinemetaType(k)}/top/search=${encode(query)}.json"))
        val metas = json.optJSONArray("metas") ?: JSONArray()
        return (0 until metas.length()).mapNotNull { i ->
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

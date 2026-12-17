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
 * A show page's "Related" and "Cast" tabs (A8), from keyless sources only:
 * - Cast: TVmaze for shows (photo, character, and their other shows); Cinemeta's cast for films
 *   and for shows TVmaze doesn't know.
 * - Related: anime: AniList's recommendations, found on IMDb by name; everything: popular titles
 *   from Cinemeta sharing the most genres (Cinemeta has no "similar" list; TMDB needs a key).
 * Kept in memory per title for the session.
 */
object Related {

    data class CastMember(val name: String, val character: String?, val photoUrl: String?, val tvmazeId: Int?)

    private val castCache = java.util.concurrent.ConcurrentHashMap<String, List<CastMember>>()
    private val relatedCache = java.util.concurrent.ConcurrentHashMap<String, List<Metadata.SearchResult>>()
    private val workCache = java.util.concurrent.ConcurrentHashMap<Int, List<Metadata.SearchResult>>()

    private fun get(url: String, post: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/json")
            if (post != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(post.toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    /** The cast of [m] (main roles first, at most 30). */
    suspend fun cast(m: MediaEntity): List<CastMember> = withContext(Dispatchers.IO) {
        val id = m.imdbId ?: return@withContext emptyList()
        castCache[id]?.let { return@withContext it }
        val found = (if (m.kind == Kind.SHOW) runCatching { tvmazeCast(id) }.getOrDefault(emptyList()) else emptyList())
            .ifEmpty { runCatching { cinemetaCast(id, m.kind) }.getOrDefault(emptyList()) }
            .distinctBy { it.name } // names are the list's keys
            .take(30)
        if (found.isNotEmpty()) castCache[id] = found
        found
    }

    private fun tvmazeCast(imdbId: String): List<CastMember> {
        val show = JSONObject(get("https://api.tvmaze.com/lookup/shows?imdb=${URLEncoder.encode(imdbId, "UTF-8")}"))
        val a = JSONArray(get("https://api.tvmaze.com/shows/${show.getInt("id")}/cast"))
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val p = o.optJSONObject("person") ?: return@mapNotNull null
            val ch = o.optJSONObject("character")
            CastMember(
                name = p.text("name") ?: return@mapNotNull null,
                character = ch?.text("name"),
                // A character picture when the actor has none.
                photoUrl = p.optJSONObject("image")?.text("medium") ?: ch?.optJSONObject("image")?.text("medium"),
                tvmazeId = p.optInt("id").takeIf { it > 0 },
            )
        }.distinctBy { it.name }
    }

    private fun cinemetaCast(imdbId: String, kind: String): List<CastMember> {
        val type = if (kind == Kind.SHOW) "series" else "movie"
        val meta = JSONObject(get("https://v3-cinemeta.strem.io/meta/$type/$imdbId.json")).optJSONObject("meta") ?: return emptyList()
        // Newer entries have photos and characters under app_extras; older ones only names.
        meta.optJSONObject("app_extras")?.optJSONArray("cast")?.let { a ->
            val list = (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                CastMember(o.text("name") ?: return@mapNotNull null, o.text("character"), o.text("photo"), null)
            }
            if (list.isNotEmpty()) return list
        }
        val names = meta.optJSONArray("cast") ?: return emptyList()
        return (0 until names.length()).mapNotNull { names.optString(it).takeIf { n -> n.isNotBlank() }?.let { n -> CastMember(n, null, null, null) } }
    }

    /** Other shows an actor was in (TVmaze), newest first; only those with an IMDb id, so they open like search results. */
    suspend fun work(tvmazeId: Int, except: String?): List<Metadata.SearchResult> = withContext(Dispatchers.IO) {
        workCache[tvmazeId]?.let { return@withContext it.filter { it.id != except } }
        val a = JSONArray(get("https://api.tvmaze.com/people/$tvmazeId/castcredits?embed=show"))
        val list = (0 until a.length()).mapNotNull { i ->
            val s = a.optJSONObject(i)?.optJSONObject("_embedded")?.optJSONObject("show") ?: return@mapNotNull null
            val imdb = s.optJSONObject("externals")?.text("imdb")?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            Metadata.SearchResult(
                id = imdb, kind = Kind.SHOW, title = s.text("name") ?: return@mapNotNull null,
                year = s.text("premiered")?.take(4)?.toIntOrNull(),
                posterUrl = s.optJSONObject("image")?.text("medium"), rank = 0.0,
                rating = s.optJSONObject("rating")?.optDouble("average")?.takeIf { !it.isNaN() },
            )
        }.distinctBy { it.id }.sortedByDescending { it.year ?: 0 }
        workCache[tvmazeId] = list
        list.filter { it.id != except }
    }

    /** Titles like [m], best first (at most 20). */
    suspend fun related(m: MediaEntity): List<Metadata.SearchResult> = withContext(Dispatchers.IO) {
        val id = m.imdbId ?: return@withContext emptyList()
        relatedCache[id]?.let { return@withContext it }
        val anime = if (m.anime) runCatching { animeRecommendations(m.title) }.getOrDefault(emptyList()) else emptyList()
        val byGenre = runCatching { byGenre(m) }.getOrDefault(emptyList())
        val found = (anime + byGenre).filter { it.id != id }.distinctBy { it.id }.take(20)
        if (found.isNotEmpty()) relatedCache[id] = found
        found
    }

    /** Popular titles of the same kind sharing the most genres, closer years first among equals. */
    private suspend fun byGenre(m: MediaEntity): List<Metadata.SearchResult> {
        val genres = m.genreList
        if (genres.isEmpty()) return emptyList()
        val pool = genres.take(2).flatMap { g -> runCatching { Metadata.browse(m.kind, g, "POPULAR").results }.getOrDefault(emptyList()) }
            .distinctBy { it.id }
        return pool.map { r ->
            val shared = r.genres.count { it in genres }
            val near = if (m.year != null && r.year != null) (10 - kotlin.math.abs(m.year - r.year)).coerceAtLeast(0) else 0
            r to shared * 20.0 + near + (r.rating ?: 0.0) + r.rank / 100
        }.filter { (r, _) -> r.genres.isEmpty() || r.genres.any { it in genres } }
            .sortedByDescending { it.second }.map { it.first }.take(16)
    }

    /** AniList's recommendations for an anime (public, no key), each looked up on IMDb by name. */
    private suspend fun animeRecommendations(title: String): List<Metadata.SearchResult> {
        val gql = JSONObject()
            .put("query", "query(\$q:String){Media(search:\$q,type:ANIME){recommendations(sort:RATING_DESC,perPage:10){nodes{mediaRecommendation{title{english romaji} startDate{year}}}}}}")
            .put("variables", JSONObject().put("q", title))
        val nodes = JSONObject(get("https://graphql.anilist.co", gql.toString())).optJSONObject("data")?.optJSONObject("Media")
            ?.optJSONObject("recommendations")?.optJSONArray("nodes") ?: return emptyList()
        return (0 until nodes.length()).mapNotNull { i ->
            val rec = nodes.optJSONObject(i)?.optJSONObject("mediaRecommendation") ?: return@mapNotNull null
            val t = rec.optJSONObject("title")
            val name = t?.text("english") ?: t?.text("romaji") ?: return@mapNotNull null
            val year = rec.optJSONObject("startDate")?.optInt("year", 0)?.takeIf { it > 0 }
            val hits = runCatching { Metadata.suggest(name, null) }.getOrDefault(emptyList())
            hits.firstOrNull { year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1 }
        }
    }
}

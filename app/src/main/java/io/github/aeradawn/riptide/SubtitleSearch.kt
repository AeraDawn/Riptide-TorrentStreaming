package io.github.aeradawn.riptide

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.ln

/**
 * Finds subtitles online for the video being played, and picks the best match.
 *
 * Sources: Podnapisi (no account needed) and, when an API key is set in Settings,
 * OpenSubtitles (which can also match by the file's hash, i.e. timed for this exact release).
 */
object SubtitleSearch {
    private const val UA = "Riptide v1.5"

    data class Query(
        val title: String,
        val year: Int?,
        val imdbId: String?,
        val season: Int?,
        val episode: Int?,
        val fileName: String,
        /** OpenSubtitles hash of the complete file, if available. */
        val hash: String?,
        val language: String,
    ) {
        val isEpisode get() = season != null && episode != null
    }

    class Hit(
        val provider: String,
        val release: String,
        val language: String,
        val downloads: Int,
        val hashMatch: Boolean,
        val hearingImpaired: Boolean,
        val season: Int?,
        val episode: Int?,
        internal val fetch: suspend () -> ByteArray,
    ) {
        var score = 0.0
            internal set
        val name get() = release.ifBlank { "Subtitles" }
    }

    // ---- Search ----

    suspend fun search(q: Query, onNote: (String) -> Unit = {}): List<Hit> = coroutineScope {
        val s = Settings.current
        val jobs = buildList {
            // Needs no account: the OpenSubtitles catalogue as served to Stremio, by IMDb id.
            if (q.imdbId != null) add("OpenSubtitles" to async(Dispatchers.IO) { runCatching { stremioSubs(q) } })
            add("Podnapisi" to async(Dispatchers.IO) { runCatching { podnapisi(q) } })
            if (s.openSubtitlesKey.isNotBlank()) add("OpenSubtitles account" to async(Dispatchers.IO) { runCatching { openSubtitles(q) } })
        }
        val hits = jobs.flatMap { (name, job) ->
            job.await().onFailure { onNote("$name: ${friendly(it)}") }.getOrElse { emptyList() }
                .also { onNote("$name: ${it.size} result${if (it.size == 1) "" else "s"}") }
        }
        hits.filter { h ->
            // Drop other episodes.
            !(q.isEpisode && h.season != null && h.episode != null && (h.season != q.season || h.episode != q.episode))
        }.onEach { it.score = score(q, it) }.sortedByDescending { it.score }
    }

    /** Higher is better: exact file match, then the same release group/source, then popularity. */
    private fun score(q: Query, h: Hit): Double {
        var s = 0.0
        if (h.hashMatch) s += 100
        val want = tokens(q.fileName)
        val have = tokens(h.release)
        s += (want intersect have).size * 4.0
        // Release group (last word of the file name) is the strongest timing hint.
        want.lastOrNull()?.let { g -> if (g.length > 2 && g in have) s += 10 }
        if (q.isEpisode && h.season == q.season && h.episode == q.episode) s += 8
        if (h.language.substringBefore('-') != q.language) s -= 50
        if (h.hearingImpaired) s -= 1
        s += ln(1.0 + h.downloads) * 0.5
        return s
    }

    private val NOISE = setOf("mkv", "mp4", "avi", "srt", "the", "and", "of", "a")
    private fun tokens(name: String): List<String> =
        name.lowercase().substringBeforeLast(".mkv").substringBeforeLast(".mp4")
            .split(Regex("[^a-z0-9]+")).filter { it.length > 1 && it !in NOISE }.distinct()

    private fun friendly(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "couldn't reach the site (no internet, or it's blocked or down)"
        is java.net.SocketTimeoutException -> "the site didn't answer in time"
        else -> e.message ?: e.javaClass.simpleName
    }

    // ---- OpenSubtitles via Stremio's public add-on (no key) ----

    private fun stremioSubs(q: Query): List<Hit> {
        val imdb = q.imdbId!!.let { if (it.startsWith("tt")) it else "tt$it" }
        val id = if (q.isEpisode) "series/$imdb:${q.season}:${q.episode}" else "movie/$imdb"
        // The file's hash (when known) lets the service flag subtitles timed for this exact file.
        val extra = q.hash?.let { "/videoHash=$it" }.orEmpty()
        val j = JSONObject(String(http("https://opensubtitles-v3.strem.io/subtitles/$id$extra.json", accept = "application/json")))
        val arr = j.optJSONArray("subtitles") ?: return emptyList()
        val want3 = runCatching { Locale(q.language).isO3Language }.getOrDefault(q.language)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val lang = o.optString("lang")
            // Only the user's language (Brazilian Portuguese is "pob").
            if (lang != want3 && !(want3 == "por" && lang == "pob")) return@mapNotNull null
            Hit(
                provider = "OpenSubtitles",
                release = o.optString("movieReleaseName").ifBlank { o.optString("subtitleFileName").substringBeforeLast('.') },
                language = q.language,
                downloads = 0,
                hashMatch = o.optString("m") == "h",
                hearingImpaired = o.optString("subtitleFileName").contains(Regex("(?i)\\b(sdh|hi|cc)\\b")),
                season = o.optInt("season", -1).takeIf { it > 0 },
                episode = o.optInt("episode", -1).takeIf { it > 0 },
            ) { http(url) }
        }
    }

    // ---- Podnapisi (no key) ----

    private fun podnapisi(q: Query): List<Hit> {
        val out = ArrayList<Hit>()
        var page = 1
        while (page <= 3) {
            val params = buildList {
                add("keywords" to q.title)
                add("language" to q.language)
                if (q.isEpisode) {
                    add("seasons" to q.season.toString()); add("episodes" to q.episode.toString())
                    add("movie_type" to "tv-series"); add("movie_type" to "mini-series")
                } else {
                    add("movie_type" to "movie")
                    q.year?.let { add("year" to it.toString()) }
                }
                if (page > 1) add("page" to page.toString())
            }
            val url = "https://www.podnapisi.net/subtitles/search/advanced?" + params.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
            val j = JSONObject(String(http(url, accept = "application/json")))
            val data = j.optJSONArray("data") ?: JSONArray()
            for (i in 0 until data.length()) {
                val d = data.getJSONObject(i)
                val id = d.optString("id")
                if (id.isBlank()) continue
                val releases = (d.optJSONArray("releases")?.strings().orEmpty() + d.optJSONArray("custom_releases")?.strings().orEmpty())
                val ep = d.optJSONObject("movie")?.optJSONObject("episode_info")
                out += Hit(
                    provider = "Podnapisi",
                    release = releases.firstOrNull() ?: d.optJSONObject("movie")?.optString("title").orEmpty(),
                    language = d.optString("language", q.language),
                    downloads = d.optInt("downloads", d.optJSONObject("stats")?.optInt("downloads") ?: 0),
                    hashMatch = false,
                    hearingImpaired = d.optJSONArray("flags")?.strings()?.contains("hearing_impaired") == true,
                    season = ep?.optInt("season", -1)?.takeIf { it >= 0 },
                    episode = ep?.optInt("episode", -1)?.takeIf { it >= 0 },
                ) { http("https://www.podnapisi.net/subtitles/${enc(id)}/download?container=zip") }
            }
            if (j.optInt("page", 1) >= j.optInt("all_pages", 1)) break
            page++
        }
        return out
    }

    // ---- OpenSubtitles (free API key) ----

    private const val OS = "https://api.opensubtitles.com/api/v1"
    @Volatile private var osToken: String? = null
    @Volatile private var osTokenUser: String? = null

    private fun openSubtitles(q: Query): List<Hit> {
        // Parameters must be lower-case and sorted, or the API redirects.
        val p = sortedMapOf<String, String>()
        p["languages"] = q.language
        q.hash?.let { p["moviehash"] = it }
        val imdb = q.imdbId?.removePrefix("tt")?.trimStart('0')
        if (q.isEpisode) {
            if (imdb != null) p["parent_imdb_id"] = imdb else p["query"] = q.title.lowercase()
            p["season_number"] = q.season.toString(); p["episode_number"] = q.episode.toString()
        } else {
            if (imdb != null) p["imdb_id"] = imdb else { p["query"] = q.title.lowercase(); q.year?.let { p["year"] = it.toString() } }
        }
        val url = "$OS/subtitles?" + p.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val j = JSONObject(String(osRequest(url)))
        val data = j.optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).mapNotNull { i ->
            val a = data.getJSONObject(i).optJSONObject("attributes") ?: return@mapNotNull null
            val file = a.optJSONArray("files")?.optJSONObject(0) ?: return@mapNotNull null
            val fileId = file.optLong("file_id")
            val fd = a.optJSONObject("feature_details")
            Hit(
                provider = "OpenSubtitles",
                release = a.optString("release").ifBlank { file.optString("file_name") },
                language = a.optString("language", q.language).lowercase(),
                downloads = a.optInt("download_count"),
                hashMatch = a.optBoolean("moviehash_match"),
                hearingImpaired = a.optBoolean("hearing_impaired"),
                season = fd?.optInt("season_number", -1)?.takeIf { it > 0 },
                episode = fd?.optInt("episode_number", -1)?.takeIf { it > 0 },
            ) { osDownload(fileId) }
        }
    }

    private fun osDownload(fileId: Long): ByteArray {
        login()
        val r = JSONObject(String(osRequest("$OS/download", JSONObject().put("file_id", fileId).toString())))
        val link = r.optString("link").ifBlank { throw IOException(r.optString("message", "OpenSubtitles gave no download link")) }
        TorrentEngine.note("PLAYER", "OpenSubtitles downloads left today: ${r.opt("remaining")}")
        return http(link)
    }

    /** Logging in raises the daily download allowance; without an account it's very small. */
    private fun login() {
        val s = Settings.current
        if (s.openSubtitlesUser.isBlank() || s.openSubtitlesPassword.isBlank()) { osToken = null; return }
        if (osToken != null && osTokenUser == s.openSubtitlesUser) return
        val r = JSONObject(String(osRequest("$OS/login", JSONObject().put("username", s.openSubtitlesUser).put("password", s.openSubtitlesPassword).toString(), auth = false)))
        osToken = r.optString("token").ifBlank { throw IOException("OpenSubtitles login failed: ${r.optString("message")}") }
        osTokenUser = s.openSubtitlesUser
    }

    private fun osRequest(url: String, body: String? = null, auth: Boolean = true): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 20_000
            c.setRequestProperty("Api-Key", Settings.current.openSubtitlesKey.trim())
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "application/json")
            if (auth) osToken?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("message") }.getOrNull().orEmpty()
                throw IOException(when (code) {
                    401, 403 -> "the API key or login was refused${if (msg.isNotBlank()) " ($msg)" else ""}"
                    406 -> "daily download limit reached${if (msg.isNotBlank()) " ($msg)" else ""}. Log in with a free account in Settings for more."
                    429 -> "too many requests, try again in a moment"
                    else -> "HTTP $code ${msg}".trim()
                })
            }
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    // ---- Download ----

    /** Fetch [hit], unpack it, fix its text encoding and save it as a file the player can load. */
    suspend fun download(ctx: Context, q: Query, hit: Hit): ExternalSub = withContext(Dispatchers.IO) {
        val raw = hit.fetch()
        val (name, bytes) = unpack(raw, q) ?: throw IOException("The download had no subtitle file in it")
        val ext = name.substringAfterLast('.', "srt").lowercase().takeIf { ExternalSubtitles.isSubtitle("x.$it") } ?: "srt"
        val dir = File(ctx.filesDir, "subtitles").apply { mkdirs() }
        val safe = hit.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80)
        val out = File(dir, "${System.currentTimeMillis()}-$safe.$ext")
        out.writeBytes(toUtf8(bytes))
        val lang = Locale(hit.language.substringBefore('-')).getDisplayLanguage(Locale.ENGLISH).ifBlank { hit.language }
        ExternalSub(out.absolutePath, "$lang · ${hit.name.take(60)} (${hit.provider})", hit.language.substringBefore('-'))
    }

    /** Subtitles often come zipped, sometimes with several episodes inside. */
    private fun unpack(raw: ByteArray, q: Query): Pair<String, ByteArray>? {
        val isZip = raw.size > 4 && raw[0] == 'P'.code.toByte() && raw[1] == 'K'.code.toByte()
        if (!isZip) return "subtitles.srt" to raw
        val entries = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(raw)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && ExternalSubtitles.isSubtitle(e.name)) entries += e.name to z.readBytes()
            }
        }
        if (entries.size <= 1) return entries.firstOrNull()
        val tag = if (q.isEpisode) Regex("(?i)s0*${q.season}[ ._-]?e0*${q.episode}(?!\\d)|\\b0*${q.season}x0*${q.episode}\\b") else null
        return entries.firstOrNull { tag != null && tag.containsMatchIn(it.first) }
            ?: entries.firstOrNull { it.first.endsWith(".srt", true) }
            ?: entries.first()
    }

    /** The player reads subtitles as UTF-8; many .srt files are in an older Windows encoding. */
    private fun toUtf8(b: ByteArray): ByteArray {
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try { utf8.decode(ByteBuffer.wrap(b)); b } catch (_: CharacterCodingException) {
            String(b, charset("windows-1252")).toByteArray(Charsets.UTF_8)
        }
    }

    // ---- Helpers ----

    /** Two-letter code for the language the user reads ("en" for "eng", "en-US" or blank on an English phone). */
    /** [setting]: the language chosen in Settings (anime can have its own, S7); blank = the phone's. */
    fun preferredLanguage(setting: String = Settings.current.subtitleLanguage): String {
        val raw = setting.trim().lowercase().ifBlank { Locale.getDefault().language }.substringBefore('-').substringBefore('_')
        if (raw.length == 3) Locale.getISOLanguages().firstOrNull { runCatching { Locale(it).isO3Language }.getOrNull() == raw }?.let { return it }
        return raw
    }

    fun sameLanguage(a: String?, b: String): Boolean {
        if (a == null) return false
        val x = a.lowercase().substringBefore('-')
        if (x == b) return true
        return runCatching { Locale(x).isO3Language == Locale(b).isO3Language }.getOrDefault(false)
    }

    /** OpenSubtitles' file hash: size plus the 64-bit sums of the first and last 64 KB. */
    fun hashOf(file: File): String? = runCatching {
        val chunk = 65536L
        RandomAccessFile(file, "r").use { f ->
            val size = f.length()
            if (size < chunk * 2) return null
            var h = size
            for (start in longArrayOf(0, size - chunk)) {
                val buf = ByteArray(chunk.toInt())
                f.seek(start); f.readFully(buf)
                val lb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
                while (lb.hasRemaining()) h += lb.get()
            }
            "%016x".format(h)
        }
    }.getOrNull()

    private fun http(url: String, accept: String? = null): ByteArray {
        var target = url
        repeat(5) {
            val c = URL(target).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", UA)
                accept?.let { c.setRequestProperty("Accept", it) }
                val code = c.responseCode
                if (code in 300..399) { target = URL(URL(target), c.getHeaderField("Location")).toString(); return@repeat }
                if (code !in 200..299) throw IOException("HTTP $code from ${URL(target).host}")
                return c.inputStream.use { it.readBytes() }
            } finally { c.disconnect() }
        }
        throw IOException("Too many redirects")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun JSONArray.strings() = (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
}

package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.sync.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File
import java.io.IOException

/**
 * Finds newer builds on the project's GitHub releases (each push makes one, tagged build-N) and
 * downloads them. The platform half ([Updater]) decides when to check and how to install.
 */
object UpdateCheck {
    const val REPO = "AeraDawn/Riptide-TorrentStreaming"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"

    /** A file attached to a release. */
    class Asset(val url: String, val size: Long)

    /**
     * A release newer than the running build. [url]/[size] are the asset that was asked for;
     * [assets] lists everything attached (Windows updates fetch several parts).
     */
    class Release(val build: Int, val name: String, val url: String, val size: Long, val page: String, val assets: Map<String, Asset> = emptyMap())

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        /** Newer build found but not downloaded (e.g. on mobile data). */
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Ready(val release: Release, val file: File) : State
        data class Failed(val message: String) : State
    }

    internal val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    // Versions (as in the VERSION file): builds before 120 were 1.5.<build>; 120–126 were
    // 1.6.0–1.6.6 (127, a cancelled main build that released nothing, would read 1.6.7); from
    // build 128 (1.7) each build adds one to the second number, which runs 0–11 before the
    // first goes up (1.11 → 2.0). Windows installers add ".0".
    private const val FIRST_BUILD = 128
    private const val FIRST_STEP = 1 * 12 + 7

    /** The version name of build [build]. */
    fun versionOf(build: Int): String = when {
        build < 120 -> "1.5.$build"
        build < FIRST_BUILD -> "1.6.${build - 120}"
        else -> (FIRST_STEP + build - FIRST_BUILD).let { "${it / 12}.${it % 12}" }
    }

    /** The build number a version name stands for (0 for a local build). */
    fun buildOf(version: String): Int {
        val p = version.trim().split('.').map { it.toIntOrNull() ?: return 0 }
        if (p.size < 2) return 0
        val (major, minor) = p
        val last = p.getOrNull(2)
        // Three numbers with a non-zero last, or below 1.7: the older numbering.
        if (last != null && (last != 0 || major * 12 + minor < FIRST_STEP)) {
            return when {
                last >= 20 || (major == 1 && minor <= 5) -> last
                major == 1 && minor == 6 -> 120 + last
                else -> last
            }
        }
        if (minor >= 12) return 0
        val step = major * 12 + minor
        return if (step < FIRST_STEP) 0 else step - FIRST_STEP + FIRST_BUILD
    }

    private fun api(path: String) = Http.request("GET", "https://api.github.com/repos/$REPO/$path",
        mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "Riptide-updater"))

    /** [rel] as a Release if it's this channel's, newer than [current] and has [asset]. */
    private fun releaseOf(rel: org.json.JSONObject, asset: String, current: Int): Release? {
        // Each channel only sees its own releases: stable "build-N", beta "beta-N" (prereleases).
        if (rel.optBoolean("draft") || rel.optBoolean("prerelease") != BuildChannel.BETA) return null
        val tag = rel.optString("tag_name")
        if (!tag.startsWith(BuildChannel.TAG_PREFIX)) return null
        val build = tag.removePrefix(BuildChannel.TAG_PREFIX).toIntOrNull() ?: return null
        if (build <= current) return null
        val list = rel.optJSONArray("assets") ?: return null
        val assets = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optString("state", "uploaded") == "uploaded" }
            .associate { it.optString("name") to Asset(it.optString("browser_download_url"), it.optLong("size")) }
        // Beta files are named after their version ("1-01-01-2027-Riptide-Beta.apk").
        val wanted = assets[asset] ?: assets.entries.firstOrNull { it.key.endsWith("-$asset") }?.value ?: return null
        return Release(build, rel.optString("name").ifBlank { "build $build" }, wanted.url, wanted.size, rel.optString("html_url", RELEASES_PAGE), assets)
    }

    /** The newest release that has [asset] attached, or null if none is newer than [current]. */
    fun newest(asset: String, current: Int): Release? {
        val r = api("releases?per_page=100")
        if (r.code == 404) throw IOException("Releases aren't public")
        if (!r.ok) throw IOException("GitHub answered ${r.code}")
        val arr = JSONArray(r.body)
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val rel = releaseOf(arr.getJSONObject(i), asset, current) ?: continue
            if (best == null || rel.build > best.build) best = rel
        }
        // GitHub's release list can lag a new release by many minutes (seen: 20+), while its tag
        // and the release fetched by tag are there at once. So also look at the newest tag.
        runCatching {
            val refs = api("git/matching-refs/tags/${BuildChannel.TAG_PREFIX}")
            if (refs.ok) {
                val tags = JSONArray(refs.body)
                val top = (0 until tags.length())
                    .mapNotNull { tags.getJSONObject(it).optString("ref").removePrefix("refs/tags/${BuildChannel.TAG_PREFIX}").toIntOrNull() }
                    .filter { it > maxOf(current, best?.build ?: 0) }
                    .sortedDescending()
                for (n in top.take(3)) {
                    val one = api("releases/tags/${BuildChannel.TAG_PREFIX}$n")
                    val rel = if (one.ok) releaseOf(org.json.JSONObject(one.body), asset, current) else null
                    if (rel != null) { best = rel; break }
                }
            }
        }
        return best
    }

    /** Downloads [r]'s asset to [dest], reporting progress in [state]. */
    fun download(r: Release, dest: File) = download(r.url, r.size, dest) { _state.value = State.Downloading(r, it) }

    /** Downloads [url] ([size] bytes if known) to [dest], calling [progress] with 0..1. */
    fun download(url: String, size: Long, dest: File, progress: (Float) -> Unit) {
        if (dest.exists() && dest.length() == size && size > 0) return
        val part = File(dest.path + ".part")
        dest.parentFile?.mkdirs()
        var from = java.net.URL(url)
        var c: java.net.HttpURLConnection
        var hops = 0
        while (true) { // GitHub redirects to its file host
            c = from.openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Riptide-updater")
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) { from = java.net.URL(from, c.getHeaderField("Location")); c.disconnect(); continue }
            if (code !in 200..299) { c.disconnect(); throw IOException("Download failed (HTTP $code)") }
            break
        }
        try {
            val total = c.contentLengthLong.takeIf { it > 0 } ?: size
            c.inputStream.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != lastPct) { lastPct = pct; progress(pct / 100f) }
                    }
                }
            }
        } finally { c.disconnect() }
        if (size > 0 && part.length() != size) { part.delete(); throw IOException("Download was incomplete") }
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("Couldn't save the update")
    }
}

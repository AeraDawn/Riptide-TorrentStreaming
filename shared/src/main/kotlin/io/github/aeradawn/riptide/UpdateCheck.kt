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

    // Versions (as in the VERSION file): builds before 120 were 1.5.<build>; build 120 is 1.6.0,
    // then the last number counts 0–19, the middle goes up every 20 builds, the first every 20 of those.
    private const val FIRST_BUILD = 120
    private const val FIRST_TOTAL = (1 * 20 + 6) * 20

    /** The version name of build [build]. */
    fun versionOf(build: Int): String {
        if (build < FIRST_BUILD) return "1.5.$build"
        val t = FIRST_TOTAL + build - FIRST_BUILD
        return "${t / 400}.${t / 20 % 20}.${t % 20}"
    }

    /** The build number a version name stands for (0 for a local build). */
    fun buildOf(version: String): Int {
        val p = version.trim().split('.').map { it.toIntOrNull() ?: return 0 }
        if (p.size < 3) return 0
        val (major, minor, last) = p
        val t = (major * 20 + minor) * 20 + last
        // Older numbering: the last part was the build itself.
        return if (last >= 20 || t < FIRST_TOTAL) last else t - FIRST_TOTAL + FIRST_BUILD
    }

    /** The newest release that has [asset] attached, or null if none is newer than [current]. */
    fun newest(asset: String, current: Int): Release? {
        val r = Http.request("GET", "https://api.github.com/repos/$REPO/releases?per_page=100",
            mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "Riptide-updater"))
        if (r.code == 404) throw IOException("Releases aren't public")
        if (!r.ok) throw IOException("GitHub answered ${r.code}")
        val arr = JSONArray(r.body)
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val rel = arr.getJSONObject(i)
            // Each channel only sees its own releases: stable "build-N", beta "beta-N" (prereleases).
            if (rel.optBoolean("draft") || rel.optBoolean("prerelease") != BuildChannel.BETA) continue
            val tag = rel.optString("tag_name")
            if (!tag.startsWith(BuildChannel.TAG_PREFIX)) continue
            val build = tag.removePrefix(BuildChannel.TAG_PREFIX).toIntOrNull() ?: continue
            if (build <= current || (best != null && build <= best.build)) continue
            val list = rel.optJSONArray("assets") ?: continue
            val assets = (0 until list.length()).map { list.getJSONObject(it) }
                .filter { it.optString("state", "uploaded") == "uploaded" }
                .associate { it.optString("name") to Asset(it.optString("browser_download_url"), it.optLong("size")) }
            // Beta files are named after their version ("1-01-01-2027-Riptide-Beta.apk").
            val wanted = assets[asset] ?: assets.entries.firstOrNull { it.key.endsWith("-$asset") }?.value ?: continue
            best = Release(build, rel.optString("name").ifBlank { "build $build" }, wanted.url, wanted.size, rel.optString("html_url", RELEASES_PAGE), assets)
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

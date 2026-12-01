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
    const val REPO = "AeraDawn/TorrentStreamApk"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"

    class Release(val build: Int, val name: String, val url: String, val size: Long, val page: String)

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

    /** The build number at the end of a version like 1.5.90 (0 for a local build). */
    fun buildOf(version: String): Int = version.substringAfterLast('.').toIntOrNull()?.takeIf { version.count { it == '.' } >= 2 } ?: 0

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
            if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
            val build = rel.optString("tag_name").removePrefix("build-").toIntOrNull() ?: continue
            if (build <= current || (best != null && build <= best.build)) continue
            val assets = rel.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name") == asset && a.optString("state", "uploaded") == "uploaded") {
                    best = Release(build, rel.optString("name").ifBlank { "build $build" }, a.optString("browser_download_url"), a.optLong("size"), rel.optString("html_url", RELEASES_PAGE))
                }
            }
        }
        return best
    }

    /** Downloads [r] to [dest] (resuming nothing: small enough), reporting progress. */
    fun download(r: Release, dest: File) {
        if (dest.exists() && dest.length() == r.size && r.size > 0) return
        val part = File(dest.path + ".part")
        dest.parentFile?.mkdirs()
        var url = java.net.URL(r.url)
        var c: java.net.HttpURLConnection
        var hops = 0
        while (true) { // GitHub redirects to its file host
            c = url.openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Riptide-updater")
            val code = c.responseCode
            if (code in 300..399 && hops++ < 5) { url = java.net.URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
            if (code !in 200..299) { c.disconnect(); throw IOException("Download failed (HTTP $code)") }
            break
        }
        try {
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
            c.inputStream.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != lastPct) { lastPct = pct; _state.value = State.Downloading(r, pct / 100f) }
                    }
                }
            }
        } finally { c.disconnect() }
        if (r.size > 0 && part.length() != r.size) { part.delete(); throw IOException("Download was incomplete") }
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("Couldn't save the update")
    }
}

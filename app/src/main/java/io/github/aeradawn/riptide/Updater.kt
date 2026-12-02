package io.github.aeradawn.riptide

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.core.content.FileProvider
import io.github.aeradawn.riptide.UpdateCheck.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Android side of updates: checks GitHub now and then, downloads the new Riptide.apk into the
 * cache (only on Wi-Fi unless you ask), keeps just that one APK, and hands it to the installer.
 */
object Updater {
    private val ASSET = if (BuildChannel.BETA) "Riptide-Beta.apk" else "Riptide.apk"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false

    private val ctx: Context get() = Platform.context
    private fun dir() = File(ctx.cacheDir, "updates")
    private val prefs by lazy { Prefs("updates") }
    /** This install's build number (its versionCode; 1 for a local build). */
    fun currentBuild(): Int = runCatching {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    }.getOrDefault(0).takeIf { it > 1 } ?: 0

    /** Build the user said "Later" to, so the prompt doesn't come back for it every launch. */
    fun dismissedBuild() = prefs.getInt("dismissed", 0)
    fun dismiss(build: Int) = prefs.edit().putInt("dismissed", build).apply()

    /** On launch: tidy old APKs, and check if it's been a while (and auto-updates are on). */
    fun onLaunch() {
        val last = prefs.getLong("lastCheck", 0)
        if (Settings.current.autoUpdate && System.currentTimeMillis() - last >= CHECK_EVERY_MS) {
            check(manual = false) // tidies up as it goes
            return
        }
        scope.launch {
            if (running) return@launch
            cleanup(keep = null)
            // Still offer an update downloaded earlier.
            if (Settings.current.autoUpdate) readyFromCache()?.let { UpdateCheck._state.value = it }
        }
    }

    /** Look for a newer build; download it if allowed. [manual] = the "Check now" button. */
    fun check(manual: Boolean, forceDownload: Boolean = false) {
        if (running) return
        running = true
        scope.launch {
            try {
                UpdateCheck._state.value = State.Checking
                val current = currentBuild()
                if (current <= 0 && !manual) { UpdateCheck._state.value = State.Idle; return@launch }
                val r = UpdateCheck.newest(ASSET, current)
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                if (r == null) {
                    cleanup(keep = null)
                    UpdateCheck._state.value = State.UpToDate
                    return@launch
                }
                val dest = File(dir(), "Riptide-${r.build}.apk")
                cleanup(keep = dest)
                val metered = runCatching { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }.getOrDefault(false)
                if (metered && !manual && !forceDownload && !(dest.exists() && dest.length() == r.size)) {
                    UpdateCheck._state.value = State.Available(r)
                    return@launch
                }
                UpdateCheck._state.value = State.Downloading(r, 0f)
                UpdateCheck.download(r, dest)
                TorrentEngine.note("APP", "Update ${r.name} downloaded")
                UpdateCheck._state.value = State.Ready(r, dest)
            } catch (e: Exception) {
                UpdateCheck._state.value = if (manual || forceDownload) State.Failed(e.message ?: "Couldn't check for updates") else State.Idle
            } finally {
                running = false
            }
        }
    }

    /** An already-downloaded newer APK, if there is one. */
    private fun readyFromCache(): State.Ready? {
        val current = currentBuild()
        val f = dir().listFiles()?.filter { it.name.endsWith(".apk") }
            ?.maxByOrNull { buildFromName(it) } ?: return null
        val b = buildFromName(f)
        if (b <= current) return null
        return State.Ready(UpdateCheck.Release(b, "Riptide build $b", "", f.length(), UpdateCheck.RELEASES_PAGE), f)
    }

    private fun buildFromName(f: File) = f.name.removePrefix("Riptide-").removeSuffix(".apk").toIntOrNull() ?: 0

    /** Delete APKs that are installed already, older, or not [keep]. */
    private fun cleanup(keep: File?) {
        val current = currentBuild()
        dir().listFiles()?.forEach { f ->
            val stale = f.name.endsWith(".part") && f != File(keep?.path + ".part") ||
                f.name.endsWith(".apk") && (buildFromName(f) <= current || (keep != null && f != keep))
            if (stale) f.delete()
        }
    }

    /** A newer build was found but not downloaded (mobile data): download it now. */
    fun takeAvailable(r: UpdateCheck.Release) = check(manual = false, forceDownload = true)

    /** Opens Android's installer for the downloaded APK (it asks to allow installs from Riptide the first time). */
    fun install(file: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(i) }.onFailure { UpdateCheck._state.value = State.Failed("Couldn't open the installer") }
    }
}


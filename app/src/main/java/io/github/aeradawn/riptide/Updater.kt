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
    private const val ASSET = "Riptide.apk"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun currentBuild(ctx: Context): Int =
        UpdateCheck.buildOf(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty())

    /** Build the user said "Later" to, so the prompt doesn't come back for it every launch. */
    fun dismissedBuild(ctx: Context) = prefs(ctx).getInt("dismissed", 0)
    fun dismiss(ctx: Context, build: Int) = prefs(ctx).edit().putInt("dismissed", build).apply()

    /** On launch: tidy old APKs, and check if it's been a while (and auto-updates are on). */
    fun onLaunch(ctx: Context) {
        val app = ctx.applicationContext
        val last = prefs(app).getLong("lastCheck", 0)
        if (Settings.current.autoUpdate && System.currentTimeMillis() - last >= CHECK_EVERY_MS) {
            check(app, manual = false) // tidies up as it goes
            return
        }
        scope.launch {
            if (running) return@launch
            cleanup(app, keep = null)
            // Still offer an update downloaded earlier.
            if (Settings.current.autoUpdate) readyFromCache(app)?.let { UpdateCheck._state.value = it }
        }
    }

    /** Look for a newer build; download it if allowed. [manual] = the "Check now" button. */
    fun check(ctx: Context, manual: Boolean, forceDownload: Boolean = false) {
        val app = ctx.applicationContext
        if (running) return
        running = true
        scope.launch {
            try {
                UpdateCheck._state.value = State.Checking
                val current = currentBuild(app)
                if (current <= 0 && !manual) { UpdateCheck._state.value = State.Idle; return@launch }
                val r = UpdateCheck.newest(ASSET, current)
                prefs(app).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                if (r == null) {
                    cleanup(app, keep = null)
                    UpdateCheck._state.value = State.UpToDate
                    return@launch
                }
                val dest = File(dir(app), "Riptide-${r.build}.apk")
                cleanup(app, keep = dest)
                val metered = runCatching { (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }.getOrDefault(false)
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
    private fun readyFromCache(ctx: Context): State.Ready? {
        val current = currentBuild(ctx)
        val f = dir(ctx).listFiles()?.filter { it.name.endsWith(".apk") }
            ?.maxByOrNull { buildFromName(it) } ?: return null
        val b = buildFromName(f)
        if (b <= current) return null
        return State.Ready(UpdateCheck.Release(b, "Riptide build $b", "", f.length(), UpdateCheck.RELEASES_PAGE), f)
    }

    private fun buildFromName(f: File) = f.name.removePrefix("Riptide-").removeSuffix(".apk").toIntOrNull() ?: 0

    /** Delete APKs that are installed already, older, or not [keep]. */
    private fun cleanup(ctx: Context, keep: File?) {
        val current = currentBuild(ctx)
        dir(ctx).listFiles()?.forEach { f ->
            val stale = f.name.endsWith(".part") && f != File(keep?.path + ".part") ||
                f.name.endsWith(".apk") && (buildFromName(f) <= current || (keep != null && f != keep))
            if (stale) f.delete()
        }
    }

    /** Opens Android's installer for the downloaded APK (it asks to allow installs from Riptide the first time). */
    fun install(ctx: Context, file: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(i) }.onFailure { UpdateCheck._state.value = State.Failed("Couldn't open the installer") }
    }
}

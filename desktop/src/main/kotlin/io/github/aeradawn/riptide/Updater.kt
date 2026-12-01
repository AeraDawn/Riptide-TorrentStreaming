package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.UpdateCheck.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.prefs.Preferences

/**
 * Windows side of updates: checks GitHub now and then, downloads the new installer into the
 * cache, and runs it when you say so (it upgrades in place; the app closes first). The portable
 * copy just links to the download page.
 */
object Updater {
    private const val ASSET = "Riptide-Setup.msi"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = Preferences.userRoot().node("riptide/updates")
    @Volatile private var running = false

    private val dir get() = File(Platform.cacheDir, "updates")
    val currentBuild: Int get() = UpdateCheck.buildOf(io.github.aeradawn.riptide.ui.AppVersion.name)
    /** Running from the portable zip (or from Gradle): no installer to run. */
    val portable: Boolean get() = Platform.resourcesDir?.let { File(it, "portable.txt").exists() } ?: true
    /** Updates only make sense for a packaged build. */
    val supported: Boolean get() = currentBuild > 0

    fun dismissedBuild() = prefs.getInt("dismissed", 0)
    fun dismiss(build: Int) = prefs.putInt("dismissed", build)

    fun onLaunch() {
        if (!supported) return
        val last = prefs.getLong("lastCheck", 0)
        if (Settings.current.autoUpdate && System.currentTimeMillis() - last >= CHECK_EVERY_MS) { check(manual = false); return }
        scope.launch {
            if (running) return@launch
            cleanup(keep = null)
            if (Settings.current.autoUpdate) readyFromCache()?.let { UpdateCheck._state.value = it }
        }
    }

    fun check(manual: Boolean, forceDownload: Boolean = false) {
        if (running) return
        running = true
        scope.launch {
            try {
                UpdateCheck._state.value = State.Checking
                if (!supported) throw IllegalStateException("this isn't an installed build")
                val r = UpdateCheck.newest(ASSET, currentBuild)
                prefs.putLong("lastCheck", System.currentTimeMillis())
                if (r == null) { cleanup(keep = null); UpdateCheck._state.value = State.UpToDate; return@launch }
                if (portable) { UpdateCheck._state.value = State.Available(r); return@launch }
                val dest = File(dir, "Riptide-${r.build}.msi")
                cleanup(keep = dest)
                UpdateCheck._state.value = State.Downloading(r, 0f)
                UpdateCheck.download(r, dest)
                TorrentEngine.note("APP", "Update ${r.name} downloaded")
                UpdateCheck._state.value = State.Ready(r, dest)
            } catch (e: Exception) {
                UpdateCheck._state.value = if (manual) State.Failed(e.message ?: "Couldn't check for updates") else State.Idle
            } finally {
                running = false
            }
        }
    }

    private fun buildFromName(f: File) = f.name.removePrefix("Riptide-").removeSuffix(".msi").toIntOrNull() ?: 0

    private fun readyFromCache(): State.Ready? {
        val f = dir.listFiles()?.filter { it.name.endsWith(".msi") }?.maxByOrNull { buildFromName(it) } ?: return null
        val b = buildFromName(f)
        if (b <= currentBuild) return null
        return State.Ready(UpdateCheck.Release(b, "Riptide build $b", "", f.length(), UpdateCheck.RELEASES_PAGE), f)
    }

    private fun cleanup(keep: File?) {
        dir.listFiles()?.forEach { f ->
            val stale = f.name.endsWith(".part") && f.path != keep?.path + ".part" ||
                f.name.endsWith(".msi") && (buildFromName(f) <= currentBuild || (keep != null && f != keep))
            if (stale) f.delete()
        }
    }

    /** A newer build was found but this copy can't install it (portable): open the download page. */
    fun takeAvailable(r: UpdateCheck.Release) = openPage(r)

    /** Opens the download page (portable copy). */
    fun openPage(r: UpdateCheck.Release) = Platform.openUrl(r.page)

    /** Starts the installer and closes the app so it can replace the files. */
    fun install(file: File) {
        runCatching {
            ProcessBuilder("msiexec", "/i", file.absolutePath).start()
            CrashLog.cleanExit()
            Runtime.getRuntime().halt(0)
        }.onFailure { UpdateCheck._state.value = State.Failed("Couldn't start the installer") }
    }
}

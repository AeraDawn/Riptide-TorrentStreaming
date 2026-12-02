package io.github.aeradawn.riptide

import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

/** Where things live on Windows, and small desktop helpers used across the app. */
object Platform {
    const val isDesktop = true
    /** "PC" in user-facing text (the Android app says "phone"). */
    const val deviceName = "PC"

    /** %APPDATA%\TorrentStream (falls back to ~/.torrentstream elsewhere). */
    val dataDir: File by lazy {
        val base = System.getenv("APPDATA")?.let { File(it, if (BuildChannel.BETA) "TorrentStream Beta" else "TorrentStream") } ?: File(System.getProperty("user.home"), if (BuildChannel.BETA) ".torrentstream-beta" else ".torrentstream")
        base.apply { mkdirs() }
    }

    /** Downloads live outside the roaming profile: %LOCALAPPDATA%\TorrentStream\downloads. */
    val downloadsRoot: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.let { File(it, if (BuildChannel.BETA) "TorrentStream Beta" else "TorrentStream") } ?: dataDir
        File(base, "downloads").apply { mkdirs() }
    }

    val cacheDir: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.let { File(it, if (BuildChannel.BETA) "TorrentStream Beta" else "TorrentStream") } ?: dataDir
        File(base, "cache").apply { mkdirs() }
    }

    /** The app's install resources (bundled VLC, libtorrent DLL), or null when run from Gradle. */
    val resourcesDir: File? by lazy {
        System.getProperty("compose.application.resources.dir")?.let { File(it) }?.takeIf { it.isDirectory }
            ?: File("resources/windows").takeIf { it.isDirectory }
    }

    val appVersion: String by lazy {
        Platform::class.java.`package`?.implementationVersion ?: System.getProperty("jpackage.app-version") ?: "1.0"
    }

    /** PCs are treated as always on an unmetered connection. */
    fun onUnmeteredNetwork(): Boolean = true

    /** A plain-language message for errors only this platform produces (none on Windows). */
    fun describeError(e: Throwable): String? = null

    fun openUrl(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }
            .onFailure { runCatching { Runtime.getRuntime().exec(arrayOf("rundll32", "url.dll,FileProtocolHandler", url)) } }
    }

    fun openFolder(dir: File) {
        runCatching { Desktop.getDesktop().open(dir) }
    }

    /** Shows the player for a file that's ready to stream (the window swaps to the player). */
    fun openPlayer(hash: String, fileIndex: Int) { Playback.nowPlaying.value = hash to fileIndex }

    /** Shows a log file in Explorer. */
    fun shareLog(file: File) = openFolder(file.parentFile ?: file)

    fun copy(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        Toasts.show("Copied")
    }
}

/** Small "toast" messages, shown at the bottom of the window. */
object Toasts {
    val current = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, String>?>(null)
    fun show(message: String) { current.value = System.nanoTime() to message }
}

/** A .torrent file from disk (picked, dropped or passed on the command line). */
fun AddController.addFile(file: File) = addFile(file.name) { file.readBytes() }

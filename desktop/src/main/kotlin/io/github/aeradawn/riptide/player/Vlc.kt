package io.github.aeradawn.riptide.player

import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.SubtitleColors
import io.github.aeradawn.riptide.TorrentEngine
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.factory.discovery.strategy.NativeDiscoveryStrategy
import uk.co.caprica.vlcj.factory.discovery.strategy.WindowsNativeDiscoveryStrategy
import java.io.File

/**
 * libVLC setup. The app ships its own copy of VLC (resources/vlc); an installed VLC is used
 * as a fallback when running from source.
 */
object Vlc {
    private class BundledStrategy : NativeDiscoveryStrategy {
        private val dir: File? = Platform.resourcesDir?.let { File(it, "vlc") }?.takeIf { File(it, "libvlc.dll").exists() }
        override fun supported() = dir != null
        override fun discover(): String? = dir?.absolutePath
        override fun onFound(path: String?) = true
        override fun onSetPluginPath(path: String?) = true // libVLC finds ./plugins next to libvlc.dll
    }

    @Volatile private var available: Boolean? = null

    /** True once libVLC has been found and loaded. */
    fun isAvailable(): Boolean {
        available?.let { return it }
        val ok = runCatching { NativeDiscovery(BundledStrategy(), WindowsNativeDiscoveryStrategy()).discover() }.getOrDefault(false)
        if (!ok) TorrentEngine.note("PLAYER", "VLC libraries not found")
        available = ok
        return ok
    }

    /** VLC options shared by the player and the converter. Subtitle look follows Settings. */
    fun options(forConverter: Boolean = false): Array<String> {
        val s = Settings.current
        // freetype-rel-fontsize: smaller number = bigger text (normal is 16).
        val rel = (16f / s.subtitleScale.coerceIn(0.5f, 2.5f)).toInt().coerceIn(6, 30)
        val color = SubtitleColors.rgb(s.subtitleColor)
        val list = mutableListOf(
            "--no-video-title-show",
            "--no-snapshot-preview",
            "--no-osd",
            "--network-caching=${(s.bufferSeconds.coerceIn(1, 30) * 1000).coerceAtMost(5000)}",
            "--freetype-rel-fontsize=$rel",
            "--freetype-color=$color",
        )
        // Forcing bold on everything hid the subtitles' own bold (S5): only when asked for.
        if (s.subtitleBold) list += "--freetype-bold"
        if (s.subtitleBackground) {
            list += listOf(
                "--freetype-background-opacity=${(s.subtitleBackgroundOpacity.coerceIn(0f, 1f) * 255).toInt()}",
                "--freetype-background-color=${SubtitleColors.rgb(s.subtitleBackgroundColor, 0)}",
            )
        }
        val edgeColor = SubtitleColors.rgb(s.subtitleEdgeColor, 0)
        // Edge thickness (S6): VLC's outline is 0-50 (normal 4), its shadow distance 0-1.
        val w = s.subtitleEdgeWidth.coerceIn(0.25f, 4f)
        val outline = (4 * w).toInt().coerceIn(1, 16)
        val shadow = "%.2f".format(java.util.Locale.US, (0.06f * w).coerceIn(0.02f, 0.25f))
        list += when (s.subtitleEdge) {
            "NONE" -> listOf("--freetype-outline-thickness=0", "--freetype-shadow-opacity=0")
            "SHADOW", "RAISED", "DEPRESSED" -> listOf("--freetype-outline-thickness=0", "--freetype-shadow-opacity=200", "--freetype-shadow-color=$edgeColor", "--freetype-shadow-distance=$shadow")
            else -> listOf("--freetype-outline-thickness=$outline", "--freetype-outline-color=$edgeColor", "--freetype-outline-opacity=255", "--freetype-shadow-opacity=0")
        }
        if (!s.verboseLog) list += "--quiet"
        if (forConverter) list += listOf("--sout-keep", "--no-sout-display")
        return list.toTypedArray()
    }

    fun newFactory(forConverter: Boolean = false): MediaPlayerFactory {
        check(isAvailable()) { "VLC is missing from this installation." }
        val opts = options(forConverter)
        if (!forConverter) synchronized(spareLock) {
            val ready = spare
            if (ready != null && ready.first == opts.toList()) {
                spare = null
                prepare(delayMs = 30_000) // the next player's, once this one is going
                return ready.second
            }
            // Made before the subtitle settings changed: of no use now. Free it, and make one
            // with the new settings for the next player.
            if (ready != null) {
                spare = null
                Thread { runCatching { ready.second.release() } }.start()
                prepare(delayMs = 30_000)
            }
        }
        return MediaPlayerFactory(NativeDiscovery(BundledStrategy(), WindowsNativeDiscoveryStrategy()), *opts)
    }

    /**
     * Starting libVLC (loading it and scanning its plugins) took ~6 s on the UI thread the first
     * time a video opened, frozen. A player's libVLC is started in the background ahead of time
     * instead (at launch, and after each player takes one); [newFactory] hands it out if the
     * subtitle settings it was made with haven't changed since.
     */
    @Volatile private var spare: Pair<List<String>, MediaPlayerFactory>? = null
    private val spareLock = Any()

    fun prepare(delayMs: Long = 0) {
        Thread({
            runCatching {
                if (delayMs > 0) Thread.sleep(delayMs)
                if (!isAvailable()) return@runCatching
                val opts = options()
                synchronized(spareLock) { if (spare?.first == opts.toList()) return@runCatching }
                val started = System.currentTimeMillis()
                val f = MediaPlayerFactory(NativeDiscovery(BundledStrategy(), WindowsNativeDiscoveryStrategy()), *opts)
                val old = synchronized(spareLock) { spare.also { spare = opts.toList() to f } }
                runCatching { old?.second?.release() }
                TorrentEngine.debug("PLAYER") { "libVLC started ahead of time in ${System.currentTimeMillis() - started}ms" }
            }.onFailure { TorrentEngine.note("PLAYER", "Couldn't start libVLC ahead of time: ${it.message}") }
        }, "vlc-prepare").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}

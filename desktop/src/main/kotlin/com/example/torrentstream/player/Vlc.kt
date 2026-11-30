package com.example.torrentstream.player

import com.example.torrentstream.Platform
import com.example.torrentstream.Settings
import com.example.torrentstream.TorrentEngine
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
        val color = if (s.subtitleColor == "YELLOW") 0xFFE650 else 0xFFFFFF
        val list = mutableListOf(
            "--no-video-title-show",
            "--no-snapshot-preview",
            "--no-osd",
            "--quiet",
            "--network-caching=${(s.bufferSeconds.coerceIn(1, 30) * 1000).coerceAtMost(5000)}",
            "--freetype-rel-fontsize=$rel",
            "--freetype-color=$color",
            "--freetype-bold",
        )
        if (s.subtitleBackground) {
            list += listOf("--freetype-background-opacity=160", "--freetype-background-color=0", "--freetype-outline-thickness=0")
        } else {
            list += listOf("--freetype-outline-thickness=4", "--freetype-outline-color=0", "--freetype-outline-opacity=255")
        }
        if (forConverter) list += listOf("--sout-keep", "--no-sout-display")
        return list.toTypedArray()
    }

    fun newFactory(forConverter: Boolean = false): MediaPlayerFactory {
        check(isAvailable()) { "VLC is missing from this installation." }
        return MediaPlayerFactory(NativeDiscovery(BundledStrategy(), WindowsNativeDiscoveryStrategy()), *options(forConverter))
    }
}

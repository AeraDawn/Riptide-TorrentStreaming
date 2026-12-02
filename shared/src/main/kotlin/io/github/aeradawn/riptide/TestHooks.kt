package io.github.aeradawn.riptide

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * What the beta's self-test (Settings → Advanced, beta builds only) uses to drive and watch the
 * app. In stable builds nothing sets or reads these; they do nothing.
 */
object TestHooks {
    /** The player on screen, while one is open. */
    @Volatile var player: PlayerProbe? = null

    /** Casting, for the self-test's pretend TV (set by each platform's cast code). */
    @Volatile var cast: CastControl? = null

    /** While the self-test plays a library video, nothing about it is saved (resume, watched). */
    @Volatile var noSave = false

    /** Keeps the player silent while the self-test runs. */
    @Volatile var muted = false

    /**
     * Screens for the self-test to open, one at a time: "tab:HOME|SEARCH|SHOWS|MOVIES",
     * "settings", "settings:<section key>", "find", "diagnostics", "storage", "sync", "back".
     */
    val navigate = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** The routes each platform's screens answer to (for the self-test's menu check). */
    val routes: List<String> get() =
        listOf("tab:HOME", "tab:SEARCH", "tab:SHOWS", "tab:MOVIES", "find", "diagnostics", "storage", "sync", "settings") +
            io.github.aeradawn.riptide.ui.SettingsSection.entries.filter { it != io.github.aeradawn.riptide.ui.SettingsSection.SYNC }.map { "settings:${it.key}" }
}

/** Lets the self-test see and steer the open player. */
interface PlayerProbe {
    val stream: TorrentStream?
    val positionMs: Long
    val durationMs: Long
    val playing: Boolean
    val error: String?
    /** The subtitle text showing now, if this player can tell (Android); null otherwise. */
    val shownSubtitle: String?
    /** A subtitle track is selected. */
    val subtitlesOn: Boolean
    fun seekTo(ms: Long)
    fun pause()
    fun play()
    /** Load [file] (.srt) as a subtitle track and show it. */
    fun loadSubtitleFile(file: java.io.File)
    /** Close the player and forget anything it saved for this video. */
    fun close()
}

/** Lets the self-test cast to its pretend AirPlay TV through the real casting code. */
interface CastControl {
    /**
     * Cast [stream] to the AirPlay receiver at [host]:[port]. [subtitleFile] is burned into the
     * picture (Android); [convert] forces conversion even when the TV could play the file.
     * False (with a reason in [state]) when it can't start, e.g. no Wi-Fi.
     */
    fun start(host: String, port: Int, stream: TorrentStream, title: String, durationMs: Long, startMs: Long, subtitleFile: java.io.File?, convert: Boolean): Boolean
    /** "idle", "connecting", "casting", "casting converted", or "failed: why". */
    val state: String
    val positionMs: Long
    fun seekTo(ms: Long)
    fun setPlaying(on: Boolean)
    fun stop()
}

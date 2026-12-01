package io.github.aeradawn.riptide.cast

import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.player.Vlc
import kotlinx.coroutines.CompletableDeferred
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.io.File

/**
 * Converts the video on the fly into H.264/AAC HLS (2-second MPEG-TS segments) that any
 * Chromecast or AirPlay TV can play. Runs a hidden libVLC instance; subtitles, if chosen, are
 * drawn into the picture with the same style as the built-in player.
 */
class VlcConverter(
    private val sourceUrl: String,
    private val fromMs: Long,
    val dir: File,
    private val maxHeight: Int,
    /** VLC subtitle track id to burn in, or null for none. */
    private val subtitleTrackId: Int?,
    private val audioTrackId: Int?,
) {
    val ready = CompletableDeferred<Unit>()
    var onStatus: ((String) -> Unit)? = null
    private var factory: MediaPlayerFactory? = null
    private var player: MediaPlayer? = null
    @Volatile private var stopped = false
    @Volatile private var paused = false

    /** How much video has been converted so far, in ms from the start point. */
    val producedMs: Long get() = segmentCount() * 2000L

    private fun segmentCount(): Int =
        runCatching { File(dir, "index.m3u8").readLines().count { it.startsWith("#EXTINF") } }.getOrDefault(0)

    private fun status(msg: String) {
        TorrentEngine.note("CONVERT", msg)
        onStatus?.invoke(msg)
    }

    fun start() {
        dir.mkdirs()
        val d = dir.absolutePath.replace('\\', '/')
        val width = if (maxHeight >= 1080) 1920 else 1280
        val vb = if (maxHeight >= 1080) 6000 else 3500
        val soverlay = if (subtitleTrackId != null) ",soverlay" else ""
        val sout = "#transcode{vcodec=h264,venc=x264{preset=veryfast,profile=high,level=41,keyint=48,min-keyint=48,scenecut=0},vb=$vb," +
            "maxwidth=$width,maxheight=$maxHeight,acodec=mp4a,ab=192,channels=2,samplerate=48000$soverlay}" +
            ":std{access=livehttp{seglen=2,delsegs=false,numsegs=0,index=\"$d/index.m3u8\",index-url=seg######.ts}," +
            "mux=ts{use-key-frames},dst=\"$d/seg######.ts\"}"
        val options = mutableListOf(
            ":sout=$sout",
            ":sout-keep",
            ":start-time=${fromMs / 1000.0}",
            ":no-sout-all",
        )
        if (subtitleTrackId != null) options += ":sub-track-id=$subtitleTrackId" else options += ":no-spu"
        if (audioTrackId != null) options += ":audio-track-id=$audioTrackId"
        // Settings → Casting → converted audio timing (negative = sound earlier).
        io.github.aeradawn.riptide.Settings.current.castAudioOffsetMs.takeIf { it != 0 }?.let { options += ":audio-desync=$it" }

        val f = Vlc.newFactory(forConverter = true)
        factory = f
        val p = f.mediaPlayers().newMediaPlayer()
        player = p
        p.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun error(mediaPlayer: MediaPlayer) {
                if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException("VLC couldn't convert this video."))
                status("Converter error")
            }
            override fun finished(mediaPlayer: MediaPlayer) { status("Conversion reached the end of the video") }
        })
        status("Starting converter at ${fromMs / 1000}s (${maxHeight}p${if (subtitleTrackId != null) ", subtitles drawn in" else ""})")
        if (!p.media().play(sourceUrl, *options.toTypedArray())) {
            ready.completeExceptionally(IllegalStateException("VLC couldn't open the video for converting."))
            return
        }
        Thread({
            var last = 0
            while (!stopped) {
                val n = segmentCount()
                if (n != last) {
                    last = n
                    if (n <= 6 || n % 30 == 0) status("Converting: $n segment${if (n == 1) "" else "s"} ready")
                    if (n >= 3 && !ready.isCompleted) ready.complete(Unit)
                }
                Thread.sleep(500)
            }
        }, "convert-watch").apply { isDaemon = true }.start()
    }

    /** Pause/resume converting (when far ahead of the TV, or when the TV is paused). */
    fun setThrottled(throttle: Boolean) {
        if (throttle == paused || stopped) return
        paused = throttle
        runCatching { player?.controls()?.setPause(throttle) }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException("Stopped"))
        val p = player
        val f = factory
        player = null
        factory = null
        Thread({
            runCatching { p?.controls()?.stop() }
            runCatching { p?.release() }
            runCatching { f?.release() }
        }, "convert-stop").apply { isDaemon = true }.start()
    }
}

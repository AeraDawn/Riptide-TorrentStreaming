package com.example.torrentstream

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.example.torrentstream.cast.CastManager
import com.example.torrentstream.cast.StreamServer
import com.example.torrentstream.player.Vlc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.CallbackVideoSurface
import uk.co.caprica.vlcj.player.embedded.videosurface.VideoSurfaceAdapters
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.nio.ByteBuffer
import java.util.Locale

/** Player states, as the UI understands them. */
object PState {
    const val IDLE = 1
    const val BUFFERING = 2
    const val READY = 3
    const val ENDED = 4
}

/** Track kinds for [PlayerController.tracks]. */
object TrackType {
    const val AUDIO = 1
    const val TEXT = 3
}

/**
 * Player state and actions shared by the player UI. Video is decoded by libVLC, which reads
 * the torrent through the local stream server; frames are drawn by Compose so the app's own
 * controls can sit on top.
 */
class PlayerController {

    data class TrackOption(val type: Int, val id: Int, val label: String, val selected: Boolean)

    /** The small part of a player the UI reads directly (times in ms). */
    inner class Facade {
        val currentPosition: Long get() = if (released) 0 else runCatching { mp.status().time() }.getOrDefault(0L).coerceAtLeast(0)
        val duration: Long get() = if (released) 0 else runCatching { mp.status().length() }.getOrDefault(0L).coerceAtLeast(0)
        /** How far playback can go without waiting on the network (from the downloaded pieces). */
        val bufferedPosition: Long get() {
            val s = stats ?: return currentPosition
            val len = stream?.length ?: return currentPosition
            if (len <= 0 || duration <= 0) return currentPosition
            return (currentPosition + duration * (s.bufferedAheadBytes.toDouble() / len)).toLong().coerceAtMost(duration)
        }
        val isPlaying: Boolean get() = !released && runCatching { mp.status().isPlaying }.getOrDefault(false)
        fun play() { if (!released) { if (playbackState == PState.ENDED) restartAt(0) else mp.controls().play() } }
        fun pause() { if (!released) mp.controls().setPause(true) }
    }

    var video by mutableStateOf<VideoEntity?>(null)
        private set
    var media by mutableStateOf<MediaEntity?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var subtitle by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var playbackState by mutableIntStateOf(PState.IDLE)
        private set
    var error by mutableStateOf<String?>(null)
    /** FIT, ZOOM or STRETCH. */
    var resizeMode by mutableStateOf("FIT")
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var locked by mutableStateOf(false)
    var next by mutableStateOf<VideoEntity?>(null)
        private set
    var resumedFrom by mutableStateOf<Long?>(null)
    var tracksVersion by mutableIntStateOf(0)
        private set
    var stats by mutableStateOf<TorrentStream.Stats?>(null)
        private set
    var pieces by mutableStateOf(BooleanArray(0))
        private set
    /** Latest video frame. */
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    var volume by mutableIntStateOf(Settings.current.let { 100 })
        private set
    var muted by mutableStateOf(false)
        private set

    private var stream: TorrentStream? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val factory: MediaPlayerFactory = Vlc.newFactory()
    private val mp: EmbeddedMediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()
    @Volatile private var released = false
    private var pendingSeek: Long? = null
    private var preferencesApplied = false

    val player = Facade()

    // ---- Video frames: VLC decodes into a buffer we copy into Skia bitmaps (double-buffered). ----
    private var bitmaps = arrayOfNulls<Bitmap>(2)
    private var which = 0
    private var info: ImageInfo? = null
    private var bytes = ByteArray(0)

    private val formatCallback = object : BufferFormatCallback {
        override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
            info = ImageInfo(sourceWidth, sourceHeight, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            bitmaps = Array(2) { Bitmap().apply { allocPixels(info!!) } }
            bytes = ByteArray(sourceWidth * sourceHeight * 4)
            return RV32BufferFormat(sourceWidth, sourceHeight)
        }
        override fun allocatedBuffers(buffers: Array<out ByteBuffer>) {}
    }

    private val renderCallback = object : RenderCallback {
        override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat) {
            val i = info ?: return
            val buf = nativeBuffers[0]
            buf.rewind()
            if (bytes.size != buf.remaining()) bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            which = 1 - which
            val bmp = bitmaps[which] ?: return
            bmp.installPixels(i, bytes, i.width * 4)
            val img = bmp.asComposeImageBitmap()
            javax.swing.SwingUtilities.invokeLater { if (!released) frame = img }
        }
    }

    init {
        mp.videoSurface().set(CallbackVideoSurface(formatCallback, renderCallback, true, VideoSurfaceAdapters.getVideoSurfaceAdapter()))
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = ui {
                isPlaying = true
                playbackState = PState.READY
                tracksVersion++
                pendingSeek?.let { pos -> pendingSeek = null; mp.controls().setTime(pos) }
                applyPreferences()
            }
            override fun paused(mediaPlayer: MediaPlayer) = ui { isPlaying = false }
            override fun stopped(mediaPlayer: MediaPlayer) = ui { isPlaying = false }
            override fun finished(mediaPlayer: MediaPlayer) = ui {
                isPlaying = false
                playbackState = PState.ENDED
                saveProgress(ended = true)
            }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = ui {
                if (playbackState != PState.ENDED) playbackState = if (newCache < 100f) PState.BUFFERING else PState.READY
            }
            override fun error(mediaPlayer: MediaPlayer) = ui {
                error = "Can't play this video.\nVLC couldn't decode it, or the download stopped."
            }
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = ui { tracksVersion++ }
        })
        scope.launch {
            while (isActive) {
                stream?.let { s ->
                    stats = withContext(Dispatchers.IO) { runCatching { s.stats() }.getOrNull() }
                    pieces = withContext(Dispatchers.IO) { runCatching { s.pieceMap(160) }.getOrDefault(BooleanArray(0)) }
                }
                delay(1000)
            }
        }
        scope.launch {
            while (isActive) {
                delay(5000)
                if (isPlaying) saveProgress()
            }
        }
    }

    private fun ui(block: () -> Unit) { javax.swing.SwingUtilities.invokeLater { if (!released) block() } }

    fun open(s: TorrentStream, hash: String, index: Int) {
        stream = s
        error = null
        stats = null
        pieces = BooleanArray(0)
        title = s.fileName
        subtitle = null
        playbackState = PState.BUFFERING
        scope.launch {
            val v = Library.dao.video(hash, index)
            val m = v?.let { Library.dao.mediaNow(it.mediaId) }
            video = v
            media = m
            title = m?.title ?: s.fileName
            subtitle = v?.takeIf { it.episode != null }?.let { listOfNotNull(it.label, it.episodeTitle).joinToString("  ·  ") }
            next = v?.let { Library.nextAfter(it) }
            var start = 0L
            if (v != null && v.positionMs > 10_000 && !v.watched && Settings.current.resumeMode != "NEVER") {
                start = v.positionMs
                resumedFrom = v.positionMs
            }
            restartAt(start)
        }
    }

    private fun restartAt(ms: Long) {
        val s = stream ?: return
        val p = Settings.current
        val options = mutableListOf<String>()
        if (p.audioLanguage.isNotBlank()) options += ":audio-language=${p.audioLanguage.trim()}"
        if (p.subtitleLanguage.isNotBlank()) options += ":sub-language=${p.subtitleLanguage.trim()}"
        if (ms > 0) options += ":start-time=${ms / 1000.0}"
        playbackState = PState.BUFFERING
        mp.media().play(StreamServer.localUrlFor(s), *options.toTypedArray())
        mp.audio().setVolume(volume)
    }

    /** Default speed, zoom and subtitle preference from Settings (once per screen). */
    private fun applyPreferences() {
        if (preferencesApplied) return
        preferencesApplied = true
        val p = Settings.current
        changeSpeed(p.defaultSpeed)
        resizeMode = when (p.defaultResize) { "ZOOM" -> "ZOOM"; "STRETCH" -> "STRETCH"; else -> "FIT" }
        scope.launch {
            delay(800) // tracks appear shortly after playback starts
            if (!p.subtitlesOn && p.subtitleLanguage.isBlank()) runCatching { mp.subpictures().setTrack(-1) }
            tracksVersion++
        }
    }

    /** What a TV needs to play the current video from this PC. */
    fun castMedia(): CastManager.Media? {
        val s = stream ?: return null
        return CastManager.Media(
            title = title,
            subtitle = subtitle,
            imageUrl = media?.backdropUrl ?: media?.posterUrl,
            startMs = player.currentPosition,
            durationMs = player.duration,
            stream = s,
            fileName = s.fileName,
            subtitleTrackId = selectedSubtitleId(),
            audioTrackId = runCatching { mp.audio().track() }.getOrNull()?.takeIf { it >= 0 },
        )
    }

    /** The VLC id of the subtitle track showing, or null when subtitles are off. */
    fun selectedSubtitleId(): Int? = runCatching { mp.subpictures().track() }.getOrNull()?.takeIf { it >= 0 }

    val fileName: String? get() = stream?.fileName

    fun saveProgress(ended: Boolean = false) {
        val v = video ?: return
        val dur = player.duration
        val pos = if (ended) dur else player.currentPosition
        if (dur <= 0) return
        ioScope.launch { runCatching { Library.saveProgress(v, pos, dur) } }
    }

    fun togglePlay() {
        when {
            playbackState == PState.ENDED -> restartAt(0)
            player.isPlaying -> mp.controls().setPause(true)
            else -> mp.controls().play()
        }
    }

    fun seekBy(ms: Long) {
        val dur = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + ms).coerceIn(0, dur))
    }

    fun seekTo(ms: Long) {
        if (playbackState == PState.ENDED) { restartAt(ms); return }
        if (!player.isPlaying && playbackState == PState.BUFFERING && player.duration <= 0) pendingSeek = ms
        else mp.controls().setTime(ms)
    }

    fun changeSpeed(value: Float) {
        runCatching { mp.controls().setRate(value) }
        speed = value
    }

    /** Fit → Zoom → Stretch. Returns the new mode's name. */
    fun cycleResize(): String {
        resizeMode = when (resizeMode) { "FIT" -> "ZOOM"; "ZOOM" -> "STRETCH"; else -> "FIT" }
        return resizeLabel
    }

    val resizeLabel: String get() = when (resizeMode) { "ZOOM" -> "Zoom"; "STRETCH" -> "Stretch"; else -> "Fit" }

    fun playNext() {
        val n = next ?: return
        saveProgress()
        resumedFrom = null
        scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { TorrentStore.load(n.infoHash) } ?: return@launch
                val s = TorrentEngine.openStream(t, n.fileIndex)
                open(s, n.infoHash, n.fileIndex)
            } catch (e: Exception) {
                error = e.message
            }
        }
    }

    // ---- Tracks ----

    fun tracks(type: Int): List<TrackOption> = runCatching {
        val (list, current) = when (type) {
            TrackType.AUDIO -> mp.audio().trackDescriptions() to mp.audio().track()
            else -> mp.subpictures().trackDescriptions() to mp.subpictures().track()
        }
        list.filter { it.id() >= 0 }.map { TrackOption(type, it.id(), describe(it.description()), it.id() == current) }
    }.getOrDefault(emptyList())

    fun select(option: TrackOption) {
        if (option.type == TrackType.AUDIO) mp.audio().setTrack(option.id) else mp.subpictures().setTrack(option.id)
        tracksVersion++
    }

    fun subtitlesOff() {
        mp.subpictures().setTrack(-1)
        tracksVersion++
    }

    val subtitlesDisabled: Boolean get() = selectedSubtitleId() == null

    /** Cycle subtitles: off → each track → off (the C key). Returns a label for the toast. */
    fun cycleSubtitles(): String {
        val list = tracks(TrackType.TEXT)
        if (list.isEmpty()) return "No subtitles"
        val i = list.indexOfFirst { it.selected }
        return if (i == list.lastIndex) { subtitlesOff(); "Subtitles off" } else { select(list[i + 1]); list[i + 1].label.substringBefore(" · ") }
    }

    private fun describe(raw: String?): String {
        // VLC labels look like "Track 1 - [English]" or "English - [eng]".
        val d = raw?.trim().orEmpty()
        val bracket = Regex("\\[(.+?)]").find(d)?.groupValues?.get(1)
        val lang = bracket?.let { b -> Locale.forLanguageTag(b).displayLanguage.takeIf { it.isNotBlank() && it != b } ?: b }
        val name = d.replace(Regex("\\s*-\\s*\\[.+?]"), "").trim().ifEmpty { lang ?: "Track" }
        return if (lang != null && !name.contains(lang, true)) "$name · $lang" else name
    }

    // ---- Volume ----

    /** Change volume by [delta] (fraction of 0..100%); returns the new level 0..1. */
    fun adjustVolume(delta: Float): Float {
        volume = (volume + (delta * 100).toInt()).coerceIn(0, 150)
        runCatching { mp.audio().setVolume(volume) }
        if (muted) toggleMute()
        return volume / 100f
    }

    fun toggleMute() {
        muted = !muted
        runCatching { mp.audio().setMute(muted) }
    }

    fun release() {
        if (released) return
        saveProgress()
        released = true
        scope.cancel()
        val p = mp
        val f = factory
        Thread({
            runCatching { p.controls().stop() }
            runCatching { p.release() }
            runCatching { f.release() }
        }, "player-release").apply { isDaemon = true }.start()
    }
}

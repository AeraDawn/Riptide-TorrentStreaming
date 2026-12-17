package io.github.aeradawn.riptide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import io.github.aeradawn.riptide.cast.CastManager
import io.github.aeradawn.riptide.cast.StreamServer
import io.github.aeradawn.riptide.player.Vlc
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
        // Read from a background poller: a libVLC call can block while VLC waits on the network,
        // and on the UI thread that froze the whole window.
        val currentPosition: Long get() = if (released) 0 else polledTime
        val duration: Long get() = if (released) 0 else polledLength
        /** How far playback can go without waiting on the network (from the downloaded pieces). */
        val bufferedPosition: Long get() {
            val s = stats ?: return currentPosition
            val len = stream?.length ?: return currentPosition
            if (len <= 0 || duration <= 0) return currentPosition
            return (currentPosition + duration * (s.bufferedAheadBytes.toDouble() / len)).toLong().coerceAtMost(duration)
        }
        val isPlaying: Boolean get() = !released && polledPlaying
        fun play() { if (!released) { userPaused = false; if (playbackState == PState.ENDED) restartAt(0) else vlc("play") { mp.controls().play() } } }
        fun pause() { if (!released) { userPaused = true; vlc("pause") { mp.controls().setPause(true) } } }
    }

    @Volatile private var userPaused = false
    @Volatile private var polledTime = 0L
    @Volatile private var polledLength = 0L
    @Volatile private var polledPlaying = false
    private val vlcExec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "vlc-control").apply { isDaemon = true } }
    private var nativeLog: uk.co.caprica.vlcj.log.NativeLog? = null

    /** Run a libVLC command off the UI thread (in order), noting slow ones. */
    private fun vlc(what: String, block: () -> Unit) {
        if (released) return
        TorrentEngine.debug("PLAYER", "vlc: $what")
        vlcExec.execute {
            val t0 = System.currentTimeMillis()
            runCatching { block() }.onFailure { TorrentEngine.note("PLAYER", "vlc $what failed: $it") }
            val took = System.currentTimeMillis() - t0
            if (took > 1000) TorrentEngine.note("PLAYER", "vlc $what took ${took}ms")
        }
    }

    private fun startPoller() {
        Thread({
            var lastState = ""
            var tick = 0
            while (!released) {
                val t0 = System.currentTimeMillis()
                tick++
                runCatching {
                    // Each of these is a call into libVLC, five times a second: only the time and
                    // play state every tick; the length (fixed once known) and mute once a second.
                    val status = mp.status()
                    polledTime = status.time().coerceAtLeast(0)
                    polledPlaying = status.isPlaying
                    if (polledLength <= 0 || tick % 5 == 0) polledLength = status.length().coerceAtLeast(0)
                    // Beta self-test: keep the player silent while it runs.
                    if (tick % 5 == 0 && mp.audio().isMute != TestHooks.muted) mp.audio().setMute(TestHooks.muted)
                    // Data VLC read before its piece was checked turned out bad: open again here.
                    if (stream?.takeBadRead() == true) {
                        val at = polledTime
                        TorrentEngine.note("PLAYER", "Reopening at ${at / 1000}s: data read early failed its check")
                        ui { restartAt(at) }
                    }
                    if (TorrentEngine.verbose) {
                        val st = "state=${status.state()} playing=$polledPlaying time=$polledTime/$polledLength"
                        if (st.substringBefore(" time") != lastState.substringBefore(" time") || (t0 / 1000) % 5 == 0L) {
                            if (st != lastState) TorrentEngine.debug("PLAYER", st)
                            lastState = st
                        }
                    }
                }
                val took = System.currentTimeMillis() - t0
                if (took > 1500) TorrentEngine.note("PLAYER", "VLC status took ${took}ms (VLC busy or waiting on data)")
                runCatching { Thread.sleep(200) }
            }
        }, "vlc-poller").apply { isDaemon = true }.start()
    }

    private fun startNativeLog() {
        TorrentEngine.note("PLAYER", "libVLC ${runCatching { factory.application().version() }.getOrDefault("?")}")
        if (!TorrentEngine.verbose) return
        runCatching {
            val log = factory.application().newLog()
            log.setLevel(uk.co.caprica.vlcj.log.LogLevel.DEBUG)
            log.addLogListener { level, module, _, _, name, _, _, message ->
                TorrentEngine.debug("VLC", "[$level] ${module ?: name ?: ""}: $message")
            }
            nativeLog = log
        }.onFailure { TorrentEngine.note("PLAYER", "VLC log unavailable: $it") }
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
    /** The stats light (colour and blink) for the open video. */
    var light by mutableStateOf(StreamLight.State.GATHERING)
    private var lightTracker = StreamLight()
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
    // Declared before the init block below: its loops read them.
    private var openedHash = ""
    private var openedIndex = 0
    /** Set when VLC (re)opens the video: put the saved subtitle pick back once it plays. */
    private var restorePending = false
    /** The opening, when TheIntroDB knows it (P12); looked up once the length is known. */
    var introMs by mutableStateOf<LongRange?>(null)
        private set
    private var introLooked = false
    private var introSkipped = false
    /** Audio/subtitle languages for this video (anime can have its own, S7). */
    private var langs = Settings.current.languagesFor(false)
    /** Subtitle files that came with the torrent (S3); VLC forgets them on each reopen. */
    private var torrentSubs: List<TorrentSubFiles.SubFile> = emptyList()
    private var torrentSubsLooked = false
    private var torrentSubShown: TorrentSubFiles.SubFile? = null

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
        startNativeLog()
        startPoller()
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun opening(mediaPlayer: MediaPlayer) { TorrentEngine.debug("PLAYER", "event: opening") }
            override fun videoOutput(mediaPlayer: MediaPlayer, newCount: Int) { TorrentEngine.debug("PLAYER", "event: video outputs $newCount") }
            override fun corked(mediaPlayer: MediaPlayer, corked: Boolean) { TorrentEngine.debug("PLAYER", "event: corked $corked") }
            override fun elementaryStreamAdded(mediaPlayer: MediaPlayer, type: uk.co.caprica.vlcj.media.TrackType, id: Int) { TorrentEngine.debug("PLAYER", "event: stream added $type #$id") }
            override fun playing(mediaPlayer: MediaPlayer) = ui {
                TorrentEngine.debug("PLAYER", "event: playing")
                isPlaying = true
                playbackState = PState.READY
                tracksVersion++
                pendingSeek?.let { pos -> pendingSeek = null; vlc("seek $pos") { mp.controls().setTime(pos) } }
                applyPreferences()
                if (restorePending) { restorePending = false; afterOpen() }
            }
            override fun paused(mediaPlayer: MediaPlayer) = ui { TorrentEngine.debug("PLAYER", "event: paused"); isPlaying = false }
            override fun stopped(mediaPlayer: MediaPlayer) = ui { TorrentEngine.debug("PLAYER", "event: stopped"); isPlaying = false }
            override fun finished(mediaPlayer: MediaPlayer) = ui {
                TorrentEngine.note("PLAYER", "finished")
                isPlaying = false
                playbackState = PState.ENDED
                saveProgress(ended = true)
            }
            private var lastCache = -1
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = ui {
                if (newCache.toInt() / 10 != lastCache / 10 || newCache >= 100f && lastCache < 100) { lastCache = newCache.toInt(); TorrentEngine.debug("PLAYER", "event: buffering ${newCache.toInt()}%") }
                if (playbackState != PState.ENDED) playbackState = if (newCache < 100f) PState.BUFFERING else PState.READY
            }
            override fun error(mediaPlayer: MediaPlayer) = ui {
                TorrentEngine.note("PLAYER", "VLC error event")
                error = "Can't play this video.\nVLC couldn't decode it, or the download stopped."
            }
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = ui { TorrentEngine.debug("PLAYER", "event: length $newLength"); tracksVersion++ }
        })
        scope.launch {
            while (isActive) {
                stream?.let { s ->
                    stats = withContext(Dispatchers.IO) { runCatching { s.stats() }.getOrNull() }
                    light = lightTracker.update(stats, player.duration.coerceAtLeast(0))
                    pieces = withContext(Dispatchers.IO) { runCatching { s.pieceMap(160) }.getOrDefault(BooleanArray(0)) }
                }
                lookUpIntro()
                autoSkipIntro(player.currentPosition)
                delay(1000)
            }
        }
        scope.launch {
            while (isActive) {
                delay(5000)
                if (isPlaying) saveProgress()
            }
        }
        // Frozen playback: VLC should be playing, the position hasn't moved for a while, yet the
        // data at that point is downloaded. Reopen the video where it stopped.
        scope.launch {
            var lastTime = -1L
            var since = System.currentTimeMillis()
            var lastRestart = 0L
            while (isActive) {
                delay(1000)
                val now = System.currentTimeMillis()
                val t = polledTime
                val casting = CastManager.state.value.let { it is CastManager.State.Casting || it is CastManager.State.Connecting }
                val shouldMove = stream != null && !casting && !userPaused && error == null && playbackState != PState.ENDED && playbackState != PState.IDLE
                if (!shouldMove || t != lastTime) { lastTime = t; since = now; continue }
                val stalledFor = now - since
                if (stalledFor < 12_000) continue
                val s = stats
                // libtorrent calls can block for seconds when it's busy: never on the UI thread.
                val st = stream
                val dataReady = withContext(Dispatchers.IO) { runCatching { st?.isComplete() == true }.getOrDefault(false) } || (s != null && s.bufferedAheadBytes > 4L * 1024 * 1024)
                if (stalledFor > 12_000 && dataReady && now - lastRestart > 30_000) {
                    lastRestart = now
                    val state = withContext(Dispatchers.IO) { runCatching { st?.debugState() }.getOrNull().orEmpty() }
                    TorrentEngine.note("PLAYER", "Playback stuck at ${t / 1000}s for ${stalledFor / 1000}s with the data downloaded (state=$playbackState); reopening there. $state")
                    restartAt(t)
                    since = now
                } else if (stalledFor > 20_000 && !dataReady && (stalledFor / 1000) % 20 == 0L) {
                    val state = withContext(Dispatchers.IO) { runCatching { st?.debugState() }.getOrNull().orEmpty() }
                    TorrentEngine.note("PLAYER", "Waiting on data at ${t / 1000}s for ${stalledFor / 1000}s. $state")
                }
            }
        }
    }

    private fun ui(block: () -> Unit) { javax.swing.SwingUtilities.invokeLater { if (!released) block() } }

    fun open(s: TorrentStream, hash: String, index: Int) {
        stream = s
        openedHash = hash
        openedIndex = index
        TestHooks.player = probe
        error = null
        stats = null
        lightTracker = StreamLight()
        light = StreamLight.State.GATHERING
        pieces = BooleanArray(0)
        title = s.fileName
        subtitle = null
        introMs = null
        introLooked = false
        introSkipped = false
        torrentSubs = emptyList()
        torrentSubsLooked = false
        torrentSubShown = null
        playbackState = PState.BUFFERING
        scope.launch {
            // Database reads off the UI thread.
            val v = withContext(Dispatchers.IO) { runCatching { Library.dao.video(hash, index) }.getOrNull() }
            val m = v?.let { withContext(Dispatchers.IO) { runCatching { Library.dao.mediaNow(it.mediaId) }.getOrNull() } }
            if (stream !== s) return@launch // another video was opened meanwhile
            video = v
            media = m
            applyShowPrefs(m)
            title = m?.title ?: s.fileName
            subtitle = v?.takeIf { it.episode != null }?.let { listOfNotNull(EpisodeGuide.label(it, m), it.episodeTitle).joinToString("  ·  ") }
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
        val l = langs
        if (l.audio.isNotBlank()) options += ":audio-language=${l.audio}"
        if (l.subtitle.isNotBlank() && !subtitlesForcedOff()) options += ":sub-language=${l.subtitle}"
        if (ms > 0) options += ":start-time=${ms / 1000.0}"
        playbackState = PState.BUFFERING
        restorePending = true
        val url = StreamServer.localUrlFor(s)
        val vol = volume
        TorrentEngine.note("PLAYER", "Opening ${s.fileName} at ${ms}ms ${options.joinToString(" ")}")
        vlc("open") {
            mp.media().play(url, *options.toTypedArray())
            mp.audio().setVolume(vol)
        }
    }

    /** Default speed, zoom and subtitle preference from Settings (once per screen). */
    private fun applyPreferences() {
        if (preferencesApplied) return
        preferencesApplied = true
        val p = Settings.current
        // The show's own (P13) when it has them: this runs once playback starts, after they were set.
        changeSpeed(showPrefs.speed ?: p.defaultSpeed)
        resizeMode = showPrefs.resize ?: when (p.defaultResize) { "ZOOM" -> "ZOOM"; "STRETCH" -> "STRETCH"; else -> "FIT" }
        scope.launch {
            delay(800) // tracks appear shortly after playback starts
            if (!langs.subtitlesOn && (langs.subtitle.isBlank() || subtitlesForcedOff())) runCatching { mp.subpictures().setTrack(-1) }
            else if (langs.subtitlesOn) preferFullSubtitles()
            tracksVersion++
        }
    }

    /**
     * S10: VLC picked a Signs/Songs/forced track (only the odd line) while a full one exists, or an
     * unlabelled one while one says "Full"/"Dialogue": switch. A track you picked stays.
     */
    private fun preferFullSubtitles() {
        if (!Settings.current.preferFullSubtitles || SubtitlePicks.get(openedHash, openedIndex) != null) return
        vlc("prefer full subtitles") {
            val list = mp.subpictures().trackDescriptions().filter { it.id() >= 0 }
            if (list.isEmpty()) return@vlc
            val now = mp.subpictures().track()
            val tracks = list.map { SubtitleChoice.Track(vlcLanguage(it.description()), it.description()) }
            val pickedAt = list.indexOfFirst { it.id() == now }.takeIf { it >= 0 }
            val (best, why) = SubtitleChoice.better(tracks, pickedAt, langs.subtitle.ifBlank { java.util.Locale.getDefault().language }, true, false) ?: return@vlc
            mp.subpictures().setTrack(list[best].id())
            TorrentEngine.note("PLAYER", "Showing subtitles \"${list[best].description()}\" instead of ${pickedAt?.let { "\"${list[it].description()}\"" } ?: "none"}: $why")
            ui { tracksVersion++ }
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

    /** The open torrent stream (for the file-details readout). */
    val currentStream: TorrentStream? get() = stream

    /**
     * Decoder details for the file-details readout, from VLC's track info. Read by reflection so
     * a vlcj version difference can only blank the lines, never break the build or the player.
     */
    fun decoderInfo(): List<String> = runCatching {
        fun call(o: Any?, name: String): Any? = o?.let { runCatching { it.javaClass.getMethod(name).invoke(it) }.getOrNull() }
        fun num(o: Any?, name: String) = (call(o, name) as? Number)?.toDouble() ?: 0.0
        val info = call(mp.media(), "info")
        val v = (call(info, "videoTracks") as? List<*>)?.firstOrNull()
        val a = (call(info, "audioTracks") as? List<*>)?.firstOrNull()
        val fps = num(v, "frameRate").let { r -> val base = num(v, "frameRateBase"); if (base > 0) r / base else r }
        listOfNotNull(
            v?.let {
                listOfNotNull(
                    num(it, "width").toInt().takeIf { w -> w > 0 }?.let { w -> "$w×${num(it, "height").toInt()}" },
                    (call(it, "codecDescription") ?: call(it, "codecName"))?.toString()?.takeIf { c -> c.isNotBlank() },
                    if (fps > 0) "%.3g fps".format(java.util.Locale.US, fps) else null,
                    num(it, "bitRate").takeIf { b -> b > 0 }?.let { b -> "%.1f Mb/s".format(java.util.Locale.US, b / 1_000_000) },
                ).joinToString(" · ")
            },
            a?.let {
                listOfNotNull(
                    (call(it, "codecDescription") ?: call(it, "codecName"))?.toString()?.takeIf { c -> c.isNotBlank() },
                    num(it, "channels").toInt().takeIf { ch -> ch > 0 }?.let { ch -> when (ch) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$ch ch" } },
                    num(it, "rate").toInt().takeIf { r -> r > 0 }?.let { r -> "${r / 1000} kHz" },
                    call(it, "language")?.toString()?.takeIf { l -> l.isNotBlank() },
                ).joinToString(" · ")
            },
            run {
                // By name: the binding's package moved between vlcj versions.
                val ver = listOf("uk.co.caprica.vlcj.binding.lib.LibVlc", "uk.co.caprica.vlcj.binding.LibVlc").firstNotNullOfOrNull { n ->
                    runCatching { Class.forName(n).getMethod("libvlc_get_version").invoke(null)?.toString() }.getOrNull()
                }
                "VLC ${ver ?: ""} · volume $volume%${if (muted) " (muted)" else ""} · ${speed}×"
            },
            run {
                val rt = Runtime.getRuntime()
                "${System.getProperty("os.name")} ${System.getProperty("os.version")} · ${System.getProperty("os.arch")} · " +
                    "${rt.availableProcessors()} cores · Java ${System.getProperty("java.version")} · RAM ${(rt.totalMemory() - rt.freeMemory()) / 1048576}/${rt.maxMemory() / 1048576} MB"
            },
        )
    }.getOrDefault(emptyList())

    /**
     * Opened by the self-test: nothing is saved (resume, watched, watch history), not even the
     * last save as the player closes, which lands after the test has finished.
     */
    @Volatile private var underTest = TestHooks.noSave

    fun saveProgress(ended: Boolean = false) {
        if (TestHooks.noSave) underTest = true
        if (underTest) return
        val v = video ?: return
        val dur = player.duration
        val pos = if (ended) dur else player.currentPosition
        if (dur <= 0) return
        ioScope.launch { runCatching { Library.saveProgress(v, pos, dur) } }
    }

    fun togglePlay() {
        when {
            playbackState == PState.ENDED -> restartAt(0)
            player.isPlaying -> { userPaused = true; vlc("pause") { mp.controls().setPause(true) } }
            else -> { userPaused = false; vlc("play") { mp.controls().play() } }
        }
    }

    fun seekBy(ms: Long) {
        val dur = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + ms).coerceIn(0, dur))
    }

    fun seekTo(ms: Long) {
        if (playbackState == PState.ENDED) { restartAt(ms); return }
        if (!player.isPlaying && playbackState == PState.BUFFERING && player.duration <= 0) { pendingSeek = ms; return }
        polledTime = ms
        // Ask for the pieces at the new place now, rather than when VLC gets round to reading there.
        val dur = polledLength
        if (dur > 0) stream?.expectSoon(ms.toDouble() / dur)
        val token = ++seekToken
        vlc("seek $ms") {
            val seekable = mp.status().isSeekable
            val before = mp.status().time()
            TorrentEngine.note("PLAYER", "Seek to ${ms / 1000}s from ${before / 1000}s (seekable=$seekable)")
            if (!seekable) {
                // VLC treats this stream as unseekable (it does with some files over HTTP):
                // reopen it at the new position instead.
                scope.launch { restartAt(ms) }
                return@vlc
            }
            mp.controls().setTime(ms)
        }
        // If VLC hasn't moved after a few seconds, reopen at the position (a stuck seek).
        scope.launch {
            kotlinx.coroutines.delay(6_000)
            if (token != seekToken || released || playbackState == PState.ENDED) return@launch
            if (kotlin.math.abs(polledTime - ms) > 15_000 && !(playbackState == PState.BUFFERING)) {
                TorrentEngine.note("PLAYER", "Seek to ${ms / 1000}s didn't take (at ${polledTime / 1000}s); reopening there")
                restartAt(ms)
            }
        }
    }
    private var seekToken = 0

    /** Skip intro for this video: OFF, BUTTON or AUTO (the show's own, then anime's, then Settings). */
    var introMode by mutableStateOf(Settings.current.skipIntro)
        private set

    /** Settings' skip intro changed from the player: applies now unless this show has its own. */
    fun changeIntroMode(mode: String) {
        if (showPrefs.skipIntro == null && media?.anime != true) introMode = mode
    }

    /** This show's own video settings (P13); empty when it has none. */
    var showPrefs by mutableStateOf(ShowPrefs())
        private set

    /** Languages, skip intro, speed and picture for the video being opened: the show's own on top of Settings. */
    private fun applyShowPrefs(m: MediaEntity?) {
        val choices = VideoChoices.forTitle(m?.anime == true, m?.let { ShowPrefs.key(it.id, it.imdbId, it.tmdbId) })
        val show = choices.show
        showPrefs = show
        introMode = choices.introMode
        langs = choices.languages
        subsOff = choices.subtitlesOff
        if (show.isEmpty) return
        TorrentEngine.debug("PLAYER", "Show's own settings: ${show.toJson()}")
        show.speed?.let { changeSpeed(it) }
        show.resize?.let { resizeMode = it }
    }

    /** Subtitles set to "Off" for this show, or for anime. */
    private var subsOff = false
    private fun subtitlesForcedOff() = subsOff

    /**
     * P13: keep the current speed, picture, audio and subtitles as this show's own (player's
     * More menu). Returns false when the video isn't in the library.
     */
    fun keepForShow(): Boolean {
        val m = media ?: return false
        val key = ShowPrefs.key(m.id, m.imdbId, m.tmdbId)
        fun lang(descriptions: List<uk.co.caprica.vlcj.player.base.TrackDescription>, id: Int?) =
            descriptions.firstOrNull { it.id() == id }?.let { vlcLanguage(it.description()) }?.takeIf { it.isNotBlank() }
        val subId = runCatching { mp.subpictures().track() }.getOrNull()?.takeIf { it >= 0 }
        val audioId = runCatching { mp.audio().track() }.getOrNull()?.takeIf { it >= 0 }
        val subLang = runCatching { lang(mp.subpictures().trackDescriptions(), subId) }.getOrNull()
        val audioLang = runCatching { lang(mp.audio().trackDescriptions(), audioId) }.getOrNull()
        val old = ShowPrefsStore.get(key)
        val next = old.copy(
            speed = speed,
            resize = resizeMode.takeIf { it in ShowPrefs.RESIZES } ?: "FIT",
            audioLanguage = audioLang ?: old.audioLanguage,
            subtitleLanguage = subLang ?: old.subtitleLanguage,
            subtitles = if (subId != null) "ON" else "OFF",
        )
        ShowPrefsStore.set(key, next)
        showPrefs = next
        TorrentEngine.note("PLAYER", "Kept for this show: ${next.toJson()}")
        return true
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
        // On VLC's own thread: VLC can hold its lock for a while (e.g. while opening), which
        // would freeze the window if called from it.
        val (hash, index) = openedHash to openedIndex
        vlc("select track ${option.id}") {
            if (option.type == TrackType.AUDIO) mp.audio().setTrack(option.id) else {
                mp.subpictures().setTrack(option.id)
                // Saved per video (S1): reopening (stuck seek, unseekable stream) or leaving the player forgets it.
                val list = mp.subpictures().trackDescriptions().filter { it.id() >= 0 }
                val at = list.indexOfFirst { it.id() == option.id }
                list.getOrNull(at)?.let { d -> SubtitlePicks.set(hash, index, SubtitlePicks.Pick(false, vlcLanguage(d.description()), d.description(), at)) }
            }
            ui { tracksVersion++ }
        }
    }

    fun subtitlesOff() {
        val (hash, index) = openedHash to openedIndex
        vlc("subtitles off") { mp.subpictures().setTrack(-1); ui { tracksVersion++ } }
        SubtitlePicks.set(hash, index, SubtitlePicks.Pick(true, null, null, -1))
    }

    /** VLC's language code from a description like "English - [eng]". */
    private fun vlcLanguage(d: String?) = d?.let { Regex("\\[(.+?)]").find(it)?.groupValues?.get(1) }

    private fun lookUpIntro() {
        if (introLooked || introMode == "OFF") return
        val dur = player.duration.takeIf { it > 0 } ?: return
        val v = video ?: return
        introLooked = true
        val m = media
        scope.launch { introMs = runCatching { Credits.introMs(m, v, dur) }.getOrNull() }
    }

    /** "Skip intro" shows while playback is inside the opening. */
    fun inIntro(positionMs: Long): Boolean = introMs?.let { positionMs in it.first until it.last - 1_000 } == true

    fun skipIntro() {
        val end = introMs?.last ?: return
        introSkipped = true
        TorrentEngine.note("PLAYER", "Skipped the intro to ${end / 1000}s")
        seekTo(end)
    }

    private fun autoSkipIntro(positionMs: Long) {
        if (introSkipped || introMode != "AUTO" || !player.isPlaying) return
        val r = introMs ?: return
        if (inIntro(positionMs) && positionMs < r.first + 5_000) skipIntro()
    }

    /** After VLC (re)opens the video: the torrent's subtitle files (S3), then your saved pick (S1). */
    private fun afterOpen() {
        val s = stream ?: return
        if (torrentSubs.isNotEmpty()) { attachTorrentSubs(); restoreSubtitlePick(); return }
        if (torrentSubsLooked) { restoreSubtitlePick(); return }
        torrentSubsLooked = true
        val has = runCatching { TorrentSubFiles.inTorrent(s).isNotEmpty() }.getOrDefault(false)
        if (!has) { restoreSubtitlePick(); return }
        restoreSubtitlePick()
        scope.launch {
            val subs = runCatching { TorrentSubFiles.fetch(s) { } }.getOrDefault(emptyList())
            if (stream !== s || subs.isEmpty() || released) return@launch
            val lang = langs.subtitle.ifBlank { java.util.Locale.getDefault().language }
            val tracks = withContext(Dispatchers.IO) { runCatching { mp.subpictures().trackDescriptions().filter { it.id() >= 0 } }.getOrDefault(emptyList()) }
            val hasFull = tracks.any { TorrentSubFiles.sameLanguage(vlcLanguage(it.description()), lang) }
            val best = TorrentSubFiles.best(subs, lang, Settings.current.preferAss, Settings.current.preferFullSubtitles)
            // Shown when subtitles are on, you haven't picked one for this video, and the video has none in your language.
            torrentSubShown = best?.takeIf { langs.subtitlesOn && !hasFull && SubtitlePicks.get(openedHash, openedIndex) == null }
            torrentSubs = subs
            TorrentEngine.note("PLAYER", "Attached ${subs.size} subtitle file(s) from the torrent" + (torrentSubShown?.let { "; showing ${it.label}" } ?: ""))
            attachTorrentSubs()
            if (torrentSubShown == null) restoreSubtitlePick() // a pick may be one of these files
        }
    }

    private fun attachTorrentSubs() {
        val subs = torrentSubs
        val show = torrentSubShown
        vlc("torrent subtitles") {
            for (f in subs) {
                val uri = "file:///" + f.file.absolutePath.replace('\\', '/')
                mp.media().addSlave(uk.co.caprica.vlcj.media.MediaSlaveType.SUBTITLE, uri, f == show)
            }
            ui { tracksVersion++ }
        }
    }

    private fun restoreSubtitlePick() {
        val pick = SubtitlePicks.get(openedHash, openedIndex) ?: return
        scope.launch {
            // Tracks appear shortly after playback starts (and after applyPreferences' own wait).
            repeat(10) {
                delay(1000)
                if (released) return@launch
                val list = withContext(Dispatchers.IO) { runCatching { mp.subpictures().trackDescriptions().filter { it.id() >= 0 } }.getOrDefault(emptyList()) }
                if (list.isEmpty() && !pick.off) return@repeat
                vlc("restore subtitles") {
                    if (pick.off) { mp.subpictures().setTrack(-1); ui { tracksVersion++ }; return@vlc }
                    val at = SubtitlePicks.match(pick, list.map { SubtitlePicks.Track(vlcLanguage(it.description()), it.description()) }) ?: return@vlc
                    if (mp.subpictures().track() != list[at].id()) {
                        mp.subpictures().setTrack(list[at].id())
                        TorrentEngine.note("PLAYER", "Putting back your subtitles (${list[at].description()})")
                    }
                    ui { tracksVersion++ }
                }
                return@launch
            }
        }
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

    /** For the beta self-test. */
    private val probe = object : PlayerProbe {
        override val stream get() = this@PlayerController.stream
        override val positionMs get() = polledTime
        override val durationMs get() = polledLength
        override val playing get() = !released && polledPlaying
        override val error get() = this@PlayerController.error
        override val shownSubtitle: String? get() = null
        override val subtitlesOn get() = runCatching { mp.subpictures().track() >= 0 }.getOrDefault(false)
        override fun seekTo(ms: Long) = ui { this@PlayerController.seekTo(ms) }
        override fun pause() = player.pause()
        override fun play() = player.play()
        override fun loadSubtitleFile(file: java.io.File) {
            vlc("test subtitles") {
                mp.subpictures().setSubTitleFile(file)
                ui { tracksVersion++ }
            }
        }
        override fun close() = ui { Playback.close() }
    }

    fun release() {
        if (TestHooks.player === probe) TestHooks.player = null
        if (released) return
        saveProgress()
        released = true
        // Pure stream mode: delete what was viewed (T5).
        stream?.let { TorrentEngine.afterViewing(it) }
        runCatching { PlayLog.flush() }
        scope.cancel()
        val p = mp
        val f = factory
        val log = nativeLog
        vlcExec.shutdown()
        Thread({
            runCatching { log?.release() }
            runCatching { p.controls().stop() }
            runCatching { p.release() }
            runCatching { f.release() }
        }, "player-release").apply { isDaemon = true }.start()
    }
}

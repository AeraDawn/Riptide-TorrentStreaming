package io.github.aeradawn.riptide.transcode

import io.github.aeradawn.riptide.AssSupport
import io.github.aeradawn.riptide.ExternalSub
import io.github.aeradawn.riptide.ExternalSubtitles

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import io.github.aeradawn.riptide.TorrentStream
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Converts a torrent video into a live HLS stream (H.264 + AAC in MPEG-TS) that Apple TVs
 * and Chromecasts can play, whatever the original format.
 *
 *  hidden ExoPlayer ─video→ SurfaceTexture ─GL→ H.264 encoder ─┐
 *                   └audio→ PCM tee ───────────→ AAC encoder ──┴→ TsMuxer → seg*.ts + index.m3u8
 *
 * It runs in real time (driven by the player's clock) starting at [startMs].
 */
private const val CONVERT_SPEED = 2f
private const val MIN_CONVERT_SPEED = 1.25f

@UnstableApi
class HlsTranscoder(
    private val context: Context,
    private val stream: TorrentStream,
    val startMs: Long,
    val dir: File,
    private val maxHeight: Int = 1080,
    private val subtitles: io.github.aeradawn.riptide.cast.CastManager.SubtitlePick? = null,
) {
    private var burner: SubtitleBurner? = null
    /** Media time of the frame being drawn (GL thread), for picking its subtitles. */
    @Volatile private var drawingFrameUs = 0L
    private var subtitleOverrideDone = false
    /** Completes once enough segments exist for a TV to start, or fails with a reason. */
    val ready = CompletableDeferred<Unit>()

    /** Human-readable progress, shown while the TV waits. */
    var onStatus: ((String) -> Unit)? = null
    private fun status(msg: String) {
        io.github.aeradawn.riptide.TorrentEngine.note("CONVERT", msg)
        main.post { onStatus?.invoke(msg) }
    }
    @Volatile private var framesDrawn = 0L
    @Volatile private var videoPackets = 0L
    @Volatile private var audioPackets = 0L

    private val main = Handler(Looper.getMainLooper())
    private val muxer = TsMuxer(dir.apply { deleteRecursively(); mkdirs() })
    @Volatile private var stopped = false
    private var player: ExoPlayer? = null
    @Volatile private var tracksSeen = false

    // Video
    private var videoEncoder: MediaCodec? = null
    private var glThread: HandlerThread? = null
    private var gl: GlBridge? = null
    private val frameTimes = ConcurrentHashMap<Long, Long>() // releaseTimeNs -> presentationTimeUs
    @Volatile private var firstVideoPtsUs = -1L

    // Audio
    private var audioEncoder: MediaCodec? = null
    @Volatile private var audioFrames = 0L
    @Volatile private var audioRate = 48_000
    /** User correction for TVs/soundbars that delay sound: negative plays audio earlier. */
    private val audioShiftUs = io.github.aeradawn.riptide.Settings.current.castAudioOffsetMs * 1000L
    private var audioInChannels = 2

    init {
        muxer.onLog = { status(it) }
        muxer.onPlaylistUpdated = { count ->
            if (count <= 6) status("Converting: $count segment${if (count == 1) "" else "s"} ready (frames $framesDrawn, audio packets $audioPackets)")
            if (count >= 3 && !ready.isCompleted) ready.complete(Unit)
        }
    }

    fun start() {
        main.post { startPlayer() }
    }

    /** Paused by the viewer (TV paused) or by pacing (far enough ahead). */
    @Volatile private var userPaused = false
    @Volatile private var throttled = false

    fun setPaused(paused: Boolean) {
        userPaused = paused
        applyRunState()
    }

    /** Pause/resume converting to stay a comfortable distance ahead of the TV. */
    fun setThrottled(value: Boolean) {
        if (throttled == value) return
        throttled = value
        status(if (value) "Far enough ahead; pausing conversion" else "Resuming conversion")
        applyRunState()
    }

    private fun applyRunState() {
        main.post { if (videoEncoder != null) player?.playWhenReady = !(userPaused || throttled) }
    }

    val isThrottled get() = throttled
    val isUserPaused get() = userPaused
    /** True once the whole file has been converted. */
    @Volatile var isFinished = false
        private set

    /** Converted video ready so far, in ms from where the conversion started. */
    val producedMs: Long get() = muxer.producedUs / 1000

    /** Straight up to 20,000, then eased into the remaining headroom instead of clipping. */
    private fun softLimit(x: Int): Short {
        val a = kotlin.math.abs(x)
        if (a <= 20_000) return x.toShort()
        val y = 20_000 + 12_767 * kotlin.math.tanh((a - 20_000) / 12_767.0)
        return (if (x < 0) -y else y).toInt().toShort()
    }

    @Volatile private var videoDrain: Thread? = null
    @Volatile private var audioDrain: Thread? = null

    @Volatile private var assSupport: io.github.aeradawn.riptide.AssSupport? = null

    fun stop() {
        if (stopped) return
        stopped = true
        main.post {
            runCatching { player?.release() }
            player = null
            assSupport?.release()
            assSupport = null
        }
        gl?.let { g -> glThread?.let { Handler(it.looper).post { g.release() } } }
        glThread?.quitSafely()
        runCatching { videoEncoder?.signalEndOfInputStream() }
        thread {
            // Release the encoders only once the threads draining them have finished (a fixed
            // wait could free them under a drain thread still using them).
            Thread.sleep(300)
            runCatching { videoDrain?.join(2000) }
            runCatching { audioDrain?.join(2000) }
            runCatching { videoEncoder?.stop(); videoEncoder?.release() }
            runCatching { audioEncoder?.stop(); audioEncoder?.release() }
            muxer.close()
        }
        if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException("Stopped"))
    }

    private fun fail(message: String) {
        status("Failed: $message")
        if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException(message))
        stop()
    }

    // ---------------- Player ----------------

    private fun startPlayer() {
        status("Starting converter at ${startMs / 1000}s")
        // Capture decoded PCM *with its timestamp* as it enters the audio sink. These timestamps
        // share a clock with the video frames' timestamps, so audio and video stay in sync.
        val sink = object : ForwardingAudioSink(
            DefaultAudioSink.Builder(context).setEnableFloatOutput(false).build()
        ) {
            private var lastBuffer: ByteBuffer? = null
            private var lastPts = Long.MIN_VALUE
            // The sink sees renderer time (media time + a large stream offset); video frame
            // callbacks see media time. Subtract the offset so both use the same clock.
            @Volatile private var offsetUs = 0L
            private var loggedAudioTime = false

            override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
                offsetUs = outputStreamOffsetUs
                super.setOutputStreamOffsetUs(outputStreamOffsetUs)
            }

            override fun configure(inputFormat: androidx.media3.common.Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                if (audioEncoder == null && inputFormat.pcmEncoding == C.ENCODING_PCM_16BIT) {
                    setUpAudioEncoder(inputFormat.sampleRate, inputFormat.channelCount)
                } else if (inputFormat.pcmEncoding != C.ENCODING_PCM_16BIT) {
                    status("Audio isn't 16-bit PCM (${inputFormat.pcmEncoding}); TV audio may be missing")
                }
                super.configure(inputFormat, specifiedBufferSize, outputChannels)
            }

            override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
                // The same buffer is offered again until fully consumed: capture it once.
                if (buffer !== lastBuffer || presentationTimeUs != lastPts) {
                    lastBuffer = buffer
                    lastPts = presentationTimeUs
                    var mediaUs = presentationTimeUs - offsetUs
                    // Fallback if the offset never arrived: Media3 starts renderer time at 10^12 µs.
                    if (mediaUs >= 500_000_000_000L) mediaUs -= 1_000_000_000_000L
                    if (!loggedAudioTime) { loggedAudioTime = true; status("First audio timestamp: ${mediaUs / 1000} ms") }
                    feedAudio(buffer, mediaUs + audioShiftUs)
                }
                return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }
        }
        val renderers = RenderersFactory { handler, videoListener, audioListener, textOutput, _ ->
            arrayOf<Renderer>(
                androidx.media3.exoplayer.text.TextRenderer(textOutput, handler.looper),
                MediaCodecVideoRenderer(context, MediaCodecSelector.DEFAULT, 0, handler, videoListener, 10),
                MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audioListener, sink),
                FfmpegAudioRenderer(handler, audioListener, sink),
            )
        }
        // Styled ASS subtitles to burn in: libass draws each one as a picture (cue) in its style.
        val ass = if (subtitles != null && AssSupport.enabled) runCatching { AssSupport.forConverter() }.getOrNull() else null
        assSupport = ass
        val p = ExoPlayer.Builder(context, ass?.renderers(renderers) ?: renderers)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 2_000, 4_000).build())
            .build()
        player = p
        ass?.attach(p)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().apply {
            if (subtitles == null) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            else {
                setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                subtitles.language?.let { setPreferredTextLanguage(it) }
                setSelectUndeterminedTextLanguage(true)
            }
        }.build()
        p.volume = 0f // the phone stays silent; audio goes to the TV
        // Convert faster than real time so the TV gets a growing head start. Timestamps come
        // from the file for both audio and video, so speed doesn't affect the output.
        p.setPlaybackSpeed(speed)
        // Late frames are dropped by the decoder: if the phone can't keep up at this speed
        // (busy downloading, a heavy source), convert slower rather than send a choppy picture.
        p.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                if (!boosted && baseUs.get() != Long.MIN_VALUE) slowDown("$droppedFrames frames dropped")
            }
        })
        p.setVideoFrameMetadataListener(VideoFrameMetadataListener { presentationTimeUs, releaseTimeNs, _, _ ->
            frameTimes[releaseTimeNs] = presentationTimeUs
            if (frameTimes.size > 240) frameTimes.keys.sorted().take(120).forEach { frameTimes.remove(it) }
        })
        p.addListener(object : Player.Listener {
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                val b = burner ?: return
                var t = cueGroup.presentationTimeUs
                if (t == C.TIME_UNSET) t = p.currentPosition * 1000
                if (t >= 500_000_000_000L) t -= 1_000_000_000_000L
                b.onCues(cueGroup.cues, t)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (subtitles != null && !subtitleOverrideDone) pickSubtitles(tracks, p)
                if (videoEncoder != null) return
                tracksSeen = true
                val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
                if (group == null) {
                    if (tracks.groups.isNotEmpty()) status("No video track this phone can decode (tracks: ${tracks.groups.joinToString { g -> g.getTrackFormat(0).sampleMimeType ?: "?" }})")
                    return
                }
                val format = group.getTrackFormat(0)
                if (!group.isSupported) status("This phone may not decode ${format.sampleMimeType} ${format.width}x${format.height}; trying anyway")
                if (format.width <= 0 || format.height <= 0) {
                    // Some files don't state the picture size up front: assume 16:9 rather than waiting forever.
                    status("Source video ${format.sampleMimeType} doesn't state its size; assuming 16:9")
                    setUpVideo(1920, 1080, p)
                    return
                }
                status("Source video: ${format.sampleMimeType} ${format.width}x${format.height}; audio: " +
                    (tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }?.getTrackFormat(0)?.sampleMimeType ?: "none"))
                setUpVideo(format.width, format.height, p)
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) { isFinished = true; status("Converted to the end") }
                if (state == Player.STATE_BUFFERING && framesDrawn > 0) status("Converter waiting for data from the torrent…")
                if (state != Player.STATE_READY || startMs < 3_000 || seekChecked) return
                seekChecked = true
                if (!p.isCurrentMediaItemSeekable) {
                    boosted = true
                    status("This file has no seek index, so the converter runs through from the start to ${startMs / 1000}s first (fast)…")
                    p.setPlaybackSpeed(4f)
                }
            }
            override fun onPlayerError(error: PlaybackException) = fail("Couldn't convert this video: ${error.errorCodeName}")
        })
        val item = MediaItem.fromUri(Uri.parse("torrent://convert/" + Uri.encode(stream.fileName)))
        val external = subtitles?.file?.let { path ->
            listOf(ExternalSub(path, subtitles.label?.removePrefix(ExternalSubtitles.TAG) ?: java.io.File(path).nameWithoutExtension, subtitles.language))
        }.orEmpty()
        p.setMediaSource(ExternalSubtitles.mediaSource(stream, item.localConfiguration!!.uri, external, ass))
        p.seekTo(startMs)
        p.playWhenReady = false // start once the encoder surface is attached
        p.prepare()
        // If the video hasn't even been opened after a while, say where it's stuck.
        main.postDelayed({
            if (!tracksSeen && player === p) {
                val state = when (p.playbackState) { Player.STATE_IDLE -> "idle"; Player.STATE_BUFFERING -> "loading"; Player.STATE_READY -> "ready"; else -> "ended" }
                Thread {
                    status("Still opening the video after 15s (converter $state). ${runCatching { stream.debugState() }.getOrDefault("")}")
                }.start()
            }
        }, 15_000)
    }

    /** Select the same subtitle track the phone is showing (matched by id, then language/label). */
    private fun pickSubtitles(tracks: Tracks, p: ExoPlayer) {
        val want = subtitles ?: return
        val options = mutableListOf<Pair<Tracks.Group, Int>>()
        for (g in tracks.groups) if (g.type == C.TRACK_TYPE_TEXT) for (i in 0 until g.length) options += g to i
        if (options.isEmpty()) return
        subtitleOverrideDone = true
        // A subtitle file from the phone is the only external track added here; match it first (the
        // self-test's pick has no id and an untagged label, so it fell through to the video's first track).
        val match = options.firstOrNull { (g, i) -> want.file != null && g.getTrackFormat(i).label?.startsWith(ExternalSubtitles.TAG) == true }
            ?: options.firstOrNull { (g, i) -> want.id != null && g.getTrackFormat(i).id == want.id }
            ?: options.firstOrNull { (g, i) -> g.getTrackFormat(i).let { it.language == want.language && it.label == want.label } }
            ?: if (want.forced) {
                // Forced-only on the phone: burn a forced track or nothing, never full subtitles.
                options.firstOrNull { (g, i) -> g.getTrackFormat(i).let { f -> (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || f.label?.contains("forced", true) == true) && (want.language == null || f.language == want.language) } }
                    ?: run {
                        status("No forced subtitles in this video; burning none")
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        return
                    }
            } else null
            ?: options.getOrNull(want.ordinal)
            ?: options.first()
        val f = match.first.getTrackFormat(match.second)
        status("Burning in subtitles: ${listOfNotNull(f.label, f.language).joinToString(" · ").ifEmpty { "track ${want.ordinal + 1}" }}")
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(match.first.mediaTrackGroup, match.second))
            .build()
    }

    // ---------------- Video ----------------

    private fun setUpVideo(srcW: Int, srcH: Int, p: ExoPlayer) {
        // Fit within maxHeight (and 16:9 width), keeping aspect; encoders need even sizes.
        val scale = minOf(1.0, maxHeight.toDouble() / srcH, (maxHeight * 16 / 9).toDouble() / srcW)
        val w = ((srcW * scale).roundToInt() / 2) * 2
        val h = ((srcH * scale).roundToInt() / 2) * 2
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (maxHeight >= 1080) 8_000_000 else 4_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // No B-frames: the muxer writes PTS only, which needs frames in display order.
            setInteger("max-bframes", 0)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
        }
        val enc = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                try {
                    it.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (e: Exception) {
                    // Some encoders reject High profile: fall back to the default profile.
                    fmt.removeKey(MediaFormat.KEY_PROFILE)
                    fmt.removeKey(MediaFormat.KEY_LEVEL)
                    it.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }
        } catch (e: Exception) {
            fail("This phone's video encoder couldn't start (${e.message}).")
            return
        }
        val input = enc.createInputSurface()
        enc.start()
        status("Video encoder started: ${w}x$h, ${enc.name}")
        videoEncoder = enc
        videoDrain = thread(name = "video-drain") { drainVideo(enc) }

        val t = HandlerThread("convert-gl").also { it.start() }
        glThread = t
        val handler = Handler(t.looper)
        if (subtitles != null) burner = SubtitleBurner(context, w, h)
        val subs = burner
        handler.post {
            try {
                val bridge = GlBridge(input, w, h, handler, { textureTimestampNs -> onFrame(textureTimestampNs) },
                    overlay = subs?.let { b -> { b.bitmapFor(drawingFrameUs) } })
                gl = bridge
                status("Video pipeline ready; waiting for frames…")
                main.post {
                    if (stopped) return@post
                    p.setVideoSurface(bridge.inputSurface)
                    p.playWhenReady = true
                }
            } catch (e: Exception) {
                main.post { fail("Couldn't set up video conversion (${e.message}).") }
            }
        }
    }

    /** Presentation time (µs from stream start) for a frame the player just rendered. */
    /** Shared zero point (renderer time) for audio and video: whichever arrives first. */
    private val baseUs = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)
    /**
     * Files without a seek index (some MKVs) always start at 0. Then everything before the
     * start point is dropped while the converter races through at high speed.
     */
    @Volatile private var skipUntilUs = if (startMs >= 3_000) (startMs - 300) * 1000 else 0L
    @Volatile private var boosted = false
    private var seekChecked = false

    private fun relative(ptsUs: Long, what: String): Long? {
        if (ptsUs < skipUntilUs) return null
        if (boosted) {
            boosted = false
            status("Reached ${ptsUs / 1_000_000}s; converting from here")
            android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { player?.setPlaybackSpeed(speed) } }
        }
        if (baseUs.compareAndSet(Long.MIN_VALUE, ptsUs)) status("Timeline starts at ${ptsUs / 1000} ms ($what)")
        val rel = ptsUs - baseUs.get()
        if (rel < 0) {
            if (rel < -10_000_000L && !rebased) {
                // Clocks disagree wildly (shouldn't happen): restart the timeline instead of
                // silently dropping every frame.
                rebased = true
                status("Timeline mismatch ($what at ${ptsUs / 1000} ms); restarting it")
                baseUs.set(ptsUs)
                return 0
            }
            if (++dropped == 50L) status("Still skipping $what before the start point…")
            return null
        }
        return rel
    }
    @Volatile private var rebased = false
    @Volatile private var dropped = 0L

    /** How fast the converter plays through the source; lowered when frames get dropped. */
    @Volatile private var speed = CONVERT_SPEED
    @Volatile private var lastSlowDown = 0L

    private fun slowDown(why: String) {
        val now = System.currentTimeMillis()
        if (speed <= MIN_CONVERT_SPEED || now - lastSlowDown < 3_000) return
        lastSlowDown = now
        val next = (speed - 0.25f).coerceAtLeast(MIN_CONVERT_SPEED)
        status("Frames lost converting at ${speed}x ($why); slowing to ${next}x")
        speed = next
        main.post { runCatching { if (!boosted) player?.setPlaybackSpeed(next) } }
    }

    // Frames lost before reaching the encoder (the decoder outran the drawing): seen as gaps
    // between consecutive frame times bigger than the usual frame interval.
    private var lastPtsUs = -1L
    private var frameUs = Long.MAX_VALUE
    private var windowFrames = 0
    private var windowGaps = 0

    private fun checkGap(pts: Long) {
        val last = lastPtsUs
        lastPtsUs = pts
        if (last < 0 || pts <= last) return
        val d = pts - last
        if (d in 5_000 until frameUs) frameUs = d
        windowFrames++
        if (frameUs != Long.MAX_VALUE && d > frameUs * 3 / 2) windowGaps += ((d / frameUs) - 1).toInt().coerceAtLeast(1)
        if (windowFrames >= 120) {
            if (windowGaps * 20 > windowFrames) slowDown("$windowGaps of ${windowFrames + windowGaps} frames missed")
            windowFrames = 0; windowGaps = 0
        }
    }

    private fun onFrame(releaseTimeNs: Long): Long? {
        if (++framesDrawn == 1L) status("First video frame received")
        val pts = frameTimes.remove(releaseTimeNs)
            ?: frameTimes.keys.minByOrNull { kotlin.math.abs(it - releaseTimeNs) }
                ?.takeIf { kotlin.math.abs(it - releaseTimeNs) < 4_000_000 }?.let { frameTimes.remove(it) }
        if (pts == null) {
            if (baseUs.get() == Long.MIN_VALUE) return null // still before the start point
            // No metadata for this frame: fall back to the wall clock (playback runs in real time).
            if (wallBaseNs < 0) wallBaseNs = releaseTimeNs
            return (releaseTimeNs - wallBaseNs) / 1000
        }
        drawingFrameUs = pts
        if (!boosted && pts >= skipUntilUs) checkGap(pts)
        if (firstVideoPtsUs < 0) { firstVideoPtsUs = pts; status("First video timestamp: ${pts / 1000} ms") }
        return relative(pts, "video")
    }

    @Volatile private var wallBaseNs = -1L

    private fun drainVideo(enc: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!stopped) {
            val index = try { enc.dequeueOutputBuffer(info, 50_000) } catch (e: Exception) { break }
            if (index < 0) continue
            val buf = enc.getOutputBuffer(index)
            if (buf != null && info.size > 0) {
                val data = ByteArray(info.size)
                buf.position(info.offset)
                buf.get(data)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    muxer.videoConfig = data
                } else {
                    if (++videoPackets == 1L) status("First encoded video frame")
                    muxer.writeVideo(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
            }
            runCatching { enc.releaseOutputBuffer(index, false) }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    // ---------------- Audio ----------------

    private fun setUpAudioEncoder(sampleRate: Int, channels: Int) {
        try {
            audioRate = sampleRate
            audioInChannels = channels
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            audioEncoder = enc
            status("Audio encoder started: $sampleRate Hz, $channels ch in")
            audioDrain = thread(name = "audio-drain") { drainAudio(enc) }
        } catch (e: Exception) {
            status("Audio encoder failed: ${e.message}")
            audioEncoder = null
        }
    }

    /** PCM from the player (16-bit, any channel count) → stereo → AAC encoder. */
    private fun feedAudio(buffer: ByteBuffer, presentationTimeUs: Long) {
        val enc = audioEncoder ?: return
        if (stopped) return
        val startUs = relative(presentationTimeUs, "audio") ?: return // before the shared start: skip
        val pcm = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val inCh = audioInChannels.coerceAtLeast(1)
        val frames = pcm.remaining() / (2 * inCh)
        if (frames <= 0) return
        val stereo = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        // 5.1 / 7.1 to stereo the usual way (centre and surrounds at -3 dB), at about stereo's
        // loudness, with a soft limiter for the loud peaks (scaling the sum down to never clip
        // made surround episodes ~7 dB quieter than stereo ones); read straight from the buffer.
        val base0 = pcm.position()
        val surround = inCh >= 6
        val wide = inCh >= 8 // 7.1: FL FR FC LFE BL BR SL SR
        val gain = if (!surround) 1.0 else 0.8
        for (f in 0 until frames) {
            val b = base0 + f * 2 * inCh
            val l: Int
            val r: Int
            if (inCh == 1) {
                l = pcm.getShort(b).toInt(); r = l
            } else if (surround) {
                val c = pcm.getShort(b + 4) * 0.707
                var ld = pcm.getShort(b) + c + pcm.getShort(b + 8) * 0.707
                var rd = pcm.getShort(b + 2) + c + pcm.getShort(b + 10) * 0.707
                if (wide) { ld += pcm.getShort(b + 12) * 0.707; rd += pcm.getShort(b + 14) * 0.707 }
                l = (ld * gain).toInt(); r = (rd * gain).toInt()
            } else {
                l = pcm.getShort(b).toInt(); r = pcm.getShort(b + 2).toInt()
            }
            stereo.putShort(softLimit(l))
            stereo.putShort(softLimit(r))
        }
        stereo.flip()
        audioFrames += frames
        var chunkFrames = 0L
        while (stereo.hasRemaining() && !stopped) {
            val ptsUs = startUs + chunkFrames * 1_000_000L / audioRate
            val index = try { enc.dequeueInputBuffer(20_000) } catch (e: Exception) { return }
            if (index < 0) return // encoder busy: drop rather than stall playback
            val inBuf = enc.getInputBuffer(index) ?: return
            val n = minOf(inBuf.remaining(), stereo.remaining())
            val slice = stereo.slice()
            slice.limit(n)
            inBuf.put(slice)
            stereo.position(stereo.position() + n)
            enc.queueInputBuffer(index, 0, n, ptsUs, 0)
            chunkFrames += n / 4
        }
    }

    private fun drainAudio(enc: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!stopped) {
            val index = try { enc.dequeueOutputBuffer(info, 50_000) } catch (e: Exception) { break }
            if (index < 0) continue
            val buf = enc.getOutputBuffer(index)
            if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                buf.position(info.offset)
                buf.get(data)
                if (++audioPackets == 1L) status("First encoded audio frame")
                muxer.writeAudio(TsMuxer.adts(data, audioRate, 2), info.presentationTimeUs)
            }
            runCatching { enc.releaseOutputBuffer(index, false) }
        }
    }
}

/**
 * Takes decoded frames on a SurfaceTexture (any format, including 10-bit) and redraws them
 * with OpenGL onto the encoder's input surface, stamping each with its stream time.
 */
private class GlBridge(
    encoderSurface: Surface,
    private val width: Int,
    private val height: Int,
    handler: Handler,
    private val timeFor: (Long) -> Long?,
    /** Subtitles to draw over the frame just stamped (already styled, frame-sized). */
    private val overlay: (() -> android.graphics.Bitmap?)? = null,
) {
    private var overlayProgram = 0
    private var overlayTexture = 0
    private var uploaded: android.graphics.Bitmap? = null
    private val overlayQuad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // Bitmaps are stored top row first, so flip V.
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f)); position(0)
    }
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val texture: Int
    private val surfaceTexture: SurfaceTexture
    val inputSurface: Surface
    private val program: Int
    private val transform = FloatArray(16)
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
    }

    init {
        val version = IntArray(2)
        EGL14.eglInitialize(display, version, 0, version, 1)
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE) { "EGL surface failed" }
        EGL14.eglMakeCurrent(display, surface, surface, context)

        program = buildProgram()
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        texture = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        surfaceTexture = SurfaceTexture(texture).apply {
            setDefaultBufferSize(width, height)
            setOnFrameAvailableListener({ drawFrame() }, handler)
        }
        inputSurface = Surface(surfaceTexture)
    }

    private fun drawFrame() {
        runCatching {
            surfaceTexture.updateTexImage()
            val pts = timeFor(surfaceTexture.timestamp) ?: return
            surfaceTexture.getTransformMatrix(transform)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            val pos = GLES20.glGetAttribLocation(program, "aPos")
            val uv = GLES20.glGetAttribLocation(program, "aUv")
            quad.position(0)
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(pos)
            quad.position(2)
            GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(uv)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTex"), 1, false, transform, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            overlay?.invoke()?.let { drawOverlay(it) }
            EGLExt.eglPresentationTimeANDROID(display, surface, pts * 1000)
            EGL14.eglSwapBuffers(display, surface)
        }
    }

    private fun drawOverlay(bmp: android.graphics.Bitmap) {
        if (overlayProgram == 0) {
            overlayProgram = link(
                """
                attribute vec4 aPos; attribute vec2 aUv; varying vec2 vUv;
                void main() { gl_Position = aPos; vUv = aUv; }
                """.trimIndent(),
                """
                precision mediump float; varying vec2 vUv; uniform sampler2D sTex;
                void main() { gl_FragColor = texture2D(sTex, vUv); }
                """.trimIndent(),
            )
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            overlayTexture = tex[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        if (uploaded !== bmp) {
            android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            uploaded = bmp
        }
        GLES20.glUseProgram(overlayProgram)
        val pos = GLES20.glGetAttribLocation(overlayProgram, "aPos")
        val uv = GLES20.glGetAttribLocation(overlayProgram, "aUv")
        overlayQuad.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, overlayQuad)
        GLES20.glEnableVertexAttribArray(pos)
        overlayQuad.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, overlayQuad)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(overlayProgram, "sTex"), 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA) // bitmaps are premultiplied
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun link(vs: String, fs: String): Int {
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(it)
        }
    }

    private fun buildProgram(): Int {
        val vs = """
            attribute vec4 aPos; attribute vec4 aUv; uniform mat4 uTex; varying vec2 vUv;
            void main() { gl_Position = aPos; vUv = (uTex * aUv).xy; }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float; varying vec2 vUv; uniform samplerExternalOES sTex;
            void main() { gl_FragColor = texture2D(sTex, vUv); }
        """.trimIndent()
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(it)
        }
    }

    fun release() {
        runCatching { inputSurface.release() }
        runCatching { surfaceTexture.release() }
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }
}

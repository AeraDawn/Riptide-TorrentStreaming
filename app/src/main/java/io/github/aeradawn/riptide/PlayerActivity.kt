package io.github.aeradawn.riptide

import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import io.github.aeradawn.riptide.ui.AppTheme
import io.github.aeradawn.riptide.ui.PlayerScreen

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_HASH = "hash"
        const val EXTRA_INDEX = "index"
    }

    private var player: ExoPlayer? = null
    private var assSupport: AssSupport? = null
    private var controller: PlayerController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stream = TorrentEngine.currentStream ?: run { finish(); return }
        // After Next episode the intent still names the first video: a screen rebuilt in the background
        // (app switch, low memory) must reopen the one that was playing, not go back to that.
        val saved = savedInstanceState?.getString(EXTRA_HASH)
        val hash = saved ?: intent.getStringExtra(EXTRA_HASH) ?: stream.infoHash
        val index = if (saved != null) savedInstanceState.getInt(EXTRA_INDEX, stream.fileIndex) else intent.getIntExtra(EXTRA_INDEX, stream.fileIndex)

        val prefs = Settings.current
        requestedOrientation = playerOrientation(prefs.orientation)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        // Torrent throughput is bursty, so buffer more than the default. Start (and resume after a
        // seek) once 1 s is in, not 2.5 s: with 32 MB pieces seeks took 7-8 s (owner, 12-09).
        // A stall mid-play still waits for 5 s.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(prefs.bufferSeconds * 1000, maxOf(prefs.bufferSeconds * 4, 120) * 1000, 1_000, 5_000)
            .build()
        // Hardware decoders first; FFmpeg for audio the phone can't decode (E-AC3, AC3, DTS, TrueHD).
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(
                if (prefs.preferFfmpegAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
            .setEnableDecoderFallback(true)
        // Styled ASS subtitles: libass times them in its own renderer and draws them over the video.
        val ass = if (AssSupport.enabled) runCatching { AssSupport.forPlayer() }.getOrNull() else null
        assSupport = ass
        val exo = ExoPlayer.Builder(this, ass?.renderers(renderers) ?: renderers)
            .setLoadControl(loadControl)
            // A colour look's GL pipeline can take over the default 2 s to let go of the surface
            // when the app is left (ERROR_CODE_TIMEOUT). Give it longer.
            .setDetachSurfaceTimeoutMs(6_000)
            // Audio focus: pauses music/podcast apps when a video starts, and pauses the video
            // for calls. Also pause if headphones are unplugged or Bluetooth disconnects.
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                prefs.pauseOtherAudio,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { player = it }
        ass?.attach(exo)
        val c = PlayerController(this, exo, ass).also { controller = it }
        c.open(stream, hash, index)

        setContent {
            AppTheme { PlayerScreen(c, onBack = { finish() }) }
        }
    }



    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        controller?.takeIf { it.openedHash.isNotEmpty() }?.let {
            outState.putString(EXTRA_HASH, it.openedHash)
            outState.putInt(EXTRA_INDEX, it.openedIndex)
        }
    }

    override fun onStop() {
        super.onStop()
        controller?.saveProgress()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        controller?.detachTestProbe()
        player?.release()
        player = null
        assSupport?.release()
        assSupport = null
        if (isFinishing) {
            // Casting is served from this screen's stream, so it ends with it.
            if (io.github.aeradawn.riptide.cast.CastManager.state.value !is io.github.aeradawn.riptide.cast.CastManager.State.Idle) {
                io.github.aeradawn.riptide.cast.CastManager.stop()
            }
            io.github.aeradawn.riptide.cast.StreamServer.stream = null
            val stream = TorrentEngine.currentStream
            TorrentEngine.clearCurrentStream()
            if (stream != null && !Settings.current.keepSeeding && !Settings.current.sharesCache) TorrentEngine.stopSharing(stream.infoHash)
            // Pure stream mode: delete what was viewed (T5).
            if (stream != null) TorrentEngine.afterViewing(stream)
            runCatching { io.github.aeradawn.riptide.PlayLog.flush() }
        }
    }
}

/** Settings' rotation choice as an Activity orientation (also set live from the player's settings panel). */
internal fun playerOrientation(o: String): Int = when (o) {
    "AUTO" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
    "DEVICE" -> ActivityInfo.SCREEN_ORIENTATION_USER
    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

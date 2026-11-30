package com.example.torrentstream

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
import com.example.torrentstream.ui.AppTheme
import com.example.torrentstream.ui.PlayerScreen
import com.example.torrentstream.ui.ThemeState

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_HASH = "hash"
        const val EXTRA_INDEX = "index"
    }

    private var player: ExoPlayer? = null
    private var controller: PlayerController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stream = TorrentEngine.currentStream ?: run { finish(); return }
        val hash = intent.getStringExtra(EXTRA_HASH) ?: stream.infoHash
        val index = intent.getIntExtra(EXTRA_INDEX, stream.fileIndex)

        val prefs = Settings.current
        requestedOrientation = when (prefs.orientation) {
            "AUTO" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            "DEVICE" -> ActivityInfo.SCREEN_ORIENTATION_USER
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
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

        // Torrent throughput is bursty, so buffer more than the default.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(prefs.bufferSeconds * 1000, maxOf(prefs.bufferSeconds * 4, 120) * 1000, 2_500, 5_000)
            .build()
        // Hardware decoders first; FFmpeg for audio the phone can't decode (E-AC3, AC3, DTS, TrueHD).
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(
                if (prefs.preferFfmpegAudio) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
            .setEnableDecoderFallback(true)
        val exo = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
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
        val c = PlayerController(this, exo).also { controller = it }
        c.open(stream, hash, index)

        ThemeState.forceDark = true
        setContent {
            AppTheme { PlayerScreen(c, onBack = { finish() }) }
        }
    }

    // Video always plays on dark, whatever the app theme.
    override fun onResume() {
        super.onResume()
        ThemeState.forceDark = true
    }

    override fun onPause() {
        super.onPause()
        ThemeState.forceDark = false
    }

    override fun onStop() {
        super.onStop()
        controller?.saveProgress()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
        if (isFinishing) {
            // Casting is served from this screen's stream, so it ends with it.
            if (com.example.torrentstream.cast.CastManager.state.value !is com.example.torrentstream.cast.CastManager.State.Idle) {
                com.example.torrentstream.cast.CastManager.stop()
            }
            com.example.torrentstream.cast.StreamServer.stream = null
            val stream = TorrentEngine.currentStream
            TorrentEngine.clearCurrentStream()
            if (stream != null && !Settings.current.keepSeeding) TorrentEngine.stopSharing(stream.infoHash)
        }
    }
}

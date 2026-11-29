package com.example.torrentstream

import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private val playerError = androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stream = TorrentEngine.currentStream ?: run { finish(); return }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        // Larger buffers than default: torrent throughput is bursty.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
            .build()

        // EXTENSION_RENDERER_MODE_ON: use the phone's hardware decoders first and fall back to
        // FFmpeg for formats the phone can't decode (E-AC3/AC3/DTS/TrueHD audio).
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val exo = ExoPlayer.Builder(this, renderers).setLoadControl(loadControl).build().also { player = it }
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val causes = generateSequence(error as Throwable) { it.cause }
                    .mapNotNull { it.message }.distinct().take(3).joinToString("\n")
                playerError.value = "Playback error (${error.errorCodeName}):\n$causes"
            }
        })
        val mediaItem = MediaItem.fromUri(Uri.parse("torrent://stream/" + Uri.encode(stream.fileName)))
        exo.setMediaSource(
            ProgressiveMediaSource.Factory(TorrentDataSource.Factory(stream)).createMediaSource(mediaItem)
        )
        exo.playWhenReady = true
        exo.prepare()

        setContent {
            var status by remember { mutableStateOf("Connecting to peers…") }
            LaunchedEffect(Unit) {
                while (isActive) {
                    val s = withContext(Dispatchers.IO) { runCatching { stream.stats() }.getOrNull() }
                    if (s != null) {
                        status = "↓ ${formatBytes(s.downloadRate.toLong())}/s · ${s.peers} peers · " +
                            "${formatBytes(s.bufferedAheadBytes)} ahead · ${(s.fileProgress * 100).toInt()}%" +
                            "\n${s.state}" +
                            "\nTracker: ${s.tracker ?: "no response yet"}"
                    }
                    delay(1000)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply { player = exo; keepScreenOn = true } },
                    modifier = Modifier.fillMaxSize(),
                )
                playerError.value?.let { err ->
                    Text(
                        err,
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                            .background(Color(0xCC8B0000))
                            .padding(12.dp),
                    )
                }
                Text(
                    status,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
        if (isFinishing) {
            val stream = TorrentEngine.currentStream
            TorrentEngine.clearCurrentStream()
            if (stream != null && !Settings.current.keepSeeding) {
                TorrentEngine.stopSharing(stream.infoHash)
            }
        }
    }
}

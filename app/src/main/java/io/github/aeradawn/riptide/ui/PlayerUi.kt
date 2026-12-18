package io.github.aeradawn.riptide.ui

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import io.github.aeradawn.riptide.PlayerController
import io.github.aeradawn.riptide.cast.CastManager
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.SlowSwarm
import io.github.aeradawn.riptide.formatDuration
import kotlinx.coroutines.delay

internal enum class SidePanel { TRACKS, SPEED, CAST, PICTURE, SETTINGS }

internal data class SeekFx(val forward: Boolean, val seconds: Int, val stamp: Long)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(c: PlayerController, onBack: () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    var poked by remember { mutableLongStateOf(0L) }
    var panel by remember { mutableStateOf<SidePanel?>(null) }
    fun poke() { controls = true; poked = System.nanoTime() }

    // Followed live: the player's own menu changes some of these.
    val prefs by Settings.flow.collectAsState()
    val look = prefs.player
    val skipMs = prefs.skipSeconds * 1000L
    val replayIcon = when (prefs.skipSeconds) { 5 -> Icons.Rounded.Replay5; 30 -> Icons.Rounded.Replay30; else -> Icons.Rounded.Replay10 }
    val forwardIcon = when (prefs.skipSeconds) { 5 -> Icons.Rounded.Forward5; 30 -> Icons.Rounded.Forward30; else -> Icons.Rounded.Forward10 }

    LaunchedEffect(Unit) {
        if (ThemeState.reduceMotion) { PlayerIntro.progress = 1f; return@LaunchedEffect }
        PlayerIntro.progress = 0f
        // Always end fully shown, even if the intro is cut short (e.g. casting starts at once):
        // a half-finished intro left the casting screen's seek bar shrunk and faded.
        try {
            androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween(1100, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> PlayerIntro.progress = v }
        } finally { PlayerIntro.progress = 1f }
    }

    LaunchedEffect(controls, poked, c.isPlaying, panel) {
        if (controls && c.isPlaying && panel == null) {
            delay(prefs.controlsTimeoutSec * 1000L)
            controls = false
        }
    }

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            position = c.player.currentPosition
            duration = c.player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
            buffered = c.player.bufferedPosition
            delay(200)
        }
    }

    var scrubTo by remember { mutableStateOf<Long?>(null) }
    var seekFx by remember { mutableStateOf<SeekFx?>(null) }
    var level by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // (isVolume, level)
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(seekFx) { if (seekFx != null) { delay(750); seekFx = null } }
    LaunchedEffect(level) { if (level != null) { delay(900); level = null } }
    LaunchedEffect(toast) { if (toast != null) { delay(1100); toast = null } }

    val castState by CastManager.state.collectAsState()
    val casting = castState is CastManager.State.Casting || castState is CastManager.State.Connecting
    // Pause the phone the moment a cast begins (while the TV connects, too), so it never
    // plays on both screens or keeps going while the TV gets ready.
    LaunchedEffect(castState) {
        if (castState is CastManager.State.Casting || castState is CastManager.State.Connecting) c.suspendForCast()
        else c.readyAfterCast() // a failed or cancelled cast: make the phone playable again
    }

    val buffering = c.playbackState == Player.STATE_BUFFERING || c.playbackState == Player.STATE_IDLE
    val showUi = controls && !c.locked

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = c.player
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    keepScreenOn = true
                    // Subtitle look from Settings → Subtitles & audio.
                    subtitleView?.applySubtitleSettings(prefs)
                    // Styled ASS subtitles are drawn by libass in a layer of the subtitle view.
                    c.ass?.let { a -> subtitleView?.let { v -> a.attach(v) } }
                }
            },
            update = {
                it.resizeMode = c.resizeMode
                // Subtitle look can change from the player's settings panel.
                it.subtitleView?.applySubtitleSettings(prefs)
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Gesture layer: tap toggles UI, double-tap seeks, vertical drags change brightness/volume.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(c.locked) {
                    detectTapGestures(
                        // An open side panel (tracks, speed, cast) closes first, as on Windows (P10).
                        onTap = { if (panel != null) { panel = null; poke() } else if (controls) controls = false else poke() },
                        onDoubleTap = { o ->
                            if (c.locked || !prefs.doubleTapSeek) return@detectTapGestures
                            val forward = o.x > size.width / 2
                            c.seekBy(if (forward) skipMs else -skipMs)
                            val prev = seekFx
                            seekFx = SeekFx(
                                forward,
                                if (prev != null && prev.forward == forward) prev.seconds + prefs.skipSeconds else prefs.skipSeconds,
                                System.nanoTime(),
                            )
                        },
                    )
                }
                .pointerInput(c.locked) {
                    if (c.locked) return@pointerInput
                    var volume = false
                    detectVerticalDragGestures(
                        onDragStart = { o -> volume = o.x > size.width / 2 },
                        onVerticalDrag = { _, dy ->
                            if (if (volume) !prefs.gestureVolume else !prefs.gestureBrightness) return@detectVerticalDragGestures
                            val delta = -dy / (size.height * 0.7f)
                            level = volume to (if (volume) c.adjustVolume(delta) else c.adjustBrightness(delta))
                        },
                    )
                }
        )

        AnimatedVisibility(showUi && look.scrim != "NONE", enter = fadeIn(tween(180)), exit = fadeOut(tween(240))) {
            val k = look.scrimStrength
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        if (look.scrim == "SOLID") Brush.verticalGradient(listOf(Color.Black.copy(alpha = (0.5f * k).coerceAtMost(0.9f)), Color.Black.copy(alpha = (0.5f * k).coerceAtMost(0.9f))))
                        else Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = (0.72f * k).coerceAtMost(0.95f)),
                            0.28f to Color.Transparent,
                            0.6f to Color.Transparent,
                            1f to Color.Black.copy(alpha = (0.85f * k).coerceAtMost(0.95f)),
                        )
                    )
            )
        }

        // Fine-print file details on the right (Settings → Player → File details).
        if (look.fileInfo) {
            var info by remember { mutableStateOf<List<String>>(emptyList()) }
            LaunchedEffect(Unit) {
                while (true) {
                    val decoder = c.decoderInfo() // the player's formats: read on the main thread
                    val torrent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { torrentInfoLines(c.currentStream, position, duration) }
                    info = torrent.take(2) + decoder.dropLast(1) + torrent.drop(2) + kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { listOf(sessionInfoLine()) } + decoder.takeLast(1)
                    delay(1000)
                }
            }
            AnimatedVisibility(look.fileInfoAlways || showUi, Modifier.align(Alignment.CenterEnd), enter = fadeIn(), exit = fadeOut()) {
                FileInfoReadout(info, look)
            }
        }

        AnimatedVisibility(
            showUi,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            TopBar(c, onBack, onCast = { panel = SidePanel.CAST; poke() }, onLock = { c.locked = true; poke() }, topStats = prefs.showPlayerStats && (look.statsPlace == "TOP" || !look.centerControls))
        }

        AnimatedVisibility(
            showUi && look.centerControls,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(150)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 640f), initialScale = 0.8f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.85f),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(44.dp * look.playSize)) {
                    if (look.skipButtons) SpinButton(replayIcon, "Back ${prefs.skipSeconds} seconds", -1f) { c.seekBy(-skipMs); poke() }
                    Box(Modifier.graphicsLayer { scaleX = look.playSize; scaleY = look.playSize }) {
                        PlayPauseButton(c.isPlaying, buffering, ended = c.playbackState == Player.STATE_ENDED) { c.togglePlay(); poke() }
                    }
                    if (look.skipButtons) SpinButton(forwardIcon, "Forward ${prefs.skipSeconds} seconds", 1f) { c.seekBy(skipMs); poke() }
                }
                if (prefs.showPlayerStats && look.statsPlace == "CENTER") StatsPill(c.stats, c.light)
            }
        }

        AnimatedVisibility(
            showUi,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            BottomBar(
                c = c,
                position = scrubTo ?: position,
                duration = duration,
                buffered = buffered,
                onScrub = { scrubTo = it; poke() },
                onSeek = { c.seekTo(it); scrubTo = null; poke() },
                onSpeed = { panel = SidePanel.SPEED; poke() },
                onPicture = { panel = SidePanel.PICTURE; poke() },
                onSettings = { panel = SidePanel.SETTINGS; poke() },
                onTracks = { panel = SidePanel.TRACKS; poke() },
                onResize = { toast = c.cycleResize(); poke() },
                onNext = { c.playNext(); poke() },
                inlinePlay = {
                    if (!look.centerControls) {
                        if (look.skipButtons) ButtonSlot { CircleIconButton(replayIcon, "Back ${prefs.skipSeconds} seconds") { c.seekBy(-skipMs); poke() } }
                        ButtonSlot { BarPlayButton(c.isPlaying, ended = c.playbackState == Player.STATE_ENDED) { c.togglePlay(); poke() } }
                        if (look.skipButtons) ButtonSlot { CircleIconButton(forwardIcon, "Forward ${prefs.skipSeconds} seconds") { c.seekBy(skipMs); poke() } }
                    }
                },
            )
        }

        // Spinner while waiting for pieces, when the controls (and their ring) are hidden.
        AnimatedVisibility(buffering && !showUi && c.error == null, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                LoadingRing(Modifier.size(64.dp))
                if (prefs.showPlayerStats) StatsPill(c.stats, c.light)
            }
        }

        AnimatedVisibility(controls && c.locked, Modifier.align(Alignment.CenterStart).padding(28.dp), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                    .bouncyClickable { c.locked = false; poke() }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.LockOpen, null, tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Tap to unlock", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }

        seekFx?.let { fx ->
            SeekBubble(fx, Modifier.align(if (fx.forward) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 56.dp))
        }

        level?.let { (isVolume, value) ->
            LevelMeter(
                isVolume, value,
                Modifier.align(if (isVolume) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 28.dp),
            )
        }

        toast?.let {
            Text(
                it,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 90.dp)
                    .clip(RoundedCornerShape(r(14)))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }

        c.resumedFrom?.let { from ->
            LaunchedEffect(from) { delay(7000); c.resumedFrom = null }
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .safeDrawingPadding()
                    .padding(start = 24.dp, bottom = 120.dp)
                    .clip(RoundedCornerShape(r(14)))
                    .background(Palette.Dusk.copy(alpha = 0.92f))
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Resumed at ${formatDuration(from)}", color = Palette.Text, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Start over",
                    color = Palette.Coral,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(r(10)))
                        .bouncyClickable { c.seekTo(0); c.resumedFrom = null }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        // P53: the swarm is slower than the video needs.
        (c.slowNotice ?: c.bufferingFirst)?.let { v ->
            val holding = c.bufferingFirst != null
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 72.dp, start = 24.dp, end = 24.dp)
                    .widthIn(max = 520.dp)
                    .clip(RoundedCornerShape(r(14)))
                    .background(Palette.Dusk.copy(alpha = 0.94f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    if (holding) "Buffering first: ${SlowSwarm.waitText(v.waitSec)} left"
                    else "This video needs ${SlowSwarm.speed(v.bitrate)}; the swarm sends ${SlowSwarm.speed(v.rate)}",
                    color = Palette.Text, style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    if (holding) "Plays on its own once it can go to the end without stopping."
                    else "It will keep stopping. Buffer first (${SlowSwarm.waitText(v.waitSec)}) to watch it straight through.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!holding) SlowAction("Buffer first", Palette.Mint) { c.slowBufferFirst() }
                    SlowAction(if (holding) "Play now" else "Play anyway", Palette.Coral) { if (holding) c.slowStopBuffering() else c.slowPlayAnyway() }
                }
            }
        }

        if (c.introMode != "OFF" && c.inIntro(position) && !c.locked) {
            SkipIntroButton(Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 24.dp, bottom = if (showUi) 150.dp else 32.dp)) { c.skipIntro(); poke() }
        }

        // At the end, or as soon as the end credits start (when their time is known).
        val atCredits = c.creditsReached && Settings.current.upNextAtCredits
        if ((c.playbackState == Player.STATE_ENDED || atCredits) && c.next != null && Settings.current.autoPlayNext) {
            UpNext(c, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp)) { c.playNext() }
        } else if (c.creditsUnknown && !c.casting && duration > 0 && position >= duration - 50_000 &&
            c.playbackState != Player.STATE_ENDED
        ) {
            // P56 (owner 12-17): no usable credits time; 50 s before the end, where Up Next would be.
            CreditsMissing(c, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp))
        }

        c.error?.let { err ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 460.dp)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(r(22)))
                    .background(Palette.Night.copy(alpha = 0.96f))
                    .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f), RoundedCornerShape(r(22)))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp))
                Text(err, color = Palette.Text, style = MaterialTheme.typography.bodyMedium)
                GradientButton("Back to library", onClick = onBack)
            }
        }

        if (casting) {
            CastingOverlay(c, castState, onBack) { local ->
                c.resumeAfterCast(local)
            }
        }

        (castState as? CastManager.State.Failed)?.let { failed ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 460.dp)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(r(22)))
                    .background(Palette.Night.copy(alpha = 0.97f))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Casting didn't work", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
                Text(failed.message, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
                GradientButton("OK") { CastManager.dismissError() }
            }
        }

        AnimatedVisibility(
            panel != null,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 608f)) { it } + fadeIn(),
            exit = slideOutHorizontally(tween(150)) { it } + fadeOut(),
        ) {
            SidePanelView(c, panel ?: SidePanel.SPEED) { panel = null; poke() }
        }
    }
}

@Composable
internal fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(14)))
            .bouncyClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Palette.Coral, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = Palette.Coral, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/**
 * The player's opening animation, 0 → 1: the seek bar folds out from the middle, the play button
 * unravels, then the other controls fade in. Runs once each time the player opens.
 */
internal object PlayerIntro {
    var progress by androidx.compose.runtime.mutableFloatStateOf(1f)
    /** Progress of one part of the intro, eased, from [start] to [end] of the whole. */
    fun stage(start: Float, end: Float): Float {
        val x = ((progress - start) / (end - start)).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }
}

/** Fades a control in during the intro, starting at [start] of it. */
internal fun Modifier.introFade(start: Float): Modifier = this.graphicsLayer {
    val a = PlayerIntro.stage(start, (start + 0.35f).coerceAtMost(1f))
    alpha = a
    translationY = (1f - a) * 12.dp.toPx()
}

/** P53: one action on the slow-swarm card. */
@Composable
private fun SlowAction(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        label,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(RoundedCornerShape(r(10)))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import io.github.aeradawn.riptide.PlayerController
import io.github.aeradawn.riptide.cast.CastManager
import androidx.compose.ui.platform.LocalContext
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TorrentStream
import io.github.aeradawn.riptide.formatBytes
import io.github.aeradawn.riptide.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private enum class SidePanel { TRACKS, SPEED, CAST }

private data class SeekFx(val forward: Boolean, val seconds: Int, val stamp: Long)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(c: PlayerController, onBack: () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    var poked by remember { mutableLongStateOf(0L) }
    var panel by remember { mutableStateOf<SidePanel?>(null) }
    fun poke() { controls = true; poked = System.nanoTime() }

    val prefs = Settings.current
    val skipMs = prefs.skipSeconds * 1000L
    val replayIcon = when (prefs.skipSeconds) { 5 -> Icons.Rounded.Replay5; 30 -> Icons.Rounded.Replay30; else -> Icons.Rounded.Replay10 }
    val forwardIcon = when (prefs.skipSeconds) { 5 -> Icons.Rounded.Forward5; 30 -> Icons.Rounded.Forward30; else -> Icons.Rounded.Forward10 }

    LaunchedEffect(Unit) {
        if (ThemeState.reduceMotion) { PlayerIntro.progress = 1f; return@LaunchedEffect }
        PlayerIntro.progress = 0f
        androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween(1100, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> PlayerIntro.progress = v }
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
                }
            },
            update = { it.resizeMode = c.resizeMode },
            modifier = Modifier.fillMaxSize(),
        )

        // Gesture layer: tap toggles UI, double-tap seeks, vertical drags change brightness/volume.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(c.locked) {
                    detectTapGestures(
                        onTap = { if (controls) controls = false else poke() },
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

        AnimatedVisibility(showUi, enter = fadeIn(tween(180)), exit = fadeOut(tween(240))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.72f),
                            0.28f to Color.Transparent,
                            0.6f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.85f),
                        )
                    )
            )
        }

        AnimatedVisibility(
            showUi,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            TopBar(c, onBack, onCast = { panel = SidePanel.CAST; poke() }) { c.locked = true; poke() }
        }

        AnimatedVisibility(
            showUi,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(150)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 640f), initialScale = 0.8f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.85f),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                    SpinButton(replayIcon, "Back ${prefs.skipSeconds} seconds", -1f) { c.seekBy(-skipMs); poke() }
                    PlayPauseButton(c.isPlaying, buffering, ended = c.playbackState == Player.STATE_ENDED) { c.togglePlay(); poke() }
                    SpinButton(forwardIcon, "Forward ${prefs.skipSeconds} seconds", 1f) { c.seekBy(skipMs); poke() }
                }
                if (prefs.showPlayerStats) StatsPill(c.stats)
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
                onTracks = { panel = SidePanel.TRACKS; poke() },
                onResize = { toast = c.cycleResize(); poke() },
                onNext = { c.playNext(); poke() },
            )
        }

        // Spinner while waiting for pieces, when the controls (and their ring) are hidden.
        AnimatedVisibility(buffering && !showUi && c.error == null, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                LoadingRing(Modifier.size(64.dp))
                if (prefs.showPlayerStats) StatsPill(c.stats)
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

        // At the end, or as soon as the end credits start (when their time is known).
        val atCredits = c.creditsReached && Settings.current.upNextAtCredits
        if ((c.playbackState == Player.STATE_ENDED || atCredits) && c.next != null && Settings.current.autoPlayNext) {
            UpNext(c, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp)) { c.playNext() }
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

@OptIn(UnstableApi::class)
@Composable
private fun TopBar(c: PlayerController, onBack: () -> Unit, onCast: () -> Unit, onLock: () -> Unit) {
    Row(
        Modifier
            .introFade(0.5f)
            .fillMaxWidth()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            c.subtitle?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        CircleIconButton(Icons.Rounded.Cast, "Cast to TV", onClick = onCast)
        Spacer(Modifier.width(10.dp))
        CircleIconButton(Icons.Rounded.Lock, "Lock controls", onClick = onLock)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun BottomBar(
    c: PlayerController,
    position: Long,
    duration: Long,
    buffered: Long,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: () -> Unit,
    onTracks: () -> Unit,
    onResize: () -> Unit,
    onNext: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 6.dp),
    ) {
        Row(Modifier.introFade(0.45f), verticalAlignment = Alignment.CenterVertically) {
            Text(formatDuration(position), color = Color.White, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.weight(1f))
            Text(
                if (duration > 0) "-" + formatDuration(duration - position) else "--:--",
                color = Palette.TextDim,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        TorrentSeekBar(position, duration, buffered, c.pieces, onScrub, onSeek)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (c.speed == 1f) "Speed" else "${c.speed}×", Icons.Rounded.Speed, onClick = onSpeed)
            PillButton("Audio & subtitles", Icons.Rounded.Subtitles, onClick = onTracks)
            PillButton(c.resizeLabel, Icons.Rounded.AspectRatio, onClick = onResize)
            Spacer(Modifier.weight(1f))
            c.next?.let { n ->
                PillButton("Next · ${n.label}", Icons.Rounded.SkipNext, highlight = true, onClick = onNext)
            }
        }
    }
}

/** Seek bar showing played (gradient), buffered (white) and downloaded torrent pieces (blue). */
@Composable
private fun TorrentSeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    pieces: BooleanArray,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val thickness by animateDpAsState(if (dragging) 8.dp else 4.dp, spring(dampingRatio = 0.6f), label = "t")
    val thumb by animateDpAsState(if (dragging) 11.dp else 7.dp, spring(dampingRatio = 0.5f), label = "th")
    val fraction = if (dragging) dragFraction else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .pointerInput(duration) {
                detectTapGestures { o -> if (duration > 0) onSeek(((o.x / size.width).coerceIn(0f, 1f) * duration).toLong()) }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        dragging = true
                        dragFraction = (o.x / size.width).coerceIn(0f, 1f)
                        onScrub((dragFraction * duration).toLong())
                    },
                    onDragEnd = {
                        dragging = false
                        if (duration > 0) onSeek((dragFraction * duration).toLong())
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        onScrub((dragFraction * duration).toLong())
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val barWidth = maxWidth
        val style = Settings.current.seekBarStyle
        val phase = rememberSeekPhase(style)
        val fg = videoFg()
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                // Intro: folds out from the middle.
                val p = PlayerIntro.stage(0.05f, 0.6f)
                scaleX = p
                alpha = (p * 2.5f).coerceAtMost(1f)
            }
        ) {
            val bf = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
            drawSeekBar(style, fraction, bf, pieces, thickness.toPx(), thumb.toPx(), dragging, phase, fg)
        }
        if (dragging && duration > 0) {
            Text(
                formatDuration((dragFraction * duration).toLong()),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .offset(x = (barWidth * dragFraction - 34.dp).coerceIn(0.dp, barWidth - 68.dp), y = (-34).dp)
                    .width(68.dp)
                    .clip(RoundedCornerShape(r(10)))
                    .background(BrandGradientH)
                    .padding(vertical = 5.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PillButton(label: String, icon: ImageVector, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .introFade(0.55f)
            .height(38.dp)
            .clip(CircleShape)
            .background(if (highlight) BrandGradientH else if (ThemeState.opaqueButtons) Brush.linearGradient(listOf(Palette.Sheet, Palette.Sheet)) else Brush.linearGradient(listOf(videoFg().copy(alpha = 0.12f), videoFg().copy(alpha = 0.12f))))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (highlight) Color.White else videoFg(), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, color = if (highlight) Color.White else videoFg(), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Play ⇄ pause morph inside a glowing gradient disc; a spinning ring while buffering. */
@Composable
private fun PlayPauseButton(playing: Boolean, buffering: Boolean, ended: Boolean, onClick: () -> Unit) {
    val p by animateFloatAsState(if (playing) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 560f), label = "morph")
    val unravel = PlayerIntro.stage(0f, 0.55f)
    Box(
        Modifier.size(96.dp).graphicsLayer {
            // Intro: spins open from nothing, with a ring drawing itself around it.
            rotationZ = -270f * (1f - unravel)
            scaleX = 0.2f + 0.8f * unravel
            scaleY = 0.2f + 0.8f * unravel
            alpha = (unravel * 3f).coerceAtMost(1f)
        },
        contentAlignment = Alignment.Center,
    ) {
        if (unravel < 1f) Canvas(Modifier.fillMaxSize()) {
            drawArc(
                Brush.sweepGradient(listOf(Palette.Coral, Palette.Violet, Palette.Coral)), -90f, 360f * unravel, false,
                style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round),
                alpha = 1f - PlayerIntro.stage(0.45f, 0.75f),
            )
        }
        if (buffering) LoadingRing(Modifier.fillMaxSize())
        Box(
            Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(BrandGradient)
                .bouncyClickable(pressedScale = 0.88f, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (ended) {
                Icon(Icons.Rounded.Replay, "Replay", tint = Color.White, modifier = Modifier.size(38.dp))
            } else {
                Canvas(
                    Modifier
                        .size(28.dp)
                        .graphicsLayer { rotationZ = sin(p * PI).toFloat() * 20f }
                ) {
                    val w = size.width
                    val h = size.height
                    fun mix(a: Offset, b: Offset) = Offset(a.x + (b.x - a.x) * p, a.y + (b.y - a.y) * p)
                    val shift = 0.1f * (1f - p) * w
                    val playLeft = listOf(Offset(0f, 0f), Offset(0.5f, 0.25f), Offset(0.5f, 0.75f), Offset(0f, 1f))
                    val playRight = listOf(Offset(0.5f, 0.25f), Offset(1f, 0.5f), Offset(1f, 0.5f), Offset(0.5f, 0.75f))
                    val pauseLeft = listOf(Offset(0.1f, 0f), Offset(0.38f, 0f), Offset(0.38f, 1f), Offset(0.1f, 1f))
                    val pauseRight = listOf(Offset(0.62f, 0f), Offset(0.9f, 0f), Offset(0.9f, 1f), Offset(0.62f, 1f))
                    for ((from, to) in listOf(playLeft to pauseLeft, playRight to pauseRight)) {
                        val path = Path()
                        from.indices.forEach { i ->
                            val pt = mix(from[i], to[i])
                            val x = pt.x * w + shift
                            val y = pt.y * h
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        path.close()
                        drawPath(path, Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingRing(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "ring")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "a")
    val sweep by t.animateFloat(40f, 250f, infiniteRepeatable(tween(630), RepeatMode.Reverse), label = "s")
    Canvas(modifier.graphicsLayer { rotationZ = angle }) {
        val stroke = 4.dp.toPx()
        drawArc(
            brush = Brush.sweepGradient(listOf(Palette.Violet, Palette.Coral, Palette.Violet)),
            startAngle = 0f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

/** Icon button that spins a full turn in [direction] when tapped. */
@Composable
private fun SpinButton(icon: ImageVector, description: String, direction: Float, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val rotation = remember { Animatable(0f) }
    Box(
        Modifier
            .introFade(0.4f)
            .size(60.dp)
            .clip(CircleShape)
            .background(if (ThemeState.opaqueButtons) Palette.Sheet else videoFg().copy(alpha = 0.1f))
            .bouncyClickable(pressedScale = 0.85f) {
                onClick()
                scope.launch {
                    rotation.snapTo(0f)
                    rotation.animateTo(direction * 360f, spring(dampingRatio = 0.6f, stiffness = 320f))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = videoFg(), modifier = Modifier.size(34.dp).graphicsLayer { rotationZ = rotation.value })
    }
}

/** Download speed and peer count, centred under the play button. */
@Composable
private fun StatsPill(stats: TorrentStream.Stats?) {
    val t = rememberInfiniteTransition(label = "pulse")
    val pulse by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(630), RepeatMode.Reverse), label = "p")
    val active = (stats?.downloadRate ?: 0) > 0
    Row(
        Modifier
            .clip(CircleShape)
            .background(videoChip())
            .border(1.dp, videoFg().copy(alpha = 0.1f), CircleShape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .graphicsLayer { alpha = if (active) pulse else 0.4f }
                .clip(CircleShape)
                .background(if (active) Palette.Mint else Palette.TextFaint)
        )
        Spacer(Modifier.width(10.dp))
        Icon(Icons.Rounded.CloudDownload, null, tint = videoFg(), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("${formatBytes((stats?.downloadRate ?: 0).toLong())}/s", color = videoFg(), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(14.dp))
        Icon(Icons.Rounded.Group, null, tint = videoFg(), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("${stats?.peers ?: 0} peers", color = videoFg(), style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun SeekBubble(fx: SeekFx, modifier: Modifier = Modifier) {
    val ripple = remember(fx.stamp) { Animatable(0f) }
    LaunchedEffect(fx.stamp) { ripple.animateTo(1f, tween(420)) }
    Box(modifier.size(140.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White.copy(alpha = 0.22f * (1f - ripple.value)), radius = size.minDimension / 2 * (0.4f + 0.6f * ripple.value))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (fx.forward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind, null, tint = Color.White, modifier = Modifier.size(36.dp))
            Text(
                "${if (fx.forward) "+" else "−"}${fx.seconds}s",
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 18.sp,
            )
        }
    }
}

@Composable
private fun LevelMeter(isVolume: Boolean, value: Float, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(value, spring(stiffness = 960f), label = "lvl")
    Column(
        modifier
            .clip(RoundedCornerShape(r(24)))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .width(10.dp)
                .height(140.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.2f)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(animated.coerceIn(0f, 1f))
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Palette.Violet, Palette.Coral)))
            )
        }
        Icon(
            if (isVolume) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.BrightnessMedium,
            null,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun UpNext(c: PlayerController, modifier: Modifier = Modifier, onPlay: () -> Unit) {
    val n = c.next ?: return
    var cancelled by remember(n) { mutableStateOf(false) }
    val seconds = Settings.current.upNextSeconds
    val countdown = remember(n) { Animatable(0f) }
    LaunchedEffect(n) {
        countdown.animateTo(1f, tween(seconds * 1000, easing = LinearEasing))
        if (!cancelled) onPlay()
    }
    if (cancelled) return
    val left = kotlin.math.ceil(seconds * (1f - countdown.value)).toInt().coerceAtLeast(0)
    Column(
        modifier
            .width(320.dp)
            .clip(RoundedCornerShape(r(22)))
            .background(Palette.Night.copy(alpha = 0.95f))
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(22)))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionCaption(if (left > 0) "Playing next episode in $left" else "Up next")
        Text(
            listOfNotNull(n.label, n.episodeTitle).joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(r(14)))
                    .background(Palette.glass(0.12f))
                    .bouncyClickable { cancelled = true; onPlay() },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(countdown.value).background(BrandGradientH))
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SkipNext, null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("Play now", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
            CircleIconButton(Icons.Rounded.Close, "Cancel") { cancelled = true }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SidePanelView(c: PlayerController, panel: SidePanel, onClose: () -> Unit) {
    Column(
        Modifier
            .fillMaxHeight()
            .width(340.dp)
            .background(Palette.Night.copy(alpha = 0.97f))
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (panel) {
                    SidePanel.SPEED -> "Playback speed"
                    SidePanel.TRACKS -> "Audio & subtitles"
                    SidePanel.CAST -> "Cast to a TV"
                },
                style = MaterialTheme.typography.titleLarge,
                color = Palette.Text,
                modifier = Modifier.weight(1f),
            )
            CircleIconButton(Icons.Rounded.Close, "Close", onClick = onClose)
        }
        Spacer(Modifier.height(8.dp))
        when (panel) {
            SidePanel.SPEED -> listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { s ->
                OptionRow(if (s == 1f) "Normal" else "$s×", selected = c.speed == s) { c.changeSpeed(s) }
            }
            SidePanel.CAST -> CastPicker(c, onClose)
            SidePanel.TRACKS -> {
                @Suppress("UNUSED_VARIABLE") val version = c.tracksVersion // recompose when tracks change
                SectionCaption("Audio", Modifier.padding(vertical = 6.dp))
                val audio = c.tracks(C.TRACK_TYPE_AUDIO)
                if (audio.isEmpty()) Text("No audio tracks", color = Palette.TextDim)
                audio.forEach { o -> OptionRow(o.label, o.selected) { c.select(o) } }
                Spacer(Modifier.height(10.dp))
                SectionCaption("Subtitles", Modifier.padding(vertical = 6.dp))
                val text = c.tracks(C.TRACK_TYPE_TEXT)
                val off = c.subtitlesDisabled || text.none { it.selected }
                OptionRow("Off", off) { c.subtitlesOff() }
                text.forEach { o -> OptionRow(o.label, o.selected && !c.subtitlesDisabled) { c.select(o) } }
                if (c.onlyForcedSubtitles && c.externalSubs.isEmpty()) {
                    Text(
                        "This video only has forced subtitles: they show just the foreign-language lines, so most scenes have none. " +
                            "For full subtitles, load a subtitle file.",
                        color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                val pickSubs = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                ) { uri -> if (uri != null) c.loadSubtitleFile(uri) }
                if (c.torrentSubCount > 0) {
                    ActionRow(Icons.Rounded.Subtitles, "Subtitles from this torrent (${c.torrentSubCount})") { c.loadTorrentSubtitles() }
                }
                ActionRow(Icons.Rounded.Search, if (c.searchingOnline) "Searching…" else "Search subtitles online") { c.searchOnline() }
                c.onlineHits?.takeIf { it.isNotEmpty() }?.let { hits ->
                    SectionCaption("Found online", Modifier.padding(vertical = 6.dp))
                    hits.take(12).forEach { h ->
                        val lang = java.util.Locale(h.language.substringBefore('-')).getDisplayLanguage().ifBlank { h.language }
                        val tags = listOfNotNull(lang, h.provider, "exact match".takeIf { h.hashMatch }, "SDH".takeIf { h.hearingImpaired }, if (h.downloads > 0) "${h.downloads} downloads" else null)
                        OptionRow(h.name.take(70) + "\n" + tags.joinToString(" · "), false) { c.useOnline(h) }
                    }
                }
                ActionRow(Icons.Rounded.FolderOpen, "Load subtitle file…") {
                    runCatching { pickSubs.launch(arrayOf("application/x-subrip", "text/*", "application/octet-stream", "*/*")) }
                }
                c.subtitleStatus?.let {
                    Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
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

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(14)))
            .background(if (selected) Palette.Coral.copy(alpha = 0.14f) else Color.Transparent)
            .bouncyClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (selected) Palette.Text else Palette.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        AnimatedVisibility(selected, enter = scaleIn(spring(dampingRatio = 0.5f)) + fadeIn(), exit = scaleOut() + fadeOut()) {
            Icon(Icons.Rounded.Check, null, tint = Palette.Coral)
        }
    }
}


/** Device list: Chromecasts and AirPlay receivers found on the Wi-Fi. */
@OptIn(UnstableApi::class)
@Composable
private fun CastPicker(c: PlayerController, onClose: () -> Unit) {
    val context = LocalContext.current
    val devices by CastManager.devices.collectAsState()
    var problem by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        CastManager.startDiscovery(context)
        onDispose { CastManager.stopDiscovery() }
    }
    val name = c.fileName.orEmpty()
    val ext = name.substringAfterLast('.', "").uppercase()
    val subs = remember { c.selectedSubtitles() != null }
    val convertAirPlay = CastManager.needsConversion(CastManager.Type.AIRPLAY, name, subs)
    val convertCast = CastManager.needsConversion(CastManager.Type.CHROMECAST, name, subs)
    val pick = remember { c.selectedSubtitles() }
    if (pick?.forced == true) {
        Text(
            "The subtitle track showing is \"${pick.label ?: "Forced"}\", which only shows lines in other languages. " +
                "For full subtitles on the TV, pick another track in Audio & subtitles first.",
            color = Palette.Amber,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
    if (convertAirPlay || convertCast) {
        Text(
            if (Settings.current.castConvert == "ALWAYS") "Videos are converted on your phone as they play, so any TV can show them."
            else if (subs && !CastManager.needsConversion(CastManager.Type.CHROMECAST, name)) "Your phone draws the subtitles into the picture as it plays, so they look just like they do here. Expect a few seconds' delay when starting or skipping ahead."
            else "TVs usually can't play ${ext.ifEmpty { "this" }} files, so your phone converts it as it plays. " +
                "Expect a few seconds' delay when starting or skipping ahead, and keep the phone charging for long films.",
            color = Palette.Amber,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
    if (devices.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
            LoadingRing(Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text("Looking for TVs on your Wi-Fi…", color = Palette.TextDim)
        }
    }
    devices.forEach { d ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(r(14)))
                .bouncyClickable(pressedScale = 0.97f) {
                    val media = c.castMedia(context)
                    if (media == null) {
                        problem = "Connect your phone to the same Wi-Fi as the TV to cast."
                    } else {
                        c.player.pause()
                        CastManager.cast(context, d, media)
                        onClose()
                    }
                }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(BrandGradient),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (d.type == CastManager.Type.AIRPLAY) Icons.Rounded.Airplay else Icons.Rounded.Cast,
                    null, tint = Color.White, modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Palette.Text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (d.type == CastManager.Type.AIRPLAY) "AirPlay · ${d.detail.orEmpty()}" else "Chromecast",
                    color = Palette.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    Spacer(Modifier.height(10.dp))
    Text(
        "Your phone and TV need to be on the same Wi-Fi. Keep this screen open while casting: the video streams from your phone.",
        color = Palette.TextFaint,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** Remote control shown while a TV is playing. */
@OptIn(UnstableApi::class)
@Composable
private fun CastingOverlay(c: PlayerController, state: CastManager.State, onBack: () -> Unit, onStopped: (Long) -> Unit) {
    val position by CastManager.positionMs.collectAsState()
    val duration by CastManager.durationMs.collectAsState()
    val playing by CastManager.playing.collectAsState()
    val device = when (state) {
        is CastManager.State.Casting -> state.device
        is CastManager.State.Connecting -> state.device
        else -> null
    }
    val connecting = state is CastManager.State.Connecting
    val t = rememberInfiniteTransition(label = "cast")
    val pulse by t.animateFloat(0.85f, 1.1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "p")

    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    CompositionLocalProvider(LocalOverVideo provides false) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Ink)
            .pointerInput(Unit) {
                // Any touch counts as activity (without stopping the touch reaching the buttons).
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        lastTouch = System.currentTimeMillis()
                    }
                }
            }
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        NetImage(c.media?.backdropUrl ?: c.media?.posterUrl, Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.Ink.copy(alpha = 0.55f), Palette.Ink.copy(alpha = 0.95f)))))
        // Laid out top / middle / bottom so it fits a phone held sideways.
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Spacer(Modifier.width(14.dp))
                Icon(
                    if (device?.type == CastManager.Type.AIRPLAY) Icons.Rounded.Airplay else Icons.Rounded.CastConnected,
                    null,
                    tint = Palette.Coral,
                    modifier = Modifier.size(28.dp).graphicsLayer { scaleX = pulse; scaleY = pulse },
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            connecting && (state as? CastManager.State.Connecting)?.converting == true -> "Preparing video for ${device?.name.orEmpty()}…"
                            connecting -> "Connecting to ${device?.name.orEmpty()}…"
                            else -> "Playing on ${device?.name.orEmpty()}"
                        },
                        color = Palette.Text,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val step by CastManager.status.collectAsState()
                    val line = if (connecting) step else listOfNotNull(c.title, c.subtitle).joinToString("  ·  ")
                    line?.let {
                        Text(
                            it,
                            color = if (connecting) Palette.Amber else Palette.TextDim,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally),
            ) {
                SpinButton(Icons.Rounded.Replay10, "Back 10 seconds", -1f) { CastManager.seekBy(-Settings.current.skipSeconds * 1000L) }
                PlayPauseButton(playing, buffering = connecting, ended = false) { CastManager.togglePlay() }
                SpinButton(Icons.Rounded.Forward10, "Forward 10 seconds", 1f) { CastManager.seekBy(Settings.current.skipSeconds * 1000L) }
            }

            Column(Modifier.fillMaxWidth()) {
                Row {
                    Text(formatDuration(position), color = Palette.Text, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) formatDuration(duration) else "--:--", color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
                }
                TorrentSeekBar(position, duration, 0L, c.pieces, onScrub = { }, onSeek = { CastManager.seekTo(it) })
                Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Box(Modifier.align(Alignment.Center)) { StatsPill(c.stats) }
                    Row(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .clip(CircleShape)
                            .background(Palette.glass(0.08f))
                            .bouncyClickable { onStopped(CastManager.stop()) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Close, null, tint = Palette.Text, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop casting", color = Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
        // The TV reached the end credits: mark watched and offer the next episode on the TV.
        LaunchedEffect(position) { c.checkCredits(position) }
        val castContext = androidx.compose.ui.platform.LocalContext.current
        if (c.creditsReached && Settings.current.upNextAtCredits && Settings.current.autoPlayNext && c.next != null && !connecting) {
            UpNext(c, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp)) { c.castNext(castContext) }
        }
        CastDimLayer(c, position, duration, device?.name, lastTouch) { lastTouch = System.currentTimeMillis() }
    }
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
private fun Modifier.introFade(start: Float): Modifier = this.graphicsLayer {
    val a = PlayerIntro.stage(start, (start + 0.35f).coerceAtMost(1f))
    alpha = a
    translationY = (1f - a) * 12.dp.toPx()
}

/**
 * While casting the phone is just a remote: after [CastDim] idle seconds it fades to a black,
 * battery-friendly screen (dark pixels, low brightness, slowly drifting text so nothing burns in).
 * Any tap wakes it.
 */
@Composable
private fun CastDimLayer(c: PlayerController, position: Long, duration: Long, deviceName: String?, lastTouch: Long, onWake: () -> Unit) {
    val after = Settings.current.castDimSeconds
    var dimmed by remember { mutableStateOf(false) }
    LaunchedEffect(lastTouch, after) {
        dimmed = false
        if (after > 0) { delay(after * 1000L); dimmed = true }
    }
    DimBrightness(dimmed)
    AnimatedVisibility(dimmed, enter = fadeIn(tween(1200)), exit = fadeOut(tween(250))) {
        var drift by remember { mutableStateOf(Offset.Zero) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(20_000)
                drift = Offset((-40..40).random().toFloat(), (-60..60).random().toFloat())
            }
        }
        val dx by animateFloatAsState(drift.x, tween(4000), label = "dx")
        val dy by animateFloatAsState(drift.y, tween(4000), label = "dy")
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) { detectTapGestures { onWake() } },
            contentAlignment = Alignment.Center,
        ) {
            val dim = Color(0xFF6A6A72)
            Column(
                Modifier.offset(dx.dp, dy.dp).widthIn(max = 420.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.CastConnected, null, tint = dim, modifier = Modifier.size(26.dp))
                Text(c.title, color = dim, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                c.subtitle?.let { Text(it, color = dim.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                Box(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape).background(Color(0xFF1C1C22))) {
                    val f = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                    Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(Palette.Coral.copy(alpha = 0.45f)))
                }
                Text(
                    "${formatDuration(position)} / ${if (duration > 0) formatDuration(duration) else "--:--"}" + (deviceName?.let { "  ·  $it" } ?: ""),
                    color = dim.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium,
                )
                rememberBattery()?.let { b ->
                    // Low battery stands out (in amber) unless it's charging.
                    val low = !b.charging && b.percent <= 15
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when {
                                b.charging -> Icons.Rounded.BatteryChargingFull
                                low -> Icons.Rounded.BatteryAlert
                                else -> Icons.Rounded.BatteryStd
                            },
                            null, tint = if (low) Palette.Amber.copy(alpha = 0.7f) else dim, modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            buildString {
                                append("${b.percent}%")
                                if (b.charging) {
                                    append(if (b.percent >= 100) " · Charged" else " · Charging")
                                    b.source?.let { append(" ($it)") }
                                    b.fullInMs?.let { ms -> val m = ms / 60_000; append(" · full in ${if (m >= 60) "${m / 60}h ${m % 60}m" else "${m.coerceAtLeast(1)}m"}") }
                                } else if (low) append(" · Low battery")
                            },
                            color = if (low) Palette.Amber.copy(alpha = 0.7f) else dim, style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                Text("Tap to wake", color = dim.copy(alpha = 0.45f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Turns the screen's backlight right down while [dim] (the blackout screen while casting). */
@Composable
private fun DimBrightness(dim: Boolean) {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity ?: return
    androidx.compose.runtime.DisposableEffect(dim) {
        val window = activity.window
        val before = window.attributes.screenBrightness
        if (dim) window.attributes = window.attributes.apply { screenBrightness = 0.01f }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = before } }
    }
}

/** Battery level and charging state, for the blackout screen while casting. */
private data class BatteryInfo(val percent: Int, val charging: Boolean, val source: String?, val fullInMs: Long?)

/** The phone's battery, updated as it changes (null until the first reading). */
@Composable
private fun rememberBattery(): BatteryInfo? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var info by remember { mutableStateOf<BatteryInfo?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val manager = context.getSystemService(android.os.BatteryManager::class.java)
        fun read(i: android.content.Intent?) {
            i ?: return
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level < 0) return
            val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL
            val source = when (i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)) {
                android.os.BatteryManager.BATTERY_PLUGGED_AC -> "charger"
                android.os.BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                else -> null
            }
            val full = if (charging && android.os.Build.VERSION.SDK_INT >= 28) runCatching { manager?.computeChargeTimeRemaining() }.getOrNull()?.takeIf { it > 0 } else null
            info = BatteryInfo(level * 100 / scale, charging, source, full)
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) = read(i)
        }
        // ACTION_BATTERY_CHANGED is sticky: registering returns the current state straight away.
        read(context.registerReceiver(receiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return info
}

/** False where player widgets sit on a themed surface (the casting screen) instead of on video. */
private val LocalOverVideo = androidx.compose.runtime.compositionLocalOf { true }

/** Foreground for player widgets: white over video, the theme's text colour elsewhere. */
@Composable
private fun videoFg(): Color = if (LocalOverVideo.current) Color.White else Palette.Text

@Composable
private fun videoChip(): Color = if (LocalOverVideo.current) Color.Black.copy(alpha = 0.45f) else Palette.Night

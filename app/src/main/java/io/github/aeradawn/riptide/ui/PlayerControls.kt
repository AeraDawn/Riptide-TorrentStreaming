package io.github.aeradawn.riptide.ui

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import io.github.aeradawn.riptide.PlayerController
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TorrentStream
import io.github.aeradawn.riptide.formatBytes
import io.github.aeradawn.riptide.formatDuration
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

// The player's on-screen controls: bars, seek bar, buttons, meters, up-next card and side panels.

@OptIn(UnstableApi::class)
@Composable
internal fun TopBar(c: PlayerController, onBack: () -> Unit, onCast: () -> Unit, onLock: () -> Unit, topStats: Boolean = false) {
    val look = Settings.current.player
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
        Column(Modifier.weight(1f), horizontalAlignment = if (look.titleCentered) Alignment.CenterHorizontally else Alignment.Start) {
            if (look.showTitle) {
                Text(c.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                c.subtitle?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (topStats) { StatsPill(c.stats, c.light); Spacer(Modifier.width(10.dp)) }
        CircleIconButton(Icons.Rounded.Cast, "Cast to TV", onClick = onCast)
        Spacer(Modifier.width(10.dp))
        CircleIconButton(Icons.Rounded.Lock, "Lock controls", onClick = onLock)
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun BottomBar(
    c: PlayerController,
    position: Long,
    duration: Long,
    buffered: Long,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: () -> Unit,
    onPicture: () -> Unit,
    onSettings: () -> Unit,
    onTracks: () -> Unit,
    onResize: () -> Unit,
    onNext: () -> Unit,
    /** Play button in the bar (when the look has no big middle buttons). */
    inlinePlay: @Composable () -> Unit = {},
) {
    val look = Settings.current.player
    val panel = look.bottomPanel
    Column(
        Modifier
            .fillMaxWidth()
            .safeDrawingPadding()
            .padding(horizontal = if (panel == "BAR") 0.dp else 20.dp, vertical = if (panel == "BAR") 0.dp else 6.dp)
            .then(
                when (panel) {
                    "GLASS" -> Modifier.clip(RoundedCornerShape(r(22))).background(Color.White.copy(alpha = 0.12f)).border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(r(22)))
                    "BAR" -> Modifier.background(Color(0xF00B1020))
                    else -> Modifier
                }
            )
            .padding(horizontal = if (panel == "NONE") 0.dp else 16.dp, vertical = if (panel == "NONE") 0.dp else 8.dp),
    ) {
        val left = formatDuration(position)
        val right = if (duration <= 0) "--:--" else if (look.timeRight == "TOTAL") formatDuration(duration) else "-" + formatDuration(duration - position)
        if (look.timeLayout == "ABOVE") {
            Row(Modifier.introFade(0.45f), verticalAlignment = Alignment.CenterVertically) {
                Text(left, color = Color.White, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                Text(right, color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
            }
            TorrentSeekBar(position, duration, buffered, c.pieces, onScrub, onSeek, thicknessScale = look.seekThickness)
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Play (and skip) beside the seek bar when the times are beside it, as in the preview.
            // Their own row with the same slots and gap as the buttons below, so the two rows line up.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ButtonSlotGap)) { inlinePlay() }
            Text(left, color = Color.White, style = MaterialTheme.typography.labelLarge)
            Box(Modifier.weight(1f)) { TorrentSeekBar(position, duration, buffered, c.pieces, onScrub, onSeek, thicknessScale = look.seekThickness) }
            Text(right, color = Palette.TextDim, style = MaterialTheme.typography.labelLarge)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (look.timeLayout == "ABOVE") inlinePlay()
            if (look.buttonStyle == "ICONS") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ButtonSlotGap)) {
                    ButtonSlot { CircleIconButton(Icons.Rounded.Subtitles, "Audio & subtitles", onClick = onTracks) }
                    ButtonSlot { CircleIconButton(Icons.Rounded.AspectRatio, c.resizeLabel, onClick = onResize) }
                    ButtonSlot { PlayerMenu(c, onSpeed, onPicture, onSettings) }
                }
                if (c.speed != 1f) Text("${c.speed}×", color = Color.White, style = MaterialTheme.typography.labelLarge)
            } else {
                PillButton("Audio & subtitles", Icons.Rounded.Subtitles, onClick = onTracks)
                PillButton(c.resizeLabel, Icons.Rounded.AspectRatio, onClick = onResize)
                PlayerMenu(c, onSpeed, onPicture, onSettings)
                if (c.speed != 1f) Text("${c.speed}×", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(1f))
            c.next?.let { n ->
                if (look.buttonStyle == "ICONS") CircleIconButton(Icons.Rounded.SkipNext, "Next · ${io.github.aeradawn.riptide.EpisodeGuide.label(n, c.media)}", onClick = onNext)
                else PillButton("Next · ${io.github.aeradawn.riptide.EpisodeGuide.label(n, c.media)}", Icons.Rounded.SkipNext, highlight = true, onClick = onNext)
            }
        }
    }
}

/** Seek bar showing played (gradient), buffered (white) and downloaded torrent pieces (blue). */
@Composable
internal fun TorrentSeekBar(
    position: Long,
    duration: Long,
    buffered: Long,
    pieces: BooleanArray,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    /** The player's opening animation; off on the casting screen, which has none. */
    intro: Boolean = true,
    /** Bar thickness, from the player look. */
    thicknessScale: Float = 1f,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val thickness by animateDpAsState(if (dragging) 8.dp * thicknessScale else 4.dp * thicknessScale, spring(dampingRatio = 0.6f), label = "t")
    val thumb by animateDpAsState(if (dragging) 11.dp * thicknessScale.coerceAtLeast(1f) else 7.dp * thicknessScale.coerceAtLeast(1f), spring(dampingRatio = 0.5f), label = "th")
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
                val p = if (intro) PlayerIntro.stage(0.05f, 0.6f) else 1f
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

/**
 * The player's "More" menu: playback speed, and what's shown over the video (the file details
 * readout, download speed and peers), and keeping the current video settings for the show (P13).
 * Changes are saved like the same switches in Settings.
 */
@Composable
internal fun PlayerMenu(c: PlayerController, onSpeed: () -> Unit, onPicture: () -> Unit, onSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val s by io.github.aeradawn.riptide.Settings.flow.collectAsState()
    androidx.compose.foundation.layout.Box {
        CircleIconButton(Icons.Rounded.MoreVert, "More", onClick = { open = true })
        androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Palette.Dusk) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Playback speed · " + if (c.speed == 1f) "Normal" else "${c.speed}×") },
                leadingIcon = { Icon(Icons.Rounded.Speed, null) },
                onClick = { open = false; onSpeed() },
            )
            // R1: size, colour looks and LUTs.
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Picture · " + io.github.aeradawn.riptide.PictureLooks.label(c.look) + (if (c.effect != io.github.aeradawn.riptide.PictureEffects.OFF) " + " + io.github.aeradawn.riptide.PictureEffects.label(c.effect) else "")) },
                leadingIcon = { Icon(androidx.compose.material.icons.Icons.Rounded.Palette, null) },
                onClick = { open = false; onPicture() },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Player settings") },
                leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                onClick = { open = false; onSettings() },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("File details") },
                leadingIcon = { Icon(Icons.Rounded.Info, null) },
                trailingIcon = { if (s.player.fileInfo) Icon(Icons.Rounded.Check, null, tint = Palette.Mint) },
                onClick = { io.github.aeradawn.riptide.Settings.update { it.copy(playerLook = it.player.copy(fileInfo = !it.player.fileInfo).toJson()) } },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Download speed & peers") },
                leadingIcon = { Icon(Icons.Rounded.Groups, null) },
                trailingIcon = { if (s.showPlayerStats) Icon(Icons.Rounded.Check, null, tint = Palette.Mint) },
                onClick = { io.github.aeradawn.riptide.Settings.update { it.copy(showPlayerStats = !it.showPlayerStats) } },
            )
            // P13: this speed, picture, audio and subtitles for every episode of the show.
            if (c.media != null) androidx.compose.material3.DropdownMenuItem(
                text = { Text(if (c.showPrefs.isEmpty) "Keep these for this show" else "Update this show's settings") },
                leadingIcon = { Icon(androidx.compose.material.icons.Icons.Rounded.Tune, null) },
                trailingIcon = { if (!c.showPrefs.isEmpty) Icon(Icons.Rounded.Check, null, tint = Palette.Mint) },
                onClick = { open = false; c.keepForShow() },
            )
        }
    }
}

@Composable
internal fun PillButton(label: String, icon: ImageVector, highlight: Boolean = false, onClick: () -> Unit) {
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
internal fun PlayPauseButton(playing: Boolean, buffering: Boolean, ended: Boolean, onClick: () -> Unit) {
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
internal fun LoadingRing(modifier: Modifier = Modifier) {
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
internal fun SpinButton(icon: ImageVector, description: String, direction: Float, onClick: () -> Unit) {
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

/**
 * Download speed and peer count, centred under the play button. The light shows how the download
 * is keeping up ([StreamLight]): red no peers, yellow/orange too slow, green fine, blue whole file.
 */
@Composable
internal fun StatsPill(stats: TorrentStream.Stats?, light: io.github.aeradawn.riptide.StreamLight.State) {
    val t = rememberInfiniteTransition(label = "pulse")
    // A soft, slow blink.
    val pulse by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "p")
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
                .graphicsLayer { alpha = if (light.blink) pulse else 1f }
                .clip(CircleShape)
                .background(Color(light.color))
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
internal fun SeekBubble(fx: SeekFx, modifier: Modifier = Modifier) {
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
internal fun LevelMeter(isVolume: Boolean, value: Float, modifier: Modifier = Modifier) {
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
internal fun UpNext(
    c: PlayerController,
    modifier: Modifier = Modifier,
    /** Set when someone else runs the countdown (casting): when it ends, by the wall clock. */
    deadlineMs: Long? = null,
    onCancel: (() -> Unit)? = null,
    onPlay: () -> Unit,
) {
    val n = c.next ?: return
    var cancelled by remember(n) { mutableStateOf(false) }
    val seconds = Settings.current.upNextSeconds
    val countdown = remember(n) { Animatable(0f) }
    LaunchedEffect(n, deadlineMs) {
        if (deadlineMs == null) {
            countdown.animateTo(1f, tween(seconds * 1000, easing = LinearEasing))
            if (!cancelled) onPlay()
        } else {
            // Follow the external countdown; it plays the next episode itself.
            while (true) {
                val left = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
                countdown.snapTo(1f - left / (seconds * 1000f).coerceAtLeast(1f))
                if (left == 0L) break
                kotlinx.coroutines.delay(100)
            }
        }
    }
    // Paused during the credits countdown: the countdown stops and goes away (owner 12-17). Not at
    // the very end (the player stops by itself there), and not while buffering (still playing).
    LaunchedEffect(n, c.playWhenReady) {
        if (deadlineMs == null && !c.playWhenReady && c.playbackState != androidx.media3.common.Player.STATE_ENDED) cancelled = true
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
            listOfNotNull(io.github.aeradawn.riptide.EpisodeGuide.label(n, c.media), n.episodeTitle).joinToString(" · "),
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
            CircleIconButton(Icons.Rounded.Close, "Cancel") { cancelled = true; onCancel?.invoke() }
        }
    }
}

/**
 * P56 (owner 12-17): TheIntroDB had no usable credits time for this video. Shown 50 s before the
 * end in Up Next's place; tapping it explains how to submit the time on TheIntroDB's site.
 */
@Composable
internal fun CreditsMissing(c: PlayerController, modifier: Modifier = Modifier) {
    var closed by remember(c.video) { mutableStateOf(false) }
    var explain by remember(c.video) { mutableStateOf(false) }
    if (closed) return
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Row(
        modifier
            .width(320.dp)
            .clip(RoundedCornerShape(r(22)))
            .background(Palette.Night.copy(alpha = 0.95f))
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(22)))
            .bouncyClickable { explain = true }
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Couldn't find where the credits start", style = MaterialTheme.typography.titleSmall, color = Palette.Text)
            Text("Tap to help fix it", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        CircleIconButton(Icons.Rounded.Close, "Close") { closed = true }
    }
    if (explain) {
        val label = listOfNotNull(
            c.media?.title,
            c.video?.let { v -> v.episode?.let { "S${v.season ?: 1} · E$it" } },
            c.video?.episodeTitle,
        ).joinToString(" · ")
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { explain = false },
            containerColor = Palette.Night,
            title = { Text("Credits time missing") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Riptide finds the start of the credits on TheIntroDB, a free database that viewers fill in. " +
                            "It has no time that fits this video${if (label.isNotEmpty()) " ($label)" else ""}, so the next " +
                            "episode won't count down until the very end.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "You can add it: note where the credits start, open TheIntroDB, sign in, find this " +
                            "${if (c.video?.episode != null) "episode" else "film"} and submit the credits time. " +
                            "Riptide uses it once it's approved.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Open TheIntroDB",
                        color = Palette.Coral,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.then(Modifier.bouncyClickable { runCatching { uri.openUri(io.github.aeradawn.riptide.Credits.pageUrl(c.media, c.video)) } }),
                    )
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { explain = false }) { Text("OK", color = Palette.Coral) } },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun SidePanelView(c: PlayerController, panel: SidePanel, onClose: () -> Unit) {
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
                    SidePanel.PICTURE -> "Picture"
                    SidePanel.SETTINGS -> "Player settings"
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
            SidePanel.PICTURE -> PicturePanel(c)
            SidePanel.SETTINGS -> PlayerSettingsPanel(c)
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
internal fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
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

/** False where player widgets sit on a themed surface (the casting screen) instead of on video. */
internal val LocalOverVideo = androidx.compose.runtime.compositionLocalOf { true }

/** Foreground for player widgets: white over video, the theme's text colour elsewhere. */
@Composable
internal fun videoFg(): Color = if (LocalOverVideo.current) Color.White else Palette.Text

@Composable
internal fun videoChip(): Color = if (LocalOverVideo.current) Color.Black.copy(alpha = 0.45f) else Palette.Night

/** R1: picture size, colour looks (presets and imported .cube LUTs), shader effects. */
@OptIn(UnstableApi::class)
@Composable
private fun PicturePanel(c: PlayerController) {
    @Suppress("UNUSED_VARIABLE") val version = c.tracksVersion // HDR note follows the video
    val looks = io.github.aeradawn.riptide.PictureLooks
    var luts by remember { mutableStateOf(io.github.aeradawn.riptide.LutStore.names()) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) c.importLut(uri) }
    var shaders by remember { mutableStateOf(io.github.aeradawn.riptide.ShaderStore.names()) }
    val pickShader = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) c.importShader(uri) }
    // A finished import (or removal) shows up as a note: refresh the lists then.
    androidx.compose.runtime.LaunchedEffect(c.lookNote) {
        luts = io.github.aeradawn.riptide.LutStore.names()
        shaders = io.github.aeradawn.riptide.ShaderStore.names()
    }
    SectionCaption("Size", Modifier.padding(vertical = 6.dp))
    listOf("FIT" to "Fit", "ZOOM" to "Zoom to fill", "STRETCH" to "Stretch").forEach { (k, l) ->
        OptionRow(l, c.resizeName == k) { c.resizeTo(k) }
    }
    Spacer(Modifier.height(10.dp))
    SectionCaption("Colour", Modifier.padding(vertical = 6.dp))
    looks.PRESETS.forEach { p -> OptionRow(p.label, c.look == p.id) { c.chooseLook(p.id) } }
    if (luts.isNotEmpty()) {
        SectionCaption("Your LUTs", Modifier.padding(vertical = 6.dp))
        luts.forEach { n -> OptionRow(n, c.look == looks.lutId(n)) { c.chooseLook(looks.lutId(n)) } }
    }
    ActionRow(Icons.Rounded.FolderOpen, "Import a LUT (.cube)…") {
        runCatching { pick.launch(arrayOf("*/*")) }
    }
    looks.lutName(c.look)?.let { n -> ActionRow(androidx.compose.material.icons.Icons.Rounded.Delete, "Remove $n") { c.removeLut(n) } }
    Spacer(Modifier.height(10.dp))
    SectionCaption("Effect", Modifier.padding(vertical = 6.dp))
    val effects = io.github.aeradawn.riptide.PictureEffects
    effects.ALL.forEach { e -> OptionRow(e.label, c.effect == e.id) { c.chooseEffect(e.id) } }
    if (shaders.isNotEmpty()) {
        SectionCaption("Your shaders", Modifier.padding(vertical = 6.dp))
        shaders.forEach { n -> OptionRow(n, c.effect == effects.shaderId(n)) { c.chooseEffect(effects.shaderId(n)) } }
    }
    ActionRow(Icons.Rounded.FolderOpen, "Import a shader (.glsl, mpv or libretro)…") {
        runCatching { pickShader.launch(arrayOf("*/*")) }
    }
    effects.shaderName(c.effect)?.let { n -> ActionRow(androidx.compose.material.icons.Icons.Rounded.Delete, "Remove $n") { c.removeShader(n) } }
    val fx = effects.get(c.effect)
    val notes = listOfNotNull(
        c.lookNote,
        "This video is HDR: colour looks and effects only change regular (SDR) video.".takeIf { c.isHdr && (c.look != looks.OFF || c.effect != effects.OFF) },
        fx?.note,
        io.github.aeradawn.riptide.VideoFx.problem.takeIf { c.effect != effects.OFF },
        fx?.credit?.let { "Shader: $it." },
        "This effect is heavy; an older phone may drop frames.".takeIf { fx?.heavy == true },
        "Looks use the phone's graphics chip; on 4K video an older phone may drop frames. More → Keep these for this show saves the look for the show.",
    )
    notes.forEach { Text(it, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) }
}

/**
 * Settings → Player and Subtitles from inside the player: playback, subtitle look and gestures.
 * Saved like the same switches in Settings, and applied to the video playing now.
 */
@OptIn(UnstableApi::class)
@Composable
private fun PlayerSettingsPanel(c: PlayerController) {
    val s by io.github.aeradawn.riptide.Settings.flow.collectAsState()
    fun set(change: (io.github.aeradawn.riptide.AppSettings) -> io.github.aeradawn.riptide.AppSettings) = io.github.aeradawn.riptide.Settings.update(change)
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionCaption("Playback", Modifier.padding(vertical = 6.dp))
        Toggle("Resume where you left off", "Otherwise videos always start from the beginning.", s.resumeMode != "NEVER") { on -> set { it.copy(resumeMode = if (on) "ALWAYS" else "NEVER") } }
        Toggle("Play next episode automatically", null, s.autoPlayNext) { on -> set { it.copy(autoPlayNext = on) } }
        if (s.autoPlayNext) {
            Toggle("Up next when the credits start", null, s.upNextAtCredits) { on -> set { it.copy(upNextAtCredits = on) } }
            Steps("Countdown before next episode", listOf(3, 5, 8, 10, 15), s.upNextSeconds, { "${it}s" }) { v -> set { it.copy(upNextSeconds = v) } }
        }
        Label("Skip intro")
        Choice(INTRO_CHOICES, s.skipIntro) { v -> set { it.copy(skipIntro = v) }; c.changeIntroMode(v) }
        if (c.showPrefs.skipIntro != null || c.media?.anime == true) Hint("This show uses its own skip intro setting (its page's Video settings${if (c.media?.anime == true) " or Settings → Anime" else ""}).")

        SectionCaption("Subtitle look", Modifier.padding(top = 12.dp, bottom = 6.dp))
        Steps("Text size", listOf(0.75f, 0.9f, 1f, 1.2f, 1.4f, 1.7f), s.subtitleScale, { "${(it * 100).toInt()}%" }) { v -> set { it.copy(subtitleScale = v) } }
        Label("Text colour")
        ColorPicker(s.subtitleColor) { v -> set { it.copy(subtitleColor = v) } }
        Toggle("Bold text", null, s.subtitleBold) { on -> set { it.copy(subtitleBold = on) } }
        SubtitleFontSetting(s.subtitleFont) { v -> set { it.copy(subtitleFont = v) } }
        Label("Edge")
        Choice(listOf("OUTLINE" to "Outline", "SHADOW" to "Shadow", "RAISED" to "Raised", "DEPRESSED" to "Depressed", "NONE" to "None"), s.subtitleEdge) { v -> set { it.copy(subtitleEdge = v) } }
        if (s.subtitleEdge != "NONE") Steps("Edge thickness", listOf(0.5f, 1f, 1.5f, 2f, 3f), s.subtitleEdgeWidth, { when (it) { 0.5f -> "Thin"; 1f -> "Normal"; 1.5f -> "Thick"; 2f -> "Heavy"; else -> "Extra heavy" } }) { v -> set { it.copy(subtitleEdgeWidth = v) } }
        Toggle("Box behind text", "Easier to read over bright scenes.", s.subtitleBackground) { on -> set { it.copy(subtitleBackground = on) } }
        if (s.subtitleBackground) Steps("Box opacity", listOf(0.25f, 0.4f, 0.5f, 0.63f, 0.75f, 0.9f, 1f), s.subtitleBackgroundOpacity, { "${(it * 100).toInt()}%" }) { v -> set { it.copy(subtitleBackgroundOpacity = v) } }
        Hint("Styled (ASS) subtitles keep their own look.")

        SectionCaption("Gestures", Modifier.padding(top = 12.dp, bottom = 6.dp))
        Toggle("Double-tap to skip", "Double-tap the left or right side of the video.", s.doubleTapSeek) { on -> set { it.copy(doubleTapSeek = on) } }
        Label("Skip length")
        Choice(listOf("5" to "5 s", "10" to "10 s", "30" to "30 s"), s.skipSeconds.toString()) { v -> set { it.copy(skipSeconds = v.toInt()) } }
        Toggle("Swipe for brightness", "Swipe up and down on the left side.", s.gestureBrightness) { on -> set { it.copy(gestureBrightness = on) } }
        Toggle("Swipe for volume", "Swipe up and down on the right side.", s.gestureVolume) { on -> set { it.copy(gestureVolume = on) } }
        Steps("Hide controls after", listOf(2, 3, 4, 6, 8, 12), s.controlsTimeoutSec, { "${it}s" }) { v -> set { it.copy(controlsTimeoutSec = v) } }
        Label("Screen rotation")
        Choice(listOf("LANDSCAPE" to "Landscape", "AUTO" to "Auto-rotate", "DEVICE" to "Follow phone"), s.orientation) { v ->
            set { it.copy(orientation = v) }
            activity?.requestedOrientation = io.github.aeradawn.riptide.playerOrientation(v)
        }
    }
}

package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import io.github.aeradawn.riptide.PlayerController
import io.github.aeradawn.riptide.cast.CastManager
import androidx.compose.ui.platform.LocalContext
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.formatDuration
import kotlinx.coroutines.delay

// Casting from the player: device picker, the casting screen and its battery-saving blackout.

/** Device list: Chromecasts and AirPlay receivers found on the Wi-Fi. */
@OptIn(UnstableApi::class)
@Composable
internal fun CastPicker(c: PlayerController, onClose: () -> Unit) {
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
internal fun CastingOverlay(c: PlayerController, state: CastManager.State, onBack: () -> Unit, onStopped: (Long) -> Unit) {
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
                TorrentSeekBar(position, duration, 0L, c.pieces, onScrub = { }, onSeek = { CastManager.seekTo(it) }, intro = false)
                Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Box(Modifier.align(Alignment.Center)) { StatsPill(c.stats, c.light) }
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
        // Paused on the TV during the credits countdown: the countdown stops and goes away (owner
        // 12-17). Not when the video just ended (the TV stops by itself there).
        LaunchedEffect(playing) {
            if (!playing && c.castUpNextAt != null && (duration <= 0 || position < duration - 2_000)) c.cancelCastUpNext()
        }
        // The countdown itself runs in the controller (the phone's screen is often off while casting).
        c.castUpNextAt?.let { at ->
            if (!connecting) UpNext(
                c, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp),
                deadlineMs = at, onCancel = { c.cancelCastUpNext() },
            ) { c.castNext(castContext) }
        }
        CastDimLayer(c, position, duration, device?.name, lastTouch) { lastTouch = System.currentTimeMillis() }
    }
    }
}

/**
 * While casting the phone is just a remote: after [CastDim] idle seconds it fades to a black,
 * battery-friendly screen (dark pixels, low brightness, slowly drifting text so nothing burns in).
 * Any tap wakes it.
 */
@Composable
internal fun CastDimLayer(c: PlayerController, position: Long, duration: Long, deviceName: String?, lastTouch: Long, onWake: () -> Unit) {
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
internal fun DimBrightness(dim: Boolean) {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity ?: return
    androidx.compose.runtime.DisposableEffect(dim) {
        val window = activity.window
        val before = window.attributes.screenBrightness
        if (dim) window.attributes = window.attributes.apply { screenBrightness = 0.01f }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = before } }
    }
}

/** Battery level and charging state, for the blackout screen while casting. */
internal data class BatteryInfo(val percent: Int, val charging: Boolean, val source: String?, val fullInMs: Long?)

/** The phone's battery, updated as it changes (null until the first reading). */
@Composable
internal fun rememberBattery(): BatteryInfo? {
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

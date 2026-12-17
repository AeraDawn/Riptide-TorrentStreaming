package io.github.aeradawn.riptide.cast

import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Chromecast + AirPlay discovery and remote playback, behind one simple interface. */
object CastManager {

    enum class Type { CHROMECAST, AIRPLAY }

    data class Device(val id: String, val name: String, val type: Type, val detail: String?)

    sealed interface State {
        data object Idle : State
        data class Connecting(val device: Device, val converting: Boolean = false) : State
        data class Casting(val device: Device, val converting: Boolean = false) : State
        data class Failed(val message: String) : State
    }

    /** What to play once a connection is up. */
    data class Media(
        val url: String,
        val mime: String,
        val title: String,
        val subtitle: String?,
        val imageUrl: String?,
        val startMs: Long,
        val durationMs: Long,
        /** Needed to convert on the fly for TVs that can't play the original file. */
        val stream: io.github.aeradawn.riptide.TorrentStream? = null,
        val fileName: String = "",
        /** The subtitle track showing on the phone, burned into the TV picture; null = off. */
        val subtitles: SubtitlePick? = null,
    )

    /** Identifies a subtitle track so the converter can pick the same one. */
    data class SubtitlePick(val id: String?, val language: String?, val label: String?, val ordinal: Int, val forced: Boolean = false, val file: String? = null)

    // ---------- On-the-fly conversion (live HLS) ----------

    private var transcoder: io.github.aeradawn.riptide.transcode.HlsTranscoder? = null
    /** Where the converted stream starts in the video; TV positions are relative to it. */
    private var offsetMs = 0L
    private var converting = false
    private var appContext: Context? = null
    private var lastDevice: Device? = null
    /** The TV being cast to (for sending it the next episode). */
    val currentDevice: Device? get() = (_state.value as? State.Casting)?.device ?: lastDevice
    private var lastMedia: Media? = null

    /** Whether this file has to be converted for this kind of TV. */
    fun needsConversion(type: Type, fileName: String, subtitles: Boolean = false): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (io.github.aeradawn.riptide.Settings.current.castConvert) {
            "ALWAYS" -> true
            "NEVER" -> false
            // TVs can't show a file's built-in subtitles, so they're drawn into the picture.
            else -> if (subtitles) true else if (type == Type.AIRPLAY) ext !in setOf("mp4", "m4v", "mov") else ext !in setOf("mp4", "m4v", "webm", "mov")
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun startConverted(device: Device, media: Media, fromMs: Long) {
        val ctx = appContext ?: return
        val stream = media.stream ?: run { _state.value = State.Failed("Nothing to convert."); return }
        stopTranscoder()
        // Self-test 2026-12-09: the earlier direct cast's 60 s timer was still running (it only checked
        // "still connecting?"), and failed this conversion 3 s in with "didn't respond". New attempt, new timer.
        newAttempt()
        converting = true
        offsetMs = fromMs
        positionMs.value = fromMs
        durationMs.value = media.durationMs
        _state.value = State.Connecting(device, converting = true)
        val id = java.util.UUID.randomUUID().toString().take(8)
        val dir = java.io.File(ctx.cacheDir, "hls/$id")
        val height = if (io.github.aeradawn.riptide.Settings.current.castQuality == "720") 720 else 1080
        val t = io.github.aeradawn.riptide.transcode.HlsTranscoder(ctx, stream, fromMs, dir, height, media.subtitles)
        t.onStatus = { status.value = it }
        transcoder = t
        holdAwake(true)
        lastProduced = -1L; lastProgressAt = System.currentTimeMillis(); lastReportAt = 0L
        step("Converting for ${device.name} (${height}p) from ${fromMs / 1000}s")
        t.start()
        main.launch {
            try {
                kotlinx.coroutines.withTimeout(90_000) { t.ready.await() }
            } catch (e: Exception) {
                if (transcoder === t) {
                    stopTranscoder()
                    _state.value = State.Failed(
                        e.message?.takeIf { it != "Stopped" && !it.startsWith("Timed out") }
                            ?: "The phone couldn't prepare the video for the TV in time. The torrent may be too slow; try again in a moment."
                    )
                }
                return@launch
            }
            if (transcoder !== t) return@launch
            step("Converted stream ready; sending it to ${device.name}…")
            val url = StreamServer.serveHls(ctx, id, dir) ?: run {
                _state.value = State.Failed("Connect your phone to the same Wi-Fi as the TV to cast.")
                return@launch
            }
            val hls = media.copy(url = url, mime = "application/x-mpegurl", startMs = 0, durationMs = 0)
            when (device.type) {
                Type.AIRPLAY -> playOnAirPlay(device, hls, converted = true)
                Type.CHROMECAST -> {
                    pending = hls
                    armWatchdog(60_000, "${device.name} didn't respond. Check the TV is on and on the same network, then try again.")
                    connectChromecast(device, allowReuse = true)
                }
            }
        }
    }

    // While converting, keep the CPU and Wi-Fi awake: with the phone locked or the screen off,
    // Android would otherwise slow the converter down until the TV runs out of video.
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    @Suppress("DEPRECATION")
    private fun holdAwake(on: Boolean) {
        val ctx = appContext ?: return
        if (on) {
            if (wakeLock?.isHeld != true) wakeLock = (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "Riptide:cast").apply { setReferenceCounted(false); acquire(6 * 60 * 60_000L) }
            if (wifiLock?.isHeld != true) wifiLock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                .createWifiLock(
                    if (android.os.Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "Riptide:cast",
                ).apply { setReferenceCounted(false); acquire() }
        } else {
            runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
            runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
            wakeLock = null; wifiLock = null
        }
    }

    private fun stopTranscoder() {
        holdAwake(false)
        transcoder?.let { t ->
            t.stop()
            val dir = t.dir
            main.launch(Dispatchers.IO) { delay(2000); dir.deleteRecursively() }
        }
        transcoder = null
        StreamServer.stopHls()
    }

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices = _devices.asStateFlow()
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    val positionMs = MutableStateFlow(0L)
    val durationMs = MutableStateFlow(0L)
    val playing = MutableStateFlow(false)

    /** What's happening right now while connecting/preparing (shown on the casting screen). */
    val status = MutableStateFlow<String?>(null)
    private fun step(msg: String) {
        status.value = msg
        io.github.aeradawn.riptide.TorrentEngine.note("CAST", msg)
    }

    /** Fail if the TV hasn't started playing within [ms]: no more endless spinners. */
    private var watchdog: Job? = null
    /** Bumped on every new cast attempt, so an old attempt's timer can't fail the next one. */
    private var attempt = 0
    private fun armWatchdog(ms: Long, message: String) {
        watchdog?.cancel()
        val mine = attempt
        watchdog = main.launch {
            delay(ms)
            if (mine == attempt && _state.value is State.Connecting) {
                step("Timed out: $message")
                stopTranscoder()
                _state.value = State.Failed(message)
            }
        }
    }

    private fun newAttempt() {
        attempt++
        watchdog?.cancel()
        watchdog = null
    }

    init {
        // Once the TV plays (or casting fails or stops), the connect timer is done.
        main.launch { _state.collect { if (it !is State.Connecting) { watchdog?.cancel(); watchdog = null } } }
    }

    private var pending: Media? = null
    private var pollJob: Job? = null

    // ---------- Discovery ----------

    private var castContext: CastContext? = null
    private var router: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private var castRoutes = emptyList<MediaRouter.RouteInfo>()
    private val airplay = linkedMapOf<String, Device>()
    private val airplayHosts = mutableMapOf<String, Pair<String, Int>>()
    private var nsd: NsdManager? = null
    private var discovering = false

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCast()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCast()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCast()
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            step("Connected to ${session.castDevice?.friendlyName}; loading video…")
            loadOnCast(session)
        }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = loadOnCast(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            step("Chromecast session failed: error $error")
            _state.value = State.Failed("Couldn't connect to the Chromecast (error $error).")
        }
        override fun onSessionEnded(session: CastSession, error: Int) {
            if ((_state.value as? State.Casting)?.device?.type == Type.CHROMECAST) endSession()
        }
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    @Suppress("DEPRECATION")
    private fun ensureCast(context: Context) {
        if (castContext != null) return
        castContext = runCatching { CastContext.getSharedInstance(context.applicationContext) }.getOrNull()
        val cc = castContext ?: return
        router = MediaRouter.getInstance(context.applicationContext)
        selector = cc.mergedSelector ?: MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
        cc.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
    }

    fun startDiscovery(context: Context) {
        if (discovering) return
        discovering = true
        ensureCast(context)
        val r = router
        val sel = selector
        if (r != null && sel != null) {
            r.addCallback(sel, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            refreshCast()
        }
        startAirPlayDiscovery(context)
    }

    fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        // Keep listening for Cast devices while connecting or casting, so routes stay valid.
        if (_state.value is State.Idle || _state.value is State.Failed) router?.removeCallback(routerCallback)
        runCatching { nsd?.stopServiceDiscovery(nsdListener) }
    }

    private fun refreshCast() {
        val r = router ?: return
        val sel = selector ?: return
        castRoutes = r.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(sel) }
        publish()
    }

    private fun publish() {
        _devices.value = castRoutes.map { Device("cast:${it.id}", it.name, Type.CHROMECAST, it.description?.takeIf { d -> d.isNotBlank() } ?: "Chromecast") } +
            airplay.values.toList()
    }

    // AirPlay devices advertise "_airplay._tcp" over mDNS.
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private val nsdListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceFound(info: NsdServiceInfo) {
            main.launch { resolveQueue.addLast(info); resolveNext() }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            main.launch {
                airplay.remove(info.serviceName)
                airplayHosts.remove("airplay:${info.serviceName}")
                publish()
            }
        }
    }

    private fun startAirPlayDiscovery(context: Context) {
        val manager = nsd ?: context.applicationContext.getSystemService(NsdManager::class.java).also { nsd = it }
        runCatching { manager.discoverServices("_airplay._tcp", NsdManager.PROTOCOL_DNS_SD, nsdListener) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val info = resolveQueue.removeFirstOrNull() ?: return
        val manager = nsd ?: return
        resolving = true
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                main.launch { resolving = false; resolveNext() }
            }
            override fun onServiceResolved(s: NsdServiceInfo) {
                main.launch {
                    val model = s.attributes["model"]?.let { String(it) }.orEmpty()
                    // Speakers (HomePod, AirPort) advertise AirPlay too but can't show video.
                    val audioOnly = model.startsWith("AudioAccessory") || model.startsWith("AirPort")
                    val host = s.host?.hostAddress
                    if (!audioOnly && host != null) {
                        val id = "airplay:${s.serviceName}"
                        airplay[s.serviceName] = Device(id, s.serviceName, Type.AIRPLAY, model.ifBlank { "AirPlay" })
                        airplayHosts[id] = host to s.port
                        publish()
                    }
                    resolving = false
                    resolveNext()
                }
            }
        })
    }

    // ---------- Playback ----------

    private var air: AirPlayClient? = null

    fun cast(context: Context, device: Device, media: Media) {
        appContext = context.applicationContext
        lastDevice = device
        lastMedia = media
        step(media.subtitles?.let { "Subtitles on the phone: ${it.label ?: it.language ?: "track ${it.ordinal + 1}"}" } ?: "Subtitles are off on the phone")
        // The TV and the converter need the MKV's seek index to start part-way in: show it to
        // them (the phone's player, loaded without it, reloads on its next seek).
        media.stream?.revealIndex(forOther = true)
        if (media.stream != null && needsConversion(device.type, media.fileName, media.subtitles != null)) {
            air?.let { a -> main.launch(Dispatchers.IO) { a.stop() } }
            air = null
            startConverted(device, media, media.startMs)
            return
        }
        converting = false
        offsetMs = 0
        stopTranscoder()
        newAttempt()
        step("Casting ${media.fileName.ifEmpty { "video" }} directly to ${device.name}")
        armWatchdog(60_000, "${device.name} didn't respond. Check the TV is on and on the same network, then try again.")
        // Leave any AirPlay session; a different Chromecast is swapped when its route is selected.
        air?.let { a -> main.launch(Dispatchers.IO) { a.stop() } }
        air = null
        if (device.type == Type.AIRPLAY) runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        pending = media
        _state.value = State.Connecting(device)
        when (device.type) {
            Type.CHROMECAST -> connectChromecast(device, allowReuse = true)
            Type.AIRPLAY -> {
                playOnAirPlay(device, media, converted = false)
            }
        }
    }

    private fun playOnAirPlay(device: Device, media: Media, converted: Boolean) {
        val (host, port) = airplayHosts[device.id] ?: run {
            _state.value = State.Failed("That AirPlay device is no longer available.")
            return
        }
        main.launch {
            try {
                val client = AirPlayClient(host, port)
                val fraction = if (!converted && media.durationMs > 0) media.startMs.toDouble() / media.durationMs else 0.0
                withContext(Dispatchers.IO) { client.play(media.url, fraction.coerceIn(0.0, 0.99)) }
                air = client
                _state.value = State.Casting(device, converting = converted)
                playing.value = true
                startPolling()
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: "Couldn't connect to the AirPlay device.")
            }
        }
    }

    private var watchedClient: com.google.android.gms.cast.framework.media.RemoteMediaClient? = null
    private val clientCallback = object : com.google.android.gms.cast.framework.media.RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val st = watchedClient?.mediaStatus ?: return
            val state = when (st.playerState) {
                com.google.android.gms.cast.MediaStatus.PLAYER_STATE_PLAYING -> "playing"
                com.google.android.gms.cast.MediaStatus.PLAYER_STATE_BUFFERING -> "buffering"
                com.google.android.gms.cast.MediaStatus.PLAYER_STATE_PAUSED -> "paused"
                com.google.android.gms.cast.MediaStatus.PLAYER_STATE_LOADING -> "loading"
                com.google.android.gms.cast.MediaStatus.PLAYER_STATE_IDLE -> "idle (reason ${st.idleReason})"
                else -> "state ${st.playerState}"
            }
            step("TV: $state")
            val connecting = _state.value as? State.Connecting
            if (connecting != null && st.playerState in setOf(
                    com.google.android.gms.cast.MediaStatus.PLAYER_STATE_PLAYING,
                    com.google.android.gms.cast.MediaStatus.PLAYER_STATE_BUFFERING,
                )
            ) {
                _state.value = State.Casting(connecting.device, converting = converting)
                startPolling()
            }
            if (st.playerState == com.google.android.gms.cast.MediaStatus.PLAYER_STATE_IDLE &&
                st.idleReason == com.google.android.gms.cast.MediaStatus.IDLE_REASON_ERROR
            ) {
                stopTranscoder()
                _state.value = State.Failed("The TV couldn't play the stream. Try Settings → Player → Casting → Convert: Always, or 720p.")
            }
        }
    }

    private fun watchClient(client: com.google.android.gms.cast.framework.media.RemoteMediaClient) {
        if (watchedClient === client) return
        watchedClient?.unregisterCallback(clientCallback)
        watchedClient = client
        client.registerCallback(clientCallback)
    }

    private var loadRetried = false
    private var loadTimer: Job? = null

    /**
     * Start (or reuse) a Cast session with [device]. A reused session that doesn't answer the
     * load request within 20 s is dropped and a fresh one started once.
     */
    private fun connectChromecast(device: Device, allowReuse: Boolean) {
        val cc = castContext ?: run { _state.value = State.Failed("Google Cast isn't available on this phone."); return }
        val session = cc.sessionManager.currentCastSession
        if (session != null && session.isConnected) {
            if (allowReuse && session.castDevice?.friendlyName == device.name) {
                step("Reusing the open cast session with ${device.name}")
                loadRetried = false
                loadOnCast(session)
                return
            }
            step("Closing the old cast session with ${session.castDevice?.friendlyName}")
            runCatching { cc.sessionManager.endCurrentSession(true) }
        }
        val r = router
        val sel = selector
        if (r != null && sel != null) r.addCallback(sel, routerCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        val route = r?.routes?.firstOrNull { "cast:${it.id}" == device.id }
            ?: r?.routes?.firstOrNull { it.name == device.name && it.matchesSelector(sel ?: return@firstOrNull false) }
        if (route == null) {
            step("Couldn't find ${device.name} on the network")
            _state.value = State.Failed("${device.name} is no longer available. Make sure it's on, then try again.")
            return
        }
        step("Asking ${device.name} to start a cast session…")
        loadRetried = true // a fresh session gets no second retry
        route.select()
    }

    private fun loadOnCast(session: CastSession) {
        val media = pending ?: run { step("Connected, but there was nothing to load"); return }
        val client = session.remoteMediaClient ?: run { step("Connected, waiting for the TV's media channel…"); return }
        step("Sending the video to ${session.castDevice?.friendlyName}…")
        loadTimer?.cancel()
        val device = (_state.value as? State.Connecting)?.device
        loadTimer = main.launch {
            delay(20_000)
            if (_state.value is State.Connecting && !loadRetried && device != null) {
                loadRetried = true
                step("The TV didn't answer; reconnecting from scratch")
                pending = media
                runCatching { castContext?.sessionManager?.endCurrentSession(true) }
                delay(1500)
                connectChromecast(device, allowReuse = false)
            }
        }
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, media.title)
            media.subtitle?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            media.imageUrl?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(media.url)
            .setContentUrl(media.url)
            .setStreamType(if (converting) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(media.mime)
            .setMetadata(meta)
            .apply {
                if (converting) {
                    // Tell the TV's player the converted stream is MPEG-TS segments.
                    setHlsSegmentFormat(com.google.android.gms.cast.HlsSegmentFormat.TS)
                    setHlsVideoSegmentFormat(com.google.android.gms.cast.HlsVideoSegmentFormat.MPEG2_TS)
                }
            }
            .build()
        watchClient(client)
        client.load(
            MediaLoadRequestData.Builder()
                .setMediaInfo(info)
                .setAutoplay(true)
                .setCurrentTime(if (converting) 0 else media.startMs)
                .build()
        ).setResultCallback { result ->
            step("TV answered the load request: code ${result.status.statusCode} ${result.status.statusMessage.orEmpty()}")
            if (result.status.isSuccess) {
                val name = session.castDevice?.friendlyName ?: "Chromecast"
                _state.value = State.Casting(Device("cast:${session.castDevice?.deviceId}", name, Type.CHROMECAST, null), converting = converting)
                startPolling()
            } else {
                _state.value = State.Failed(
                    "The Chromecast couldn't play this file (code ${result.status.statusCode}). " +
                        "Many Chromecasts can't play MKV or x265 video."
                )
            }
        }
        pending = null
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = main.launch {
            while (isActive) {
                when (val s = _state.value) {
                    is State.Casting -> if (s.device.type == Type.CHROMECAST) {
                        castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.let { c ->
                            positionMs.value = offsetMs + c.approximateStreamPosition
                            if (!converting) durationMs.value = c.streamDuration.coerceAtLeast(0)
                            playing.value = c.isPlaying || c.isBuffering
                        }
                    } else {
                        air?.let { a ->
                            withContext(Dispatchers.IO) { runCatching { a.status() }.getOrNull() }?.let { (p, d) ->
                                positionMs.value = offsetMs + (p * 1000).toLong()
                                if (d > 0 && !converting) durationMs.value = (d * 1000).toLong()
                            }
                        }
                    }
                    else -> Unit
                }
                // Keep the converter 1–3 minutes ahead of what the TV is showing.
                transcoder?.let { t ->
                    val ahead = t.producedMs - (positionMs.value - offsetMs)
                    if (ahead > 180_000) t.setThrottled(true) else if (ahead < 60_000) t.setThrottled(false)
                    watchConverter(t, ahead)
                }
                delay(1000)
            }
        }
    }

    private var lastProduced = -1L
    private var lastProgressAt = 0L
    private var lastReportAt = 0L
    private var restarts = 0

    /** Logs how far ahead the converter is, and restarts it if it has stopped making progress. */
    private fun watchConverter(t: io.github.aeradawn.riptide.transcode.HlsTranscoder, aheadMs: Long) {
        val now = System.currentTimeMillis()
        val produced = t.producedMs
        if (produced != lastProduced) { lastProduced = produced; lastProgressAt = now }
        if (now - lastReportAt > 30_000) {
            lastReportAt = now
            fun mmss(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
            io.github.aeradawn.riptide.TorrentEngine.note("CAST", "TV at ${mmss(positionMs.value)}, converted to ${mmss(offsetMs + produced)} (${aheadMs / 1000}s ahead)" +
                if (t.isThrottled) ", converter resting" else "")
        }
        // Not paused, not resting, nothing new for 25 s and the TV is close to the end of what's ready:
        // the converter is stuck. Start it again from where the TV is.
        val stuck = !t.isThrottled && !t.isUserPaused && now - lastProgressAt > 25_000 && aheadMs < 45_000
        if (stuck && !t.isFinished) {
            val media = lastMedia
            val s = _state.value
            if (media != null && s is State.Casting && restarts < 5) {
                restarts++
                io.github.aeradawn.riptide.TorrentEngine.note("CAST", "Converter stopped making progress at ${(offsetMs + produced) / 1000}s; restarting it from the TV's position")
                lastProgressAt = now
                startConverted(s.device, media, (positionMs.value - 2_000).coerceAtLeast(0))
            }
        }
    }

    fun togglePlay() {
        val s = _state.value as? State.Casting ?: return
        val play = !playing.value
        playing.value = play
        transcoder?.setPaused(!play)
        if (s.device.type == Type.CHROMECAST) {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.let { if (play) it.play() else it.pause() }
        } else {
            air?.let { a -> main.launch(Dispatchers.IO) { runCatching { a.setPlaying(play) } } }
        }
    }

    fun seekTo(ms: Long) {
        val s = _state.value as? State.Casting ?: return
        if (converting) {
            // Only what's already been converted can be seeked on the TV: back within it is
            // instant; anything else restarts the conversion from the new position.
            val media = lastMedia
            // Anywhere already converted (behind, or ahead up to what's ready) is an instant seek
            // on the TV; only beyond that does the conversion restart from the new position.
            val ready = offsetMs + ((transcoder?.producedMs ?: 0L) - 4_000L).coerceAtLeast(0L)
            if (ms in offsetMs..maxOf(ready, positionMs.value)) {
                seekRemote(s.device.type, ms - offsetMs)
                positionMs.value = ms
            } else if (media != null) {
                step("Skipping to ${ms / 1000}s: converting from there…")
                // Several quick skips in a row restart the conversion once, at the last one.
                positionMs.value = ms
                seekRestart?.cancel()
                seekRestart = main.launch {
                    delay(600)
                    if (_state.value is State.Casting) startConverted(s.device, media, ms)
                }
            }
            return
        }
        positionMs.value = ms
        // The TV reads the file directly: get the pieces at the new place coming now.
        val dur = durationMs.value
        if (dur > 0) lastMedia?.stream?.expectSoon(ms.toDouble() / dur)
        seekRemote(s.device.type, ms)
    }

    private var seekRestart: kotlinx.coroutines.Job? = null

    private fun seekRemote(type: Type, ms: Long) {
        if (type == Type.CHROMECAST) {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.seek(MediaSeekOptions.Builder().setPosition(ms).build())
        } else {
            air?.let { a -> main.launch(Dispatchers.IO) { runCatching { a.seek(ms / 1000.0) } } }
        }
    }

    fun seekBy(ms: Long) {
        val max = durationMs.value.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((positionMs.value + ms).coerceIn(0, max))
    }

    /** Stop casting; returns where playback had got to, to continue on the phone. */
    fun stop(): Long {
        val pos = positionMs.value
        stopTranscoder()
        converting = false
        endCurrent()
        endSession()
        return pos
    }

    /** For the beta self-test: cast to its pretend AirPlay TV through the code above. */
    fun testControl(context: Context): io.github.aeradawn.riptide.CastControl = object : io.github.aeradawn.riptide.CastControl {
        private val id = "airplay:selftest"
        override fun start(host: String, port: Int, stream: io.github.aeradawn.riptide.TorrentStream, title: String, durationMs: Long, startMs: Long, subtitleFile: java.io.File?, convert: Boolean): Boolean {
            StreamServer.loopbackForTest = host == "127.0.0.1"
            val url = StreamServer.urlFor(context, stream) ?: run {
                _state.value = State.Failed("Casting needs Wi-Fi (no network address to serve the video from)")
                return false
            }
            val device = Device(id, "Self-test TV", Type.AIRPLAY, "Riptide self-test")
            val media = Media(
                url, StreamServer.mimeFor(stream.fileName), title, null, null, startMs, durationMs, stream, stream.fileName,
                subtitles = subtitleFile?.let { SubtitlePick(null, "en", "Self-test", 0, file = it.absolutePath) },
            )
            main.launch {
                airplayHosts[id] = host to port
                val before = io.github.aeradawn.riptide.Settings.current.castConvert
                if (convert && subtitleFile == null && before != "ALWAYS") io.github.aeradawn.riptide.Settings.update { it.copy(castConvert = "ALWAYS") }
                try { cast(context, device, media) } finally {
                    if (io.github.aeradawn.riptide.Settings.current.castConvert != before) io.github.aeradawn.riptide.Settings.update { it.copy(castConvert = before) }
                }
            }
            return true
        }
        override val state: String get() = when (val s = _state.value) {
            State.Idle -> "idle"
            is State.Connecting -> "connecting"
            is State.Casting -> if (s.converting) "casting converted" else "casting"
            is State.Failed -> "failed: ${s.message}"
        }
        override val positionMs: Long get() = this@CastManager.positionMs.value
        override fun seekTo(ms: Long) { main.launch { this@CastManager.seekTo(ms) } }
        override fun setPlaying(on: Boolean) { main.launch { if (playing.value != on) togglePlay() } }
        override fun stop() { main.launch { this@CastManager.stop(); airplayHosts.remove(id); _state.value = State.Idle; StreamServer.loopbackForTest = false } }
    }

    fun dismissError() {
        if (_state.value is State.Failed) _state.value = State.Idle
    }

    private fun endCurrent() {
        air?.let { a -> main.launch(Dispatchers.IO) { a.stop() } }
        air = null
        if (castContext?.sessionManager?.currentCastSession != null) {
            runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        }
    }

    private fun endSession() {
        stopTranscoder()
        converting = false
        pollJob?.cancel()
        pending = null
        playing.value = false
        _state.value = State.Idle
    }
}

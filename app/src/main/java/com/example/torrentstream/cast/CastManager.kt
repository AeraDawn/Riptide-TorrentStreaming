package com.example.torrentstream.cast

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Chromecast + AirPlay discovery and remote playback, behind one simple interface. */
object CastManager {

    enum class Type { CHROMECAST, AIRPLAY }

    data class Device(val id: String, val name: String, val type: Type, val detail: String?)

    sealed interface State {
        data object Idle : State
        data class Connecting(val device: Device) : State
        data class Casting(val device: Device) : State
        data class Failed(val message: String) : State
    }

    /** What to play once a connection is up. */
    data class Media(val url: String, val mime: String, val title: String, val subtitle: String?, val imageUrl: String?, val startMs: Long, val durationMs: Long)

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices = _devices.asStateFlow()
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    val positionMs = MutableStateFlow(0L)
    val durationMs = MutableStateFlow(0L)
    val playing = MutableStateFlow(false)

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
        override fun onSessionStarted(session: CastSession, sessionId: String) = loadOnCast(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = loadOnCast(session)
        override fun onSessionStartFailed(session: CastSession, error: Int) {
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
        router?.removeCallback(routerCallback)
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

    fun cast(device: Device, media: Media) {
        // Leave any AirPlay session; a different Chromecast is swapped when its route is selected.
        air?.let { a -> main.launch(Dispatchers.IO) { a.stop() } }
        air = null
        if (device.type == Type.AIRPLAY) runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        pending = media
        _state.value = State.Connecting(device)
        when (device.type) {
            Type.CHROMECAST -> {
                val route = castRoutes.firstOrNull { "cast:${it.id}" == device.id }
                if (route == null) {
                    _state.value = State.Failed("That Chromecast is no longer available.")
                    return
                }
                val session = castContext?.sessionManager?.currentCastSession
                if (session != null && session.isConnected && session.castDevice?.friendlyName == device.name) loadOnCast(session)
                else route.select()
            }
            Type.AIRPLAY -> {
                val (host, port) = airplayHosts[device.id] ?: run {
                    _state.value = State.Failed("That AirPlay device is no longer available.")
                    return
                }
                main.launch {
                    try {
                        val client = AirPlayClient(host, port)
                        val fraction = if (media.durationMs > 0) media.startMs.toDouble() / media.durationMs else 0.0
                        withContext(Dispatchers.IO) { client.play(media.url, fraction.coerceIn(0.0, 0.99)) }
                        air = client
                        _state.value = State.Casting(device)
                        playing.value = true
                        startPolling()
                    } catch (e: Exception) {
                        _state.value = State.Failed(e.message ?: "Couldn't connect to the AirPlay device.")
                    }
                }
            }
        }
    }

    private fun loadOnCast(session: CastSession) {
        val media = pending ?: return
        val client = session.remoteMediaClient ?: return
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, media.title)
            media.subtitle?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            media.imageUrl?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(media.url)
            .setContentUrl(media.url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(media.mime)
            .setMetadata(meta)
            .build()
        client.load(
            MediaLoadRequestData.Builder()
                .setMediaInfo(info)
                .setAutoplay(true)
                .setCurrentTime(media.startMs)
                .build()
        ).setResultCallback { result ->
            if (result.status.isSuccess) {
                val name = session.castDevice?.friendlyName ?: "Chromecast"
                _state.value = State.Casting(Device("cast:${session.castDevice?.deviceId}", name, Type.CHROMECAST, null))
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
                            positionMs.value = c.approximateStreamPosition
                            durationMs.value = c.streamDuration.coerceAtLeast(0)
                            playing.value = c.isPlaying || c.isBuffering
                        }
                    } else {
                        air?.let { a ->
                            withContext(Dispatchers.IO) { runCatching { a.status() }.getOrNull() }?.let { (p, d) ->
                                positionMs.value = (p * 1000).toLong()
                                if (d > 0) durationMs.value = (d * 1000).toLong()
                            }
                        }
                    }
                    else -> Unit
                }
                delay(1000)
            }
        }
    }

    fun togglePlay() {
        val s = _state.value as? State.Casting ?: return
        val play = !playing.value
        playing.value = play
        if (s.device.type == Type.CHROMECAST) {
            castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.let { if (play) it.play() else it.pause() }
        } else {
            air?.let { a -> main.launch(Dispatchers.IO) { runCatching { a.setPlaying(play) } } }
        }
    }

    fun seekTo(ms: Long) {
        val s = _state.value as? State.Casting ?: return
        positionMs.value = ms
        if (s.device.type == Type.CHROMECAST) {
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
        endCurrent()
        endSession()
        return pos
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
        pollJob?.cancel()
        pending = null
        playing.value = false
        _state.value = State.Idle
    }
}

package io.github.aeradawn.riptide.cast

import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.TorrentStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

/**
 * Casting to TVs: Chromecast / Google TV (Google Cast) and AirPlay. Files a TV can't play
 * (MKV, HEVC, surround audio, built-in subtitles) are converted on the fly to HLS.
 */
object CastManager {
    enum class Type { CHROMECAST, AIRPLAY }

    data class Device(val id: String, val name: String, val type: Type, val detail: String?)

    sealed interface State {
        data object Idle : State
        data class Connecting(val device: Device, val converting: Boolean = false) : State
        data class Casting(val device: Device, val converting: Boolean = false) : State
        data class Failed(val message: String) : State
    }

    /** What to play. */
    data class Media(
        val title: String,
        val subtitle: String?,
        val imageUrl: String?,
        val startMs: Long,
        val durationMs: Long,
        val stream: TorrentStream,
        val fileName: String,
        /** VLC ids of the subtitle / audio tracks chosen in the player (null = off / default). */
        val subtitleTrackId: Int? = null,
        val audioTrackId: Int? = null,
        /** Convert even if the TV could play the file (the self-test). */
        val forceConvert: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val devices: StateFlow<List<Device>> = Discovery.found
        .map { m -> m.values.map { Device(it.id, it.name, it.type, it.detail) }.sortedBy { it.name.lowercase() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    val positionMs = MutableStateFlow(0L)
    val durationMs = MutableStateFlow(0L)
    val playing = MutableStateFlow(false)
    /** The latest step, shown while connecting. */
    val status = MutableStateFlow<String?>(null)

    private var chromecast: ChromecastClient? = null
    private var air: AirPlayClient? = null
    private var converter: VlcConverter? = null
    private var offsetMs = 0L
    private var converting = false
    private var lastMedia: Media? = null
    private var pollJob: Job? = null
    private var castJob: Job? = null

    /** For the beta self-test: cast to its pretend AirPlay TV through the code here. */
    val testControl: io.github.aeradawn.riptide.CastControl = object : io.github.aeradawn.riptide.CastControl {
        private val id = "airplay:selftest"
        override fun start(host: String, port: Int, stream: TorrentStream, title: String, durationMs: Long, startMs: Long, subtitleFile: File?, convert: Boolean): Boolean {
            StreamServer.loopbackForTest = host == "127.0.0.1"
            Discovery.found.value = Discovery.found.value + (id to Discovery.Found(id, "Self-test TV", Type.AIRPLAY, host, port, "Riptide self-test"))
            // (Burned-in subtitles on Windows come from the player's VLC track, which the test's
            // subtitle file isn't part of; conversion is tested without them here.)
            cast(Device(id, "Self-test TV", Type.AIRPLAY, "Riptide self-test"), Media(title, null, null, startMs, durationMs, stream, stream.fileName, forceConvert = convert || subtitleFile != null))
            return true
        }
        override val state: String get() = when (val s = _state.value) {
            State.Idle -> "idle"
            is State.Connecting -> "connecting"
            is State.Casting -> if (s.converting) "casting converted" else "casting"
            is State.Failed -> "failed: ${s.message}"
        }
        override val positionMs: Long get() = this@CastManager.positionMs.value
        override fun seekTo(ms: Long) = this@CastManager.seekTo(ms)
        override fun setPlaying(on: Boolean) { if (playing.value != on) togglePlay() }
        override fun stop() {
            StreamServer.loopbackForTest = false
            this@CastManager.stop()
            Discovery.found.value = Discovery.found.value - id
        }
    }

    fun startDiscovery() = Discovery.start()
    fun stopDiscovery() { if (_state.value is State.Idle || _state.value is State.Failed) Discovery.stop() }

    /** Whether this file has to be converted for this kind of TV. */
    fun needsConversion(type: Type, fileName: String, subtitles: Boolean = false): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (Settings.current.castConvert) {
            "ALWAYS" -> true
            "NEVER" -> false
            else -> if (subtitles) true else if (type == Type.AIRPLAY) ext !in setOf("mp4", "m4v", "mov") else ext !in setOf("mp4", "m4v", "webm", "mov")
        }
    }

    private fun step(msg: String) {
        status.value = msg
        TorrentEngine.note("CAST", msg)
    }

    fun cast(device: Device, media: Media) {
        castJob?.cancel()
        endCurrent()
        lastMedia = media
        _state.value = State.Connecting(device)
        castJob = scope.launch {
            try {
                if (media.forceConvert || needsConversion(device.type, media.fileName, media.subtitleTrackId != null)) startConverted(device, media, media.startMs)
                else castDirect(device, media)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stopConverter()
                _state.value = State.Failed(e.message ?: "Couldn't cast to ${device.name}.")
            }
        }
    }

    private suspend fun castDirect(device: Device, media: Media) {
        converting = false
        offsetMs = 0
        val url = StreamServer.urlFor(media.stream) ?: throw IllegalStateException("Connect this PC to the same network as the TV to cast.")
        step("Casting ${media.fileName} directly to ${device.name}")
        durationMs.value = media.durationMs
        positionMs.value = media.startMs
        send(device, url, StreamServer.mimeFor(media.fileName), media, media.startMs, live = false)
    }

    private suspend fun startConverted(device: Device, media: Media, fromMs: Long) {
        stopConverter()
        converting = true
        offsetMs = fromMs
        positionMs.value = fromMs
        durationMs.value = media.durationMs
        _state.value = State.Connecting(device, converting = true)
        val id = java.util.UUID.randomUUID().toString().take(8)
        val dir = File(Platform.cacheDir, "hls/$id")
        val height = if (Settings.current.castQuality == "720") 720 else 1080
        val c = VlcConverter(StreamServer.localUrlFor(media.stream, lane = "convert"), fromMs, dir, height, media.subtitleTrackId, media.audioTrackId)
        c.onStatus = { status.value = it }
        converter = c
        step("Converting for ${device.name} (${height}p) from ${fromMs / 1000}s")
        c.start()
        try {
            withTimeout(120_000) { c.ready.await() }
        } catch (e: Exception) {
            if (converter === c) stopConverter()
            throw IllegalStateException(
                e.message?.takeIf { it != "Stopped" && !it.startsWith("Timed out") }
                    ?: "This PC couldn't prepare the video for the TV in time. The torrent may be too slow; try again in a moment."
            )
        }
        step("Converted stream ready; sending it to ${device.name}…")
        val url = StreamServer.serveHls(id, dir) ?: throw IllegalStateException("Connect this PC to the same network as the TV to cast.")
        send(device, url, "application/x-mpegurl", media, 0, live = true)
    }

    private suspend fun send(device: Device, url: String, mime: String, media: Media, startMs: Long, live: Boolean) = withContext(Dispatchers.IO) {
        val found = Discovery.found.value[device.id] ?: throw IllegalStateException("${device.name} is no longer on the network.")
        when (device.type) {
            Type.AIRPLAY -> {
                val client = AirPlayClient(found.host, found.port)
                val fraction = if (!live && media.durationMs > 0) startMs.toDouble() / media.durationMs else 0.0
                client.play(url, fraction.coerceIn(0.0, 0.99))
                air = client
            }
            Type.CHROMECAST -> {
                step("Connecting to ${device.name}…")
                val client = ChromecastClient(found.host, found.port)
                client.onMediaStatus = { st -> onChromecastStatus(st) }
                client.onClosed = { msg -> if (chromecast === client) { stopConverter(); _state.value = State.Failed(msg) } }
                client.connect()
                chromecast = client
                step("Asking ${device.name} to start…")
                client.launch()
                step("Sending the video to ${device.name}…")
                client.load(url, mime, media.title, media.subtitle, media.imageUrl, startMs / 1000.0, live)
            }
        }
        _state.value = State.Casting(device, converting = converting)
        playing.value = true
        startPolling()
    }

    private fun onChromecastStatus(st: JSONObject) {
        val state = st.optString("playerState")
        if (st.has("currentTime")) positionMs.value = offsetMs + (st.optDouble("currentTime", 0.0) * 1000).toLong()
        if (!converting) st.optJSONObject("media")?.optDouble("duration", 0.0)?.takeIf { it > 0 }?.let { durationMs.value = (it * 1000).toLong() }
        when (state) {
            "PLAYING" -> playing.value = true
            "PAUSED" -> playing.value = false
            "IDLE" -> if (st.optString("idleReason") == "ERROR") {
                stopConverter()
                _state.value = State.Failed("The TV couldn't play the stream. Try Settings → Player → Casting → Convert: Always, or 720p.")
            }
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                air?.let { a ->
                    runCatching { a.status() }.getOrNull()?.let { (pos, dur) ->
                        positionMs.value = offsetMs + (pos * 1000).toLong()
                        if (!converting && dur > 0) durationMs.value = (dur * 1000).toLong()
                    }
                }
                chromecast?.requestStatus()
                converter?.let { c ->
                    // Stay 1–3 minutes ahead of the TV; no need to fill the disk further.
                    val ahead = c.producedMs - (positionMs.value - offsetMs)
                    if (ahead > 180_000) c.setThrottled(true) else if (ahead < 60_000) c.setThrottled(false)
                }
                delay(1000)
            }
        }
    }

    fun togglePlay() {
        if (_state.value !is State.Casting) return
        val play = !playing.value
        playing.value = play
        scope.launch {
            chromecast?.let { if (play) it.play() else it.pause() }
            air?.let { runCatching { it.setPlaying(play) } }
        }
    }

    fun seekTo(ms: Long) {
        val s = _state.value as? State.Casting ?: return
        val media = lastMedia
        if (converting) {
            if (ms in offsetMs..(offsetMs + (converter?.producedMs ?: 0))) {
                seekRemote(ms - offsetMs)
                positionMs.value = ms
            } else if (media != null) {
                castJob?.cancel()
                castJob = scope.launch {
                    // Several quick skips in a row restart the conversion once, at the last one.
                    kotlinx.coroutines.delay(600)
                    try { startConverted(s.device, media, ms) } catch (e: Exception) { _state.value = State.Failed(e.message ?: "Couldn't skip there.") }
                }
            }
            return
        }
        positionMs.value = ms
        // The TV reads the file directly: get the pieces at the new place coming now.
        val dur = durationMs.value
        if (dur > 0) media?.stream?.expectSoon(ms.toDouble() / dur)
        seekRemote(ms)
    }

    private fun seekRemote(ms: Long) {
        scope.launch {
            chromecast?.seek(ms / 1000.0)
            air?.let { runCatching { it.seek(ms / 1000.0) } }
        }
    }

    fun seekBy(ms: Long) {
        val max = durationMs.value.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((positionMs.value + ms).coerceIn(0, max))
    }

    /** Stop casting; returns where playback had got to, to continue on this PC. */
    fun stop(): Long {
        val pos = positionMs.value
        castJob?.cancel()
        endCurrent()
        _state.value = State.Idle
        return pos
    }

    fun dismissError() {
        if (_state.value is State.Failed) _state.value = State.Idle
    }

    private fun endCurrent() {
        pollJob?.cancel()
        stopConverter()
        converting = false
        playing.value = false
        val a = air
        val c = chromecast
        air = null
        chromecast = null
        scope.launch {
            a?.let { runCatching { it.stop() } }
            c?.let { runCatching { it.stop() } }
        }
    }

    private fun stopConverter() {
        converter?.let { c ->
            c.stop()
            scope.launch { delay(3000); runCatching { c.dir.deleteRecursively() } }
        }
        converter = null
        StreamServer.stopHls()
    }
}

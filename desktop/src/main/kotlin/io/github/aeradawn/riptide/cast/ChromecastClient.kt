package io.github.aeradawn.riptide.cast

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * A minimal Google Cast (CASTV2) sender: enough to launch the Default Media Receiver on a
 * Chromecast / Google TV and play, pause, seek and stop a video. Messages are small protobufs
 * carrying JSON, sent over TLS to port 8009.
 */
class ChromecastClient(private val host: String, private val port: Int = 8009) {
    private var socket: SSLSocket? = null
    private var out: DataOutputStream? = null
    private val requestId = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
    @Volatile private var transportId: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile var mediaSessionId: Int? = null
        private set
    @Volatile private var closed = false

    /** Called with each MEDIA_STATUS entry (playerState, currentTime, media.duration, idleReason). */
    var onMediaStatus: ((JSONObject) -> Unit)? = null
    /** Called when the connection drops. */
    var onClosed: ((String) -> Unit)? = null

    fun connect() {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        // Cast devices use self-signed certificates: the connection is encrypted but not verified.
        val ctx = SSLContext.getInstance("TLS").apply { init(null, trustAll, java.security.SecureRandom()) }
        val raw = java.net.Socket()
        raw.connect(InetSocketAddress(host, port), 6000)
        val s = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
        s.soTimeout = 0
        s.startHandshake()
        socket = s
        out = DataOutputStream(s.outputStream)
        send("sender-0", "receiver-0", NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        Thread({ readLoop(DataInputStream(s.inputStream)) }, "cast-reader").apply { isDaemon = true }.start()
        Thread({
            while (!closed) {
                Thread.sleep(5000)
                runCatching { send("sender-0", "receiver-0", NS_HEARTBEAT, JSONObject().put("type", "PING")) }
            }
        }, "cast-heartbeat").apply { isDaemon = true }.start()
    }

    /** Launch the Default Media Receiver and connect to it. */
    fun launch(timeoutSec: Long = 25) {
        val status = request("receiver-0", NS_RECEIVER, JSONObject().put("type", "LAUNCH").put("appId", DEFAULT_RECEIVER), timeoutSec) { it.optString("type") == "RECEIVER_STATUS" }
        val apps = status.optJSONObject("status")?.optJSONArray("applications")
        var app: JSONObject? = null
        for (i in 0 until (apps?.length() ?: 0)) apps!!.getJSONObject(i).takeIf { it.optString("appId") == DEFAULT_RECEIVER }?.let { app = it }
        val a = app ?: throw IOException("The TV didn't start the media receiver.")
        transportId = a.getString("transportId")
        sessionId = a.optString("sessionId")
        send("sender-0", transportId!!, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
    }

    fun load(url: String, contentType: String, title: String, subtitle: String?, image: String?, startSec: Double, live: Boolean, timeoutSec: Long = 30): JSONObject {
        val meta = JSONObject().put("metadataType", 0).put("title", title)
        subtitle?.let { meta.put("subtitle", it) }
        image?.let { meta.put("images", org.json.JSONArray().put(JSONObject().put("url", it))) }
        val media = JSONObject()
            .put("contentId", url).put("contentUrl", url).put("contentType", contentType)
            .put("streamType", if (live) "LIVE" else "BUFFERED")
            .put("metadata", meta)
        if (contentType.contains("mpegurl")) media.put("hlsSegmentFormat", "ts").put("hlsVideoSegmentFormat", "mpeg2_ts")
        val msg = JSONObject().put("type", "LOAD").put("media", media).put("autoplay", true).put("currentTime", startSec)
        val reply = request(transportId ?: throw IOException("Not connected"), NS_MEDIA, msg, timeoutSec) {
            it.optString("type") == "MEDIA_STATUS" || it.optString("type").startsWith("LOAD_")
        }
        if (reply.optString("type").startsWith("LOAD_")) throw IOException("The TV couldn't load the video (${reply.optString("type")}).")
        return reply
    }

    fun play() = mediaCommand("PLAY")
    fun pause() = mediaCommand("PAUSE")
    fun seek(sec: Double) = mediaCommand("SEEK", JSONObject().put("currentTime", sec))
    fun requestStatus() = transportId?.let { send("sender-0", it, NS_MEDIA, JSONObject().put("type", "GET_STATUS").put("requestId", requestId.getAndIncrement())) }

    private fun mediaCommand(type: String, extra: JSONObject = JSONObject()) {
        val t = transportId ?: return
        val m = mediaSessionId ?: return
        extra.put("type", type).put("mediaSessionId", m).put("requestId", requestId.getAndIncrement())
        send("sender-0", t, NS_MEDIA, extra)
    }

    /** Stop the receiver app on the TV and disconnect. */
    fun stop() {
        runCatching { sessionId?.let { send("sender-0", "receiver-0", NS_RECEIVER, JSONObject().put("type", "STOP").put("sessionId", it).put("requestId", requestId.getAndIncrement())) } }
        close()
    }

    fun close() {
        closed = true
        runCatching { socket?.close() }
    }

    private fun request(dest: String, ns: String, msg: JSONObject, timeoutSec: Long, accept: (JSONObject) -> Boolean): JSONObject {
        val id = requestId.getAndIncrement()
        val f = CompletableFuture<JSONObject>()
        waiting[id] = f
        msg.put("requestId", id)
        send("sender-0", dest, ns, msg)
        try {
            while (true) {
                val r = f.get(timeoutSec, TimeUnit.SECONDS)
                if (accept(r)) return r
                throw IOException("Unexpected reply: ${r.optString("type")}")
            }
        } catch (e: java.util.concurrent.TimeoutException) {
            throw IOException("The TV didn't answer.")
        } finally {
            waiting.remove(id)
        }
    }

    @Synchronized
    private fun send(source: String, dest: String, ns: String, payload: JSONObject) {
        val o = out ?: throw IOException("Not connected")
        val body = ByteArrayOutputStream()
        fun varint(v: Int) { var x = v; while (x and 0x7F.inv() != 0) { body.write((x and 0x7F) or 0x80); x = x ushr 7 }; body.write(x) }
        fun str(field: Int, s: String) { val b = s.toByteArray(); body.write((field shl 3) or 2); varint(b.size); body.write(b) }
        body.write((1 shl 3) or 0); varint(0)          // protocol_version CASTV2_1_0
        str(2, source)
        str(3, dest)
        str(4, ns)
        body.write((5 shl 3) or 0); varint(0)          // payload_type STRING
        str(6, payload.toString())
        val bytes = body.toByteArray()
        o.writeInt(bytes.size)
        o.write(bytes)
        o.flush()
    }

    private fun readLoop(input: DataInputStream) {
        try {
            while (!closed) {
                val len = input.readInt()
                if (len <= 0 || len > 1_000_000) throw IOException("Bad message")
                val buf = ByteArray(len)
                input.readFully(buf)
                val (ns, payload) = parse(buf) ?: continue
                val j = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                when {
                    ns == NS_HEARTBEAT && j.optString("type") == "PING" ->
                        runCatching { send("sender-0", "receiver-0", NS_HEARTBEAT, JSONObject().put("type", "PONG")) }
                    ns == NS_CONNECTION && j.optString("type") == "CLOSE" -> {
                        if (!closed) { closed = true; onClosed?.invoke("The TV closed the cast session.") }
                        return
                    }
                    else -> {
                        if (j.optString("type") == "MEDIA_STATUS") {
                            val arr = j.optJSONArray("status")
                            for (i in 0 until (arr?.length() ?: 0)) {
                                val st = arr!!.getJSONObject(i)
                                if (st.has("mediaSessionId")) mediaSessionId = st.getInt("mediaSessionId")
                                onMediaStatus?.invoke(st)
                            }
                        }
                        val rid = j.optInt("requestId", 0)
                        if (rid != 0) waiting[rid]?.complete(j)
                    }
                }
            }
        } catch (e: Exception) {
            if (!closed) { closed = true; onClosed?.invoke("Lost the connection to the TV.") }
        }
    }

    /** Pull namespace (field 4) and payload_utf8 (field 6) out of a CastMessage. */
    private fun parse(b: ByteArray): Pair<String, String>? {
        var i = 0
        fun varint(): Long { var r = 0L; var shift = 0; while (true) { val x = b[i++].toInt() and 0xFF; r = r or ((x and 0x7F).toLong() shl shift); if (x and 0x80 == 0) return r; shift += 7 } }
        var ns: String? = null
        var payload: String? = null
        while (i < b.size) {
            val key = varint().toInt()
            val field = key ushr 3
            when (key and 7) {
                0 -> varint()
                2 -> {
                    val len = varint().toInt()
                    val s = String(b, i, len, Charsets.UTF_8)
                    i += len
                    if (field == 4) ns = s else if (field == 6) payload = s
                }
                1 -> i += 8
                5 -> i += 4
                else -> return null
            }
        }
        return if (ns != null && payload != null) ns to payload else null
    }

    companion object {
        const val DEFAULT_RECEIVER = "CC1AD845"
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    }
}

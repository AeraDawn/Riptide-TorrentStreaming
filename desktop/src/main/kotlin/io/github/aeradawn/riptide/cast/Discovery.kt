package io.github.aeradawn.riptide.cast

import io.github.aeradawn.riptide.TorrentEngine
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/** Finds Chromecasts and AirPlay TVs on the local network (mDNS / Bonjour). */
object Discovery {
    data class Found(val id: String, val name: String, val type: CastManager.Type, val host: String, val port: Int, val detail: String?)

    val found = MutableStateFlow<Map<String, Found>>(emptyMap())
    private var dns: JmDNS? = null

    private const val CAST = "_googlecast._tcp.local."
    private const val AIRPLAY = "_airplay._tcp.local."

    @Synchronized
    fun start() {
        if (dns != null) return
        Thread({
            runCatching {
                val addr = StreamServer.lanAddress()?.let { InetAddress.getByName(it) } ?: InetAddress.getLocalHost()
                val d = JmDNS.create(addr, "torrentstream")
                synchronized(this) { dns = d }
                d.addServiceListener(CAST, listener(CastManager.Type.CHROMECAST))
                d.addServiceListener(AIRPLAY, listener(CastManager.Type.AIRPLAY))
            }.onFailure { TorrentEngine.note("CAST", "Device search failed: ${it.message}") }
        }, "mdns-start").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        val d = dns ?: return
        dns = null
        Thread({ runCatching { d.close() } }, "mdns-stop").apply { isDaemon = true }.start()
    }

    private fun listener(type: CastManager.Type) = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            event.dns.requestServiceInfo(event.type, event.name, 3000)
        }
        override fun serviceRemoved(event: ServiceEvent) {
            found.value = found.value - "${type.name}:${event.name}"
        }
        override fun serviceResolved(event: ServiceEvent) {
            val info = event.info ?: return
            val host = info.inet4Addresses.firstOrNull()?.hostAddress
                ?: info.inetAddresses.firstOrNull { it is Inet4Address }?.hostAddress ?: return
            val name = when (type) {
                CastManager.Type.CHROMECAST -> info.getPropertyString("fn") ?: info.name
                CastManager.Type.AIRPLAY -> info.name.substringAfter('@')
            }
            val detail = when (type) {
                CastManager.Type.CHROMECAST -> info.getPropertyString("md")
                CastManager.Type.AIRPLAY -> info.getPropertyString("model")
            }
            val id = "${type.name}:${event.name}"
            found.value = found.value + (id to Found(id, name, type, host, info.port, detail))
        }
    }
}

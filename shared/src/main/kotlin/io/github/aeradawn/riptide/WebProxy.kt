package io.github.aeradawn.riptide

import java.io.IOException
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * U2: with Settings → Network → Proxy → "Also for web requests", the app's own web requests
 * (search sites, artwork, subtitles, sync) go through your proxy. The local stream server, the
 * TV and other LAN addresses are always reached directly. Torrent traffic uses the proxy through
 * libtorrent's own settings ([AppSettings.toSettingsPack]).
 */
object WebProxy {
    private val system: ProxySelector? = ProxySelector.getDefault()
    @Volatile private var proxy: Proxy? = null
    @Volatile private var user = ""
    @Volatile private var password = ""
    private var installed = false
    private var propertySet = false

    fun apply(s: AppSettings) {
        // Java refuses a Basic login for HTTPS through an HTTP proxy unless this is cleared. It's
        // read once, when the first connection is made, so it's set at startup (settings load).
        if (!propertySet) { propertySet = true; runCatching { System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "") } }
        val on = s.proxyOn && s.proxyWeb
        proxy = if (!on) null else Proxy(
            if (s.proxyType == "HTTP") Proxy.Type.HTTP else Proxy.Type.SOCKS,
            InetSocketAddress.createUnresolved(s.proxyHost.trim(), s.proxyPort),
        )
        user = s.proxyUser
        password = s.proxyPassword
        if (on && !installed) install()
    }

    @Synchronized private fun install() {
        if (installed) return
        installed = true
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                val p = proxy
                val host = uri?.host.orEmpty()
                if (p == null || isLocal(host)) return system?.select(uri) ?: listOf(Proxy.NO_PROXY)
                return listOf(p)
            }
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
        // Answers only the proxy's own login, never a website's.
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? =
                if (requestorType == RequestorType.PROXY && proxy != null && user.isNotBlank()) PasswordAuthentication(user, password.toCharArray())
                else null
        })
    }

    /** Loopback and private (LAN) addresses and names. */
    internal fun isLocal(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        if (h.isEmpty() || h == "localhost" || h.endsWith(".local") || h == "::1") return true
        if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.")) return true
        if (h.startsWith("172.")) h.split('.').getOrNull(1)?.toIntOrNull()?.let { if (it in 16..31) return true }
        if (h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")) return h.contains(':')
        return false
    }
}

package io.github.aeradawn.riptide

import java.io.File

/** Loads libtorrent's Windows DLL from the app's install folder before libtorrent is used. */
object NativeLibs {
    fun load() {
        val dir = Platform.resourcesDir ?: return
        val dll = File(dir, "libtorrent4j.dll")
        if (!dll.exists()) return
        System.setProperty("libtorrent4j.jni.path", dll.absolutePath)
        runCatching { System.load(dll.absolutePath) }
            .onFailure { System.err.println("Couldn't load ${dll.absolutePath}: ${it.message}") }
    }
}

/**
 * One window at a time: a second launch (e.g. double-clicking a .torrent) hands its
 * arguments to the running app over a local socket, then exits.
 */
object SingleInstance {
    private const val PORT = 47_811

    fun forwardToRunning(args: Array<String>): Boolean = runCatching {
        java.net.Socket().use { s ->
            s.connect(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), PORT), 400)
            s.getOutputStream().bufferedWriter().apply {
                write("TORRENTSTREAM\n")
                args.forEach { write(it.replace('\n', ' ') + "\n") }
                flush()
            }
            true
        }
    }.getOrDefault(false)

    fun listen(onArgs: (List<String>) -> Unit) {
        val server = runCatching { java.net.ServerSocket(PORT, 8, java.net.InetAddress.getLoopbackAddress()) }.getOrNull() ?: return
        Thread({
            while (true) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    c.use { sock ->
                        val lines = sock.getInputStream().bufferedReader().readLines()
                        if (lines.firstOrNull() == "TORRENTSTREAM") {
                            onArgs(lines.drop(1).filter { it.isNotBlank() })
                            WindowsTitleBar.bringToFront()
                        }
                    }
                }
            }
        }, "single-instance").apply { isDaemon = true }.start()
    }
}

/** Windows 10/11: dark or light title bar (and caption colour on Windows 11) to match the theme. */
object WindowsTitleBar {
    private interface Dwm : com.sun.jna.Library {
        fun DwmSetWindowAttribute(hwnd: com.sun.jna.Pointer, attr: Int, value: com.sun.jna.ptr.IntByReference, size: Int): Int
    }

    private val dwm: Dwm? by lazy { runCatching { com.sun.jna.Native.load("dwmapi", Dwm::class.java) }.getOrNull() }
    private var lastWindow: java.awt.Window? = null

    fun style(window: java.awt.Window, dark: Boolean, color: androidx.compose.ui.graphics.Color) {
        lastWindow = window
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        val d = dwm ?: return
        runCatching {
            val hwnd = com.sun.jna.Native.getComponentPointer(window) ?: return
            d.DwmSetWindowAttribute(hwnd, 20, com.sun.jna.ptr.IntByReference(if (dark) 1 else 0), 4) // immersive dark mode
            val argb = (color.red * 255).toInt() or ((color.green * 255).toInt() shl 8) or ((color.blue * 255).toInt() shl 16) // COLORREF = 0x00BBGGRR
            d.DwmSetWindowAttribute(hwnd, 35, com.sun.jna.ptr.IntByReference(argb), 4) // caption colour (Windows 11)
        }
    }

    fun bringToFront() {
        val w = lastWindow ?: return
        java.awt.EventQueue.invokeLater {
            (w as? java.awt.Frame)?.let { if (it.state == java.awt.Frame.ICONIFIED) it.state = java.awt.Frame.NORMAL }
            w.toFront()
            w.requestFocus()
        }
    }
}

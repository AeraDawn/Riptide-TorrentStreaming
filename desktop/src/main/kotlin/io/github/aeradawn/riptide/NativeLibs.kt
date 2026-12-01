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

/**
 * Full screen on Windows the way browsers and video players do it: the window loses its title
 * bar and border and covers its monitor (taskbar included); turning it off puts both back.
 * Compose's own full-screen placement doesn't take on Windows here.
 */
object WindowsFullscreen {
    private interface User32 : com.sun.jna.Library {
        fun GetWindowLongPtrW(hwnd: com.sun.jna.Pointer, index: Int): Long
        fun SetWindowLongPtrW(hwnd: com.sun.jna.Pointer, index: Int, value: Long): Long
        fun SetWindowPos(hwnd: com.sun.jna.Pointer, after: com.sun.jna.Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun GetWindowRect(hwnd: com.sun.jna.Pointer, rect: IntArray): Boolean
        fun MonitorFromWindow(hwnd: com.sun.jna.Pointer, flags: Int): com.sun.jna.Pointer?
        fun GetMonitorInfoW(monitor: com.sun.jna.Pointer, info: IntArray): Boolean
    }

    private const val GWL_STYLE = -16
    private const val WS_CAPTION = 0x00C00000L
    private const val WS_THICKFRAME = 0x00040000L
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_NOOWNERZORDER = 0x0200

    private val user32: User32? by lazy {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) null
        else runCatching { com.sun.jna.Native.load("user32", User32::class.java) }.getOrNull()
    }
    val available: Boolean get() = user32 != null

    private var savedStyle = 0L
    private var savedRect: IntArray? = null
    private var maximizedBefore = false

    /** Returns false if it couldn't (not Windows, or the call failed): use Compose's placement then. */
    fun set(window: java.awt.Frame, on: Boolean): Boolean {
        val u = user32 ?: return false
        return runCatching {
            val hwnd = com.sun.jna.Native.getComponentPointer(window) ?: return false
            if (on) {
                if (savedRect != null) return true
                maximizedBefore = window.extendedState and java.awt.Frame.MAXIMIZED_BOTH == java.awt.Frame.MAXIMIZED_BOTH
                if (maximizedBefore) window.extendedState = java.awt.Frame.NORMAL
                savedStyle = u.GetWindowLongPtrW(hwnd, GWL_STYLE)
                savedRect = IntArray(4).also { u.GetWindowRect(hwnd, it) }
                // MONITORINFO: cbSize, rcMonitor (4), rcWork (4), dwFlags.
                val info = IntArray(10).also { it[0] = 40 }
                val mon = u.MonitorFromWindow(hwnd, 2 /* MONITOR_DEFAULTTONEAREST */) ?: error("no monitor")
                if (!u.GetMonitorInfoW(mon, info)) error("no monitor info")
                u.SetWindowLongPtrW(hwnd, GWL_STYLE, savedStyle and (WS_CAPTION or WS_THICKFRAME).inv())
                u.SetWindowPos(hwnd, null, info[1], info[2], info[3] - info[1], info[4] - info[2], SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED)
            } else {
                val r = savedRect ?: return true
                savedRect = null
                u.SetWindowLongPtrW(hwnd, GWL_STYLE, savedStyle)
                u.SetWindowPos(hwnd, null, r[0], r[1], r[2] - r[0], r[3] - r[1], SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED)
                if (maximizedBefore) window.extendedState = java.awt.Frame.MAXIMIZED_BOTH
            }
            window.validate()
            true
        }.getOrElse { e -> runCatching { TorrentEngine.note("APP", "Full screen failed: $e") }; false }
    }
}

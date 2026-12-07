package io.github.aeradawn.riptide

import java.io.File
import java.io.Writer
import java.util.concurrent.Executors

/**
 * With "Verbose log" on, every diagnostics line is also written to a file, so a long session
 * can be shared in full. verbose.log has everything; the same lines are also split by subject
 * so one can be read without wading through the rest:
 *  - app.log: what the app did (streaming, player, casting, conversion, self-test, heartbeats)
 *  - peers.log: peer connections, piece and block traffic
 *  - torrent.log: everything else libtorrent reports (trackers, DHT, torrent state)
 */
object VerboseLog {
    private const val MAX_BYTES = 50L * 1024 * 1024
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "verbose-log").apply { isDaemon = true } }
    @Volatile var dir: File? = null
    private var out: Writer? = null
    private val parts = HashMap<String, Writer>()
    private var lastPart = "app"
    private var written = 0L
    private var started = false

    val file: File? get() = dir?.let { File(it, "verbose.log") }
    val PARTS = listOf("app", "peers", "torrent")
    fun partFile(name: String): File? = dir?.let { File(it, "$name.log") }

    private val alertNames: Set<String> by lazy {
        runCatching { org.libtorrent4j.alerts.AlertType.values().map { it.name }.toSet() }.getOrDefault(emptySet())
    }

    /** Which split file a line goes to, from its tag ("12:00:00.000 TAG: ..."). */
    private fun partOf(line: String): String {
        val tag = line.substringAfter(' ', "").substringBefore(':', "")
        if (tag.isEmpty() || tag.contains(' ')) return lastPart // a continuation line (stack trace)
        if (tag !in alertNames) return "app"
        return if (tag.startsWith("PEER_") || tag.startsWith("BLOCK_") || tag.startsWith("INCOMING_") ||
            tag in setOf("PIECE_FINISHED", "UNWANTED_BLOCK", "HASH_FAILED", "LSD_PEER", "INVALID_REQUEST", "REQUEST_DROPPED")) "peers" else "torrent"
    }

    fun write(line: String) {
        val d = dir ?: return
        writer.execute {
            runCatching {
                if (out == null) {
                    // A fresh log each time the app starts (and each time it reaches the size
                    // limit). On start, the last session's log is kept as previous.log, so a
                    // crash followed by a relaunch doesn't erase the log of the crash.
                    d.mkdirs()
                    if (!started) {
                        started = true
                        File(d, "verbose.log").takeIf { it.length() > 0 }?.let { prev ->
                            File(d, "previous.log").delete(); prev.renameTo(File(d, "previous.log"))
                        }
                    }
                    File(d, "verbose.1.log").delete()
                    written = 0
                    out = java.io.FileOutputStream(File(d, "verbose.log"), false).bufferedWriter()
                    parts.values.forEach { runCatching { it.close() } }; parts.clear()
                    PARTS.forEach { parts[it] = java.io.FileOutputStream(File(d, "$it.log"), false).bufferedWriter() }
                }
                out!!.write(line); out!!.write("\n")
                lastPart = partOf(line)
                parts[lastPart]?.let { it.write(line); it.write("\n") }
                written += line.length + 1
                if (written > MAX_BYTES) {
                    // At 50 MB, start the files over.
                    out!!.close(); out = null
                    parts.values.forEach { runCatching { it.close() } }; parts.clear()
                }
            }
        }
    }

    /** The whole current log file, after writing out anything still buffered. */
    fun readAll(): String? = runCatching {
        flushNow()
        file?.takeIf { it.exists() }?.readText()
    }.getOrNull()

    /** One of the split files (app, peers, torrent), after writing out anything buffered. */
    fun readPart(name: String): String? = runCatching {
        flushNow()
        partFile(name)?.takeIf { it.exists() }?.readText()
    }.getOrNull()

    private fun flushNow() {
        writer.submit { runCatching { out?.flush() }; parts.values.forEach { runCatching { it.flush() } } }
            .get(10, java.util.concurrent.TimeUnit.SECONDS)
    }

    /** Push buffered lines to disk (called every few seconds while verbose). */
    fun flush() { writer.execute { runCatching { out?.flush() }; parts.values.forEach { runCatching { it.flush() } } } }

    /** Wait until all queued log writes and buffers have reached disk before exporting. */
    fun flushAndWait() { flushNow() }

    /** Stack of a thread, for reports of a stuck UI thread. */
    fun stackOf(t: Thread, max: Int = 40): String =
        t.stackTrace.take(max).joinToString("\n    at ", prefix = "    at ")

    /**
     * Notes in the log when the UI thread stops responding for more than 3 s, with what it
     * was doing (always on: a frozen window is the hardest thing to report otherwise).
     */
    fun watchUiThread(post: (Runnable) -> Unit, uiThread: () -> Thread?) {
        Thread({
            val pong = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            var reported = false
            while (true) {
                post(Runnable { pong.set(System.currentTimeMillis()) })
                runCatching { Thread.sleep(1000) }
                val late = System.currentTimeMillis() - pong.get()
                if (late > 3000 && !reported) {
                    reported = true
                    val t = uiThread()
                    TorrentEngine.note("FREEZE", "UI thread not responding for ${late / 1000}s, it's at:\n" + (t?.let { stackOf(it) } ?: "(unknown)"))
                } else if (late < 1500 && reported) {
                    reported = false
                    TorrentEngine.note("FREEZE", "UI thread responding again")
                }
            }
        }, "ui-watchdog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}

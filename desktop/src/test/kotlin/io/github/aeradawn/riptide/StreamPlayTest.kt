package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.cast.StreamServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plays a real torrent the way the apps do, against the live network (CI: stream-check.yml,
 * STREAM_CHECK=1). Uses Sintel, a freely licensed film seeded by WebTorrent (with a web seed).
 *
 * What it does: opens the stream, reads the start like a player, jumps to the end (index) and
 * back, jumps to the middle the way a seek does, has the player and the TV converter read at
 * the same time, checks a newer player request cuts off the older one, and times the hot paths.
 */
class StreamPlayTest {
    private val torrentUrl = System.getenv("STREAM_CHECK_TORRENT")?.takeIf { it.isNotBlank() } ?: "https://webtorrent.io/torrents/sintel.torrent"

    private fun log(msg: String) = println("[stream-check] $msg")

    private fun loadNative() {
        val jar = System.getProperty("java.class.path").split(File.pathSeparator).firstOrNull { "libtorrent4j-linux" in it }
            ?: error("libtorrent4j-linux not on the test classpath")
        val out = File(System.getProperty("java.io.tmpdir"), "riptide-native").apply { mkdirs() }
        ZipFile(jar).use { z ->
            val e = z.entries().asSequence().first { it.name.endsWith(".so") && "x86_64" in it.name }
            val so = File(out, "libtorrent4j.so")
            z.getInputStream(e).use { i -> so.outputStream().use { i.copyTo(it) } }
            System.setProperty("libtorrent4j.jni.path", so.absolutePath)
            System.load(so.absolutePath)
        }
    }

    private fun get(url: String, from: Long, to: Long, limit: Long = Long.MAX_VALUE, slowMs: Long = 0): Pair<Long, ByteArray> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("Range", "bytes=$from-$to")
        c.readTimeout = 180_000
        val head = ByteArray(64)
        var n = 0L
        c.inputStream.use { input ->
            val buf = ByteArray(64 * 1024)
            while (n < limit) {
                val r = input.read(buf)
                if (r < 0) break
                if (slowMs > 0) Thread.sleep(slowMs)
                if (n < 64) System.arraycopy(buf, 0, head, n.toInt(), minOf(64 - n.toInt(), r))
                n += r
            }
        }
        return n to head
    }

    private fun <T> timed(what: String, maxMs: Long, block: () -> T): T {
        val t0 = System.currentTimeMillis()
        val r = block()
        val ms = System.currentTimeMillis() - t0
        log("$what: ${ms}ms")
        assertTrue(ms < maxMs, "$what took ${ms}ms (limit ${maxMs}ms)")
        return r
    }

    @Test
    fun playsATorrent() {
        if (System.getenv("STREAM_CHECK") != "1") return
        loadNative()
        Settings.init()
        TorrentStore.init()
        TorrentEngine.init()
        val cpu0 = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).processCpuTime

        val bytes = URL(torrentUrl).openStream().use { it.readBytes() }
        val t = TorrentEngine.parseTorrentFile(bytes)
        val files = t.info.files()
        val index = (0 until files.numFiles()).filter { files.filePath(it).substringAfterLast('.').lowercase() in setOf("mp4", "mkv", "webm", "m4v") }
            .maxByOrNull { files.fileSize(it) } ?: error("no video in the torrent")
        log("torrent ${t.info.name()}: playing ${files.filePath(index)} (${files.fileSize(index) / 1_048_576} MB, pieces ${t.info.pieceLength() / 1024} KB)")

        val s = timed("open stream", 120_000) { runBlocking { TorrentEngine.openStream(t, index) } }
        val url = StreamServer.localUrlFor(s)
        val len = s.length

        // 1. The start, like a player opening the file.
        val (n1, head) = timed("first 2 MB", 180_000) { get(url, 0, 2L * 1024 * 1024 - 1) }
        assertTrue(n1 == 2L * 1024 * 1024, "short read at the start: $n1")
        val sig = String(head, 4, 4, Charsets.ISO_8859_1)
        log("header bytes 4..8: '$sig'")
        // 2. The end (MP4 moov / MKV cues), then back to the start.
        timed("last 1 MB", 180_000) { get(url, len - 1024 * 1024, len - 1) }
        timed("back to the start (cached)", 5_000) { get(url, 0, 512 * 1024 - 1) }
        // 3. A seek to the middle: the app asks for the pieces first, then the player reads.
        s.expectSoon(0.5)
        timed("seek to 50% and read 4 MB", 180_000) { get(url, len / 2, len / 2 + 4L * 1024 * 1024 - 1) }
        // 4. Player and TV converter reading at the same time (different lanes) both finish.
        val convertUrl = StreamServer.localUrlFor(s, lane = "convert")
        timed("player at 75% and converter at 25% together", 240_000) {
            val a = Thread { get(url, len * 3 / 4, len * 3 / 4 + 2L * 1024 * 1024 - 1).also { (n, _) -> assertTrue(n == 2L * 1024 * 1024, "player lane cut short: $n") } }
            var convertRead = 0L
            val b = Thread { convertRead = get(convertUrl, len / 4, len / 4 + 2L * 1024 * 1024 - 1).first }
            a.start(); b.start(); a.join(); b.join()
            assertTrue(convertRead == 2L * 1024 * 1024, "converter lane cut short: $convertRead")
        }
        // 5. A newer request from the player cuts off the older one (it stops pulling the download back).
        var older = -1L
        // (Read slowly, like a player with a full buffer, so it can't simply finish first.)
        val first = Thread { older = runCatching { get(url, len / 10, len - 1, slowMs = 50).first }.getOrDefault(-2) }
        first.start()
        Thread.sleep(1500)
        get(url, len / 2, len / 2 + 256 * 1024 - 1)
        first.join(60_000)
        log("older request ended after ${older / 1024} KB of ${(len - len / 10) / 1024} KB")
        assertTrue(!first.isAlive && older in 0 until (len - len / 10), "older player request wasn't cut off")
        // 6. Hot path: reads of downloaded data must cost next to nothing.
        timed("2000 reads of downloaded data", 1_500) { repeat(2000) { s.awaitData(1024L * it % (1024 * 1024), 4096) { false } } }
        timed("stats + piece map x50", 3_000) { repeat(50) { s.stats(); s.pieceMap(160) } }

        val cpuMs = ((java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).processCpuTime - cpu0) / 1_000_000
        log("CPU used: ${cpuMs}ms; ${s.debugState()}")
        TorrentEngine.clearCurrentStream()
    }
}

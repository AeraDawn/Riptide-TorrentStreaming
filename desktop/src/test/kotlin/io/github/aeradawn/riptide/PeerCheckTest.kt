package io.github.aeradawn.riptide

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test

/**
 * Measures candidate test torrents on the live network (CI, PEER_CHECK=1): metadata time, peers,
 * seeds and download speed over a minute of streaming. Used to choose the self-test torrents.
 */
class PeerCheckTest {
    private val tr = "&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce&tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce"
    private val candidates = listOf(
        "notld-1080p" to "magnet:?xt=urn:btih:11ea02584fa6351956f35671962ab46354d99060$tr",
        "notld-2160p" to "magnet:?xt=urn:btih:65fc916711647cfe3a5ab0e3718f776414a5914f$tr",
        "notld-720p" to "magnet:?xt=urn:btih:50b7dafb7137cbecf045f78e8efbe4ac1a90d139$tr",
        "charade-1080p" to "magnet:?xt=urn:btih:099e87036120d8dd3a19fc4147f9294a8ebd8109$tr",
        "hisgirlfriday-1080p" to "magnet:?xt=urn:btih:5d1cd67d7de2c2da4850203aa9e0bbcf8388e2d6$tr",
        "hisgirlfriday-720p" to "magnet:?xt=urn:btih:7b7fd6f6fc54874cafeafc7aebb94c0d43ab522a$tr",
        "sintel-720p" to "magnet:?xt=urn:btih:a779fa758f2229586eebc2e5960eb32fe5659596$tr",
    )

    private fun log(msg: String) = println("[peer-check] $msg")

    @Test
    fun measure() {
        if (System.getenv("PEER_CHECK") != "1") return
        val jar = System.getProperty("java.class.path").split(File.pathSeparator).first { "libtorrent4j-linux" in it }
        val so = File(System.getProperty("java.io.tmpdir"), "riptide-native/libtorrent4j.so").apply { parentFile.mkdirs() }
        ZipFile(jar).use { z -> z.getInputStream(z.entries().asSequence().first { it.name.endsWith(".so") && "x86_64" in it.name }).use { i -> so.outputStream().use { i.copyTo(it) } } }
        System.setProperty("libtorrent4j.jni.path", so.absolutePath); System.load(so.absolutePath)
        Settings.init(); TorrentStore.init(); TorrentEngine.init()
        for ((name, magnet) in candidates) runCatching {
            val t0 = System.currentTimeMillis()
            val t = runBlocking { withTimeout(60_000) { TorrentEngine.fetchMetadata(magnet) } }
            val meta = System.currentTimeMillis() - t0
            val f = t.info.files()
            val idx = (0 until f.numFiles()).filter { f.filePath(it).substringAfterLast('.').lowercase() in setOf("mp4", "mkv", "webm", "m4v") }.maxBy { f.fileSize(it) }
            val s = runBlocking { TorrentEngine.openStream(t, idx) }
            var maxPeers = 0; var maxSeeds = 0; var firstByte = -1L
            val start = System.currentTimeMillis()
            val h = TorrentEngine.handleFor(TorrentStore.hashOf(t.info))
            while (System.currentTimeMillis() - start < 45_000) {
                val st = h?.status()
                maxPeers = maxOf(maxPeers, st?.numPeers() ?: 0)
                maxSeeds = maxOf(maxSeeds, st?.numSeeds() ?: 0)
                if (firstByte < 0 && (st?.totalWantedDone() ?: 0) > 0) firstByte = System.currentTimeMillis() - start
                Thread.sleep(1000)
            }
            val done = h?.status()?.totalWantedDone() ?: 0
            val lists = h?.status()?.let { "swarm: ${it.listPeers()} peers / ${it.listSeeds()} seeds known" } ?: ""
            log("$name: ${f.filePath(idx)} ${f.fileSize(idx) / 1_048_576}MB | metadata ${meta}ms | max ${maxPeers} peers (${maxSeeds} seeds) | $lists | first data ${firstByte}ms | ${done / 1_048_576}MB in 45s (${done / 45 / 1024} KB/s)")
            TorrentEngine.deleteData(TorrentStore.hashOf(t.info))
        }.onFailure { log("$name: FAILED $it") }
    }
}

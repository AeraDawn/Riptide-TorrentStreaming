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
    private val candidates = listOf(
        "webtorrent-sintel" to "magnet:?xt=urn:btih:08ada5a7a6183aae1e09d831df6748d566095a10&dn=Sintel&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&tr=wss%3A%2F%2Ftracker.webtorrent.dev&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F&xs=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2Fsintel.torrent",
        "webtorrent-bbb" to "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F&xs=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2Fbig-buck-bunny.torrent",
        "webtorrent-tos" to "magnet:?xt=urn:btih:209c8226b299b308beaf2b9cd3fb49212dbd13ec&dn=Tears+of+Steel&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F&xs=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2Ftears-of-steel.torrent",
        "webtorrent-cosmos" to "magnet:?xt=urn:btih:c9e15763f722f23e98a29decdfae341b98d53056&dn=Cosmos+Laundromat&tr=udp%3A%2F%2Fexplodie.org%3A6969&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337&ws=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2F&xs=https%3A%2F%2Fwebtorrent.io%2Ftorrents%2Fcosmos-laundromat.torrent",
        "ia-bbb-4k60" to "magnet:?xt=urn:btih:6120ed078e587fb0ffd42e6dafee2c1a767a4a3d&dn=big-buck-bunny-4k-60fps&tr=http%3A%2F%2Fbt1.archive.org%3A6969%2Fannounce&tr=http%3A%2F%2Fbt2.archive.org%3A6969%2Fannounce&xs=https%3A%2F%2Farchive.org%2Fdownload%2Fbig-buck-bunny-4k-60fps%2Fbig-buck-bunny-4k-60fps_archive.torrent",
        "ia-tos" to "magnet:?xt=urn:btih:6017b98802e817efe25792f247dac599b10db96a&dn=Tears-of-Steel&tr=http%3A%2F%2Fbt1.archive.org%3A6969%2Fannounce&tr=http%3A%2F%2Fbt2.archive.org%3A6969%2Fannounce&xs=https%3A%2F%2Farchive.org%2Fdownload%2FTears-of-Steel%2FTears-of-Steel_archive.torrent",
        "ia-bbb-1440" to "magnet:?xt=urn:btih:5340e47c094d0bb65d6371189c9d9f867000fb2f&dn=big-buck-bunny-1440p-60-fps-vp-8&tr=http%3A%2F%2Fbt1.archive.org%3A6969%2Fannounce&tr=http%3A%2F%2Fbt2.archive.org%3A6969%2Fannounce&xs=https%3A%2F%2Farchive.org%2Fdownload%2Fbig-buck-bunny-1440p-60-fps-vp-8%2Fbig-buck-bunny-1440p-60-fps-vp-8_archive.torrent",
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
            val t = runBlocking { withTimeout(90_000) { TorrentEngine.fetchMetadata(magnet) } }
            val meta = System.currentTimeMillis() - t0
            val f = t.info.files()
            val idx = (0 until f.numFiles()).filter { f.filePath(it).substringAfterLast('.').lowercase() in setOf("mp4", "mkv", "webm", "m4v") }.maxBy { f.fileSize(it) }
            val s = runBlocking { TorrentEngine.openStream(t, idx) }
            var maxPeers = 0; var maxSeeds = 0; var firstByte = -1L
            val start = System.currentTimeMillis()
            val h = TorrentEngine.handleFor(TorrentStore.hashOf(t.info))
            while (System.currentTimeMillis() - start < 60_000) {
                val st = h?.status()
                maxPeers = maxOf(maxPeers, st?.numPeers() ?: 0)
                maxSeeds = maxOf(maxSeeds, st?.numSeeds() ?: 0)
                if (firstByte < 0 && (st?.totalWantedDone() ?: 0) > 0) firstByte = System.currentTimeMillis() - start
                Thread.sleep(1000)
            }
            val done = h?.status()?.totalWantedDone() ?: 0
            val lists = h?.status()?.let { "swarm: ${it.listPeers()} peers / ${it.listSeeds()} seeds known" } ?: ""
            log("$name: ${f.filePath(idx)} ${f.fileSize(idx) / 1_048_576}MB | metadata ${meta}ms | max ${maxPeers} peers (${maxSeeds} seeds) | $lists | first data ${firstByte}ms | ${done / 1_048_576}MB in 60s (${done / 60 / 1024} KB/s)")
            TorrentEngine.deleteData(TorrentStore.hashOf(t.info))
        }.onFailure { log("$name: FAILED $it") }
    }
}

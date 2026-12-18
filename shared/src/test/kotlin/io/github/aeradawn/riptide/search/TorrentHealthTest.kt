package io.github.aeradawn.riptide.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/** F3: grades from seeders and whether the swarm can keep up with the file. */
class TorrentHealthTest {
    private fun r(title: String, size: Long, seeders: Int, leechers: Int = 5, magnet: String? = null) =
        TorrentSearch.Result(title, "Site", size, seeders, leechers, null, null, null, magnet)

    private val gb = 1024L * 1024 * 1024

    @Test fun manySeedersSmallEpisodeIsTopGrade() {
        val h = TorrentHealth.of(r("Show.S01E01.1080p.WEB-DL", 2 * gb, 120), null)
        assertTrue(h.grade == "SS" || h.grade == "S", h.toString())
    }

    @Test fun hugeRemuxWithFewSeedersIsLow() {
        // Owner log 12-17 09:00: 29.5 GB 4K remux, 12 seeders, stalled every few seconds.
        val h = TorrentHealth.of(r("Arcane.S01E01.2160p.UHD.BluRay.REMUX", (29.5 * gb).toLong(), 12), null)
        assertTrue(TorrentHealth.GRADES.indexOf(h.grade) >= TorrentHealth.GRADES.indexOf("C"), h.toString())
        assertTrue("too slow" in h.why, h.why)
        assertTrue(h.warn != null && h.warn!! in h.why, h.toString())
    }

    @Test fun live4kEpisodeWithGoodSwarmIsHigh() {
        // Owner logs 12-17: GoT 4K episode, 31 seeders, played without stalls.
        val h = TorrentHealth.of(r("Game.of.Thrones.S04E01.2160p", (10.5 * gb).toLong(), 500), TorrentHealth.Live(31, 4, 900))
        assertEquals(31, h.seeders)
        assertTrue(TorrentHealth.GRADES.indexOf(h.grade) <= TorrentHealth.GRADES.indexOf("A"), h.toString())
        assertTrue(h.live)
    }

    @Test fun liveCountBeatsTheSite() {
        val h = TorrentHealth.of(r("Film.2020.1080p", 3 * gb, 900), TorrentHealth.Live(0, 0, 10))
        assertEquals("F", h.grade)
    }

    @Test fun unknownSeeders() {
        assertEquals("?", TorrentHealth.of(r("Film.2020.1080p", 3 * gb, -1), null).grade)
    }

    @Test fun gradeOrder() {
        assertEquals(listOf("SS", "S", "A+", "A", "B", "C", "D", "F"), listOf(1.0, 0.93, 0.88, 0.81, 0.7, 0.55, 0.35, 0.1).map { TorrentHealth.gradeFor(it) })
    }

    @Test fun hashesAndTrackers() {
        val hex = "c9e15763f722f23e98a29decdfae341b98d53056"
        val m = "magnet:?xt=urn:btih:$hex&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Fprivate.example%3A80%2Fabcdef0123456789abcdef%2Fannounce&tr=https%3A%2F%2Fx.org%2Fannounce"
        val res = r("x", 1, 1, magnet = m)
        assertEquals(hex, TorrentHealth.hashOf(res))
        assertEquals(listOf("udp://tracker.opentrackr.org:1337/announce"), TorrentHealth.udpTrackers(res))
        // Base32 form of the same hash.
        assertEquals(hex, TorrentHealth.hashOf(r("x", 1, 1, magnet = "magnet:?xt=urn:btih:ZHQVOY7XELZD5GFCTXWN7LRUDOMNKMCW")))
    }

    private val mag = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&tr=udp%3A%2F%2Ftracker.example.org%3A1337%2Fannounce"

    @Test fun privateSourcesAreNeverChecked() {
        // Owner: a private torrent's health never comes from public trackers or the DHT.
        val pub = setOf("site")
        assertTrue(TorrentHealth.mayCheck(r("A", 1, 5, magnet = mag), pub))
        assertFalse(TorrentHealth.mayCheck(r("A", 1, 5, magnet = mag), emptySet()))              // unknown source = private
        assertFalse(TorrentHealth.mayCheck(r("A", 1, 5, magnet = mag).copy(cookie = "uid=1"), pub)) // logged-in site
        assertFalse(TorrentHealth.mayCheck(r("A", 1, 5, magnet = null), pub))                     // .torrent only
        val withKey = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&tr=https%3A%2F%2Ftracker.example.org%2Fa1b2c3d4e5f6a7b8c9d0%2Fannounce"
        assertFalse(TorrentHealth.mayCheck(r("A", 1, 5, magnet = withKey), pub))                  // passkey tracker
    }

    @Test fun dhtCountStandsInForMissingScrape() {
        val h = TorrentHealth.of(r("Show S01E01 1080p WEB-DL x264-GRP", 1_500_000_000L, -1, magnet = mag), TorrentHealth.Live(-1, -1, -1, dhtPeers = 40, scraped = false))
        assertEquals(20, h.seeders)
        assertTrue(h.live)
    }
}

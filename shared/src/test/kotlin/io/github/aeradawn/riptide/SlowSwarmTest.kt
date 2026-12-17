package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P53: telling when a swarm can't keep up, and how much to buffer first. */
class SlowSwarmTest {
    private val mb = 1024.0 * 1024

    @Test fun keepsUpIsFine() =
        assertNull(SlowSwarm.assess(2_000_000_000L, 50 * 60_000L, 0, 1.0 * mb, 0)) // needs ~0.64 MB/s

    @Test fun arcaneRemuxIsSlow() {
        // 29.5 GB, 41 min, 2 MB/s from the swarm (owner log 12-17).
        val v = assertNotNull(SlowSwarm.assess(29_500_000_000L, 41 * 60_000L, 0, 2 * mb, 0))
        assertTrue(v.bitrate > 11 * mb)
        assertTrue(v.keepsUp < 0.2)
        assertTrue(v.waitSec > 3600)
    }

    @Test fun enoughOnDiskMeansNoWait() {
        val v = assertNotNull(SlowSwarm.assess(3_000_000_000L, 50 * 60_000L, 40 * 60_000L, 0.5 * mb, 3_000_000_000L))
        assertEquals(0L, v.waitSec)
    }

    @Test fun meterAverages() {
        val m = SlowSwarm.Meter(3)
        m.add(1); m.add(2); m.add(3); m.add(6)
        assertTrue(m.ready)
        assertEquals(11.0 / 3, m.average)
    }
}

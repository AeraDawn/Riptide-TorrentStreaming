package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertTrue

/** D7: the per-playback summary line, from lines shaped like the owner's 12-17 log. */
class PlaybackSummaryTest {
    private fun run(vararg lines: String): String {
        val p = VerboseLog.Playback(1, "5c2f80a9", "GoT S03E09", "05:14:12", java.io.File("unused"), java.io.StringWriter())
        lines.forEach { p.see(it) }
        return p.summary()
    }

    @Test fun cleanResume() {
        val s = run(
            "05:14:12.225 STREAM: resume: header 8515..8515 and end 8793..8793 by exact bytes only, then the resume spot",
            "05:14:12.234 PLAYER: state buffering @736929ms",
            "05:14:22.110 PLAYER: state ready @736929ms",
            "05:14:22.110 PLAYER: playing=true @736932ms",
            "05:14:31.335 STREAM: kick-start: piece 8584 only from 2196 MB into the file (exact bytes ahead, P26c)",
            "05:16:56.447 PLAYER: playing=false @891061ms",
        )
        assertTrue("opened → playing 9.9 s" in s, s)
        assertTrue("played 2m34s" in s, s)
        assertTrue("1 exact kick-start(s) after playing" in s, s)
        assertTrue("no stalls" in s, s)
    }

    @Test fun jumpIsNotAStall() {
        val s = run(
            "10:00:00.000 PLAYER: state buffering @0ms",
            "10:00:04.000 PLAYER: state ready @0ms",
            "10:00:04.000 PLAYER: playing=true @0ms",
            "10:00:10.000 PLAYER: jump 6000→90000ms reason=1",
            "10:00:10.010 PLAYER: state buffering @90000ms",
            "10:00:12.510 PLAYER: state ready @90000ms",
            "10:00:20.000 PLAYER: state buffering @97500ms",
            "10:00:28.400 PLAYER: state ready @97500ms",
        )
        assertTrue("1 jump(s), ready in 2.5 s" in s, s)
        assertTrue("1 stall(s), 8.4 s total: 10:00:20.000 8.4 s" in s, s)
    }

    @Test fun pastMidnight() {
        val s = run(
            "23:59:59.000 PLAYER: state buffering @0ms",
            "00:00:02.000 PLAYER: state ready @0ms",
            "00:00:02.000 PLAYER: playing=true @0ms",
        )
        assertTrue("opened → playing 3.0 s" in s, s)
    }

    @Test fun smoothness() {
        val s = run(
            "06:39:48.788 PLAYER: state ready @147044ms",
            "06:39:48.788 PLAYER: playing=true @147053ms",
            "06:39:58.800 PLAYER: smoothness 10s: shown=240 dropped=0 skipped=0 lead=21.0 ms underruns=0 heat=light screen=120Hz video=23.976fps @157000ms",
            "06:40:08.800 PLAYER: smoothness 10s: shown=231 dropped=9 skipped=2 lead=3.5 ms underruns=1 heat=moderate screen=120Hz video=23.976fps @167000ms",
        )
        assertTrue("frames: 9 dropped, 2 skipped · 1 audio underrun(s) · heat up to moderate" in s, s)
    }
}

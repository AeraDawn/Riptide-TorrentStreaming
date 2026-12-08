package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnimeOrderTest {
    // Listing of 20 episodes; 8 is a special the pack leaves out and numbers past.
    private val words = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel", "India", "Juliet",
        "Kilo", "Lima", "Mike", "November", "Oscar", "Papa", "Quebec", "Romeo", "Sierra", "Tango")
    private val titles = words.mapIndexed { i, w -> if (i == 7) "Crossover Special Adventure" else "The Grand Voyage of $w" }

    private fun video(n: Int, title: String?) = VideoEntity(
        infoHash = "pack", fileIndex = n, path = "Show/Show - ${"%03d".format(n)}${title?.let { " - $it" } ?: ""} [1080p].mkv",
        size = 1, mediaId = 1, episode = n,
    )

    @Test fun shiftedPackIsMoved() {
        // Files 1–7 match; from file 8 on, each holds the listing's next episode.
        val vids = (1..19).map { n -> video(n, titles[if (n < 8) n - 1 else n]) }
        val steps = AnimeOrder.shifts(vids, titles)["pack"]!!
        assertEquals(listOf(AnimeOrder.Step(8, 1)), steps)
        assertEquals(7, AnimeOrder.shifted(steps, vids[6]))
        assertEquals(9, AnimeOrder.shifted(steps, vids[7]))
    }

    @Test fun listingOrderPackIsLeftAlone() {
        val vids = (1..20).filter { it != 8 }.map { n -> video(n, titles[n - 1]) }
        assertTrue(AnimeOrder.shifts(vids, titles).isEmpty())
    }

    @Test fun noTitlesNoShift() {
        val vids = (1..19).map { video(it, null) }
        assertTrue(AnimeOrder.shifts(vids, titles).isEmpty())
    }
}

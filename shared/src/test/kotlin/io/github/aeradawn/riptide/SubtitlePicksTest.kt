package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.SubtitlePicks.Pick
import io.github.aeradawn.riptide.SubtitlePicks.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubtitlePicksTest {
    private val tracks = listOf(Track("eng", "Signs"), Track("eng", "Full"), Track("spa", null), Track("eng", null))

    @Test fun sameLabelAndLanguage() = assertEquals(1, SubtitlePicks.match(Pick(false, "eng", "Full", 0), tracks))
    @Test fun samePlaceWhenNoLabel() = assertEquals(3, SubtitlePicks.match(Pick(false, "eng", null, 3), tracks))
    @Test fun placeMovedFallsBackToLanguage() = assertEquals(2, SubtitlePicks.match(Pick(false, "spa", null, 0), tracks))
    @Test fun offMatchesNothing() = assertNull(SubtitlePicks.match(Pick(true, null, null, -1), tracks))
    @Test fun goneTrack() = assertNull(SubtitlePicks.match(Pick(false, "fre", "French", 5), tracks))

    @Test fun twoTracksWithTheSameNameKeepTheOnePicked() {
        // Owner log 12-17 09:17 (Arcane): two "English" tracks; the second one picked must stay picked.
        val tracks = listOf(SubtitlePicks.Track("en", "English"), SubtitlePicks.Track("en", "English"), SubtitlePicks.Track("ar", "العربية"))
        kotlin.test.assertEquals(1, SubtitlePicks.match(SubtitlePicks.Pick(false, "en", "English", 1), tracks))
        kotlin.test.assertEquals(0, SubtitlePicks.match(SubtitlePicks.Pick(false, "en", "English", 0), tracks))
    }
}

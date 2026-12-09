package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.SubtitleChoice.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubtitleChoiceTest {
    @Test fun partialLabels() {
        for (l in listOf("Signs", "Signs & Songs", "S&S", "English [Songs]", "Forced", "signs/songs")) assertTrue(SubtitleChoice.isPartial(l), l)
        for (l in listOf("English", "Full", "Full (with songs)", "Dialogue", "Designs")) assertFalse(SubtitleChoice.isPartial(l), l)
        assertTrue(SubtitleChoice.isPartial("English", forced = true))
    }

    private val signs = Track("en", "Signs & Songs")
    private val full = Track("en", "Full")
    private val plain = Track("en", "English")
    private val ass = Track("en", "English", ass = true)

    @Test fun signsPickedSwapsToFull() = assertEquals(1, SubtitleChoice.better(listOf(signs, full), 0, "en", true, true)?.first)
    @Test fun offKeepsTheDefault() = assertNull(SubtitleChoice.better(listOf(signs, full), 0, "en", false, true))
    @Test fun fullLabelWins() = assertEquals(1, SubtitleChoice.better(listOf(plain, full), 0, "en", true, false)?.first)
    @Test fun assBeatsFullLabel() = assertNull(SubtitleChoice.better(listOf(ass, full), 0, "en", true, true))
    @Test fun keepsFullPick() = assertNull(SubtitleChoice.better(listOf(full, signs), 0, "en", true, true))
    @Test fun noneShowingPicksLanguage() = assertEquals(2, SubtitleChoice.better(listOf(signs, Track("es", "Spanish"), plain), null, "eng", true, false)?.first)
    @Test fun noFullStays() = assertNull(SubtitleChoice.better(listOf(signs, Track("en", "Songs")), 0, "en", true, true))
}

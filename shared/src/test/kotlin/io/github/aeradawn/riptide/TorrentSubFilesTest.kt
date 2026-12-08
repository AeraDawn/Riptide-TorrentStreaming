package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.TorrentSubFiles.SubFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TorrentSubFilesTest {
    private val srt = SubFile(File("Show.S01E01.eng.srt"), "eng srt", "en")
    private val ass = SubFile(File("Show.S01E01.eng.ass"), "eng ass", "en")
    private val spa = SubFile(File("Show.S01E01.spa.srt"), "spa", "es")

    @Test fun sameLanguageAcrossCodes() {
        assertTrue(TorrentSubFiles.sameLanguage("en", "eng"))
        assertTrue(TorrentSubFiles.sameLanguage("English", "en"))
        assertFalse(TorrentSubFiles.sameLanguage("en", "es"))
        assertFalse(TorrentSubFiles.sameLanguage(null, "en"))
    }

    @Test fun prefersAss() = assertEquals(ass, TorrentSubFiles.best(listOf(srt, ass, spa), "en", preferAss = true))
    @Test fun firstWithoutPreference() = assertEquals(srt, TorrentSubFiles.best(listOf(srt, ass, spa), "en", preferAss = false))
    @Test fun noneInLanguage() = assertNull(TorrentSubFiles.best(listOf(spa), "en", preferAss = true))

    @Test fun animeLanguages() {
        val s = AppSettings(audioLanguage = "en", subtitleLanguage = "en", subtitlesOn = false, animeAudioLanguage = "ja", animeSubtitles = "ON")
        assertEquals(AppSettings.Languages("ja", "en", true), s.languagesFor(anime = true))
        assertEquals(AppSettings.Languages("en", "en", false), s.languagesFor(anime = false))
    }
}

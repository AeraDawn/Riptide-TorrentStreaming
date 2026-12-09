package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameParserTest {
    @Test fun episodeFile() {
        val p = NameParser.parse("Over.The.Garden.Wall.S01E01.The.Old.Grist.Mill.1080p.BluRay.x265-iVy.mkv")
        assertEquals("Over The Garden Wall", p.title)
        assertEquals(1, p.season)
        assertEquals(1, p.episode)
    }

    @Test fun seasonPackWithYear() {
        val p = NameParser.parse("Over The Garden Wall (2014) S01 1080p BluRay 10bit EAC3 2 0 x265-iVy")
        assertEquals("Over The Garden Wall", p.title)
        assertEquals(2014, p.year)
        assertEquals(1, p.season)
        assertNull(p.episode)
    }

    @Test fun movieWithYear() {
        val p = NameParser.parse("You Can See Everything 2026 1080p WEBRip 10Bit DDP5 1 x265-NeoNoir")
        assertEquals("You Can See Everything", p.title)
        assertEquals(2026, p.year)
        assertNull(p.season)
    }

    @Test fun leadingYearIsPartOfTitle() {
        val p = NameParser.parse("2001 A Space Odyssey 1968 1080p BluRay")
        assertEquals("2001 A Space Odyssey", p.title)
        assertEquals(1968, p.year)
    }

    @Test fun alternativeEpisodeStyles() {
        assertEquals(3 to 12, NameParser.parse("Show.Name.3x12.HDTV").let { it.season to it.episode })
        assertEquals(2 to null, NameParser.parse("Show Name Season 2 Complete").let { it.season to it.episode })
    }

    @Test fun releaseGroupPrefixIsDropped() {
        assertEquals("Some Anime", NameParser.parse("[SubGroup] Some Anime - E05 [1080p].mkv").title)
    }

    @Test fun videoExtensions() {
        assertTrue(NameParser.isVideo("a.MKV"))
        assertTrue(NameParser.isVideo("dir/b.mp4"))
        assertFalse(NameParser.isVideo("c.srt"))
        assertFalse(NameParser.isVideo("noextension"))
    }

    @Test fun normalize() {
        assertEquals("fastandfurious", NameParser.normalize("The Fast & Furious"))
        assertEquals(NameParser.normalize("Rosé Pine"), NameParser.normalize("rosé pine"))
    }

    @Test fun animeDashNumbering() {
        val p = NameParser.parse("[Erai-raws] Death Note - 01 [1080p][Multiple Subtitle][BCE68CE7].mkv")
        assertEquals("Death Note", p.title)
        assertEquals(1, p.episode)
        val q = NameParser.parse("[SubsPlease] Shingeki no Kyojin - 87v2 (1080p) [A1B2C3D4].mkv")
        assertEquals("Shingeki no Kyojin", q.title)
        assertEquals(87, q.episode)
    }

    @Test fun animeEpisodesNumberedLikeResolutions() {
        for (n in listOf(480, 576, 720, 1080)) {
            val p = NameParser.parse("[SubsPlease] One Piece - $n (1080p) [A1B2C3D4].mkv")
            assertEquals("One Piece", p.title)
            assertEquals(n, p.episode)
        }
        assertEquals(720, NameParser.parse("[Group] One Piece 720 [480p].mkv").episode)
        assertEquals("One Piece", NameParser.parse("One Piece - 1080 [1920x1080].mkv").title)
    }

    @Test fun animeSeasonAndFormats() {
        val p = NameParser.parse("Death Note - 01x01 - Rebirth.mkv")
        assertEquals("Death Note", p.title)
        assertEquals(1, p.season)
        assertEquals(1, p.episode)
        val q = NameParser.parse("[Group] Kimetsu no Yaiba 2nd Season - 05 [720p].mkv")
        assertEquals(2, q.season)
        assertEquals(5, q.episode)
        val r = NameParser.parse("[Group] Mushishi 12 [BD 1080p].mkv")
        assertEquals("Mushishi", r.title)
        assertEquals(12, r.episode)
    }

    @Test fun animeBatchFolder() {
        val p = NameParser.parse("[Erai-raws] Death Note - 01 ~ 37 [1080p][Multiple Subtitle]")
        assertEquals("Death Note", p.title)
    }

    @Test fun hyphensAsSpaces() {
        val p = NameParser.parse("death-note_1080p_2007")
        assertEquals("death note", p.title)
        assertEquals(2007, p.year)
    }

    /** A lone file with a clear episode mark joins a show; a bare trailing number doesn't. */
    @Test fun episodeMarks() {
        assertTrue(NameParser.parse("[SubsPlease] One Piece - 1117 (1080p) [F74089F4].mkv").marked)
        assertTrue(NameParser.parse("Show.S01E02.1080p.mkv").marked)
        assertTrue(NameParser.parse("Show Ep 5.mkv").marked)
        assertFalse(NameParser.parse("[Grp] Ocean's 11.mkv").marked)
        assertFalse(NameParser.parse("Carol 2015 1080p BluRay.mkv").marked)
    }
}

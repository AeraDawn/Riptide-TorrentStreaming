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
}

package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.AdultFilter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdultFilterTest {
    @Test fun pornIsRecognised() {
        assertTrue(AdultFilter.isAdultCategory("6000"))
        assertTrue(AdultFilter.isAdultCategory("XXX / Video"))
        assertTrue(AdultFilter.isAdultTitle("Brazzers.24.11.05.Some.Name.XXX.1080p"))
        assertTrue(AdultFilter.isAdultTitle("Some Studio Gangbang Compilation 720p"))
    }

    @Test fun adultRatedFilmsAreKept() {
        listOf(
            "Sex Education S04 1080p", "Sex and the City 2008 1080p", "Basic Instinct 1992 Uncut 1080p",
            "Eyes Wide Shut 1999", "Fifty Shades of Grey 2015 Unrated", "xXx 2002 1080p BluRay",
            "xXx Return of Xander Cage 2017", "Euphoria S02 1080p", "Hardcore Henry 2015", "Boogie Nights 1997",
        ).forEach { assertFalse(AdultFilter.isAdultTitle(it), it) }
        assertFalse(AdultFilter.isAdultCategory("Movies / HD"))
        assertFalse(AdultFilter.isAdultCategory("2040"))
    }
}

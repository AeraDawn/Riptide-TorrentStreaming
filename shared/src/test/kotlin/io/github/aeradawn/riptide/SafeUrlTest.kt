package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.SiteSearch
import kotlin.test.Test
import kotlin.test.assertEquals

class SafeUrlTest {
    @Test fun oddCharactersAreEncoded() {
        assertEquals("https://apibay.org/q.php?q=the%20matrix&cat=200,205", SiteSearch.safeUrl(" https://apibay.org/q.php?q=the matrix&cat=200,205\n"))
        assertEquals("https://x.org/s?q=%22a%22%7Cb%C3%A9", SiteSearch.safeUrl("https://x.org/s?q=\"a\"|bé"))
        assertEquals("https://x.org/s?q=a%20b", SiteSearch.safeUrl("https://x.org/s?q=a%20b"))
    }
}

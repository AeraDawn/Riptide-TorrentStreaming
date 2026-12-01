package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.ResultParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResultParserTest {
    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)

    private val table = """
        <html><body>
        <table class="list">
          <tr><th>Name</th><th>Size</th><th>SE</th><th>LE</th></tr>
          <tr><td><a href="/t/1">Big Buck Bunny 1080p</a> <a href="magnet:?xt=urn:btih:$hashA&dn=Big+Buck+Bunny">m</a></td>
              <td>1.5 GB</td><td>120</td><td>4</td></tr>
          <tr><td><a href="/t/2">Big Buck Bunny 720p</a> <a href="magnet:?xt=urn:btih:$hashB&dn=Big+Buck+Bunny+720p">m</a></td>
              <td>700 MB</td><td>30</td><td>1</td></tr>
        </table></body></html>
    """.trimIndent()

    @Test fun readsTableRows() {
        val rows = ResultParser.parse(table, "https://example.org/search", query = "big buck bunny")
        assertEquals(2, rows.size)
        assertTrue(rows[0].magnet!!.contains(hashA))
        assertTrue(rows[0].title.contains("Big Buck Bunny"))
        assertEquals(120, rows[0].seeders)
        assertTrue(rows[0].size in 1_500_000_000L..1_700_000_000L, "size ${rows[0].size}")
    }

    @Test fun decodesEntities() {
        assertEquals("Tom & Jerry <1>", ResultParser.decode("Tom &amp; Jerry &lt;1&gt;"))
    }

    @Test fun recognisesMagnets() {
        assertTrue(ResultParser.isMagnet("MAGNET:?xt=urn:btih:$hashA"))
    }

    @Test fun pageWithoutResultsGivesNothing() {
        assertEquals(emptyList(), ResultParser.parse("<html><body><p>No results</p></body></html>", "https://example.org/"))
    }
}

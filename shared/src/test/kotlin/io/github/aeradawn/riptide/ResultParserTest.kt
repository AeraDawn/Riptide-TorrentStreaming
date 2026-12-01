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

    @Test fun aggregatorSourceLinksAreNotTitles() {
        val html = """
            <table><tr><th>Title</th><th>Size</th><th>Seeders</th><th>Source</th></tr>
            ${(1..5).joinToString("") { i -> """
              <tr><td><a href="magnet:?xt=urn:btih:${"%040d".format(i)}&dn=Big+Buck+Bunny+$i">Big Buck Bunny $i 1080p</a></td>
                  <td>1.${i} GB</td><td>${10 * i}</td><td><a href="https://othersite.to/torrent/$i">othersite.to</a></td></tr>""" }}
            </table>
        """.trimIndent()
        val rows = ResultParser.parse(html, "https://aggregator.example/search?q=bunny", query = "bunny")
        assertEquals(5, rows.size)
        assertTrue(rows.all { it.title.startsWith("Big Buck Bunny") }, rows.map { it.title }.toString())
    }

    @Test fun siteNames() {
        assertTrue(ResultParser.looksLikeSiteName("example.to", null, "https://a.org/"))
        assertTrue(ResultParser.looksLikeSiteName("Othersite", "https://othersite.to/x", "https://a.org/"))
        assertTrue(!ResultParser.looksLikeSiteName("Big Buck Bunny 1080p", "https://othersite.to/x", "https://a.org/"))
        assertTrue(!ResultParser.looksLikeSiteName("Details", "https://a.org/t/1", "https://a.org/"))
    }

    @Test fun nameOnTheMagnetLinkWinsOverSourceSite() {
        val html = """
            <table>${(1..5).joinToString("") { i -> """
              <tr data-id="$i"><td><a href="/browse/2000000/1">TV</a> / <a href="/browse/2001000/1">HD</a></td>
                <td><a title="Some.Show.S01.1080p.WEB-GROUP$i ..." href="magnet:?xt=urn:btih:${"%040d".format(i)}&dn=Some.Show.S01.1080p.WEB-GROUP$i&tr=x">Some.Show.S01.1080p.WEB-GROUP$i ...</a>
                  <a href="magnet:?xt=urn:btih:${"%040d".format(i)}&dn=Some.Show.S01.1080p.WEB-GROUP$i"></a></td>
                <td>1.${i} GB</td><td>2025-11-0$i</td><td>${100 - i}</td><td>$i</td>
                <td><a href="https://www.sourcesite.org/description.php?id=$i" target="_blank">Source Site</a></td></tr>""" }}
            </table>
        """.trimIndent()
        val rows = ResultParser.parse(html, "https://aggregator.example/search/show/0/1/seeders", query = "some show")
        assertEquals(5, rows.size)
        assertTrue(rows.all { it.title.startsWith("Some.Show.S01.1080p.WEB-GROUP") && !it.title.endsWith("...") }, rows.map { it.title }.toString())
    }

    @Test fun linkLabelsAreNotTitles() {
        val html = """<table>${(1..5).joinToString("") { i -> """
            <tr><td>Film $i</td><td><a href="magnet:?xt=urn:btih:${"%040d".format(i)}&dn=Film+$i">(magnet link)</a></td>
            <td><a href="/torrents/film-$i.torrent">(torrent file)</a></td></tr>""" }}</table>"""
        val rows = ResultParser.parse(html, "https://example.org/free")
        assertTrue(rows.isNotEmpty() && rows.none { it.title.contains("torrent file") || it.title.contains("magnet link") }, rows.map { it.title }.toString())
    }
}

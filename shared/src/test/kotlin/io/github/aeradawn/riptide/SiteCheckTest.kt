package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.SiteSearch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/**
 * Live check of automatic site setup against real, legal torrent sites. Needs the network, so
 * it only runs when SITE_CHECK=1 (the "Site check" CI workflow); it reports, it doesn't fail.
 */
class SiteCheckTest {
    private val sites = listOf(
        "academictorrents.com" to "imagenet",
        "linuxtracker.org" to "ubuntu",
        "fosstorrents.com" to "debian",
        "www.legittorrents.info" to "linux",
        "publicdomaintorrents.info" to "night",
        "bt.etree.org" to "grateful",
        "distrowatch.com/dwres.php?resource=bittorrent" to "debian",
        "webtorrent.io/free-torrents" to "sintel",
        "torrent.fedoraproject.org" to "workstation",
        "https://academictorrents.com/browse.php?search=mnist" to "mnist",
        "www.archive.org" to "night of the living dead",
        "cdimage.debian.org/debian-cd/current/amd64/bt-dvd/" to "debian",
        "torrent.ubuntu.com" to "ubuntu",
        "www.linuxtracker.org/index.php?page=torrents&search=fedora" to "fedora",
    )

    @Test fun liveSites() {
        if (System.getenv("SITE_CHECK") != "1") return
        val only = System.getenv("SITE_CHECK_ONLY").orEmpty()
        // Extra sites for one run, not kept in the code: "address|word;address|word".
        val extra = System.getenv("SITE_CHECK_EXTRA").orEmpty().split(';').mapNotNull { e ->
            e.split('|').takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0].trim() to it[1].trim() }
        }
        val summary = mutableListOf<String>()
        for ((address, word) in (sites + extra).filter { only.isBlank() || only in it.first }) {
            // "def:<id>": a community site definition instead of automatic setup.
            if (address.startsWith("def:")) {
                val id = address.removePrefix("def:")
                println("\n================ definition $id  (test “$word”) ================")
                val entry = runCatching { runBlocking { io.github.aeradawn.riptide.search.Definitions.all() }.firstOrNull { it.id == id } }
                    .onFailure { println("LIST FAILED: $it"); it.printStackTrace(System.out) }.getOrNull()
                if (entry == null) { summary += "%-50s no such definition".format(address); continue }
                val site = SiteSearch.Site("t", entry.name, "DEF", entry.links.first(), definition = id)
                val log = mutableListOf<String>(); SiteSearch.traceAll = log
                val hits = runCatching { runBlocking { SiteSearch.search(site, word) } }
                SiteSearch.traceAll = null
                log.forEach { println("  LOG  $it") }
                hits.onFailure { println("FAILED: $it"); it.printStackTrace(System.out) }
                hits.getOrNull()?.take(8)?.forEach {
                    println("  HIT  ${it.title} | ${it.size}B | S${it.seeders} | ${if (it.magnet != null) "magnet" else if (it.downloadUrl != null) "torrent" else "-"}")
                }
                summary += "%-50s %4s results  DEF".format(address, hits.getOrNull()?.size?.toString() ?: "ERR")
                continue
            }
            println("\n================ $address  (test “$word”) ================")
            val t0 = System.currentTimeMillis()
            val d = runCatching { runBlocking { SiteSearch.detect(address, word) } }
            d.onFailure { println("CRASHED: $it"); it.printStackTrace(System.out) }
            d.getOrNull()?.let { r ->
                r.log.forEach { println("  LOG  $it") }
                // SITE_CHECK_DUMP=1: the HTML of the first result row, to see why a field reads wrong.
                if (System.getenv("SITE_CHECK_DUMP") == "1") r.site?.let { site ->
                    runCatching {
                        val html = SiteSearch.fetchFull(site.url.replace("{query}", java.net.URLEncoder.encode(word, "UTF-8").replace("+", "%20")), site.cookie).text
                        val i = html.indexOf("magnet:?").takeIf { it >= 0 } ?: html.indexOf(".torrent")
                        if (i >= 0) {
                            val start = html.lastIndexOf("<tr", i).takeIf { it >= 0 && i - it < 4000 } ?: (i - 1500).coerceAtLeast(0)
                            println("  DUMP " + html.substring(start, minOf(html.length, start + 3500)).replace("\n", " "))
                        }
                    }
                }
                r.site?.let { site ->
                    runCatching { runBlocking { SiteSearch.search(site, word) } }.getOrNull()?.take(8)?.forEach {
                        println("  HIT  ${it.title} | ${it.size}B | S${it.seeders} | ${if (it.magnet != null) "magnet" else if (it.downloadUrl != null) "torrent" else "-"}")
                    }
                }
                r.requests.forEach { println("  REQ  $it") }
                println("  RESULT ${r.results} via ${r.site?.type} ${r.site?.url}")
                summary += "%-50s %4d results  %-6s %s  (%ds)".format(address, r.results, r.site?.type ?: "-", r.site?.url ?: "-", (System.currentTimeMillis() - t0) / 1000)
            } ?: run { summary += "%-50s CRASHED".format(address) }
        }
        println("\n================ SUMMARY ================")
        summary.forEach(::println)
    }
}

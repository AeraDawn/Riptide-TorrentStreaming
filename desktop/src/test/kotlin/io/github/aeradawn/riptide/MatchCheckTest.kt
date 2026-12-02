package io.github.aeradawn.riptide

import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** Live metadata matching for tricky names (CI, MATCH_CHECK=1). */
class MatchCheckTest {
    @Test
    fun matches() {
        if (System.getenv("MATCH_CHECK") != "1") return
        Settings.init()
        val names = listOf(
            "[Erai-raws] Death Note - 01 ~ 37 [1080p][Multiple Subtitle]",
            "[Erai-raws] Death Note - 01 [1080p][Multiple Subtitle][BCE68CE7].mkv",
            "death-note_1080p_2007",
            "Death Note - 01x01 - Rebirth.mkv",
            "[SubsPlease] Shingeki no Kyojin - 87 (1080p) [A1B2C3D4].mkv",
            "[Judas] Kimetsu no Yaiba (Season 2) [1080p][HEVC x265 10bit][Multi-Subs]",
            "Sen to Chihiro no Kamikakushi (2001) [1080p]",
        )
        for (n in names) {
            val p = NameParser.parse(n)
            val kind = if (p.episode != null || p.season != null) Kind.SHOW else Kind.MOVIE
            val r = runCatching { runBlocking { Metadata.bestMatch(p.title, kind, p.year) } }
            println("[match-check] '$n' -> title='${p.title}' year=${p.year} S=${p.season} E=${p.episode} kind=$kind => ${r.getOrNull()?.let { "${it.title} (${it.year}) ${it.id}" } ?: "NO MATCH ${r.exceptionOrNull() ?: ""}"}")
        }
    }
}

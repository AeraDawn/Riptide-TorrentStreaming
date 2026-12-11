package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.search.EpisodeFinder
import io.github.aeradawn.riptide.search.EpisodeFinder.Pack
import io.github.aeradawn.riptide.search.ReleaseInfo
import io.github.aeradawn.riptide.search.TorrentSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeFinderTest {
    // One Piece (1999): numbered straight through by its releases; S01 has 61 episodes here.
    private val wanted99 = (1..61).map { 1 to it } + (1..20).map { 2 to it }
    private val anime = EpisodeFinder.Target(
        titles = listOf("One Piece"),
        wanted = wanted99,
        absolute = wanted99.withIndex().associate { (i, se) -> se to i + 1 },
        anime = true,
        seasonSizes = mapOf(1 to 61, 2 to 20),
        year = 1999,
        rivals = listOf(2023),
    )
    // One Piece (2023), the live-action remake.
    private val remake = EpisodeFinder.Target(
        titles = listOf("One Piece"),
        wanted = (1..8).map { 1 to it },
        seasonSizes = mapOf(1 to 8),
        year = 2023,
        rivals = listOf(1999),
    )

    @Test fun theAnimeIsNotTheRemake() {
        assertNotNull(EpisodeFinder.match(anime, "[Erai-raws] One Piece - 0050 [1080p][Multiple Subtitle]"))
        assertNull(EpisodeFinder.match(anime, "One.Piece.2023.S01E01.1080p.NF.WEB-DL.DDP5.1.x264"))
        assertNull(EpisodeFinder.match(anime, "One Piece (2023) Season 1 1080p WEB"))
    }

    @Test fun theRemakeNeedsItsYear() {
        assertNotNull(EpisodeFinder.match(remake, "One.Piece.2023.S01E01.1080p.NF.WEB-DL.DDP5.1.x264"))
        assertNull(EpisodeFinder.match(remake, "One Piece S01E01 1080p"))
        assertNull(EpisodeFinder.match(remake, "One Piece (1999) S01E01"))
    }

    @Test fun packsAreTold() {
        assertEquals(Pack.EPISODE, EpisodeFinder.match(anime, "[SubsPlease] One Piece - 0012 (1080p)")?.pack)
        assertEquals(Pack.BATCH, EpisodeFinder.match(anime, "[Judas] One Piece 001-061 [Batch] 1080p")?.pack)
        assertEquals(Pack.SEASON, EpisodeFinder.match(remake, "One.Piece.2023.S01.COMPLETE.1080p.NF.WEB-DL")?.pack)
    }

    @Test fun picksPreferAGoodPackOverManySingles() {
        fun r(title: String, seeders: Int) = TorrentSearch.Result(title, "test", 0, seeders, 0, null, null, null, "magnet:?xt=urn:btih:" + title.hashCode())
        val results = listOf(
            r("[Judas] One Piece 001-061 [Batch] 1080p", 40),
            r("[Old] One Piece 001-081 [Batch] 480p DVD", 2),
            r("[SubsPlease] One Piece - 0062 (1080p)", 30),
            r("[SubsPlease] One Piece - 0063 (1080p)", 0), // nobody seeds it
        )
        val matches = results.mapNotNull { x -> EpisodeFinder.match(anime, x.title)?.let { x to it } }.toMap()
        val plan = EpisodeFinder.plan(anime, matches, preferred = 1080)
        assertEquals("[Judas] One Piece 001-061 [Batch] 1080p", plan.picks.first().title)
        assertTrue(plan.picks.none { it.seeders == 0 })
        assertTrue(plan.covered >= 62)
    }

    @Test fun qualityReadsTheName() {
        val q = ReleaseInfo.of("Show.S01E01.1080p.BluRay.x265-GRP")
        assertEquals(1080, q.resolution); assertEquals("BLURAY", q.source); assertEquals("x265", q.codec)
        assertTrue(ReleaseInfo.of("Movie 2026 HDCAM").quality(1080) < 0.1)
    }

    @Test fun animeGoesByEpisodeNumber() {
        val one = anime.copy(wanted = listOf(2 to 9)) // episode 70 straight through
        val qs = EpisodeFinder.queries(one)
        assertTrue(qs.none { Regex("""(?i)\bS\d\d""").containsMatchIn(it) || "Season" in it }, qs.toString())
        assertEquals("One Piece 70", qs.first())
        assertEquals("Episode 70", one.label)
        assertEquals("Episode 70", EpisodeFinder.match(one, "[SubsPlease] One Piece - 70 (1080p)")?.label)
        assertEquals("Episode 70", EpisodeFinder.match(one, "One Piece S01E70 1080p")?.label)
        assertEquals("Episode 70", EpisodeFinder.match(one, "One Piece S02E09 1080p")?.label)
        assertEquals("Episodes 1–81", anime.label)
        assertTrue(EpisodeFinder.queries(anime).none { Regex("""(?i)\bS\d\d""").containsMatchIn(it) })
        assertEquals(Pack.EPISODE, EpisodeFinder.match(anime, "[Group] One Piece S2 - 05 [1080p]")?.pack)
    }

    // F1: rounds for what's still missing.
    @Test fun gapRoundsAskRangesThenSingles() {
        val first = EpisodeFinder.gapQueries(anime, wanted99, emptySet())
        assertEquals(listOf("One Piece 1-81", "One Piece 01-81"), first)
        val second = EpisodeFinder.gapQueries(anime, wanted99, first.toSet())
        assertEquals(listOf("One Piece 01", "One Piece 02", "One Piece 03", "One Piece 04"), second)
        val shows = EpisodeFinder.gapQueries(remake, remake.wanted.take(2), emptySet())
        assertEquals(listOf("One Piece 2023 S01E01", "One Piece 2023 S01E02"), shows)
    }

    @Test fun groupsComeFromResults() {
        fun r(title: String) = TorrentSearch.Result(title, "test", 0, 5, 0, null, null, null, "magnet:?xt=urn:btih:" + title.hashCode())
        val m = EpisodeFinder.Match(1, "x")
        val found = mapOf(
            r("[Erai-raws] One Piece - 0050 [1080p]") to m, r("[Erai-raws] One Piece - 0051 [1080p]") to m,
            r("[SubsPlease] One Piece - 1100 (1080p)") to m, r("[1080p] One Piece - 12") to m,
        )
        assertEquals(listOf("Erai-raws", "SubsPlease"), EpisodeFinder.groups(found))
    }
}

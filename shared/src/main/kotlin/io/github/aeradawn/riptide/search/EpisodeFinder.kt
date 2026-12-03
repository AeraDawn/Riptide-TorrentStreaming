package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.NameParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Finds torrents for episodes or seasons a show is missing: turns them into the searches a
 * site understands ("Show S03E07", "Show S03", "Show Season 3", anime "Show - 087"), runs them
 * through [TorrentSearch] and keeps the results whose names actually hold what's wanted,
 * labelled with what each covers (the episode, a season pack, several seasons, the whole show).
 */
object EpisodeFinder {

    /**
     * What to look for. [titles]: the show's names (the first is used in searches). [wanted]:
     * (season, episode) pairs. [absolute]: each episode's number counted straight through the
     * seasons, for anime released that way. [seasonSizes]: episodes in each season (for packs).
     */
    data class Target(
        val titles: List<String>,
        val wanted: List<Pair<Int, Int>>,
        val absolute: Map<Pair<Int, Int>, Int> = emptyMap(),
        val anime: Boolean = false,
        val seasonSizes: Map<Int, Int> = emptyMap(),
    ) {
        val show: String get() = titles.first()

        /** "S03E07", "Season 3", "Seasons 2–4", "12 episodes". */
        val label: String
            get() {
                val seasons = wanted.map { it.first }.distinct().sorted()
                return when {
                    wanted.size == 1 -> "S%02dE%02d".format(wanted[0].first, wanted[0].second)
                    seasons.size == 1 && wholeSeason(seasons[0]) -> "Season ${seasons[0]}"
                    seasons.size > 1 && seasons.all { wholeSeason(it) } -> "Seasons ${seasons.joinToString(", ")}"
                    else -> "${wanted.size} episodes"
                }
            }

        fun wholeSeason(s: Int) = seasonSizes[s]?.let { n -> wanted.count { it.first == s } >= n } ?: false
    }

    /** A result and what it holds of the target. */
    data class Match(val covers: Int, val label: String)

    /** The search texts for [t], most specific first (at most 6). */
    fun queries(t: Target): List<String> {
        val q = LinkedHashSet<String>()
        val show = t.show
        val bySeason = t.wanted.groupBy({ it.first }, { it.second })
        if (bySeason.size >= 3) q += "$show complete"
        for ((s, eps) in bySeason.entries.sortedBy { it.key }) {
            if (eps.size == 1 && !t.wholeSeason(s)) {
                q += "$show S%02dE%02d".format(s, eps[0])
                t.absolute[s to eps[0]]?.takeIf { t.anime }?.let { a -> q += "$show ${if (a < 100) "%02d".format(a) else a.toString()}" }
            } else {
                q += "$show S%02d".format(s)
                if (!t.anime) q += "$show Season $s"
            }
        }
        // Anime batches are usually named by the episode range, not a season.
        if (t.anime && t.wanted.size > 1) q += "$show batch"
        return q.take(6)
    }

    /**
     * Searches everything for [t]: each query through every site, combined, labelled, the ones
     * holding something wanted first (most of it, then most seeders).
     */
    suspend fun find(
        t: Target,
        onPartial: (List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>) -> Unit = { _, _ -> },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Pair<List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>> = withContext(Dispatchers.IO) {
        val qs = queries(t)
        val all = java.util.Collections.synchronizedList(mutableListOf<TorrentSearch.Result>())
        var done = 0
        val lock = Any()
        onProgress(0, qs.size)
        // Two searches at a time: each already asks every site at once.
        val gate = Semaphore(2)
        coroutineScope {
            qs.map { q ->
                async {
                    gate.withPermit {
                        val rs = runCatching { TorrentSearch.search(q) }.getOrDefault(emptyList())
                        val snap = synchronized(lock) { all += rs; done++; rank(t, all.toList()) to done }
                        onProgress(snap.second, qs.size)
                        onPartial(snap.first.first, snap.first.second)
                    }
                }
            }.awaitAll()
        }
        rank(t, all.toList())
    }

    private fun rank(t: Target, results: List<TorrentSearch.Result>): Pair<List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>> {
        val unique = results.distinctBy { r ->
            r.magnet?.let { m -> Regex("btih:([^&]+)", RegexOption.IGNORE_CASE).find(m)?.groupValues?.get(1)?.lowercase() } ?: (r.indexer + r.title)
        }
        val matches = unique.mapNotNull { r -> match(t, r.title)?.let { r to it } }.toMap()
        val sorted = unique.sortedWith(
            compareByDescending<TorrentSearch.Result> { matches[it]?.covers ?: -1 }.thenByDescending { it.seeders },
        )
        return sorted to matches
    }

    private val seasonRange = Regex("""(?i)\bS(?:eason)?[ ._-]?(\d{1,2})\s*(?:-|–|to|~)\s*S?(?:eason)?[ ._-]?(\d{1,2})\b""")
    private val episodeRange = Regex("""(?<![\dx])(\d{1,4})\s*(?:-|–|~|to)\s*(\d{1,4})(?![\dp])""")
    private val complete = Regex("""(?i)\b(complete|all seasons|full series|integrale|collection)\b""")

    /** What [title] holds of [t], or null when it's not this show or holds none of it. */
    fun match(t: Target, title: String): Match? {
        val p = NameParser.parse(title)
        val name = NameParser.normalize(p.title)
        val names = t.titles.map { NameParser.normalize(it) }.filter { it.isNotEmpty() }
        if (name.isEmpty() || names.none { n -> name == n || (name.startsWith(n) && name.length - n.length <= 4) || (n.startsWith(name) && n.length - name.length <= 4) }) return null
        val wanted = t.wanted.toSet()

        // Several seasons: "S01-S05", "Season 1-3".
        seasonRange.find(title)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            if (b > a) {
                val n = wanted.count { it.first in a..b }
                return if (n > 0) Match(n, "Seasons $a–$b · ${count(n)}") else null
            }
        }
        if (p.season != null && p.episode != null) {
            return if ((p.season to p.episode) in wanted) Match(1, "S%02dE%02d".format(p.season, p.episode)) else null
        }
        if (p.season != null) {
            val n = wanted.count { it.first == p.season }
            return if (n > 0) Match(n, "Season ${p.season} pack · ${count(n)}") else null
        }
        // Anime numbered straight through: one episode, or a range ("001-100").
        if (t.absolute.isNotEmpty()) {
            val byAbs = t.absolute.entries.associate { (k, v) -> v to k }
            episodeRange.find(title.substringAfter(p.title))?.let { m ->
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
                if (b > a && b - a < 2000) {
                    val n = (a..b).count { i -> byAbs[i]?.let { it in wanted } == true }
                    return if (n > 0) Match(n, "Episodes $a–$b · ${count(n)}") else null
                }
            }
            p.episode?.let { e -> byAbs[e]?.takeIf { it in wanted }?.let { return Match(1, "Episode $e (S%02dE%02d)".format(it.first, it.second)) } }
        }
        if (complete.containsMatchIn(title) && p.episode == null) return Match(wanted.size, "Complete series · ${count(wanted.size)}")
        return null
    }

    private fun count(n: Int) = "$n wanted episode${if (n == 1) "" else "s"}"

    // Handing a target to the search screen, which is opened with just its text.
    @Volatile private var pending: Pair<String, Target>? = null

    /** Opens the search for [t]: returns the text to open the search screen with. */
    fun prepare(t: Target): String {
        val q = queries(t).first()
        pending = q to t
        return q
    }

    /** The target the search screen was opened for (once), if its text is [query]. */
    fun claim(query: String): Target? = pending?.takeIf { it.first == query }?.second.also { if (it != null) pending = null }
}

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
        /** The show's first year, when known: tells it apart from others with its name. */
        val year: Int? = null,
        /** The library title these are for: what's picked is added to it, not matched by name. */
        val mediaId: Long? = null,
        /** Years of other shows with the same name (One Piece 1999 and 2023), found by [find]. */
        val rivals: List<Int> = emptyList(),
        /** "Pick for me": the search screen adds Riptide's picks itself when the search is done. */
        val auto: Boolean = false,
        /** IMDb id: also searched by id through Jackett/Prowlarr (F1). */
        val imdbId: String? = null,
    ) {
        val show: String get() = titles.first()

        /**
         * A newer show sharing its name with an older one: releases name it with its year
         * ("One.Piece.2023.S01E01"); a name without a year is the older show.
         */
        val isRemake: Boolean get() = year != null && rivals.any { it < year - 1 }

        /** How searches name it: with the year for a remake. */
        val searchName: String get() = if (isRemake) "$show $year" else show

        /** "S03E07", "Season 3", "Seasons 2–4", "12 episodes". */
        val label: String
            get() {
                if (byNumber) return numbersLabel(wanted)
                val seasons = wanted.map { it.first }.distinct().sorted()
                return when {
                    wanted.size == 1 -> "S%02dE%02d".format(wanted[0].first, wanted[0].second)
                    seasons.size == 1 && wholeSeason(seasons[0]) -> "Season ${seasons[0]}"
                    seasons.size > 1 && seasons.all { wholeSeason(it) } -> "Seasons ${seasons.joinToString(", ")}"
                    else -> "${wanted.size} episodes"
                }
            }

        fun wholeSeason(s: Int) = seasonSizes[s]?.let { n -> wanted.count { it.first == s } >= n } ?: false

        /**
         * Anime: searched, matched and labelled by its episode number counted straight through
         * ("One Piece - 087"), never by season, which is how its releases are named.
         */
        val byNumber: Boolean get() = anime && absolute.isNotEmpty()

        /** Episode by its number straight through. */
        val byAbsolute: Map<Int, Pair<Int, Int>> by lazy { absolute.entries.associate { (k, v) -> v to k } }

        /** "Episode 87", "Episodes 1–61", "Episodes 1–61, 70" style, by number straight through. */
        fun numbersLabel(eps: Collection<Pair<Int, Int>>): String {
            val n = eps.mapNotNull { absolute[it] }.distinct().sorted()
            if (n.isEmpty()) return "${eps.size} episodes"
            if (n.size == 1) return "Episode ${n[0]}"
            val runs = mutableListOf<IntRange>()
            for (x in n) if (runs.isNotEmpty() && runs.last().last == x - 1) runs[runs.size - 1] = runs.last().first..x else runs += x..x
            if (runs.size > 3) return "${n.size} episodes (${n.first()}–${n.last()})"
            return "Episodes " + runs.joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
        }
    }

    /** What kind of release a result is. */
    enum class Pack(val label: String) { EPISODE("Single episodes"), SEASON("Season packs"), BATCH("Batches & complete") }

    /** A result and what it holds of the target: how many wanted episodes, and which. */
    data class Match(val covers: Int, val label: String, val pack: Pack = Pack.EPISODE, val episodes: Set<Pair<Int, Int>> = emptySet())

    /** The search texts for [t], most specific first (at most 6). */
    fun queries(t: Target): List<String> {
        val q = LinkedHashSet<String>()
        val show = t.searchName
        if (t.byNumber) return animeQueries(t, show)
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
     * Anime searches use episode numbers the way its releases write them: "- 05" under a
     * hundred episodes, "- 087" or "- 0087" in long shows (both are searched, since groups
     * differ). Few episodes: each one. Many: batches, the complete series and the newest
     * singles (the show's name alone), from which [plan] fills the gaps.
     */
    private fun animeQueries(t: Target, show: String): List<String> {
        val q = LinkedHashSet<String>()
        val nums = t.wanted.mapNotNull { t.absolute[it] }.distinct().sorted()
        val most = t.absolute.values.maxOrNull() ?: 0
        fun forms(n: Int): List<String> = buildList {
            add(if (n < 10) "0$n" else "$n")
            if (most >= 100 && n < 100) add("%03d".format(n))
            if (most >= 1000 && n < 1000) add("%04d".format(n))
        }.distinct()
        if (nums.size <= 3) {
            for (n in nums) forms(n).forEach { q += "$show $it" }
            if (nums.size > 1) q += "$show batch"
        } else {
            q += "$show batch"
            q += "$show ${forms(nums.first()).last()}-${forms(nums.last()).last()}"
            q += "$show complete"
            q += show
            nums.take(2).forEach { q += "$show ${forms(it).first()}" }
        }
        return q.take(6).toList()
    }

    /**
     * Searches everything for [t]: each query through every site, combined, labelled, the ones
     * holding something wanted first (most of it, then most seeders).
     */
    suspend fun find(
        target: Target,
        onPartial: (List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>) -> Unit = { _, _ -> },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        /** The target as searched (with the years of same-named shows): for [plan]. */
        onTarget: (Target) -> Unit = {},
        /** Just this site (searched again after its browser check passed). */
        onlyHost: String? = null,
    ): Pair<List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>> = withContext(Dispatchers.IO) {
        val t = withRivals(target)
        onTarget(t)
        val all = java.util.Collections.synchronizedList(mutableListOf<TorrentSearch.Result>())
        val asked = LinkedHashSet<String>()
        var done = 0
        var total = 0
        val lock = Any()
        // Long shows: more than one page per search where the indexer pages (Prowlarr).
        val pages = if (t.wanted.size > 20) 3 else 1
        // Four searches at a time: each already asks every site at once.
        val gate = Semaphore(4)
        suspend fun round(qs: List<String>) {
            val fresh = qs.distinct().filter { it !in asked }.take(MAX_QUERIES - asked.size)
            if (fresh.isEmpty()) return
            asked += fresh
            val start = synchronized(lock) { total += fresh.size; done to total }
            onProgress(start.first, start.second)
            coroutineScope {
                fresh.map { q ->
                    async {
                        gate.withPermit {
                            val rs = runCatching {
                                if (q.startsWith(BY_ID)) TorrentSearch.searchById(t.imdbId!!, show = true, season = q.removePrefix(BY_ID).toIntOrNull())
                                else TorrentSearch.search(q, onlyHost = onlyHost, pages = pages)
                            }.getOrDefault(emptyList())
                            val snap = synchronized(lock) { all += rs; done++; Triple(rank(t, all.toList()), done, total) }
                            onProgress(snap.second, snap.third)
                            onPartial(snap.first.first, snap.first.second)
                        }
                    }
                }.awaitAll()
            }
        }
        round(idQueries(t, onlyHost) + queries(t) + altTitleQueries(t))
        // F1: search again just for what nothing found covers yet (ranges, then single
        // episodes), and once for the release groups the results show. The user taps once.
        var learned = t.wanted.size < 2
        for (r in 1..4) {
            val missing = missingFrom(t, synchronized(lock) { rank(t, all.toList()) }.second)
            if (missing.isEmpty() || asked.size >= MAX_QUERIES) break
            val next = buildList {
                if (!learned) { learned = true; groups(synchronized(lock) { rank(t, all.toList()) }.second).forEach { add("$it ${t.searchName}") } }
                addAll(gapQueries(t, missing, asked))
            }.filter { it !in asked }.distinct().take(10)
            if (next.isEmpty()) break
            io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "${t.show}: ${missing.size} wanted episode${if (missing.size == 1) "" else "s"} not found yet; round ${r + 1}: ${next.joinToString(" · ")}")
            round(next)
        }
        rank(t, all.toList())
    }

    // Marks a search by IMDb id in the query list (never sent as text): BY_ID + season, or BY_ID alone.
    private const val BY_ID = "\u0001id:"

    /**
     * Searches by IMDb id through Jackett/Prowlarr: one per wanted season (up to 4), or one
     * for the whole show when it's searched by episode number (anime).
     */
    private fun idQueries(t: Target, onlyHost: String?): List<String> {
        if (t.imdbId == null || onlyHost != null || !TorrentSearch.bridgeConfigured) return emptyList()
        if (t.byNumber) return listOf(BY_ID)
        return t.wanted.map { it.first }.distinct().sorted().take(4).map { "$BY_ID$it" }
    }

    /** Most searches one [find] makes, all rounds together. */
    private const val MAX_QUERIES = 30

    /** Wanted episodes no seeded result holds yet. */
    private fun missingFrom(t: Target, matches: Map<TorrentSearch.Result, Match>): List<Pair<Int, Int>> {
        val covered = matches.filterKeys { it.seeders != 0 }.values.flatMapTo(HashSet()) { it.episodes }
        return t.wanted.filter { it !in covered }
    }

    /**
     * Searches for what's still [missing]: anime by blocks of a hundred ("One Piece 401-500",
     * "0401-0500"), others by season; once a block's range was searched, its first single
     * episodes instead. Ranges come before singles.
     */
    internal fun gapQueries(t: Target, missing: Collection<Pair<Int, Int>>, asked: Set<String>): List<String> {
        val show = t.searchName
        val ranges = LinkedHashSet<String>()
        val singles = LinkedHashSet<String>()
        if (t.byNumber) {
            val nums = missing.mapNotNull { t.absolute[it] }.distinct().sorted()
            val most = t.absolute.values.maxOrNull() ?: 0
            val width = when { most >= 1000 -> 4; most >= 100 -> 3; else -> 2 }
            fun pad(n: Int) = n.toString().padStart(width, '0')
            for ((block, ns) in nums.groupBy { (it - 1) / 100 }.entries.sortedBy { it.key }) {
                val a = block * 100 + 1
                val b = minOf(block * 100 + 100, maxOf(most, ns.last()))
                val forms = listOf("$show $a-$b", "$show ${pad(a)}-${pad(b)}").distinct()
                if (ns.size > 2 && forms.any { it !in asked }) ranges += forms
                else ns.take(4).forEach { singles += "$show ${pad(it)}" }
            }
        } else {
            for ((s, eps) in missing.groupBy({ it.first }, { it.second }).entries.sortedBy { it.key }) {
                val packs = listOf("$show Season $s", "$show S%02d complete".format(s))
                if (eps.size > 2 && packs.any { it !in asked }) ranges += packs
                else eps.sorted().take(4).forEach { singles += "$show S%02dE%02d".format(s, it) }
            }
        }
        return (ranges + singles).filter { it !in asked }
    }

    /** The show's other names (English, romaji): the first two searches with each, at most two names. */
    private fun altTitleQueries(t: Target): List<String> {
        val main = NameParser.normalize(t.show)
        return t.titles.drop(1)
            .filter { NameParser.normalize(it).let { n -> n.isNotEmpty() && n != main } }
            .distinctBy { NameParser.normalize(it) }
            .take(2)
            .flatMap { queries(t.copy(titles = listOf(it) + t.titles)).take(2) }
    }

    private val groupTag = Regex("""^\s*\[([^\]]{2,30})]""")
    private val notAGroup = Regex("""(?i)^\d+$|\d{3,4}p|x26[45]|hevc|\bbatch\b""")

    /** Release groups seen most in the matched results ("[Erai-raws] One Piece - …"): names come from results, none built in. */
    internal fun groups(matches: Map<TorrentSearch.Result, Match>): List<String> =
        matches.keys.mapNotNull { groupTag.find(it.title)?.groupValues?.get(1)?.trim() }
            .filter { !notAGroup.containsMatchIn(it) }
            .groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.take(2).map { it.key }

    /**
     * [t] with the years of other shows named the same (asked of the metadata catalogue, at
     * most a few seconds; without an answer, matching goes by the year alone).
     */
    private suspend fun withRivals(t: Target): Target {
        if (t.year == null || t.rivals.isNotEmpty()) return t
        val norm = NameParser.normalize(t.show)
        val years = waitAtMost(8_000) {
            io.github.aeradawn.riptide.Metadata.search(t.show, io.github.aeradawn.riptide.Kind.SHOW, null)
                .filter { NameParser.normalize(it.title) == norm }
                .mapNotNull { it.year }
                .filter { kotlin.math.abs(it - t.year) > 1 }
                .distinct()
        }.orEmpty()
        if (years.isNotEmpty()) io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "${t.show} (${t.year}) shares its name with shows from ${years.sorted().joinToString()}: matching by year")
        return t.copy(rivals = years)
    }

    /** Two sets of results for [t] as one, ranked and labelled. */
    fun merge(t: Target, a: List<TorrentSearch.Result>, b: List<TorrentSearch.Result>) = rank(t, a + b)

    private fun rank(t: Target, results: List<TorrentSearch.Result>): Pair<List<TorrentSearch.Result>, Map<TorrentSearch.Result, Match>> {
        val unique = results.distinctBy { r ->
            r.magnet?.let { m -> Regex("btih:([^&]+)", RegexOption.IGNORE_CASE).find(m)?.groupValues?.get(1)?.lowercase() } ?: (r.indexer + r.title)
        }
        val matches = unique.mapNotNull { r -> match(t, r.title)?.let { r to it } }.toMap()
        val preferred = io.github.aeradawn.riptide.Settings.current.preferredResolution
        // F3: health (seeders, and whether the swarm can keep up with the file's size), not seeders alone.
        val sorted = unique.sortedWith(
            compareByDescending<TorrentSearch.Result> { matches[it]?.covers ?: -1 }
                .thenByDescending { ReleaseInfo.of(it.title).quality(preferred) * TorrentHealth.of(it, null, matches[it]?.episodes?.size?.takeIf { n -> n > 1 }).score },
        )
        return sorted to matches
    }

    private val seasonRange = Regex("""(?i)\bS(?:eason)?[ ._-]?(\d{1,2})\s*(?:-|–|to|~)\s*S?(?:eason)?[ ._-]?(\d{1,2})\b""")
    private val episodeRange = Regex("""(?<![\dx])(\d{1,4})\s*(?:-|–|~|to)\s*(\d{1,4})(?![\dp])""")
    private val trailingRange = Regex("""\s+\d{1,4}\s*(?:-|–|~|to)\s*\d{1,4}\s*$""")
    private val leadingTag = Regex("""^\s*\[[^\]]*]\s*""")
    private val complete = Regex("""(?i)\b(complete|all seasons|full series|integrale|collection)\b""")

    /** What [title] holds of [t], or null when it's not this show or holds none of it. */
    fun match(t: Target, title: String): Match? {
        val p = NameParser.parse(title)
        // A batch's range stays in the parsed name ("One Piece 001-061"): not part of the show's name.
        val name = NameParser.normalize(p.title.replace(trailingRange, ""))
        val names = t.titles.map { NameParser.normalize(it) }.filter { it.isNotEmpty() }
        if (name.isEmpty() || names.none { n -> name == n || (name.startsWith(n) && name.length - n.length <= 4) || (n.startsWith(name) && n.length - name.length <= 4) }) return null
        // Same name, another show: a release's year must be this show's (a year or so either
        // way: a first season can air the year after it was announced). Without a year, it's
        // the older show: a remake's releases carry their year.
        val year = p.year
        if (year != null && t.year != null && kotlin.math.abs(year - t.year) > 1) return null
        if (year == null && t.isRemake) return null
        if (year != null && t.year == null && t.rivals.any { kotlin.math.abs(it - year) <= 1 }) return null
        val wanted = t.wanted.toSet()
        if (t.byNumber) return matchByNumber(t, title, p, wanted)

        // Several seasons: "S01-S05", "Season 1-3" (not "S2 - 05", a season then an episode).
        seasonRange.find(title)?.takeIf { p.episode == null }?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            if (b > a) {
                val eps = wanted.filter { it.first in a..b }.toSet()
                return if (eps.isNotEmpty()) Match(eps.size, "Seasons $a–$b · ${count(eps.size)}", Pack.BATCH, eps) else null
            }
        }
        if (p.season != null && p.episode != null) {
            return if ((p.season to p.episode) in wanted) Match(1, "S%02dE%02d".format(p.season, p.episode), Pack.EPISODE, setOf(p.season to p.episode)) else null
        }
        if (p.season != null) {
            val eps = wanted.filter { it.first == p.season }.toSet()
            return if (eps.isNotEmpty()) Match(eps.size, "Season ${p.season} pack · ${count(eps.size)}", Pack.SEASON, eps) else null
        }
        // Anime numbered straight through: one episode, or a range ("001-100").
        if (t.absolute.isNotEmpty()) {
            val byAbs = t.absolute.entries.associate { (k, v) -> v to k }
            episodeRange.find(title.replace(leadingTag, ""))?.let { m ->
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
                if (b > a && b - a < 2000) {
                    val eps = (a..b).mapNotNull { i -> byAbs[i]?.takeIf { it in wanted } }.toSet()
                    return if (eps.isNotEmpty()) Match(eps.size, "Episodes $a–$b · ${count(eps.size)}", Pack.BATCH, eps) else null
                }
            }
            p.episode?.let { e -> byAbs[e]?.takeIf { it in wanted }?.let { return Match(1, "Episode $e (S%02dE%02d)".format(it.first, it.second), Pack.EPISODE, setOf(it)) } }
        }
        if (complete.containsMatchIn(title) && p.episode == null) return Match(wanted.size, "Complete series · ${count(wanted.size)}", Pack.BATCH, wanted)
        return null
    }

    /** Anime: what [title] holds, read and labelled by episode numbers counted straight through. */
    private fun matchByNumber(t: Target, title: String, p: NameParser.Parsed, wanted: Set<Pair<Int, Int>>): Match? {
        fun of(eps: Set<Pair<Int, Int>>, pack: Pack, what: String = t.numbersLabel(eps)) =
            if (eps.isEmpty()) null else Match(eps.size, if (pack == Pack.EPISODE) what else "$what · ${count(eps.size)}", pack, eps)
        // A range of numbers ("001-100"): a batch.
        episodeRange.find(title.replace(leadingTag, ""))?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            // Not "S2 - 05" or "2nd Season - 05" (a season, then an episode), nor years.
            val before = title.replace(leadingTag, "").substring(0, m.range.first)
            val seasonFirst = Regex("""(?i)(\bs|season)\s*$""").containsMatchIn(before)
            val years = a in 1900..2099 && b in 1900..2099
            if (b > a && b - a < 3000 && !seasonFirst && !years) return of((a..b).mapNotNull { t.byAbsolute[it] }.filter { it in wanted }.toSet(), Pack.BATCH, "Episodes $a–$b")
        }
        // Several seasons named ("S01-S03"): the episodes those seasons hold.
        seasonRange.find(title)?.takeIf { p.episode == null }?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            if (b > a) return of(wanted.filter { it.first in a..b }.toSet(), Pack.BATCH)
        }
        val e = p.episode
        val s = p.season
        if (e != null) {
            // "S02E05" or "2nd Season - 05" when that's an episode the guide has; otherwise
            // (and with no season) the number is counted straight through.
            val se = s?.let { it to e }?.takeIf { it in t.absolute } ?: t.byAbsolute[e]?.takeIf { s == null || s == 1 }
            return se?.takeIf { it in wanted }?.let { of(setOf(it), Pack.EPISODE) }
        }
        if (s != null) return of(wanted.filter { it.first == s }.toSet(), Pack.SEASON)
        if (complete.containsMatchIn(title)) return of(wanted, Pack.BATCH, "Complete series")
        return null
    }

    private fun count(n: Int) = "$n wanted episode${if (n == 1) "" else "s"}"

    /** Riptide's picks for a target: the torrents to add, and how much of it they cover. */
    data class Plan(val picks: List<TorrentSearch.Result>, val covered: Int, val wanted: Int)

    /**
     * Picks good torrents that between them cover as much of what's wanted as they can: the
     * one adding the most new episodes, weighed by its quality (preferred resolution, source)
     * and its health (F3: seeders, live from its trackers when [live] has them, and whether the
     * swarm can keep up with its size), then the next, and so on. Big packs win where they're
     * good enough, so a long show isn't a hundred single-episode torrents; single episodes fill
     * what the packs leave. Results nobody seeds aren't picked. At most [limit] torrents.
     */
    fun plan(t: Target, matches: Map<TorrentSearch.Result, Match>, preferred: Int, limit: Int = 60, live: Map<String, TorrentHealth.Live> = emptyMap()): Plan {
        val left = t.wanted.toMutableSet()
        val picks = mutableListOf<TorrentSearch.Result>()
        fun health(r: TorrentSearch.Result, m: Match) = TorrentHealth.of(r, TorrentHealth.hashOf(r)?.let { live[it] }, m.episodes.size.takeIf { it > 1 })
        val pool = matches.entries.filter { (r, m) -> m.episodes.isNotEmpty() && health(r, m).seeders != 0 }.toMutableList()
        while (left.isNotEmpty() && picks.size < limit && pool.isNotEmpty()) {
            val best = pool.maxByOrNull { (r, m) ->
                val gain = m.episodes.count { it in left }
                gain * ReleaseInfo.of(r.title).quality(preferred) * health(r, m).score
            } ?: break
            val gain = best.value.episodes.count { it in left }
            if (gain == 0 || ReleaseInfo.of(best.key.title).quality(preferred) * health(best.key, best.value).score < 0.05) break
            picks += best.key
            left -= best.value.episodes
            pool.remove(best)
        }
        return Plan(picks, t.wanted.size - left.size, t.wanted.size)
    }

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

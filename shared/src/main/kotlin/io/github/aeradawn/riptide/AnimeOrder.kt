package io.github.aeradawn.riptide

/**
 * Anime packs numbered without the specials the listing counts (crossovers): such a pack's
 * "493" is the listing's 494. Told only from episode titles in the file names, so a pack
 * numbered the listing's way, or one without titles, is left alone.
 */
object AnimeOrder {

    /** A pack's offsets: from straight-through number [from] on, add [by]. */
    data class Step(val from: Int, val by: Int)

    private const val MAX_SHIFT = 5
    private const val MIN_TITLE = 10 // normalized; shorter titles ("Episode 5") prove nothing

    /** Per torrent (info hash), its steps; only packs with a real shift are returned. */
    fun shifts(videos: List<VideoEntity>, titles: List<String>): Map<String, List<Step>> {
        val norm = titles.map { NameParser.normalize(it) }
        val out = HashMap<String, List<Step>>()
        for ((hash, pack) in videos.groupBy { it.infoHash }) {
            if (pack.size < 10) continue
            // (file's own number, shift its title shows), in order.
            val seen = pack.mapNotNull { v ->
                val n = raw(v) ?: return@mapNotNull null
                val name = NameParser.normalize(v.fileName)
                (0..MAX_SHIFT).firstOrNull { k -> norm.getOrNull(n - 1 + k)?.takeIf { it.length >= MIN_TITLE }?.let { name.contains(it) } == true }
                    ?.let { n to it }
            }.sortedBy { it.first }
            if (seen.size < 5) continue
            // A new shift counts once two files in a row agree (one wrong listing title doesn't move it).
            val steps = ArrayList<Step>()
            var cur = 0
            for (i in seen.indices) {
                val (n, k) = seen[i]
                if (k != cur && seen.getOrNull(i + 1)?.second == k) { steps += Step(n, k); cur = k }
            }
            if (steps.isNotEmpty()) out[hash] = steps
        }
        return out
    }

    /** The listing's straight-through number for [v] in a pack with [steps], or null. */
    fun shifted(steps: List<Step>, v: VideoEntity): Int? {
        val n = raw(v) ?: return null
        return n + (steps.lastOrNull { it.from <= n }?.by ?: 0)
    }

    /** The number in the file's name, when it's counted straight through (no season, or season 1). */
    private fun raw(v: VideoEntity): Int? {
        val p = NameParser.parse(v.path)
        if (p.season != null && p.season != 1) return null
        return p.episode
    }
}

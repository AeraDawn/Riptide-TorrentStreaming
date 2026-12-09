package io.github.aeradawn.riptide

/**
 * S10: which subtitle track to show. "Partial" tracks (forced, Signs, Songs, Signs & Songs) only
 * carry the odd line, so they look like no subtitles at all; full ones win when the setting is on,
 * and among full ones a "Full"/"Dialogue" label wins. Shared by both players.
 */
object SubtitleChoice {
    data class Track(
        val language: String?,
        val label: String?,
        val forced: Boolean = false,
        val ass: Boolean = false,
        val supported: Boolean = true,
    )

    private val PARTIAL = Regex("""\b(forced|signs?|songs?|s\s*&\s*s|s\s*\+\s*s)\b""", RegexOption.IGNORE_CASE)
    private val FULL = Regex("""\b(full|dialog(ue)?|complete)\b""", RegexOption.IGNORE_CASE)

    /** "Full (with songs)" stays full; "Signs & Songs" or a forced flag is partial. */
    fun isPartial(label: String?, forced: Boolean = false) =
        forced || (label != null && PARTIAL.containsMatchIn(label) && !saysFull(label))

    fun saysFull(label: String?) = label != null && FULL.containsMatchIn(label)

    fun isPartial(t: Track) = isPartial(t.label, t.forced)

    private fun score(t: Track, preferFull: Boolean, preferAss: Boolean) =
        (if (preferAss && t.ass) 2 else 0) + (if (preferFull && saysFull(t.label)) 1 else 0)

    /**
     * A better track than [picked] (index into [tracks], null = none showing), or null to keep it.
     * [want] is the subtitle language from Settings. Returns the index and a reason for the log.
     */
    fun better(tracks: List<Track>, picked: Int?, want: String, preferFull: Boolean, preferAss: Boolean): Pair<Int, String>? {
        val p = picked?.let { tracks.getOrNull(it) }
        val pickedPartial = p != null && isPartial(p)
        // Off: the file's default wins, partial or not (only the styled-subtitles rule applies).
        if (pickedPartial && !preferFull) return null
        val lang = p?.language?.takeIf { it.isNotBlank() && it != "und" }
        fun sameLang(t: Track) = when {
            lang != null -> t.language == lang || TorrentSubFiles.sameLanguage(t.language, lang)
            want.isNotBlank() -> TorrentSubFiles.sameLanguage(t.language, want)
            else -> true
        }
        val full = tracks.indices.filter { i -> i != picked && tracks[i].supported && !isPartial(tracks[i]) }
        var pool = full.filter { sameLang(tracks[it]) }
        // Nothing showing, or a partial one: any full track beats it (same language first).
        if (pool.isEmpty() && (pickedPartial || p == null) && preferFull) {
            pool = full.filter { TorrentSubFiles.sameLanguage(tracks[it].language, want) }
            if (pool.isEmpty() && p != null) pool = full
        }
        val best = pool.maxByOrNull { score(tracks[it], preferFull, preferAss) } ?: return null
        val b = tracks[best]
        if (p == null || pickedPartial) {
            if (!preferFull && p == null) return null
            return best to (if (p == null) "none was showing" else "\"${p.label ?: p.language}\" is ${if (p.forced) "forced" else "signs/songs only"}")
        }
        val gain = score(b, preferFull, preferAss) - score(p, preferFull, preferAss)
        if (gain <= 0) return null
        return best to (if (preferAss && b.ass && !p.ass) "styled (ASS)" else "labelled full") + " beats \"${p.label ?: p.language}\""
    }
}

package io.github.aeradawn.riptide

/**
 * Pulls title / year / season / episode out of scene-style release names, e.g.
 *   "Over The Garden Wall (2014) S01 1080p BluRay 10bit EAC3 2 0 x265-iVy"
 *   "Over.The.Garden.Wall.S01E01.The.Old.Grist.Mill.1080p.BluRay.x265-iVy.mkv"
 *   "You Can See Everything 2026 1080p WEBRip 10Bit DDP5 1 x265-NeoNoir"
 */
object NameParser {

    /** [marked]: the episode came from a clear mark (S01E02, "Ep 5", " - 1117", 第5話), not a bare trailing number. */
    data class Parsed(val title: String, val year: Int?, val season: Int?, val episode: Int?, val marked: Boolean = false)

    private val videoExtensions = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "avi", "3gp", "flv", "wmv", "mpg", "mpeg",
    )

    fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in videoExtensions

    private val sxxexx = Regex("""(?i)\bS(\d{1,2})[ ._-]?E(\d{1,3})""")
    private val nxnn = Regex("""(?i)\b(\d{1,2})x(\d{2,3})\b""")
    private val seasonOnly = Regex("""(?i)\b(?:S(\d{1,2})|Season[ ._-]?(\d{1,2}))\b""")
    private val episodeOnly = Regex("""(?i)\b(?:Ep?|Episode)[ ._-]?(\d{1,3})\b""")
    private val year = Regex("""(?<!\d)(19[2-9]\d|20[0-4]\d)(?!\d)""")
    private val junk = Regex(
        """(?i)\b(2160p|1440p|1080p|1080i|720p|576p|480p|360p|\d{3,4}x\d{3,4}|4k|uhd|bluray|blu-ray|bdrip|brrip|bdremux|web-?dl|webrip|web|hdtv|""" +
            """dvdrip|dvd|remux|x264|x265|h ?264|h ?265|hevc|avc|av1|10 ?bit|8 ?bit|hdr10\+?|hdr|dv|dovi|""" +
            """atmos|ddp?\d*|eac3|ac3|aac\d*|dts(?:-?hd)?|truehd|flac|opus|proper|repack|extended|unrated|""" +
            """remastered|imax|complete|multi|subs?|dubbed|internal|limited|amzn|nf|dsnp|hmax|atvp)\b"""
    )
    private val leadingGroup = Regex("""^\s*\[[^\]]*]\s*""")
    /** Any other [bracketed] tag: "[1080p]", "[Multiple Subtitle]", a CRC like "[BCE68CE7]". */
    private val bracketTag = Regex("""\s*\[[^\]]*]\s*""")
    /** Anime style "Title - 01", "Title - 01v2", "Title - 120 (..)". */
    private val dashEpisode = Regex("""\s-\s(\d{1,4})(?:v\d)?(?=\s|$|\(|\.)""")
    /** "Title 2nd Season", "Title Season 2" (as a season, before a dash episode). */
    private val ordinalSeason = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)\s+season\b""")
    /** Japanese "第01話", and "#01". */
    private val kanjiEpisode = Regex("""第\s*(\d{1,4})\s*話|#(\d{1,4})\b""")

    fun parse(raw: String): Parsed {
        var name = raw.substringAfterLast('/')
        if (isVideo(name)) name = name.substringBeforeLast('.')
        val hadGroup = leadingGroup.containsMatchIn(name)
        name = leadingGroup.replace(name, "")
        name = bracketTag.replace(name, " ")
        var clean = name.replace('.', ' ').replace('_', ' ').replace(Regex("""\s+"""), " ").trim()
        // "death-note 1080p 2007": hyphens used as spaces (when the name has no other separators).
        if (!name.contains(' ') && !name.contains('.') && Regex("""[A-Za-z]-[A-Za-z]""").containsMatchIn(clean)) clean = clean.replace('-', ' ')

        var season: Int? = null
        var episode: Int? = null
        var marked = false
        val cuts = mutableListOf<Int>()

        val se = sxxexx.find(clean) ?: nxnn.find(clean)
        if (se != null) {
            season = se.groupValues[1].toIntOrNull()
            episode = se.groupValues[2].toIntOrNull()
            marked = true
            cuts += se.range.first
        } else {
            (seasonOnly.find(clean) ?: ordinalSeason.find(clean))?.let { m ->
                season = (m.groupValues[1].ifEmpty { m.groupValues.getOrElse(2) { "" } }).toIntOrNull()
                cuts += m.range.first
            }
            episodeOnly.find(clean)?.let { m ->
                episode = m.groupValues[1].toIntOrNull()
                marked = episode != null
                cuts += m.range.first
            }
            // Anime numbering: "Title - 01", "第01話", or a bare number after a fansub tag
            // ("[Group] Title 01"). A year doesn't count; a resolution always has its "p"
            // ("1080p", never matched here), so "One Piece - 480" or "- 1080" is an episode.
            if (episode == null) {
                val strong = dashEpisode.find(clean) ?: kanjiEpisode.find(clean)
                val m = strong
                    ?: if (hadGroup) Regex("""\s(\d{2,4})(?:v\d)?$""").find(clean) else null
                val n = m?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                if (m != null && n != null && !(n in 1920..2049 && m.groupValues[0].trim().length == 4)) {
                    episode = n
                    marked = strong != null
                    cuts += m.range.first
                }
            }
        }

        // A year at the very start is usually part of the title ("2001 A Space Odyssey 1968").
        val years = year.findAll(clean).toList()
        val yearMatch = years.firstOrNull { it.range.first > 0 } ?: years.firstOrNull()?.takeIf { years.size == 1 && clean.length > 4 }
        yearMatch?.let { if (it.range.first > 0) cuts += it.range.first }
        junk.find(clean)?.let { if (it.range.first > 0) cuts += it.range.first }

        val cut = cuts.minOrNull() ?: clean.length
        val title = clean.substring(0, cut)
            .trim(' ', '-', '(', '[', '{', '.', ',', '+')
            .replace(Regex("""\s+"""), " ")
            .ifBlank { clean }

        return Parsed(title, yearMatch?.value?.toIntOrNull(), season, episode, marked)
    }

    /** For comparing titles: lowercase letters and digits only, "&" as "and". */
    fun normalize(title: String) =
        title.lowercase().replace("&", "and").replace(Regex("""^the\s+"""), "").filter { it.isLetterOrDigit() }
}

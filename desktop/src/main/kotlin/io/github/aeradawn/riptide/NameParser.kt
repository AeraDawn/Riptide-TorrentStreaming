package io.github.aeradawn.riptide

/**
 * Pulls title / year / season / episode out of scene-style release names, e.g.
 *   "Over The Garden Wall (2014) S01 1080p BluRay 10bit EAC3 2 0 x265-iVy"
 *   "Over.The.Garden.Wall.S01E01.The.Old.Grist.Mill.1080p.BluRay.x265-iVy.mkv"
 *   "You Can See Everything 2026 1080p WEBRip 10Bit DDP5 1 x265-NeoNoir"
 */
object NameParser {

    data class Parsed(val title: String, val year: Int?, val season: Int?, val episode: Int?)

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
        """(?i)\b(2160p|1080p|1080i|720p|576p|480p|4k|uhd|bluray|blu-ray|bdrip|brrip|bdremux|web-?dl|webrip|web|hdtv|""" +
            """dvdrip|dvd|remux|x264|x265|h ?264|h ?265|hevc|avc|av1|10 ?bit|8 ?bit|hdr10\+?|hdr|dv|dovi|""" +
            """atmos|ddp?\d*|eac3|ac3|aac\d*|dts(?:-?hd)?|truehd|flac|opus|proper|repack|extended|unrated|""" +
            """remastered|imax|complete|multi|subs?|dubbed|internal|limited|amzn|nf|dsnp|hmax|atvp)\b"""
    )
    private val leadingGroup = Regex("""^\s*\[[^\]]*]\s*""")

    fun parse(raw: String): Parsed {
        var name = raw.substringAfterLast('/')
        if (isVideo(name)) name = name.substringBeforeLast('.')
        name = leadingGroup.replace(name, "")
        val clean = name.replace('.', ' ').replace('_', ' ').replace(Regex("""\s+"""), " ").trim()

        var season: Int? = null
        var episode: Int? = null
        val cuts = mutableListOf<Int>()

        val se = sxxexx.find(clean) ?: nxnn.find(clean)
        if (se != null) {
            season = se.groupValues[1].toIntOrNull()
            episode = se.groupValues[2].toIntOrNull()
            cuts += se.range.first
        } else {
            seasonOnly.find(clean)?.let { m ->
                season = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()
                cuts += m.range.first
            }
            episodeOnly.find(clean)?.let { m ->
                episode = m.groupValues[1].toIntOrNull()
                cuts += m.range.first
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

        return Parsed(title, yearMatch?.value?.toIntOrNull(), season, episode)
    }

    /** For comparing titles: lowercase letters and digits only, "&" as "and". */
    fun normalize(title: String) =
        title.lowercase().replace("&", "and").replace(Regex("""^the\s+"""), "").filter { it.isLetterOrDigit() }
}

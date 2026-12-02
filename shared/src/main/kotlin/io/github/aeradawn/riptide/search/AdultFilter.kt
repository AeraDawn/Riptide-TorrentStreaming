package io.github.aeradawn.riptide.search

/**
 * Recognises pornography in search results (Settings → Find torrents → Filter Pornography, on by
 * default), from the site's category and from explicit names. Only porn: ordinary films with
 * adult ratings (R, M, 18) or sex in the title ("Sex Education") aren't affected.
 */
object AdultFilter {
    /** Torznab/Newznab adult categories are 6000–6999. */
    private val ADULT_CATEGORY_TEXT = Regex("(?i)\\b(xxx|porn\\w*|adult|hentai|jav|erotica? ?xxx)\\b")

    /** Unambiguous porn words and the biggest studios / sites (whole words). */
    private val ADULT_TITLE = Regex(
        "(?i)\\b(porn\\w*|xxx|brazzers|bangbros|reality ?kings|naughty ?america|onlyfans|pornhub|xvideos|xhamster|blacked(raw)?|tushy(raw)?|" +
            "evil ?angel|digital ?playground|wicked ?pictures|private ?gold|dorcel|metart|x-?art|hegre|nubiles|fakehub|teamskeet|mofos|" +
            "hentai|creampie|blowjob|cumshot|gangbang|bukkake|deepthroat|anal ?sex|hardcore ?sex|camgirls?|milfs?)\\b",
    )

    /** Mainstream titles that happen to contain one of those words. */
    private val NOT_ADULT = Regex("(?i)\\bxxx\\b.{0,30}\\b(xander|cage|state of the union|2002|2005|2017)\\b|\\b(xander|vin diesel)\\b|\\bporn(o)?graphers?\\b.{0,40}\\b(documentary|doc)\\b")

    fun isAdultCategory(category: String?): Boolean {
        if (category.isNullOrBlank()) return false
        category.split(Regex("[,;/ ]+")).mapNotNull { it.trim().toIntOrNull() }.forEach { if (it in 6000..6999 || it in 106000..106999) return true }
        return ADULT_CATEGORY_TEXT.containsMatchIn(category)
    }

    fun isAdultTitle(title: String): Boolean {
        val t = title.replace('.', ' ').replace('_', ' ')
        return ADULT_TITLE.containsMatchIn(t) && !NOT_ADULT.containsMatchIn(t)
    }

    fun isAdult(r: TorrentSearch.Result): Boolean = isAdultCategory(r.category) || isAdultTitle(r.title)
}

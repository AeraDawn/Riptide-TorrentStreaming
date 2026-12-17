package io.github.aeradawn.riptide.search

import kotlin.math.ln

/**
 * What a release name says about its quality: resolution, source and codec. Used to rank
 * torrents of the same episodes and to pick good ones automatically.
 */
data class ReleaseInfo(
    /** 2160, 1440, 1080, 720, 576, 480, 360, or null when the name doesn't say. */
    val resolution: Int?,
    /** "REMUX", "BLURAY", "WEB-DL", "WEBRIP", "HDTV", "DVD", "CAM", or null. */
    val source: String?,
    /** "x265", "x264", "AV1", or null. */
    val codec: String?,
) {
    /** "1080p · BluRay · x265" (what's known). */
    val label: String
        get() = listOfNotNull(
            resolution?.let { label(it) },
            source?.let { SOURCE_LABELS[it] ?: it },
            codec,
        ).joinToString(" · ")

    companion object {
        private val res = Regex("""(?i)(?<![\d])(2160|1440|1080|720|576|480|360)[pi]\b|\b(4k|uhd)\b|\b(2k|qhd)\b""")
        /** Anime groups often write the frame size: "1920x1080", "[3840x2160]". */
        private val frame = Regex("""(?i)\b(?:3840|2560|1920|1440|1280|1024|960|854|848|720|640)\s?[x×]\s?(2160|1600|1440|1080|1088|816|800|720|576|540|480|360)\b""")

        /** "4K", "1440p (2K)", "1080p". */
        fun label(r: Int): String = when (r) { 2160 -> "4K"; 1440 -> "1440p (2K)"; else -> "${r}p" }

        /** Resolutions a preference can be set to, best first (1440p is read in names but isn't a choice). */
        val CHOICES = listOf(2160, 1080, 720, 576, 480)
        private val sources = listOf(
            "CAM" to Regex("""(?i)\b(cam|camrip|hdcam|telesync|ts|hdts|tc|telecine|scr|screener)\b"""),
            "REMUX" to Regex("""(?i)\bremux\b"""),
            "BLURAY" to Regex("""(?i)\b(blu-?ray|bd-?rip|br-?rip|bdmv|bd)\b"""),
            "WEB-DL" to Regex("""(?i)\bweb-?dl\b|\b(amzn|nf|dsnp|hmax|atvp|cr|funi)\b"""),
            "WEBRIP" to Regex("""(?i)\bweb-?rip\b|\bweb\b"""),
            "HDTV" to Regex("""(?i)\b(hdtv|pdtv|tvrip)\b"""),
            "DVD" to Regex("""(?i)\b(dvd-?rip|dvd|dvd5|dvd9)\b"""),
        )
        private val codecs = listOf(
            "x265" to Regex("""(?i)\b(x\.?265|h\.?265|hevc)\b"""),
            "AV1" to Regex("""(?i)\bav1\b"""),
            "x264" to Regex("""(?i)\b(x\.?264|h\.?264|avc)\b"""),
        )
        private val SOURCE_LABELS = mapOf("BLURAY" to "BluRay", "WEB-DL" to "WEB-DL", "WEBRIP" to "WEBRip", "REMUX" to "Remux")

        fun of(title: String): ReleaseInfo {
            val t = title.replace('_', ' ').replace('.', ' ')
            val r = res.find(t)?.let { m -> m.groupValues[1].toIntOrNull() ?: if (m.groupValues[2].isNotEmpty()) 2160 else 1440 }
                ?: frame.find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { h ->
                    when { h >= 2000 -> 2160; h >= 1400 -> 1440; h >= 800 -> 1080; h >= 700 -> 720; h >= 540 -> 576; h >= 400 -> 480; else -> 360 }
                }
            val s = sources.firstOrNull { it.second.containsMatchIn(t) }?.first
            val c = codecs.firstOrNull { it.second.containsMatchIn(t) }?.first
            return ReleaseInfo(r, s, c)
        }
    }

    /**
     * 0..1: how well this fits [preferred] (a resolution such as 1080). The preferred
     * resolution scores highest; above it a little less (bigger files), below it less again.
     * Camera copies of cinema showings score almost nothing.
     */
    fun quality(preferred: Int): Double {
        if (source == "CAM") return 0.05
        val r = when {
            resolution == null -> 0.5
            resolution == preferred -> 1.0
            resolution > preferred -> 0.8
            resolution >= preferred * 2 / 3 -> 0.6 // e.g. 720p when 1080p is preferred
            else -> 0.3
        }
        val s = when (source) {
            "REMUX", "BLURAY" -> 1.0
            "WEB-DL" -> 0.95
            "WEBRIP" -> 0.85
            "HDTV" -> 0.7
            "DVD" -> 0.6
            else -> 0.8
        }
        return r * s
    }
}

/** 0..1 for how well [seeders] can deliver: none is nearly useless, 30 or more is plenty. */
internal fun seederFactor(seeders: Int): Double = when {
    seeders < 0 -> 0.4 // the site doesn't say
    seeders == 0 -> 0.02
    else -> (0.25 + 0.75 * ln(1.0 + seeders) / ln(31.0)).coerceAtMost(1.0)
}

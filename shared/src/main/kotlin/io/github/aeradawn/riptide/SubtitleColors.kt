package io.github.aeradawn.riptide

/** Subtitle colours are stored as "#RRGGBB" (older settings used the names WHITE / YELLOW). */
object SubtitleColors {
    val presets = listOf(
        "#FFFFFF", "#FFE650", "#FFD000", "#7FE7FF", "#8CFF9E", "#FF9ECF", "#FFB366", "#C9C9C9", "#000000",
    )

    /** 0xRRGGBB, or [fallback] when [value] isn't a colour. */
    fun rgb(value: String?, fallback: Int = 0xFFFFFF): Int = when (value?.trim()?.uppercase()) {
        null, "" -> fallback
        "WHITE" -> 0xFFFFFF
        "YELLOW" -> 0xFFE650
        else -> value.trim().removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16) ?: fallback
    }

    fun hex(rgb: Int) = "#%06X".format(rgb and 0xFFFFFF)

    /** ARGB with [alpha] 0..1. */
    fun argb(value: String?, alpha: Float = 1f, fallback: Int = 0xFFFFFF): Int =
        ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24) or rgb(value, fallback)
}

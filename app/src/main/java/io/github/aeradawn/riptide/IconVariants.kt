package io.github.aeradawn.riptide

/** Launcher icon variants (generated with the icons): theme key or accent key → alias suffix. */
object IconVariants {
    val presets = setOf("NORD", "DRACULA", "CATPPUCCIN", "ROSEPINE", "GRUVBOX", "FOREST", "CYBERPUNK", "VAPOR", "BOREALIS", "ABYSS", "MONSOON", "LAVA", "AERO_DARK", "AERO", "SOLARIZED", "SEPIA", "SAKURA")
    val accents = setOf("SUNSET", "OCEAN", "FOREST", "EMBER", "ORCHID", "GOLD", "LIME", "CRIMSON", "AQUA", "LAVENDER", "MONO")
    val all = presets.map { "p_" + it.lowercase() } + accents.map { "a_" + it.lowercase() }
    const val DEFAULT = "p_aero_dark"
}

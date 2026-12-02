package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.ui.ThemeState
import io.github.aeradawn.riptide.ui.migrateTheme
import io.github.aeradawn.riptide.ui.resolveTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeTest {
    private val themes = listOf("DEFAULT", "AERO", "MIDNIGHT", "NORD", "DRACULA", "CATPPUCCIN", "ROSEPINE", "GRUVBOX",
        "FOREST", "CYBERPUNK", "VAPOR", "BOREALIS", "ABYSS", "MONSOON", "LAVA", "TROPICAL", "GALAXY", "SOLARIZED", "SEPIA", "SAKURA")

    @Test fun everyThemeHasAllThreeLooks() {
        for (t in themes) {
            assertTrue(resolveTheme(t, "LIGHT").light, "$t light")
            assertFalse(resolveTheme(t, "DARK").light, "$t dark")
            val black = resolveTheme(t, "BLACK")
            assertFalse(black.light, "$t black")
            assertEquals(0xFF000000, black.ink, "$t black background")
        }
    }

    @Test fun textContrastsWithBackground() {
        fun lum(c: Long) = ((c shr 16 and 255) * 0.2126 + (c shr 8 and 255) * 0.7152 + (c and 255) * 0.0722) / 255
        for (t in themes) for (b in listOf("LIGHT", "DARK", "BLACK")) {
            val p = resolveTheme(t, b)
            val diff = kotlin.math.abs(lum(p.text) - lum(p.ink))
            assertTrue(diff > 0.5, "$t/$b text contrast $diff")
        }
    }

    @Test fun unknownThemeFallsBackToClassic() {
        assertEquals(resolveTheme("DEFAULT", "DARK").ink, resolveTheme("NO_SUCH_THEME", "DARK").ink)
    }

    @Test fun oldThemeKeysMigrate() {
        assertEquals("DEFAULT" to "BLACK", migrateTheme("BLACK"))
        assertEquals("DEFAULT" to "LIGHT", migrateTheme("LIGHT"))
        assertEquals("AERO" to "DARK", migrateTheme("AERO_DARK"))
        assertEquals("SEPIA" to "LIGHT", migrateTheme("SEPIA"))
        assertNull(migrateTheme("NORD"))
    }

    @Test fun barebonesUsesThePlainTheme() {
        val before = Triple(ThemeState.mode, ThemeState.brightness, ThemeState.barebones)
        try {
            ThemeState.mode = "VAPOR"; ThemeState.brightness = "LIGHT"; ThemeState.barebones = true
            assertEquals(resolveTheme("DEFAULT", "LIGHT").ink, ThemeState.preset.ink)
        } finally {
            ThemeState.mode = before.first; ThemeState.brightness = before.second; ThemeState.barebones = before.third
        }
    }
}

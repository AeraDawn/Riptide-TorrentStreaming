package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleColorsTest {
    @Test fun parsesHexAndLegacyNames() {
        assertEquals(0xFFFFFF, SubtitleColors.rgb("WHITE"))
        assertEquals(0xFFE650, SubtitleColors.rgb("yellow"))
        assertEquals(0x12AB34, SubtitleColors.rgb("#12ab34"))
        assertEquals(0x12AB34, SubtitleColors.rgb(" 12AB34 "))
    }

    @Test fun fallsBackOnJunk() {
        assertEquals(0xFFFFFF, SubtitleColors.rgb(null))
        assertEquals(0xFFFFFF, SubtitleColors.rgb(""))
        assertEquals(0x000001, SubtitleColors.rgb("#12345", fallback = 1))
        assertEquals(0x000001, SubtitleColors.rgb("#GGGGGG", fallback = 1))
    }

    @Test fun hexRoundTrip() {
        for (c in SubtitleColors.presets) assertEquals(c, SubtitleColors.hex(SubtitleColors.rgb(c)))
    }
}

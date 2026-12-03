package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateCheckTest {
    @Test fun buildNumberIsTheThirdPart() {
        assertEquals(90, UpdateCheck.buildOf("1.5.90"))
    }

    @Test fun newNumbering() {
        assertEquals("1.5.119", UpdateCheck.versionOf(119))
        assertEquals("1.6.0", UpdateCheck.versionOf(120))
        assertEquals("1.6.6", UpdateCheck.versionOf(126))
        assertEquals("1.6.7", UpdateCheck.versionOf(127)) // cancelled main build, never released
        assertEquals("1.7", UpdateCheck.versionOf(128))
        assertEquals("1.11", UpdateCheck.versionOf(132))
        assertEquals("2.0", UpdateCheck.versionOf(133))
        assertEquals("2.11", UpdateCheck.versionOf(144))
        assertEquals("3.0", UpdateCheck.versionOf(145))
        for (b in listOf(1, 90, 119, 120, 126, 127, 128, 132, 133, 145, 5000)) assertEquals(b, UpdateCheck.buildOf(UpdateCheck.versionOf(b)))
        // Windows installers carry a third ".0".
        assertEquals(133, UpdateCheck.buildOf("2.0.0"))
        assertEquals(128, UpdateCheck.buildOf("1.7.0"))
        assertEquals(120, UpdateCheck.buildOf("1.6.0"))
    }

    @Test fun localBuildsHaveNoNumber() {
        assertEquals(0, UpdateCheck.buildOf("1.0"))
        assertEquals(0, UpdateCheck.buildOf(""))
        assertEquals(0, UpdateCheck.buildOf("1.5.dev"))
    }
}

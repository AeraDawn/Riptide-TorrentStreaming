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
        assertEquals("1.7", UpdateCheck.versionOf(127))
        assertEquals("1.11", UpdateCheck.versionOf(131))
        assertEquals("2.0", UpdateCheck.versionOf(132))
        assertEquals("2.11", UpdateCheck.versionOf(143))
        assertEquals("3.0", UpdateCheck.versionOf(144))
        for (b in listOf(1, 90, 119, 120, 126, 127, 131, 132, 144, 5000)) assertEquals(b, UpdateCheck.buildOf(UpdateCheck.versionOf(b)))
        // Windows installers carry a third ".0".
        assertEquals(132, UpdateCheck.buildOf("2.0.0"))
        assertEquals(127, UpdateCheck.buildOf("1.7.0"))
        assertEquals(120, UpdateCheck.buildOf("1.6.0"))
    }

    @Test fun localBuildsHaveNoNumber() {
        assertEquals(0, UpdateCheck.buildOf("1.0"))
        assertEquals(0, UpdateCheck.buildOf(""))
        assertEquals(0, UpdateCheck.buildOf("1.5.dev"))
    }
}

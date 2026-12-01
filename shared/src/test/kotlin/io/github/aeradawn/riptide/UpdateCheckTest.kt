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
        assertEquals("1.6.19", UpdateCheck.versionOf(139))
        assertEquals("1.7.0", UpdateCheck.versionOf(140))
        assertEquals("1.19.19", UpdateCheck.versionOf(399))
        assertEquals("2.0.0", UpdateCheck.versionOf(400))
        for (b in listOf(1, 90, 119, 120, 121, 139, 140, 399, 400, 5000)) assertEquals(b, UpdateCheck.buildOf(UpdateCheck.versionOf(b)))
    }

    @Test fun localBuildsHaveNoNumber() {
        assertEquals(0, UpdateCheck.buildOf("1.0"))
        assertEquals(0, UpdateCheck.buildOf(""))
        assertEquals(0, UpdateCheck.buildOf("1.5.dev"))
    }
}

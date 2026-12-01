package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateCheckTest {
    @Test fun buildNumberIsTheThirdPart() {
        assertEquals(90, UpdateCheck.buildOf("1.5.90"))
        assertEquals(1234, UpdateCheck.buildOf("2.0.1234"))
    }

    @Test fun localBuildsHaveNoNumber() {
        assertEquals(0, UpdateCheck.buildOf("1.0"))
        assertEquals(0, UpdateCheck.buildOf(""))
        assertEquals(0, UpdateCheck.buildOf("1.5.dev"))
    }
}

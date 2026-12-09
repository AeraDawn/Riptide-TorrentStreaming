package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FontStoreTest {
    private fun bytes(head: ByteArray) = head + ByteArray(60)

    @Test fun knowsFonts() {
        assertTrue(FontStore.isFont(bytes(byteArrayOf(0, 1, 0, 0))))
        assertTrue(FontStore.isFont(bytes("OTTO".toByteArray())))
        assertTrue(FontStore.isFont(bytes("ttcf".toByteArray())))
        assertFalse(FontStore.isFont(bytes("PK\u0003\u0004".toByteArray())))
    }

    @Test fun importListRemove() {
        val dir = kotlin.io.path.createTempDirectory("fonts").toFile()
        FontStore.dir = { dir }
        try {
            val name = FontStore.import("My Font!.TTF", bytes(byteArrayOf(0, 1, 0, 0)))
            assertEquals("My Font.ttf", name)
            assertEquals(listOf(name), FontStore.names())
            assertFailsWith<IllegalArgumentException> { FontStore.import("x.ttf", bytes("<htm".toByteArray())) }
            FontStore.remove(name)
            assertEquals(emptyList(), FontStore.names())
        } finally { dir.deleteRecursively() }
    }
}

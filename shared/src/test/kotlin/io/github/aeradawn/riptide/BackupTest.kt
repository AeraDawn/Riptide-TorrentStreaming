package io.github.aeradawn.riptide

import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class BackupTest {
    @Test fun base64MatchesTheJdk() {
        val rnd = Random(42)
        for (size in listOf(0, 1, 2, 3, 4, 5, 100, 1001)) {
            val bytes = rnd.nextBytes(size)
            val ours = Backup.B64.encode(bytes)
            assertEquals(Base64.getEncoder().encodeToString(bytes), ours)
            assertContentEquals(bytes, Backup.B64.decode(ours))
        }
    }

    @Test fun decodeIgnoresLineBreaks() {
        val text = Base64.getMimeEncoder().encodeToString(ByteArray(300) { it.toByte() })
        assertContentEquals(ByteArray(300) { it.toByte() }, Backup.B64.decode(text))
    }
}

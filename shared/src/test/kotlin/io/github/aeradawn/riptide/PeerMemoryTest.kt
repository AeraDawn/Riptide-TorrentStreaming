package io.github.aeradawn.riptide

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeerMemoryTest {
    /** Stands in for the Keystore / DPAPI: XOR with a key, and can be switched off. */
    private class FakeSeal(var works: Boolean = true, val key: Byte = 0x5A) : LocalSeal {
        override fun seal(plain: ByteArray) = if (works) ByteArray(plain.size) { (plain[it].toInt() xor key.toInt()).toByte() } else null
        override fun open(sealed: ByteArray) = if (works) ByteArray(sealed.size) { (sealed[it].toInt() xor key.toInt()).toByte() } else null
    }

    private lateinit var dir: File
    private val hash = "a".repeat(40)
    private val ip = "203.0.113.7:51413"

    @BeforeTest fun setUp() {
        dir = Files.createTempDirectory("peer-memory").toFile()
        PeerMemory.dir = { dir }
        PeerMemory.seal = FakeSeal()
        PeerMemory.reset()
    }

    @AfterTest fun tearDown() {
        PeerMemory.reset()
        dir.deleteRecursively()
    }

    private fun bytesOnDisk() = dir.listFiles().orEmpty().filter { it.isFile }.joinToString("") { it.readBytes().decodeToString() }

    @Test fun savedFileIsEncryptedAndReadsBack() {
        PeerMemory.record(hash, listOf(ip to 100_000))
        PeerMemory.flush()
        assertTrue(File(dir, "peer-memory.bin").exists())
        assertFalse(ip in bytesOnDisk(), "peer address written in the clear")
        assertFalse(hash in bytesOnDisk(), "torrent hash written in the clear")

        PeerMemory.reset()
        assertEquals(listOf(ip), PeerMemory.best(hash))
    }

    @Test fun oldPlainFileIsMovedOverAndDeleted() {
        val now = System.currentTimeMillis()
        File(dir, "peer-memory.json").writeText("""{"$hash":[{"e":"$ip","r":50000,"s":$now}]}""")
        assertEquals(listOf(ip), PeerMemory.best(hash))
        assertFalse(File(dir, "peer-memory.json").exists())

        PeerMemory.flush()
        assertFalse(ip in bytesOnDisk())
        PeerMemory.reset()
        assertEquals(listOf(ip), PeerMemory.best(hash))
    }

    @Test fun nothingWrittenWhenThisDeviceCantEncrypt() {
        PeerMemory.seal = FakeSeal(works = false)
        PeerMemory.record(hash, listOf(ip to 100_000))
        PeerMemory.flush()
        assertEquals("", bytesOnDisk())
        assertEquals(listOf(ip), PeerMemory.best(hash)) // still remembered for this session
    }

    @Test fun unreadableFileStartsOverEmpty() {
        PeerMemory.record(hash, listOf(ip to 100_000))
        PeerMemory.flush()
        PeerMemory.reset()
        PeerMemory.seal = FakeSeal(key = 0x11) // a different key: the old file can't be opened
        assertEquals(emptyList(), PeerMemory.best(hash))
    }

    @Test fun clearDeletesTheFile() {
        PeerMemory.record(hash, listOf(ip to 100_000))
        PeerMemory.flush()
        PeerMemory.clear()
        assertFalse(File(dir, "peer-memory.bin").exists())
        PeerMemory.reset()
        assertEquals(0, PeerMemory.count())
    }
}

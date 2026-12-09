package io.github.aeradawn.riptide

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P17: the index pointer is found from the first few KB, not after 256 KB. */
class MkvCuesTest {
    private fun size(n: Int) = byteArrayOf(0x01, 0, 0, 0, 0, (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()) // 8-byte vint (marker 0x01)
    private fun el(id: ByteArray, body: ByteArray) = id + size(body.size) + body
    private val cuesId = byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)

    /** EBML header, Segment, SeekHead (Cues at [cuesPos] from the segment data), then 200 KB of zeros. */
    private fun mkv(cuesPos: Int): Pair<File, Int> {
        val ebml = el(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x82.toByte(), 0x84.toByte()) + "webm".toByteArray())
        val seek = el(byteArrayOf(0x4D, 0xBB.toByte()),
            el(byteArrayOf(0x53, 0xAB.toByte()), cuesId) +
                el(byteArrayOf(0x53, 0xAC.toByte()), byteArrayOf((cuesPos shr 24).toByte(), (cuesPos shr 16).toByte(), (cuesPos shr 8).toByte(), cuesPos.toByte())))
        val seekHead = el(byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74), seek)
        val segHead = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val bytes = ebml + segHead + seekHead + ByteArray(200 * 1024)
        val f = File.createTempFile("cues", ".mkv").apply { deleteOnExit(); writeBytes(bytes) }
        return f to ebml.size + segHead.size + seekHead.size
    }

    @Test fun foundFromTheFirstKb() {
        val (f, headerEnd) = mkv(cuesPos = 700_000_000)
        val r = MkvCues.hideIndex(f, readable = headerEnd.toLong())
        assertFalse(r.needMore)
        assertNotNull(r.found)
        assertTrue(r.found!!.second > 700_000_000L)
    }

    @Test fun tooFewBytesAsksForMore() {
        val (f, headerEnd) = mkv(cuesPos = 700_000_000)
        val r = MkvCues.hideIndex(f, readable = (headerEnd - 5).toLong())
        assertTrue(r.needMore)
        assertNull(r.found)
    }

    @Test fun wholeFileStillWorks() {
        val (f, _) = mkv(cuesPos = 700_000_000)
        assertEquals(false, MkvCues.hideIndex(f).needMore)
        assertNotNull(MkvCues.hideIndex(f).found)
    }

    /** P23: the SeekHead's other entries (here Attachments, fonts) give where the header ends. */
    @Test fun headerPartsAndTheirEnd() {
        fun pos(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        fun seek(id: ByteArray, at: Int) = el(byteArrayOf(0x4D, 0xBB.toByte()),
            el(byteArrayOf(0x53, 0xAB.toByte()), id) + el(byteArrayOf(0x53, 0xAC.toByte()), pos(at)))
        val attachId = byteArrayOf(0x19, 0x41, 0xA4.toByte(), 0x69)
        val ebml = el(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x82.toByte(), 0x84.toByte()) + "webm".toByteArray())
        val segHead = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        // Both Seek entries have the same size, so the SeekHead's size is known before the positions.
        val headSize = el(byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74), seek(cuesId, 0) + seek(attachId, 0)).size
        val seekHead = el(byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74), seek(cuesId, 700_000_000) + seek(attachId, headSize))
        val attachments = el(attachId, ByteArray(100 * 1024))
        val f = File.createTempFile("cues", ".mkv").apply { deleteOnExit(); writeBytes(ebml + segHead + seekHead + attachments + ByteArray(1024)) }
        val dataStart = (ebml.size + segHead.size).toLong()
        val r = MkvCues.hideIndex(f)
        assertNotNull(r.found)
        assertEquals(listOf(dataStart + headSize), r.parts)
        assertEquals(dataStart + headSize + attachments.size, MkvCues.elementEnd(f, r.parts[0]))
    }

    /** P31: fonts are read back out of an Attachments element; other attachments are left. */
    @Test fun attachedFontsAreRead() {
        fun file(name: String, mime: String, data: ByteArray) = el(byteArrayOf(0x61, 0xA7.toByte()),
            el(byteArrayOf(0x46, 0x6E), name.toByteArray()) + el(byteArrayOf(0x46, 0x60), mime.toByteArray()) + el(byteArrayOf(0x46, 0x5C), data))
        val att = el(byteArrayOf(0x19, 0x41, 0xA4.toByte(), 0x69),
            file("Font.ttf", "application/x-truetype-font", byteArrayOf(1, 2, 3)) + file("cover.jpg", "image/jpeg", byteArrayOf(9)) +
                file("Other.otf", "application/octet-stream", byteArrayOf(4, 5)))
        val pad = ByteArray(10)
        val f = File.createTempFile("att", ".mkv").apply { deleteOnExit(); writeBytes(pad + att) }
        val fonts = MkvCues.attachedFonts(f, pad.size.toLong())
        assertEquals(listOf("Font.ttf", "Other.otf"), fonts.map { it.first })
        assertEquals(listOf<Byte>(1, 2, 3), fonts[0].second.toList())
        assertTrue(MkvCues.attachedFonts(f, 0).isEmpty())
    }
}

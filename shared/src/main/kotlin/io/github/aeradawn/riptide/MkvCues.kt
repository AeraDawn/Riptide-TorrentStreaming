package io.github.aeradawn.riptide

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Some MKV files have no seek index (no "Cues"), so players can only play them from the start:
 * skipping jumps back to the beginning. For a fully downloaded MKV, this builds the index by
 * reading each cluster's start time, and serves the file with that index slipped in just
 * before the first cluster: a virtual file that seeks normally. The real file is untouched.
 */
object MkvCues {
    /** How to present the virtual file: [insertAt] in the original is where [cues] go. */
    class Patch(
        val insertAt: Long,
        val cues: ByteArray,
        /** Bytes to overwrite in the header (the Segment's size), at an original offset. */
        val headerPatchAt: Long,
        val headerPatch: ByteArray,
        val clusters: Int,
    ) {
        val extra get() = cues.size.toLong()
    }

    // A plain map behind a lock: "no patch needed" is stored as null, which ConcurrentHashMap
    // refuses (it threw a NullPointerException the second time a complete MKV was opened).
    private val cache = java.util.Collections.synchronizedMap(HashMap<String, Patch?>())

    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEKHEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_TIMECODE = 0xE7L

    /** Returns a patch if [file] is a complete MKV without a usable index; null otherwise. */
    fun patchFor(file: File, complete: Boolean): Patch? {
        if (!complete || !file.name.endsWith(".mkv", true) && !file.name.endsWith(".webm", true)) return null
        val key = file.absolutePath + ":" + file.length()
        if (cache.containsKey(key)) return cache[key]
        val p = runCatching { build(file) }.onFailure { TorrentEngine.note("PLAYER", "Couldn't index ${file.name}: ${it.message}") }.getOrNull()
        cache[key] = p
        return p
    }

    /**
     * For an MKV whose index (Cues) sits after the video (usually at the very end): a patch that
     * hides the SeekHead's pointer to it, so a player starts from the first frames instead of
     * first fetching the end of the file. Only the header must be on disk. Returns the patch and
     * where the Cues start, or null when there's nothing to hide (the index comes first, or no
     * SeekHead points to it).
     */
    fun hideIndex(file: File, readable: Long = Long.MAX_VALUE): Hidden = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val more = Hidden(null, needMore = readable != Long.MAX_VALUE)
            if (readable < 64) return more
            val ebml = readHeader(f, 0) ?: return more
            val segAt = ebml.headerLen + ebml.size
            if (segAt + 12 > readable) return more
            val seg = readHeader(f, segAt) ?: return Hidden.NONE
            if (seg.id != ID_SEGMENT) return Hidden.NONE
            val dataStart = segAt + seg.headerLen
            var at = dataStart
            var cuesAt = -1L
            var seekIdDataAt = -1L
            var seekIdLen = 0L
            // Where the SeekHead says the other header parts are (fonts can make these MBs).
            val parts = ArrayList<Long>()
            var attachAt = -1L
            val limit = dataStart + 2 * 1024 * 1024
            while (at < limit) {
                // Only the first [readable] bytes are on disk; past them it's zeros, not header.
                if (at + 12 > readable) return more
                val h = readHeader(f, at) ?: break
                when (h.id) {
                    ID_CUES -> return Hidden.NONE // the index comes before the video: nothing to wait for
                    ID_CLUSTER -> break
                    ID_SEEKHEAD -> {
                        if (at + h.headerLen + h.size > readable) return more
                        var c = at + h.headerLen
                        val ce = c + h.size
                        while (c < ce) {
                            val sk = readHeader(f, c) ?: break
                            if (sk.id == ID_SEEK) {
                                var d = c + sk.headerLen
                                val de = d + sk.size
                                var idAt = -1L; var idLen = 0L; var isCues = false; var pos = -1L; var sid = -1L
                                while (d < de) {
                                    val e = readHeader(f, d) ?: break
                                    if (e.id == ID_SEEK_ID) { idAt = d + e.headerLen; idLen = e.size; sid = readUInt(f, idAt, e.size); isCues = sid == ID_CUES }
                                    if (e.id == ID_SEEK_POSITION) pos = readUInt(f, d + e.headerLen, e.size)
                                    d += e.headerLen + e.size
                                }
                                if (isCues && pos >= 0) { cuesAt = dataStart + pos; seekIdDataAt = idAt; seekIdLen = idLen }
                                else if (pos >= 0 && sid != ID_CLUSTER) {
                                    parts += dataStart + pos
                                    if (sid == ID_ATTACHMENTS) attachAt = dataStart + pos
                                }
                            }
                            c += sk.headerLen + sk.size
                        }
                        // Index far past the header (at the end, as usual): it comes after the
                        // video, so no need to read on to the first Cluster (P17: saves seconds).
                        if (cuesAt >= limit && seekIdDataAt >= 0 && seekIdLen == 4L) return Hidden(hidePatch(seekIdDataAt) to cuesAt, false, parts.filter { it < cuesAt }, attachAt.takeIf { it in 0 until cuesAt } ?: -1)
                    }
                }
                if (h.unknown) break
                at += h.headerLen + h.size
            }
            if (cuesAt < 0 || seekIdDataAt < 0 || seekIdLen != 4L) return Hidden.NONE
            Hidden(hidePatch(seekIdDataAt) to cuesAt, false, parts.filter { it < cuesAt }, attachAt.takeIf { it in 0 until cuesAt } ?: -1)
        }
    }.getOrElse { Hidden.NONE }

    /**
     * [hideIndex]'s answer: [found] = the patch and where the Cues start; [needMore] = the bytes on
     * disk so far can't tell yet; [parts] = file positions of the other header parts the SeekHead
     * lists (Info, Tracks, Attachments, …) before the Cues: the header ends where the last one does;
     * [attachments] = where the Attachments element (fonts) starts, or -1.
     */
    class Hidden(val found: Pair<Patch, Long>?, val needMore: Boolean, val parts: List<Long> = emptyList(), val attachments: Long = -1) {
        companion object { val NONE = Hidden(null, false) }
    }

    // The Seek entry now names the segment Info instead: players look only for Cues.
    private fun hidePatch(seekIdDataAt: Long) = Patch(Long.MAX_VALUE / 2, ByteArray(0), seekIdDataAt, byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66), 0)

    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_ATTACHMENTS = 0x1941A469L
    private const val ID_ATTACHED_FILE = 0x61A7L
    private const val ID_FILE_NAME = 0x466EL
    private const val ID_FILE_MIME = 0x4660L
    private const val ID_FILE_DATA = 0x465CL

    /**
     * P31: an ID no Matroska reader knows, written over the Attachments element's own while its
     * fonts are still downloading: players skip it by its size instead of parsing zeros as fonts.
     */
    val SKIPPED_ID = byteArrayOf(0x1B, 0xAD.toByte(), 0xF0.toByte(), 0x0D)

    /** P31: the font files in the Attachments element at [at] (name, bytes); empty if none or unreadable. */
    fun attachedFonts(file: File, at: Long): List<Pair<String, ByteArray>> = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val a = readHeader(f, at)?.takeIf { it.id == ID_ATTACHMENTS && !it.unknown } ?: return@use emptyList()
            val out = ArrayList<Pair<String, ByteArray>>()
            var c = at + a.headerLen
            val end = c + a.size
            while (c < end) {
                val af = readHeader(f, c) ?: break
                if (af.id == ID_ATTACHED_FILE && !af.unknown) {
                    var name = ""; var mime = ""; var dataAt = -1L; var dataLen = 0L
                    var d = c + af.headerLen
                    val de = d + af.size
                    while (d < de) {
                        val e = readHeader(f, d) ?: break
                        val body = d + e.headerLen
                        when (e.id) {
                            ID_FILE_NAME -> name = readText(f, body, e.size)
                            ID_FILE_MIME -> mime = readText(f, body, e.size)
                            ID_FILE_DATA -> { dataAt = body; dataLen = e.size }
                        }
                        d = body + e.size
                    }
                    val font = mime.contains("font", true) || mime.contains("truetype", true) ||
                        name.substringAfterLast('.', "").lowercase() in setOf("ttf", "otf", "ttc", "otc")
                    if (font && dataAt >= 0 && dataLen in 1..(64L * 1024 * 1024)) {
                        val bytes = ByteArray(dataLen.toInt())
                        f.seek(dataAt); f.readFully(bytes)
                        out += (name.ifBlank { "font${out.size}.ttf" }) to bytes
                    }
                }
                c += af.headerLen + af.size
            }
            out
        }
    }.getOrDefault(emptyList())

    private fun readText(f: RandomAccessFile, at: Long, len: Long): String {
        val b = ByteArray(len.toInt().coerceIn(0, 1024))
        f.seek(at); f.readFully(b)
        return String(b, Charsets.UTF_8).trimEnd('\u0000')
    }

    /** End (file position) of the element starting at [at]; null if its header isn't readable or its size is unknown. */
    fun elementEnd(file: File, at: Long): Long? = runCatching {
        RandomAccessFile(file, "r").use { f -> readHeader(f, at)?.takeIf { !it.unknown }?.let { at + it.headerLen + it.size } }
    }.getOrNull()

    private class Header(val id: Long, val size: Long, val headerLen: Int, val sizeLen: Int, val unknown: Boolean)

    private fun readHeader(f: RandomAccessFile, at: Long): Header? {
        if (at >= f.length()) return null
        f.seek(at)
        val first = f.read()
        if (first <= 0) return null
        var idLen = 1
        while (idLen <= 4 && first and (0x80 shr (idLen - 1)) == 0) idLen++
        if (idLen > 4) return null
        var id = first.toLong()
        repeat(idLen - 1) { id = (id shl 8) or f.read().toLong() }
        val s0 = f.read()
        if (s0 <= 0) return null
        var sizeLen = 1
        while (sizeLen <= 8 && s0 and (0x80 shr (sizeLen - 1)) == 0) sizeLen++
        if (sizeLen > 8) return null
        var size = (s0 and (0xFF shr sizeLen)).toLong()
        var allOnes = size == (0xFF shr sizeLen).toLong()
        repeat(sizeLen - 1) {
            val b = f.read()
            if (b != 0xFF) allOnes = false
            size = (size shl 8) or b.toLong()
        }
        return Header(id, size, idLen + sizeLen, sizeLen, allOnes)
    }

    private fun readUInt(f: RandomAccessFile, at: Long, len: Long): Long {
        f.seek(at)
        var v = 0L
        repeat(len.toInt().coerceAtMost(8)) { v = (v shl 8) or f.read().toLong() }
        return v
    }

    private fun build(file: File): Patch? = RandomAccessFile(file, "r").use { f ->
        val end = f.length()
        // EBML header, then the Segment.
        val ebml = readHeader(f, 0) ?: return null
        val segAt = ebml.headerLen + ebml.size
        val seg = readHeader(f, segAt) ?: return null
        if (seg.id != ID_SEGMENT) return null
        val dataStart = segAt + seg.headerLen
        val segEnd = if (seg.unknown) end else minOf(end, dataStart + seg.size)

        var hasCues = false
        var seekHeadPointsToCues = false
        var firstCluster = -1L
        val clusters = ArrayList<Pair<Long, Long>>() // (timecode, offset in file)
        var at = dataStart
        while (at < segEnd) {
            val h = readHeader(f, at) ?: break
            when (h.id) {
                ID_CUES -> hasCues = true
                ID_SEEKHEAD -> {
                    var c = at + h.headerLen
                    val ce = c + h.size
                    while (c < ce) {
                        val s = readHeader(f, c) ?: break
                        if (s.id == ID_SEEK) {
                            var d = c + s.headerLen
                            val de = d + s.size
                            while (d < de) {
                                val e = readHeader(f, d) ?: break
                                if (e.id == ID_SEEK_ID && readUInt(f, d + e.headerLen, e.size) == ID_CUES) seekHeadPointsToCues = true
                                d += e.headerLen + e.size
                            }
                        }
                        c += s.headerLen + s.size
                    }
                }
                ID_CLUSTER -> {
                    if (firstCluster < 0) firstCluster = at
                    // The cluster's Timecode is (almost always) its first child.
                    var c = at + h.headerLen
                    val limit = c + 64
                    while (c < limit) {
                        val e = readHeader(f, c) ?: break
                        if (e.id == ID_TIMECODE) { clusters += readUInt(f, c + e.headerLen, e.size) to at; break }
                        c += e.headerLen + e.size
                    }
                }
            }
            if (h.unknown) break // can't skip an element of unknown size
            at += h.headerLen + h.size
        }
        // An index the player can find already exists: nothing to do.
        if (hasCues && seekHeadPointsToCues) return null
        if (firstCluster < 0 || clusters.size < 2) return null

        // Cues with fixed-width numbers, so their size doesn't depend on the positions inside.
        fun vint8(v: Long) = ByteArray(8).also { b -> b[0] = 0x01; for (i in 1..7) b[i] = (v shr (8 * (7 - i)) and 0xFF).toByte() }
        fun uint8(v: Long) = ByteArray(8) { i -> (v shr (8 * (7 - i)) and 0xFF).toByte() }
        fun el(id: ByteArray, body: ByteArray) = id + vint8(body.size.toLong()) + body
        val idCuePoint = byteArrayOf(0xBB.toByte())
        val idCueTime = byteArrayOf(0xB3.toByte())
        val idTrackPos = byteArrayOf(0xB7.toByte())
        val idCueTrack = byteArrayOf(0xF7.toByte())
        val idClusterPos = byteArrayOf(0xF1.toByte())
        val idCues = byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)
        fun cuePoint(time: Long, pos: Long) = el(idCuePoint, el(idCueTime, uint8(time)) + el(idTrackPos, el(idCueTrack, uint8(1)) + el(idClusterPos, uint8(pos))))
        val pointLen = cuePoint(0, 0).size
        val cuesLen = idCues.size + 8 + pointLen * clusters.size
        val body = ByteArrayOutputStream(pointLen * clusters.size)
        for ((time, offset) in clusters) {
            // Positions are relative to the Segment's data; clusters sit after the new Cues.
            body.write(cuePoint(time, offset + cuesLen - dataStart))
        }
        val cues = idCues + vint8(body.size().toLong()) + body.toByteArray()
        check(cues.size == cuesLen)

        // Grow the Segment's declared size by the inserted bytes (same field width).
        val sizeAt = segAt + (seg.headerLen - seg.sizeLen)
        val headerPatch = if (seg.unknown) ByteArray(0) else {
            val newSize = seg.size + cuesLen
            val w = seg.sizeLen
            if (newSize >= (1L shl (7 * w)) - 1) return null
            ByteArray(w) { i -> (newSize shr (8 * (w - 1 - i)) and 0xFF).toByte() }.also { it[0] = (it[0].toInt() or (0x80 shr (w - 1))).toByte() }
        }
        TorrentEngine.note("PLAYER", "${file.name} has no seek index; built one from ${clusters.size} clusters so skipping works")
        Patch(firstCluster, cues, sizeAt, headerPatch, clusters.size)
    }
}

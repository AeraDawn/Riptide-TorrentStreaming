package io.github.aeradawn.riptide.transcode

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Minimal MPEG-TS muxer for H.264 (Annex B) + AAC (ADTS), written as HLS segments.
 * A new segment starts on a video keyframe once [targetSegmentUs] has passed.
 * Timestamps are microseconds from the start of the stream.
 */
class TsMuxer(private val dir: File, private val targetSegmentUs: Long = 2_000_000L) {

    private val videoPid = 0x100
    private val audioPid = 0x101
    private val pmtPid = 0x1000
    private val continuity = IntArray(0x2000)

    private var out: OutputStream? = null
    private var segmentIndex = -1
    private var segmentStartUs = 0L
    private val segments = mutableListOf<Pair<String, Double>>() // name to seconds

    /** SPS + PPS from the encoder's codec-config buffer, repeated before every keyframe. */
    var videoConfig: ByteArray? = null

    /** Called with the number of finished segments whenever the playlist changes. */
    var onPlaylistUpdated: ((Int) -> Unit)? = null

    val playlist = File(dir, "index.m3u8")

    /** How much video (from the stream start) is in finished segments. */
    @Volatile var producedUs = 0L
        private set

    private class Packet(val data: ByteArray, val ptsUs: Long, val keyframe: Boolean)
    private val videoQueue = ArrayDeque<Packet>()
    private val audioQueue = ArrayDeque<Packet>()
    private var lastVideoInUs = Long.MIN_VALUE
    private var lastAudioInUs = Long.MIN_VALUE
    private var segAudioStartUs = Long.MIN_VALUE

    /** Optional log line per new segment (first few), for diagnosing A/V alignment. */
    var onLog: ((String) -> Unit)? = null

    // Audio and video reach us from separate encoders at different moments (audio usually runs
    // ahead). Packets are queued and written strictly in timestamp order, so each segment holds
    // exactly the audio that plays with its video and the two never drift between segments.

    @Synchronized
    fun writeVideo(annexB: ByteArray, ptsUs: Long, keyframe: Boolean) {
        videoQueue.addLast(Packet(annexB, ptsUs, keyframe))
        lastVideoInUs = maxOf(lastVideoInUs, ptsUs)
        drain()
    }

    @Synchronized
    fun writeAudio(adts: ByteArray, ptsUs: Long) {
        audioQueue.addLast(Packet(adts, ptsUs, false))
        lastAudioInUs = maxOf(lastAudioInUs, ptsUs)
        drain()
    }

    private fun drain() {
        while (true) {
            val v = videoQueue.firstOrNull()
            val a = audioQueue.firstOrNull()
            when {
                v != null && a != null -> if (a.ptsUs <= v.ptsUs) emitAudio(audioQueue.removeFirst()) else emitVideo(videoQueue.removeFirst())
                // One stream is momentarily empty: wait for it, unless it has fallen far behind
                // (or doesn't exist), so a missing track never stalls the other.
                v != null -> if (lastAudioInUs == Long.MIN_VALUE && videoQueue.size < 90 || lastAudioInUs != Long.MIN_VALUE && lastVideoInUs - lastAudioInUs < STALL_US) return else emitVideo(videoQueue.removeFirst())
                a != null -> if (lastVideoInUs == Long.MIN_VALUE && audioQueue.size < 400 || lastVideoInUs != Long.MIN_VALUE && lastAudioInUs - lastVideoInUs < STALL_US) return else emitAudio(audioQueue.removeFirst())
                else -> return
            }
        }
    }

    private fun emitVideo(p: Packet) {
        if (p.keyframe && (out == null || p.ptsUs - segmentStartUs >= targetSegmentUs)) startSegment(p.ptsUs)
        val o = out ?: return // wait for the first keyframe
        val parts = if (p.keyframe && videoConfig != null) listOf(AUD, videoConfig!!, p.data) else listOf(AUD, p.data)
        writePes(o, videoPid, 0xE0, parts, p.ptsUs, withPcr = true, randomAccess = p.keyframe, bounded = false)
    }

    private fun emitAudio(p: Packet) {
        val o = out ?: return // nothing before the first video keyframe
        if (segAudioStartUs == Long.MIN_VALUE) {
            segAudioStartUs = p.ptsUs
            if (segmentIndex < 4) onLog?.invoke("Segment $segmentIndex: video starts ${segmentStartUs / 1000} ms, audio ${p.ptsUs / 1000} ms")
        }
        writePes(o, audioPid, 0xC0, listOf(p.data), p.ptsUs, withPcr = false, randomAccess = false, bounded = true)
    }

    @Synchronized
    fun close() {
        runCatching { out?.close() }
        out = null
        videoQueue.clear(); audioQueue.clear()
    }

    private fun startSegment(ptsUs: Long) {
        out?.let { o ->
            o.close()
            segments += "seg$segmentIndex.ts" to (ptsUs - segmentStartUs) / 1_000_000.0
            producedUs = ptsUs
            writePlaylist()
        }
        segmentIndex++
        segmentStartUs = ptsUs
        segAudioStartUs = Long.MIN_VALUE
        val o = FileOutputStream(File(dir, "seg$segmentIndex.ts")).buffered(256 * 1024)
        out = o
        writePat(o)
        writePmt(o)
    }

    private fun writePlaylist() {
        val target = (segments.maxOfOrNull { it.second } ?: 2.0).let { kotlin.math.ceil(it).toInt().coerceAtLeast(1) }
        val text = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n")
            append("#EXT-X-TARGETDURATION:$target\n")
            append("#EXT-X-MEDIA-SEQUENCE:0\n")
            append("#EXT-X-PLAYLIST-TYPE:EVENT\n")
            append("#EXT-X-START:TIME-OFFSET=0\n")
            segments.forEach { (name, sec) -> append("#EXTINF:${"%.3f".format(java.util.Locale.US, sec)},\n$name\n") }
        }
        val tmp = File(dir, "index.m3u8.tmp")
        tmp.writeText(text)
        tmp.renameTo(playlist)
        onPlaylistUpdated?.invoke(segments.size)
    }

    // ---------- Packetizing ----------

    private fun nextCc(pid: Int): Int {
        val c = continuity[pid]
        continuity[pid] = (c + 1) and 0x0F
        return c
    }

    /** H.264 access unit delimiter, before each frame. */
    private val AUD = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())

    /**
     * Packs one PES packet into 188-byte TS packets. The payload comes in [parts] (delimiter,
     * stream config, frame) and is copied once, straight into the TS packets: joining the parts
     * and then copying them behind a header copied each video frame (up to a few hundred KB)
     * three times.
     */
    private fun writePes(
        o: OutputStream, pid: Int, streamId: Int, parts: List<ByteArray>, ptsUs: Long,
        withPcr: Boolean, randomAccess: Boolean, bounded: Boolean,
    ) {
        val pts = ptsUs * 90 / 1000 + 90_000 // 90 kHz, offset by 1s so it never goes negative
        val headerLen = 14
        val payloadSize = parts.sumOf { it.size }
        val pesLength = if (bounded) (payloadSize + 8).coerceAtMost(0xFFFF) else 0
        val pes = ByteArray(headerLen)
        pes[0] = 0; pes[1] = 0; pes[2] = 1; pes[3] = streamId.toByte()
        pes[4] = (pesLength shr 8).toByte(); pes[5] = pesLength.toByte()
        pes[6] = 0x80.toByte()          // marker bits
        pes[7] = 0x80.toByte()          // PTS only
        pes[8] = 5                      // header data length
        pes[9] = (0x21 or ((pts shr 29).toInt() and 0x0E)).toByte()
        pes[10] = (pts shr 22).toByte()
        pes[11] = (((pts shr 14).toInt() and 0xFE) or 1).toByte()
        pes[12] = (pts shr 7).toByte()
        pes[13] = (((pts shl 1).toInt() and 0xFE) or 1).toByte()
        val sources = listOf(pes) + parts
        val total = headerLen + payloadSize

        var offset = 0
        var first = true
        val packet = ByteArray(188)
        var src = 0      // which of [sources] the next byte comes from
        var srcPos = 0   // and where in it
        while (offset < total) {
            val pcr = first && withPcr
            val ra = first && randomAccess
            val minAf = if (pcr || ra) 2 + (if (pcr) 6 else 0) else 0
            val remaining = total - offset
            val payloadLen = minOf(remaining, 184 - minAf)
            val afTotal = 184 - payloadLen

            packet[0] = 0x47
            packet[1] = ((if (first) 0x40 else 0) or ((pid shr 8) and 0x1F)).toByte()
            packet[2] = pid.toByte()
            packet[3] = ((if (afTotal > 0) 0x30 else 0x10) or nextCc(pid)).toByte()
            var i = 4
            if (afTotal > 0) {
                packet[i++] = (afTotal - 1).toByte()
                if (afTotal >= 2) {
                    packet[i++] = ((if (pcr) 0x10 else 0) or (if (ra) 0x40 else 0)).toByte()
                    if (pcr) {
                        val base = (pts - 9_000).coerceAtLeast(0) // PCR slightly before PTS
                        packet[i++] = (base shr 25).toByte()
                        packet[i++] = (base shr 17).toByte()
                        packet[i++] = (base shr 9).toByte()
                        packet[i++] = (base shr 1).toByte()
                        packet[i++] = (((base and 1L) shl 7).toInt() or 0x7E).toByte()
                        packet[i++] = 0
                    }
                    while (i < 4 + afTotal) packet[i++] = 0xFF.toByte()
                }
            }
            var need = payloadLen
            while (need > 0) {
                val from = sources[src]
                val n = minOf(need, from.size - srcPos)
                System.arraycopy(from, srcPos, packet, i, n)
                i += n; need -= n; srcPos += n
                if (srcPos == from.size) { src++; srcPos = 0 }
            }
            o.write(packet)
            offset += payloadLen
            first = false
        }
    }

    private fun writePat(o: OutputStream) {
        val section = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (pmtPid shr 8)).toByte(), pmtPid.toByte(),
        )
        writePsi(o, 0, section)
    }

    private fun writePmt(o: OutputStream) {
        val section = byteArrayOf(
            0x02, 0xB0.toByte(), 0x17, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or (videoPid shr 8)).toByte(), videoPid.toByte(), 0xF0.toByte(), 0x00,
            0x1B, (0xE0 or (videoPid shr 8)).toByte(), videoPid.toByte(), 0xF0.toByte(), 0x00,
            0x0F, (0xE0 or (audioPid shr 8)).toByte(), audioPid.toByte(), 0xF0.toByte(), 0x00,
        )
        writePsi(o, pmtPid, section)
    }

    private fun writePsi(o: OutputStream, pid: Int, section: ByteArray) {
        val crc = crc32(section)
        val packet = ByteArray(188) { 0xFF.toByte() }
        packet[0] = 0x47
        packet[1] = (0x40 or ((pid shr 8) and 0x1F)).toByte()
        packet[2] = pid.toByte()
        packet[3] = (0x10 or nextCc(pid)).toByte()
        packet[4] = 0 // pointer field
        System.arraycopy(section, 0, packet, 5, section.size)
        var i = 5 + section.size
        packet[i++] = (crc shr 24).toByte(); packet[i++] = (crc shr 16).toByte()
        packet[i++] = (crc shr 8).toByte(); packet[i] = crc.toByte()
        o.write(packet)
    }

    private fun crc32(data: ByteArray): Int {
        var crc = -1
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 24)
            repeat(8) { crc = if (crc and 0x80000000.toInt() != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
        }
        return crc
    }

    companion object {
        private const val STALL_US = 3_000_000L

        /** 7-byte ADTS header for one AAC-LC frame. */
        fun adts(frame: ByteArray, sampleRate: Int, channels: Int): ByteArray {
            val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
            val freq = rates.indexOf(sampleRate).takeIf { it >= 0 } ?: 3
            val len = frame.size + 7
            val h = ByteArray(len)
            h[0] = 0xFF.toByte()
            h[1] = 0xF1.toByte()
            h[2] = ((1 shl 6) or (freq shl 2) or (channels shr 2)).toByte()
            h[3] = (((channels and 3) shl 6) or (len shr 11)).toByte()
            h[4] = ((len shr 3) and 0xFF).toByte()
            h[5] = (((len and 7) shl 5) or 0x1F).toByte()
            h[6] = 0xFC.toByte()
            System.arraycopy(frame, 0, h, 7, frame.size)
            return h
        }
    }
}

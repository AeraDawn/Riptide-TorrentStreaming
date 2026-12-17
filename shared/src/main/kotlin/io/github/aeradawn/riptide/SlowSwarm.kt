package io.github.aeradawn.riptide

import kotlin.math.max

/**
 * P53: a video whose bitrate is higher than what its swarm sends. Playing it as usual stalls
 * again and again (Arcane remux: needs ~12 MB/s, the swarm gave 1-3 MB/s; owner log 12-17).
 * Instead: notice it from the measured speed, say so, and offer to buffer first on disk (the
 * torrent keeps downloading ahead while paused) until there is enough to play through to the end
 * without stopping, or to play anyway. After a stall it holds on longer, not 5 s at a time.
 */
object SlowSwarm {
    data class Verdict(
        /** What the video needs, bytes a second (its size over its length). */
        val bitrate: Double,
        /** What the swarm sends, bytes a second (average of the last [Meter] samples). */
        val rate: Double,
        /** Bytes that must be on disk ahead of the player to play to the end without stopping. */
        val needAhead: Long,
        /** About how long from now until that much is there. -1: not at this speed (nothing coming in). */
        val waitSec: Long,
    ) {
        /** Share of the bitrate the swarm keeps up with (0..1+). */
        val keepsUp: Double get() = if (bitrate <= 0) 1.0 else rate / bitrate
    }

    /**
     * Null while the swarm keeps up (with a 10% margin) or not enough is known. Otherwise how much
     * to buffer: the shortfall over the rest of the video, plus 10% for the speed wandering.
     */
    fun assess(fileBytes: Long, durationMs: Long, positionMs: Long, rate: Double, aheadBytes: Long): Verdict? {
        if (fileBytes <= 0 || durationMs < 60_000 || rate < 0) return null
        val bitrate = fileBytes * 1000.0 / durationMs
        if (rate >= bitrate * 0.9) return null
        val restSec = max(0L, durationMs - positionMs) / 1000.0
        val needAhead = ((bitrate - rate) * restSec * 1.1).toLong().coerceAtMost(fileBytes)
        val missing = needAhead - aheadBytes
        val wait = when {
            missing <= 0 -> 0L
            rate < 1024 -> -1L
            else -> (missing / rate).toLong()
        }
        return Verdict(bitrate, rate, needAhead, wait)
    }

    /**
     * Download speed over the last [size] seconds (one [add] a second). Samples while the player
     * isn't reading from the torrent (paused with a full buffer) still count: the swarm's speed is
     * what matters, not what the player took.
     */
    class Meter(private val size: Int = 20) {
        private val samples = ArrayDeque<Long>()
        fun add(bytesPerSecond: Long) {
            samples.addLast(bytesPerSecond.coerceAtLeast(0))
            while (samples.size > size) samples.removeFirst()
        }
        fun clear() = samples.clear()
        /** Enough samples to judge the swarm: [size] seconds' worth. */
        val ready: Boolean get() = samples.size >= size
        val average: Double get() = if (samples.isEmpty()) 0.0 else samples.sum().toDouble() / samples.size
    }

    /** "12.4 MB/s" or "640 KB/s". */
    fun speed(bytesPerSecond: Double): String =
        if (bytesPerSecond >= 1024 * 1024) "%.1f MB/s".format(java.util.Locale.US, bytesPerSecond / (1024 * 1024))
        else "${(bytesPerSecond / 1024).toInt()} KB/s"

    /** "about 4 min", "about 1 h 20 min". */
    fun waitText(sec: Long): String = when {
        sec < 0 -> "a long time at this speed"
        sec < 60 -> "under a minute"
        sec < 3600 -> "about ${(sec + 59) / 60} min"
        else -> "about ${sec / 3600} h ${(sec % 3600) / 60} min"
    }
}

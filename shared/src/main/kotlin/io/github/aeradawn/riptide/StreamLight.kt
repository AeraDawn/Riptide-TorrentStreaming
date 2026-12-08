package io.github.aeradawn.riptide

/**
 * The little light on the player's transfer stats: how the download is keeping up.
 * One per open video (kept by the player controller, so hiding the controls doesn't reset it);
 * [update] is called with every stats poll (about once a second).
 */
class StreamLight {

    /** What the light shows. [blink] = pulses softly; otherwise solid. Colours are drawn by the player UI. */
    enum class State(val color: Long, val blink: Boolean, val meaning: String) {
        STALLED(0xFFE5484D, false, "Stalled: no peers"),
        GATHERING(0xFFE5484D, true, "Finding peers"),
        SLOW(0xFFF5C518, true, "Peers found, too slow to keep up yet"),
        STARVED(0xFFFF8A1F, false, "No more peers turning up, too slow to keep up"),
        WAIT_INDEX(0xFF3DD68C, true, "Fast enough, fetching the seek index"),
        GOOD(0xFF3DD68C, false, "Fast enough to keep up"),
        DONE(0xFF4C8DFF, false, "Whole file downloaded"),
        SEEDING(0xFF4C8DFF, true, "Whole file downloaded, sharing it"),
    }

    private val openedAt = System.currentTimeMillis()
    private var maxPeers = 0
    private var lastNewPeerAt = openedAt
    private var lastPeersAt = 0L
    private val rates = ArrayDeque<Int>()

    /** The light for [s]; [durationMs] is the video's length (0 when not known yet). */
    fun update(s: TorrentStream.Stats?, durationMs: Long, now: Long = System.currentTimeMillis()): State {
        if (s == null) return State.GATHERING
        if (s.complete) return if (s.uploadRate > 0) State.SEEDING else State.DONE
        // Smoothed over ~5 s, so a single slow second doesn't flip the light.
        rates.addLast(s.downloadRate)
        while (rates.size > 5) rates.removeFirst()
        val rate = rates.average()
        if (s.peers > maxPeers) { maxPeers = s.peers; lastNewPeerAt = now }
        if (s.peers > 0) lastPeersAt = now
        if (s.peers == 0) {
            // Still looking: the first 45 s, or 45 s after the last peer went away.
            val since = if (lastPeersAt > 0) lastPeersAt else openedAt
            return if (now - since < SEARCH_MS) State.GATHERING else State.STALLED
        }
        // What playback needs: the file's average rate, with a little headroom. Unknown length:
        // anything coming in counts as enough.
        val needed = if (durationMs > 0 && s.fileLength > 0) s.fileLength * 1000.0 / durationMs * 1.1 else 1.0
        if (rate < needed) return if (now - lastNewPeerAt < SEARCH_MS) State.SLOW else State.STARVED
        return if (s.indexReady) State.GOOD else State.WAIT_INDEX
    }

    private companion object {
        const val SEARCH_MS = 45_000L
    }
}

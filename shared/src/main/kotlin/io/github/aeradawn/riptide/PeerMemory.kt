package io.github.aeradawn.riptide

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers which peers sent each torrent's data fastest, so the next time anything from that
 * torrent plays (another episode, or the same one later) they're connected to straight away,
 * before trackers and the DHT have answered. Kept per torrent: the 30 best peers by their best
 * download speed seen, each with when it was last seen; at most 300 torrents, the oldest
 * dropped. Settings → Streaming → "Remember fast peers".
 *
 * A remembered peer may have moved or gone; connecting to one that's gone just fails quietly.
 */
object PeerMemory {
    private const val PER_TORRENT = 30
    private const val MAX_TORRENTS = 300
    private const val MAX_AGE_MS = 30L * 24 * 3600 * 1000

    private class Peer(val endpoint: String, var bestRate: Int, var seen: Long)

    private val file get() = File(Platform.dataDir, "peer-memory.json")
    private val byTorrent: MutableMap<String, MutableList<Peer>> by lazy { load() }
    @Volatile private var dirty = false
    private var lastSave = 0L

    @Synchronized private fun load(): MutableMap<String, MutableList<Peer>> = runCatching {
        val o = JSONObject(file.readText())
        val now = System.currentTimeMillis()
        o.keys().asSequence().toList().associateWith { k ->
            val a = o.getJSONArray(k)
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { Peer(it.getString("e"), it.optInt("r"), it.optLong("s")) }
                .filter { now - it.seen < MAX_AGE_MS }
                .toMutableList()
        }.filterValues { it.isNotEmpty() }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    @Synchronized private fun save() {
        if (!dirty) return
        val o = JSONObject()
        // Newest torrents first, so the oldest are the ones dropped past the limit.
        byTorrent.entries.sortedByDescending { e -> e.value.maxOfOrNull { it.seen } ?: 0 }.take(MAX_TORRENTS).forEach { (h, list) ->
            o.put(h, JSONArray().apply { list.forEach { put(JSONObject().put("e", it.endpoint).put("r", it.bestRate).put("s", it.seen)) } })
        }
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        }
        dirty = false
        lastSave = System.currentTimeMillis()
    }

    /**
     * Notes the peers currently sending [hash] data (called every few seconds while it plays).
     * [peers] are endpoint ("1.2.3.4:5678") and download speed from that peer.
     */
    @Synchronized fun record(hash: String, peers: List<Pair<String, Int>>) {
        if (!Settings.current.rememberPeers) return
        val fast = peers.filter { it.second >= 16 * 1024 } // ignore near-idle peers
        if (fast.isEmpty()) return
        val now = System.currentTimeMillis()
        val list = byTorrent.getOrPut(hash) { mutableListOf() }
        for ((ep, rate) in fast) {
            val p = list.firstOrNull { it.endpoint == ep }
            if (p == null) list += Peer(ep, rate, now) else { p.bestRate = maxOf(p.bestRate, rate); p.seen = now }
        }
        list.sortByDescending { it.bestRate }
        while (list.size > PER_TORRENT) list.removeAt(list.size - 1)
        dirty = true
        if (now - lastSave > 60_000) save()
    }

    /** The remembered peers for [hash], fastest first. */
    @Synchronized fun best(hash: String): List<String> =
        if (!Settings.current.rememberPeers) emptyList() else byTorrent[hash].orEmpty().map { it.endpoint }

    /** Writes out what's been noted (when a stream closes). */
    fun flush() = save()

    /** How many torrents have remembered peers (for Settings). */
    @Synchronized fun count(): Int = byTorrent.size

    @Synchronized fun clear() {
        byTorrent.clear(); dirty = true; save()
    }
}

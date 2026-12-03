package io.github.aeradawn.riptide

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Remembers which peers sent each torrent's data fastest, so the next time anything from that
 * torrent plays (another episode, or the same one later) they're connected to straight away,
 * before trackers and the DHT have answered. Kept per torrent: the 30 best peers by their best
 * download speed seen, each with when it was last seen; at most 300 torrents, the oldest
 * dropped. Settings → Streaming → "Remember fast peers".
 *
 * A remembered peer may have moved or gone; connecting to one that's gone just fails quietly.
 *
 * The file is encrypted ([LocalSeal]): peer addresses show who you downloaded from, and the
 * torrent hashes it's keyed by show what you watched. If this device can't encrypt, nothing is
 * written and peers are only remembered until the app closes. If the file can't be decrypted
 * (a key reset, say), it starts over empty: it's only a head start, nothing is lost.
 */
object PeerMemory {
    private const val PER_TORRENT = 30
    private const val MAX_TORRENTS = 300
    private const val MAX_AGE_MS = 30L * 24 * 3600 * 1000

    /** Starts the encrypted file, so a damaged or foreign file isn't taken for one. */
    private val MAGIC = "RPM1".toByteArray()

    private class Peer(val endpoint: String, var bestRate: Int, var seen: Long)

    /** Where the file lives and how it's encrypted (tests point these elsewhere). */
    internal var dir: () -> File = { Platform.dataDir }
    internal var seal: LocalSeal = PlatformSeal

    private val file get() = File(dir(), "peer-memory.bin")
    /** The unencrypted file earlier betas wrote: read once, then deleted. */
    private val oldFile get() = File(dir(), "peer-memory.json")

    private var loaded: MutableMap<String, MutableList<Peer>>? = null
    private val byTorrent: MutableMap<String, MutableList<Peer>>
        @Synchronized get() = loaded ?: load().also { loaded = it }
    @Volatile private var dirty = false
    private var lastSave = 0L

    @Synchronized private fun load(): MutableMap<String, MutableList<Peer>> {
        val sealed = runCatching { file.takeIf { it.exists() }?.readBytes() }.getOrNull()
        val text = sealed?.takeIf { it.size > MAGIC.size && it.copyOfRange(0, MAGIC.size).contentEquals(MAGIC) }
            ?.let { seal.open(it.copyOfRange(MAGIC.size, it.size)) }
            ?.decodeToString()
        val map = text?.let(::parse) ?: mutableMapOf()
        // An older, unencrypted file: take its peers if there's nothing newer, and don't leave it
        // lying around in the clear either way.
        if (oldFile.exists()) {
            if (sealed == null) runCatching { parse(oldFile.readText()) }.getOrNull()?.let { map.putAll(it); dirty = map.isNotEmpty() }
            oldFile.delete()
        }
        return map
    }

    private fun parse(json: String): MutableMap<String, MutableList<Peer>> = runCatching {
        val o = JSONObject(json)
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
        // Never written unencrypted: if this device can't encrypt, keep it in memory only.
        val sealed = seal.seal(o.toString().toByteArray()) ?: run { lastSave = System.currentTimeMillis(); return }
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(MAGIC + sealed)
            // Replaces the old file in one step. A rename does that on Android (where
            // java.nio.file is missing before Android 8); on Windows it fails when the file
            // exists, so there the move does it.
            if (!tmp.renameTo(file)) {
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
            dirty = false
        }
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

    /** Forgets every peer, on this device's disk too. */
    @Synchronized fun clear() {
        byTorrent.clear()
        dirty = false
        file.delete()
        oldFile.delete()
    }

    /** Drops what's in memory, so the next use reads the file again (tests). */
    @Synchronized internal fun reset() {
        loaded = null
        dirty = false
        lastSave = 0L
    }
}

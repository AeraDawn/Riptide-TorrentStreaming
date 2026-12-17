package io.github.aeradawn.riptide

import org.json.JSONObject

/**
 * F3: how fast torrents actually streamed for you, kept for search health. While a video plays,
 * the torrent's download speed is sampled every 5 s; at the end of a play its best 5 s goes into a
 * running average for that torrent and for its release group ("FraMeSToR", "t3nzin"…). Search then
 * trusts what a torrent (or its group's releases) really gave over a guess from seeder counts.
 * Only speeds are kept, by info-hash and group name; nothing about what you watched.
 */
object StreamHistory {
    data class Speed(val bytesPerSecond: Long, val plays: Int)

    private val prefs by lazy { Prefs("stream_history") }
    private val lock = Any()
    private var torrents: JSONObject? = null
    private var groups: JSONObject? = null

    private var playing: String? = null
    private var playingGroup: String? = null
    private var peak = 0L

    private fun load() {
        if (torrents != null) return
        torrents = runCatching { JSONObject(prefs.getString("torrents", null) ?: "{}") }.getOrDefault(JSONObject())
        groups = runCatching { JSONObject(prefs.getString("groups", null) ?: "{}") }.getOrDefault(JSONObject())
    }

    /** A 5 s sample while [hash] (named [name]) streams. A different torrent ends the last one's play. */
    fun sample(hash: String, name: String, bytesPerSecond: Long) = synchronized(lock) {
        if (hash != playing) { commitLocked(); playing = hash; playingGroup = releaseGroup(name); peak = 0 }
        if (bytesPerSecond > peak) peak = bytesPerSecond
    }

    /** Nothing streams now: the last play counts. */
    fun ended() = synchronized(lock) { commitLocked(); playing = null }

    private fun commitLocked() {
        val h = playing ?: return
        if (peak < 16 * 1024) return
        runCatching {
            load()
            add(torrents!!, h, peak)
            playingGroup?.let { add(groups!!, it, peak) }
            trim(torrents!!, 500); trim(groups!!, 300)
            prefs.edit().putString("torrents", torrents.toString()).putString("groups", groups.toString()).apply()
        }
        peak = 0
    }

    private fun add(o: JSONObject, key: String, speed: Long) {
        val old = o.optJSONObject(key)
        val n = old?.optInt("n") ?: 0
        val avg = old?.optLong("b") ?: speed
        // Recent plays count more (a swarm changes): 60/40 once there's history.
        val b = if (n == 0) speed else (avg * 0.6 + speed * 0.4).toLong()
        o.put(key, JSONObject().put("b", b).put("n", n + 1).put("t", System.currentTimeMillis()))
    }

    private fun trim(o: JSONObject, max: Int) {
        if (o.length() <= max) return
        val keys = o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("t") ?: 0 }
        keys.take(o.length() - max).forEach { o.remove(it) }
    }

    fun forTorrent(hash: String): Speed? = synchronized(lock) {
        runCatching { load(); torrents!!.optJSONObject(hash.lowercase())?.let { Speed(it.optLong("b"), it.optInt("n")) } }.getOrNull()
    }

    fun forGroup(group: String?): Speed? = synchronized(lock) {
        if (group.isNullOrBlank()) return null
        runCatching { load(); groups!!.optJSONObject(group.lowercase())?.let { Speed(it.optLong("b"), it.optInt("n")) } }.getOrNull()
    }

    /** Words after a dash that aren't groups ("WEB-DL", "Blu-Ray", "DTS-HD"…). */
    private val notGroups = setOf("dl", "rip", "ray", "hd", "ma", "x", "hdr", "dv", "sdr", "web", "avc", "hevc", "x264", "x265", "aac", "atmos", "remux", "uhd", "proper", "repack")
    private val trailingGroup = Regex("""-([A-Za-z0-9][A-Za-z0-9_.]{1,23})(?:\.[A-Za-z0-9]{2,4})?\s*$""")
    private val leadingTag = Regex("""^\s*\[([^\]]{2,30})]""")
    private val parenGroup = Regex("""\s([A-Za-z0-9][A-Za-z0-9_-]{1,23})\)(?:\.[A-Za-z0-9]{2,4})?\s*$""")

    /**
     * The release group of a torrent or file name, lowercase: "...HEVC-d3g.mkv" → "d3g",
     * "[SubsPlease] Show - 01" → "subsplease", "(1080p NF WEB-DL x265 t3nzin).mkv" → "t3nzin". Null if none.
     */
    fun releaseGroup(name: String): String? {
        val n = name.trim()
        leadingTag.find(n)?.groupValues?.get(1)?.trim()?.takeIf { !it.matches(Regex("""(?i)\d{3,4}p|hevc|x26[45]|.*\d{4}.*""")) }?.let { return it.lowercase() }
        trailingGroup.find(n)?.groupValues?.get(1)?.lowercase()?.takeIf { it !in notGroups }?.let { return it }
        parenGroup.find(n)?.groupValues?.get(1)?.let { return it.lowercase() }
        return null
    }
}

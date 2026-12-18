package io.github.aeradawn.riptide.search

import io.github.aeradawn.riptide.NameParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import kotlin.math.exp

/**
 * F3: how healthy a search result is, as a grade: SS, S, A+, A, B, C, D, F (best first), ? unknown.
 *
 * Sites' seeder counts are often stale or inflated, so results from public sources are checked
 * live: a UDP "scrape" (BEP 15) to the result's own trackers returns its seeders, leechers and
 * completed downloads now (up to 70 results in one small request per tracker), and the DHT is
 * asked who has it. Nothing from a private source is ever checked: not a site with a login,
 * cookie, key or passkey, not a private or semi-private site definition or Jackett/Prowlarr
 * indexer, not a tracker on your private-tracker list or with a passkey in its address. Asking
 * the DHT about a private torrent breaks most private trackers' rules ([mayCheck]). The grade weighs:
 * - seeders (live when we have them, the site's otherwise), on a log scale: 30+ is plenty;
 * - whether that swarm can keep up with the file: its size over a typical running time (45 min
 *   an episode, 2 h a film) against the speed that many seeders usually give. A 29 GB 4K remux
 *   with 12 seeders needs ~11 MB/s and gets ~3 (owner log 12-17 09:00: stalls every few seconds);
 * - a little for an active swarm (leechers, many completed);
 * - your own history ([StreamHistory]): how fast this torrent really streamed for you, or else how
 *   fast its release group's torrents did, over the guess from seeders.
 */
object TorrentHealth {
    /** Live counts: from a tracker scrape ([scraped]) and/or a DHT lookup ([dhtPeers]: peers found, -1 not asked). */
    data class Live(val seeders: Int, val leechers: Int, val completed: Int, val dhtPeers: Int = -1, val scraped: Boolean = true)

    data class Health(
        /** 0..1. */
        val score: Double,
        /** One of [GRADES], or "?" when nothing is known about its seeders. */
        val grade: String,
        val seeders: Int,
        val live: Boolean,
        /** One line: why this grade. */
        val why: String,
        /** The part of [why] warning that peers likely can't keep up with playback (shown red), or null. */
        val warn: String? = null,
    )

    /** The result's info-hash in lowercase hex, from its magnet; null without one. */
    fun hashOf(r: TorrentSearch.Result): String? {
        val m = r.magnet ?: return null
        val v = Regex("xt=urn:btih:([^&]+)", RegexOption.IGNORE_CASE).find(m)?.groupValues?.get(1) ?: return null
        return when (v.length) {
            40 -> v.lowercase().takeIf { it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            32 -> base32ToHex(v.uppercase())
            else -> null
        }
    }

    private fun base32ToHex(s: String): String? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var bits = 0; var value = 0
        val out = StringBuilder()
        for (c in s) {
            val i = alphabet.indexOf(c); if (i < 0) return null
            value = (value shl 5) or i; bits += 5
            if (bits >= 8) { bits -= 8; out.append("%02x".format((value shr bits) and 0xff)) }
        }
        return out.toString().takeIf { it.length == 40 }
    }

    /** The result's public UDP trackers (from its magnet), without ones carrying a passkey. */
    internal fun udpTrackers(r: TorrentSearch.Result): List<String> =
        Regex("[?&]tr=([^&]+)").findAll(r.magnet.orEmpty())
            .map { runCatching { URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrDefault("") }
            .filter { it.startsWith("udp://", ignoreCase = true) && !passkey.containsMatchIn(it.substringAfter("://").substringAfter('/', "")) }
            .toList()

    private val passkey = Regex("[A-Za-z0-9]{16,}")

    /**
     * Live counts for [results] (by info-hash), from their trackers, within [timeoutMs]. What
     * doesn't answer in time is left out. At most [MAX_TRACKERS] trackers, the most shared first.
     */
    suspend fun check(results: List<TorrentSearch.Result>, timeoutMs: Long = 4_000): Map<String, Live> = withContext(Dispatchers.IO) {
        val sources = publicSources()
        // Owner (12-17): a private torrent's health never comes from public sources. Besides each
        // result's own source, a hash that also turns up from a private source, or that Riptide
        // already knows as private, isn't checked either.
        val notPublic = results.filter { !mayCheck(it, sources) }.mapNotNull { hashOf(it) }.toSet()
        val ok = results.filter { mayCheck(it, sources) }.filter { r ->
            val h = hashOf(r) ?: return@filter false
            h !in notPublic && !io.github.aeradawn.riptide.TorrentEngine.knownPrivate(h)
        }
        val scraped = scrapeAll(ok, timeoutMs)
        // DHT: the best-looking public ones (it's one lookup each), at the same time budget.
        val dht = if (io.github.aeradawn.riptide.Settings.current.dhtOn)
            runCatching { io.github.aeradawn.riptide.TorrentEngine.dhtPeerCounts(ok.sortedByDescending { it.seeders }.mapNotNull { hashOf(it) }.distinct().take(DHT_LOOKUPS), (timeoutMs / 1000).toInt().coerceAtLeast(2)) }.getOrDefault(emptyMap())
            else emptyMap()
        val out = HashMap<String, Live>()
        for ((h, l) in scraped) out[h] = l
        for ((h, n) in dht) out[h] = out[h]?.copy(dhtPeers = n) ?: Live(-1, -1, -1, n, scraped = false)
        io.github.aeradawn.riptide.TorrentEngine.debug("SEARCH") { "health: ${ok.size} of ${results.size} results from public sources; ${scraped.size} scraped, ${dht.size} looked up on the DHT" }
        out
    }

    @Volatile private var sourcesAt = 0L
    @Volatile private var sources: Set<String> = emptySet()

    /**
     * Names (lowercase) of the sources whose results may be checked live: sites with no login,
     * cookie or secret in their settings whose community definition (if any) says "public", and
     * Jackett/Prowlarr indexers marked public. Anything unknown counts as private. Kept 10 minutes.
     */
    internal suspend fun publicSources(): Set<String> {
        val now = System.currentTimeMillis()
        if (now - sourcesAt < 600_000 && sourcesAt > 0) return sources
        val types = runCatching { Definitions.all().associate { it.id to it.type.lowercase() } }.getOrDefault(emptyMap())
        val set = HashSet<String>()
        for (site in SiteSearch.sites()) {
            if (!site.enabled) continue
            val secrets = runCatching { org.json.JSONObject(site.config.ifBlank { "{}" }) }.getOrNull()?.let { j ->
                j.keys().asSequence().any { k -> k.lowercase().let { "key" in it || "pass" in it || "user" in it || "cookie" in it || "token" in it } && j.optString(k).isNotBlank() }
            } ?: false
            val public = site.cookie.isBlank() && !secrets && !passkey.containsMatchIn(site.url.substringAfter("://").substringAfter('/', "")) &&
                (site.definition.isBlank() || types[site.definition] == "public")
            if (public) set += site.name.lowercase()
        }
        if (TorrentSearch.bridgeConfigured) runCatching { TorrentSearch.indexers() }.getOrNull()?.filter { !it.private }?.forEach { set += it.name.lowercase() }
        sources = set; sourcesAt = now
        return set
    }

    /** Whether [r] may be checked live at all: a magnet from a public source, no private tracker in it. */
    internal fun mayCheck(r: TorrentSearch.Result, publicNames: Set<String>): Boolean {
        val m = r.magnet ?: return false
        if (r.cookie.isNotBlank() || r.indexer.lowercase() !in publicNames || hashOf(r) == null) return false
        val trackers = Regex("[?&]tr=([^&]+)").findAll(m).map { runCatching { URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrDefault("") }.toList()
        val settings = io.github.aeradawn.riptide.Settings.current
        return trackers.none { t -> settings.matchesPrivateHost(t) || passkey.containsMatchIn(t.substringAfter("://").substringAfter('/', "")) }
    }

    private suspend fun scrapeAll(results: List<TorrentSearch.Result>, timeoutMs: Long): Map<String, Live> = withContext(Dispatchers.IO) {
        val byTracker = HashMap<String, MutableSet<String>>()
        for (r in results) {
            val h = hashOf(r) ?: continue
            for (t in udpTrackers(r)) byTracker.getOrPut(t.lowercase().trimEnd('/')) { LinkedHashSet() } += h
        }
        if (byTracker.isEmpty()) return@withContext emptyMap()
        val trackers = byTracker.entries.sortedByDescending { it.value.size }.take(MAX_TRACKERS)
        val found = java.util.concurrent.ConcurrentHashMap<String, Live>()
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                trackers.map { (url, hashes) ->
                    async {
                        for (chunk in hashes.toList().chunked(70)) runCatching {
                            scrape(url, chunk, (timeoutMs - 500).coerceAtLeast(1000).toInt()).forEach { (h, l) ->
                                found.merge(h, l) { a, b -> Live(maxOf(a.seeders, b.seeders), maxOf(a.leechers, b.leechers), maxOf(a.completed, b.completed)) }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        HashMap(found)
    }

    /** BEP 15: connect, then scrape [hashes] (at most 70). */
    private fun scrape(url: String, hashes: List<String>, timeoutMs: Int): Map<String, Live> {
        val u = URI(url)
        val host = u.host ?: return emptyMap()
        val port = if (u.port > 0) u.port else return emptyMap()
        val addr = InetAddress.getByName(host)
        DatagramSocket().use { sock ->
            sock.soTimeout = timeoutMs
            val rnd = java.util.Random()
            val tid = rnd.nextInt()
            val connect = ByteBuffer.allocate(16).putLong(0x41727101980L).putInt(0).putInt(tid).array()
            sock.send(DatagramPacket(connect, connect.size, addr, port))
            val buf = ByteArray(8 + 12 * 70 + 64)
            val reply = DatagramPacket(buf, buf.size)
            sock.receive(reply)
            val rb = ByteBuffer.wrap(buf, 0, reply.length)
            if (reply.length < 16 || rb.int != 0 || rb.int != tid) return emptyMap()
            val conn = rb.long
            val tid2 = rnd.nextInt()
            val req = ByteBuffer.allocate(16 + 20 * hashes.size).putLong(conn).putInt(2).putInt(tid2)
            for (h in hashes) req.put(ByteArray(20) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() })
            val ra = req.array()
            sock.send(DatagramPacket(ra, ra.size, addr, port))
            val reply2 = DatagramPacket(buf, buf.size)
            sock.receive(reply2)
            val sb = ByteBuffer.wrap(buf, 0, reply2.length)
            if (reply2.length < 8 || sb.int != 2 || sb.int != tid2) return emptyMap()
            val out = HashMap<String, Live>()
            for (h in hashes) {
                if (sb.remaining() < 12) break
                val seeders = sb.int; val completed = sb.int; val leechers = sb.int
                out[h] = Live(seeders.coerceAtLeast(0), leechers.coerceAtLeast(0), completed.coerceAtLeast(0))
            }
            return out
        }
    }

    /**
     * The grade for [r]. [live]: its live counts, if checked. [videos]: how many videos it holds
     * (a pack: its size is shared between them), when known.
     */
    fun of(r: TorrentSearch.Result, live: Live?, videos: Int? = null): Health {
        // Live scrape first; a DHT count (peers of any kind, so about half seeders) can raise it
        // or stand in for a missing scrape. The site's number only when nothing live is known.
        val scraped = live?.takeIf { it.scraped && it.seeders >= 0 }?.seeders
        val fromDht = live?.dhtPeers?.takeIf { it > 0 }?.let { (it + 1) / 2 }
        val seeds = when {
            scraped != null && fromDht != null -> maxOf(scraped, fromDht)
            scraped != null -> scraped
            fromDht != null -> fromDht
            else -> r.seeders
        }
        val isLive = scraped != null || fromDht != null
        if (seeds < 0) return Health(0.4, "?", -1, false, "Seeders unknown")
        val seedScore = seederFactor(seeds)
        // Can the swarm keep up with the file? Only bites for big files with few seeders.
        // Episodes run ~45 min, films ~2 h. A season pack with no count: about 10 episodes.
        val p = NameParser.parse(r.title)
        val pack = p.season != null && p.episode == null
        val episode = p.episode != null || pack || (videos ?: 1) > 1
        val n = (videos ?: if (pack) 10 else 1).coerceAtLeast(1)
        val perVideo = if (r.size > 0) r.size / n else 0L
        val need = if (perVideo > 0) perVideo / ((if (episode) 45 else 120) * 60.0) else 0.0
        val model = SWARM_MAX * (1 - exp(-seeds / SWARM_SEEDS))
        // Your own history beats the guess: this torrent's real speed, else its group's (blended).
        val hash = hashOf(r)
        val mine = hash?.let { io.github.aeradawn.riptide.StreamHistory.forTorrent(it) }
        val group = io.github.aeradawn.riptide.StreamHistory.releaseGroup(r.title)
        val groupSpeed = if (mine == null) io.github.aeradawn.riptide.StreamHistory.forGroup(group) else null
        val speed = when {
            mine != null -> mine.bytesPerSecond.toDouble()
            groupSpeed != null -> 0.6 * model + 0.4 * groupSpeed.bytesPerSecond
            else -> model
        }
        val fit = if (need > 0) (speed / need).coerceAtMost(1.0) else 1.0
        val active = (live?.leechers ?: r.leechers.coerceAtLeast(0)) > 0 || (live?.completed ?: 0) > 100
        val score = (seedScore * (0.35 + 0.65 * fit) + (if (active && seeds > 0) 0.03 else 0.0) +
            (if (mine != null && fit >= 1.0) 0.03 else 0.0)).coerceIn(0.0, 1.0)
        val grade = gradeFor(score)
        val mb = 1024.0 * 1024
        var warn: String? = null
        val why = buildString {
            append("$seeds seeder${if (seeds == 1) "" else "s"}")
            append(when {
                scraped != null && fromDht != null -> " (checked live, ${live.dhtPeers} on the DHT)"
                scraped != null -> " (checked live)"
                fromDht != null -> " (about, from ${live.dhtPeers} peers on the DHT)"
                else -> " (the site's count)"
            })
            // Owner (12-17): "fast enough for its size" next to a D read as nonsense. Say what drives
            // the grade (few seeders) and give the numbers instead of a verdict.
            when {
                seeds == 0 -> append(" · nobody is sharing it")
                seeds < FEW_SEEDS -> append(" · few seeders, can drop out mid-play")
                seeds < 15 -> append(" · some seeders")
                else -> append(" · plenty of seeders")
            }
            if (seeds > 0 && need > 0) {
                val num = { v: Double -> if (v / mb < 1) "%.1f".format(java.util.Locale.US, v / mb) else "%.0f".format(java.util.Locale.US, v / mb) }
                val speedPart = "needs ~${num(need)} MB/s, peers give ~${num(speed)}"
                if (fit < 0.8) {
                    // Owner (12-17): shown red.
                    warn = "too slow to play: $speedPart"
                    append(" · $warn")
                } else append(" · $speedPart")
            }
            if (mine != null) append(" · streamed ~%.1f MB/s for you".format(java.util.Locale.US, mine.bytesPerSecond / mb))
            else if (groupSpeed != null) append(" · $group releases streamed ~%.1f MB/s for you".format(java.util.Locale.US, groupSpeed.bytesPerSecond / mb))
        }
        return Health(score, grade, seeds, isLive, why, warn)
    }

    /** Owner (12-17): SS, S, A+, A, B, C, D, F, best first. SS: plenty of seeders, active, keeps up with its size. */
    val GRADES = listOf("SS", "S", "A+", "A", "B", "C", "D", "F")

    internal fun gradeFor(score: Double): String = when {
        score >= 0.97 -> "SS"; score >= 0.92 -> "S"; score >= 0.87 -> "A+"; score >= 0.8 -> "A"
        score >= 0.68 -> "B"; score >= 0.5 -> "C"; score >= 0.3 -> "D"; else -> "F"
    }

    private const val MAX_TRACKERS = 8
    /** DHT lookups per search (one each, in parallel). */
    private const val DHT_LOOKUPS = 12
    /** Typical swarm speed: about SWARM_MAX at many seeders, ~63% of it at SWARM_SEEDS (owner logs 12-17: 12 seeds ~3 MB/s, 31 ~5-7). */
    private const val SWARM_MAX = 6.0 * 1024 * 1024
    private const val SWARM_SEEDS = 12.0
    /** Below this many seeders the reason line warns that the swarm can vanish. */
    private const val FEW_SEEDS = 5
}

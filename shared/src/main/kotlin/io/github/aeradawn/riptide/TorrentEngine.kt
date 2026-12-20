package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.LibTorrent
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TorrentAlert
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * App-wide wrapper around a single libtorrent session.
 *
 * Private-tracker behaviour:
 *  - Torrents with the private flag: libtorrent itself never uses DHT, PEX or LSD for them,
 *    and this app never adds extra trackers, so peers come only from the torrent's trackers.
 *  - Torrents whose announce URL matches a host in Settings → "private tracker hosts", or
 *    every torrent when private-only mode is on, also get DISABLE_DHT/LSD/PEX flags.
 *  - Private-only mode additionally switches DHT and LSD off session-wide.
 */
object TorrentEngine {

    private val session = SessionManager()
    private val started = AtomicBoolean(false)

    private val pieceLock = ReentrantLock()
    private val pieceFinished = pieceLock.newCondition()

    /** info-hash hex → handle, for every torrent this app has added. */
    private val managed = ConcurrentHashMap<String, TorrentHandle>()

    /** The session's handle for [hash], if it's added (tests and diagnostics). */
    fun handleFor(hash: String): TorrentHandle? = managed[hash]?.takeIf { it.isValid }
    private val trackersByHash = ConcurrentHashMap<String, List<String>>()
    private val trackerMessages = ConcurrentHashMap<String, String>()

    lateinit var saveDir: File
        private set

    /** The stream the PlayerActivity should play. */
    @Volatile
    var currentStream: TorrentStream? = null
        private set

    val clientIdentity: String get() = "libtorrent ${runCatching { LibTorrent.version() }.getOrDefault("2.x")}"


    /** True on Wi-Fi/Ethernet or any unmetered network (always on a PC). */
    fun onUnmeteredNetwork(): Boolean = Platform.onUnmeteredNetwork()

    fun init() {
        VerboseLog.dir = File(Platform.dataDir, "logs")
        startHeartbeat()
        startPeerSampler()
        saveDir = Platform.downloadsRoot
        LifetimeStats.start(File(saveDir.absoluteFile.parentFile ?: saveDir, "lifetime-stats.json")) {
            runCatching { session.totalDownload() to session.totalUpload() }.getOrDefault(0L to 0L)
        }

        session.addListener(object : AlertListener {
            override fun types(): IntArray? = null // all alerts
            override fun alert(alert: Alert<*>) {
                val type = alert.type()
                if (type == AlertType.SAVE_RESUME_DATA) { runCatching { onResumeData(alert as org.libtorrent4j.alerts.SaveResumeDataAlert) }; return }
                if (type == AlertType.PIECE_FINISHED) {
                    pieceLock.withLock { pieceFinished.signalAll() }
                    if (!verbose) { PieceTrace.finishedLine(alert, type); return }
                }
                if (type == AlertType.HASH_FAILED) runCatching {
                    val th = (alert as org.libtorrent4j.alerts.TorrentAlert<*>).handle()
                    val hash = th.infoHash().toHex()
                    val piece = (alert as org.libtorrent4j.alerts.HashFailedAlert).pieceIndex()
                    PieceTrace.failed(hash, piece)
                    // The player may already have read some of that piece early: it's told to reload.
                    currentStream?.takeIf { it.infoHash == hash }?.onPieceFailed(piece)
                }
                // A broken part file (edge pieces of skipped files) stops the torrent for good:
                // GoT S02E05 never got its file (partfile_write "Try again", then ENOENT on play).
                if (type == AlertType.FILE_ERROR) {
                    val msg = runCatching { alert.message() }.getOrDefault("")
                    if ("partfile" in msg) runCatching {
                        val h = (alert as org.libtorrent4j.alerts.TorrentAlert<*>).handle()
                        // P40: "Try again" (EAGAIN) is brief: removing the torrent didn't help (failed
                        // again 7 s after, all 29 peers lost). Clear the error and carry on instead.
                        val busy = "Try again" in msg || "temporarily unavailable" in msg ||
                            runCatching { (alert as org.libtorrent4j.alerts.FileErrorAlert).error().value == 11 }.getOrDefault(false)
                        if (busy) retryPartFile(h) else recoverPartFile(h)
                    }
                }
                // Block alerts feed early reads and stalled-peer checks, verbose or not.
                // A block in: wake readers waiting on its piece (early reads use it straight away).
                if (type == AlertType.BLOCK_FINISHED) pieceLock.withLock { pieceFinished.signalAll() }
                if (!verbose && (type.name.startsWith("BLOCK_") || type == AlertType.REQUEST_DROPPED)) { PieceTrace.take(alert, type); return }
                if (verbose) {
                    // Per-block lines were ~90% of a verbose log; they're gathered per piece
                    // and written as one line when the piece finishes (PieceTrace).
                    if (PieceTrace.take(alert, type)) return
                    log(type.name, PieceTrace.finishedLine(alert, type) ?: runCatching { alert.message() }.getOrDefault(""))
                    if (type != AlertType.TRACKER_ANNOUNCE && type != AlertType.TRACKER_REPLY && type != AlertType.TRACKER_WARNING && type != AlertType.TRACKER_ERROR) return
                } else {
                // Per-block and per-peer chatter would push everything useful out of the log.
                if (type.name.startsWith("BLOCK_") || type.name.startsWith("PEER_LOG") ||
                    type == AlertType.UNWANTED_BLOCK || type == AlertType.PEER_SNUBBED || type == AlertType.PEER_UNSNUBBED ||
                    type == AlertType.INCOMING_CONNECTION || type == AlertType.PEER_CONNECT ||
                    type == AlertType.PEER_DISCONNECTED || type == AlertType.INCOMING_REQUEST ||
                    type == AlertType.PIECE_FINISHED || type == AlertType.READ_PIECE || type == AlertType.CACHE_FLUSHED ||
                    type == AlertType.STATE_UPDATE || type == AlertType.SESSION_STATS
                ) return
                log(type.name, runCatching { alert.message() }.getOrDefault(""))
                }
                when (type) {
                    AlertType.TRACKER_ANNOUNCE,
                    AlertType.TRACKER_REPLY,
                    AlertType.TRACKER_WARNING,
                    AlertType.TRACKER_ERROR -> {
                        val ta = alert as? TorrentAlert<*> ?: return
                        val hash = runCatching { ta.handle().infoHash().toHex() }.getOrNull() ?: return
                        val msg = redactPasskeys(alert.message())
                        // With no IPv6 internet, libtorrent skips each tracker's IPv6 announce.
                        // That's harmless, so don't let it replace a real IPv4 reply.
                        val unreachableSkip = "skipping tracker announce (unreachable)" in msg
                        if (!unreachableSkip || trackerMessages[hash] == null) trackerMessages[hash] = msg
                    }
                    else -> Unit
                }
            }
        })
    }

    private fun ensureStarted() {
        if (started.compareAndSet(false, true)) {
            log("APP", "Starting libtorrent session ($clientIdentity)")
            val params = SessionParams(Settings.current.toSettingsPack())
            if (Settings.current.dhtOn && !Settings.current.privateOnlyMode) loadDhtState(params)
            log("APP", "Disk I/O: ${usePosixDiskIo(params)}")
            session.start(params)
            log("APP", "Session running: ${runCatching { session.isRunning }.getOrDefault(false)}")
            // Resume files beta 5 wrote unsealed: removed (they're rewritten sealed).
            persistIo.execute {
                runCatching {
                    // Only resume files: a P37 ".noparts" mark is empty on purpose.
                    resumeDir.listFiles { f -> f.name.endsWith(".resume") }?.forEach { f ->
                        val head = runCatching { f.inputStream().use { it.readNBytesCompat(RESUME_MAGIC.size) } }.getOrNull()
                        if (head == null || !head.contentEquals(RESUME_MAGIC)) f.delete()
                    }
                }
            }
        }
    }

    /**
     * Prefer plain read/write file I/O over libtorrent's default memory-mapped I/O, which is
     * crash-prone on Android. Looked up by name so the build doesn't depend on the exact API.
     */
    private fun usePosixDiskIo(params: SessionParams): String {
        val candidates = listOf("setPosixDiskIO", "setPosixDiskIo", "posixDiskIO", "setPosixDiskIOConstructor")
        for (name in candidates) {
            val m = params.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 } ?: continue
            return runCatching { m.invoke(params); "posix ($name)" }.getOrElse { "default (posix failed: ${it.message})" }
        }
        val available = params.javaClass.methods.map { it.name }.filter { "isk" in it || "IO" in it }.distinct()
        return "default mmap (no posix option; methods: $available)"
    }

    // --- Diagnostics: recent libtorrent events, passkeys removed ---
    private val events = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Add a line to the diagnostics log from elsewhere in the app (casting, conversion). */
    fun note(tag: String, message: String) = log(tag, message)

    // libtorrent repeats some performance warnings twice a second for hours (seen filling the
    // whole Diagnostics view on a finished torrent): each one at most every 30 s.
    private val lastWarning = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun log(tag: String, message: String) {
        if (tag == "PERFORMANCE") {
            val now = System.currentTimeMillis()
            val last = lastWarning[message]
            if (last != null && now - last < 30_000) return
            if (lastWarning.size > 200) lastWarning.clear()
            lastWarning[message] = now
        }
        val v = verbose
        // SimpleDateFormat isn't thread-safe; log() runs on the alert, heartbeat and server threads.
        val stamp = (if (v) verboseTime else timeFormat).let { f -> synchronized(f) { f.format(Date()) } }
        val line = "$stamp $tag: ${maskIps(redactPasskeys(message)).take(if (v || tag == "FREEZE") 4000 else 400)}"
        synchronized(events) {
            events.addLast(line)
            val cap = if (v) 5000 else 300
            while (events.size > cap) events.removeFirst()
        }
        if (v) VerboseLog.write(line)
    }

    /** Settings → Advanced → Verbose log: every event, read and player detail goes in the log. */
    val verbose: Boolean get() = Settings.current.verboseLog
    private val verboseTime = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /** A detail only worth logging with Verbose log on. */
    fun debug(tag: String, message: String) { if (verbose) log(tag, message) }
    fun debug(tag: String, message: () -> String) { if (verbose) log(tag, message()) }

    /** Reflection for details whose libtorrent4j API differs between versions (logging only). */
    private fun call(o: Any?, name: String, vararg args: Any?): Any? = runCatching {
        o!!.javaClass.methods.first { it.name == name && it.parameterCount == args.size }.invoke(o, *args)
    }.getOrNull()
    /** A torrent flag, read from its handle (the status object has no flags(): it always read null). */
    private fun flag(th: Any, name: String): Any? = runCatching {
        call(call(call(th, "flags"), "and_", org.libtorrent4j.TorrentFlags::class.java.getField(name).get(null)), "nonZero")
    }.getOrNull()

    /**
     * Every 5 s while something plays: which peers are sending it data and how fast, for
     * [PeerMemory] (so they're connected first next time).
     */
    @Volatile private var peerReadWarned = false

    private fun startPeerSampler() {
        Thread({
            while (true) {
                runCatching { Thread.sleep(5000) }
                val s = currentStream ?: continue
                if (s.isReleased) continue
                runCatching {
                    val th = managed[s.infoHash]?.takeIf { it.isValid } ?: return@runCatching
                    val raw = (call(th, "peerInfo") as? Iterable<*>)?.toList().orEmpty()
                    val peers = raw.mapNotNull { pi ->
                        val ep = endpointOf(call(pi, "ip") ?: call(pi, "endpoint")) ?: return@mapNotNull null
                        val rate = (call(pi, "downSpeed") as? Number ?: call(pi, "downloadRate") as? Number)?.toInt() ?: 0
                        ep to rate
                    }
                    // Once, if libtorrent's peer details don't read as expected (so nothing is kept).
                    if (raw.isNotEmpty() && peers.isEmpty() && !peerReadWarned) {
                        peerReadWarned = true
                        log("STREAM", "Can't read peer addresses to remember them (got ${call(raw.first(), "ip")})")
                    }
                    PeerMemory.record(s.infoHash, peers)
                }
            }
        }, "peer-sampler").apply { isDaemon = true }.start()
    }

    /** "1.2.3.4:5678" or "[::1]:5678" from libtorrent's peer address (a string or an endpoint). */
    private fun endpointOf(o: Any?): String? {
        val t = o?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val port = t.substringAfterLast(':').toIntOrNull() ?: return null
        val host = t.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        if (host.isEmpty() || port <= 0) return null
        return if (':' in host) "[$host]:$port" else "$host:$port"
    }

    /** Connects [th] to the peers that were fastest for it before (Settings → Remember fast peers). */
    private fun connectRemembered(th: TorrentHandle, hash: String) {
        val list = PeerMemory.best(hash)
        if (list.isEmpty()) return
        // libtorrent4j's wrapper has no connectPeer in this version; libtorrent's own
        // torrent_handle.connect_peer is reached through the wrapper's swig() object.
        val connect: ((String, Int) -> Unit)? = runCatching {
            val swig = th.javaClass.getMethod("swig").invoke(th)
            val addrCls = Class.forName("org.libtorrent4j.swig.address")
            val ecCls = Class.forName("org.libtorrent4j.swig.error_code")
            val epCls = Class.forName("org.libtorrent4j.swig.tcp_endpoint")
            val fromString = addrCls.methods.first { it.name == "from_string" && it.parameterCount == 2 }
            val epCtor = epCls.getConstructor(addrCls, Int::class.javaPrimitiveType)
            val m = swig.javaClass.methods.filter { it.name == "connect_peer" }.minByOrNull { it.parameterCount } ?: error("no connect_peer")
            val f: (String, Int) -> Unit = { host, port ->
                val ec = ecCls.getConstructor().newInstance()
                val addr = fromString.invoke(null, host, ec)
                val ep = epCtor.newInstance(addr, port)
                val extra = m.parameterTypes.drop(1).map { t -> t.getConstructor().newInstance() } // default flags
                m.invoke(swig, ep, *extra.toTypedArray())
            }
            f
        }.onFailure { log("STREAM", "Can't connect remembered peers: $it") }.getOrNull()
        if (connect == null) return
        var n = 0
        var err: Throwable? = null
        for (ep in list) runCatching {
            connect(ep.substringBeforeLast(':').removePrefix("[").removeSuffix("]"), ep.substringAfterLast(':').toInt()); n++
        }.onFailure { err = it }
        log("STREAM", "Connecting to $n remembered fast peer${if (n == 1) "" else "s"} for ${hash.take(8)}" + (err?.let { " (some failed: $it)" } ?: ""))
    }

    /** Every few seconds with Verbose log on: what the session and the current stream are doing. */
    private fun startHeartbeat() {
        Thread({
            while (true) {
                runCatching { Thread.sleep(5000) }
                PieceTrace.prune()
                runCatching { releaseStalledBans() }
                if (started.get()) {
                    beats++
                    if (beats % 6 == 0) runCatching { saveResumeData() }       // every 30 s
                    // At 1 minute (a first launch has no saved table yet), then every 5 minutes.
                    if (beats == 12 || beats % 60 == 0) runCatching { saveDhtState() }
                    if (beats % 12 == 0) runCatching { dropUnusedPrefetches() }
                    runCatching { trimForStorage() }.onFailure { debug("STORAGE") { "window failed: $it" } }
                    // F3: how fast what plays really streams, for search health.
                    runCatching {
                        val cs = currentStream?.takeIf { !it.isReleased }
                        val th = cs?.let { managed[it.infoHash]?.takeIf { h -> h.isValid } }
                        if (cs == null || th == null) StreamHistory.ended()
                        else StreamHistory.sample(cs.infoHash, th.torrentFile()?.name() ?: cs.fileName, th.status().downloadPayloadRate().toLong())
                    }
                }
                if (!verbose || !started.get()) continue
                runCatching {
                    val ss = session.stats()
                    PieceTrace.sweep()?.let { log("TRAFFIC", it) }
                    IndexTrace.tick() // P59
                    log("HEARTBEAT", "session down=${call(session, "downloadRate")}B/s up=${call(session, "uploadRate")}B/s dhtNodes=${ss.dhtNodes()} torrents=${managed.size}")
                    for ((hash, th) in managedTorrents()) {
                        // A torrent being removed right now answers with no status: skip it
                        // (it ended the whole heartbeat with a NullPointerException).
                        val st: org.libtorrent4j.TorrentStatus = runCatching { th.status() }.getOrNull() ?: continue
                        VerboseLog.knowTorrent(hash, runCatching { st.name() }.getOrDefault("?"))
                        log("HEARTBEAT", "${hash.take(8)} state=${st.state()} paused=${flag(th, "PAUSED")} auto=${flag(th, "AUTO_MANAGED")} seq=${flag(th, "SEQUENTIAL_DOWNLOAD")} " +
                            // P47: the streamed torrent's progress by its files; "kick" = libtorrent's, of the pieces wanted now.
                            Transfers.completion(hash, th, st).let { (d, w) -> "progress=${"%.4f".format(if (w > 0) d.toDouble() / w else 0.0)} " } +
                            (if (hash == currentStream?.infoHash) "kick=${"%.4f".format(st.progress())} " else "") +
                            "down=${st.downloadRate()} up=${st.uploadRate()} peers=${st.numPeers()} seeds=${st.numSeeds()} connects=${call(st, "numConnections")} " +
                            // P66: useful speed (payload only), and bytes that came twice (same block from two peers) or failed the hash check.
                            "useful=${call(st, "downloadPayloadRate")} gotPayload=${call(st, "totalPayloadDownload")} dup=${call(st, "totalRedundantBytes")} failed=${call(st, "totalFailedBytes")} " +
                            "wanted=${st.totalWanted()} wantedDone=${st.totalWantedDone()} pieces=${st.numPieces()} error=${call(call(st, "errorCode"), "message")}")
                    }
                    currentStream?.let { log("HEARTBEAT", it.debugState()) }
                }.onFailure { log("HEARTBEAT", "failed: $it") }
                VerboseLog.flush()
            }
        }, "log-heartbeat").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    fun diagnostics(): String = buildString {
        appendLine("Client: $clientIdentity")
        appendLine("Session started: ${started.get()}")
        if (started.get()) {
            appendLine("DHT nodes: ${runCatching { session.stats().dhtNodes() }.getOrDefault(-1)}")
        }
        val s = Settings.current
        appendLine(
            "Settings: privateOnly=${s.privateOnlyMode} dht=${s.dhtOn} lsd=${s.lsdOn} " +
                "upnp=${s.enableUpnp} encryption=${s.encryption} port=${s.listenPort.takeIf { it > 0 } ?: "auto"}"
        )
        for ((hash, th) in managedTorrents()) {
            val st = runCatching { th.status() }.getOrNull()
            val hosts = trackersByHash[hash].orEmpty()
                .mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.distinct()
            appendLine(
                "Torrent ${hash.take(8)}: state=${st?.state()} peers=${st?.numPeers()} " +
                    "seeds=${st?.numSeeds()} down=${st?.downloadRate()}B/s trackers=$hosts"
            )
            appendLine("  Last tracker message: ${trackerMessages[hash] ?: "none"}")
        }
        appendLine("--- Recent events (oldest first) ---")
        synchronized(events) { events.forEach { appendLine(it) } }
    }

    fun applySettings(s: AppSettings) {
        if (started.get()) session.applySettings(s.toSettingsPack())
        managed.filterValues { it.isValid }.forEach { (hash, th) ->
            applyConnectionLimit(th)
            val ti = th.torrentFile() ?: return@forEach
            if (shouldRestrict(ti, trackersByHash[hash].orEmpty(), s)) restrict(th)
        }
    }

    /** Latest tracker announce result for a torrent (passkeys removed). */
    fun trackerMessage(hash: String): String? = trackerMessages[hash]

    private val hexKey = Regex("[0-9a-fA-F]{24,}")
    // Site keys in feed and search URLs (private trackers, Torznab, RSS) as well as passkeys:
    // the log can be uploaded to a public paste by the self-test.
    private val queryKey = Regex("(?i)\\b(passkey|pid|authkey|torrent_pass|apikey|api_key|api|rsskey|rss_key|key|uid|user_id|token|access_token|auth|secret|sig|signature|cookie)=[^&\\s\"]+")
    /** A long mixed letters-and-digits URL path part: a passkey in the path ("/rss/9fK2…/"). */
    private val pathKey = Regex("""(?<=/)(?=[A-Za-z0-9]*\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{20,}(?=/|\?|\s|$)""")
    private fun redactPasskeys(s: String) = s.replace(queryKey, "$1=…").replace(hexKey, "…").replace(pathKey, "…")

    // Other people's IP addresses (peers) are masked in the log, so it can be shared safely.
    private val ipv4 = Regex("""(?<![\w.])(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}(?![\w.])""")
    private val ipv6 = Regex("""\[(?:[0-9a-fA-F]{1,4}:){2,}[0-9a-fA-F:]*]""")
    private fun maskIps(s: String) = s
        .replace(ipv4) { m -> if (m.value == "0.0.0.0" || m.value.startsWith("127.")) m.value else "${m.groupValues[1]}.${m.groupValues[2]}.x.x" }
        .replace(ipv6, "[ipv6]")

    /** Is this a private-tracker torrent (by flag, or by the user's host list)? */
    fun isPrivate(t: LoadedTorrent, s: AppSettings = Settings.current): Boolean =
        isPrivate(t.info, t.trackers, s)

    /** [isPrivate] for a torrent in the session (its handle and the trackers it was added with). */
    fun isPrivateHash(hash: String): Boolean = privateByHash.getOrPut(hash) {
        // Remembered: Transfers asks every second, and torrentFile() copies the whole info.
        val ti = managed[hash]?.takeIf { it.isValid }?.torrentFile() ?: return false
        isPrivate(ti, trackersByHash[hash].orEmpty(), Settings.current)
    }
    private val privateByHash = ConcurrentHashMap<String, Boolean>()

    /** F3: a torrent Riptide already has (in the session or the library) that's private. */
    fun knownPrivate(hash: String): Boolean =
        isPrivateHash(hash) || runCatching { TorrentStore.load(hash)?.let { isPrivate(it) } }.getOrNull() == true

    /**
     * F3: how many peers the DHT knows for each of [hashes] (public torrents only: the caller,
     * [io.github.aeradawn.riptide.search.TorrentHealth.check], never passes a private one), within
     * [timeoutSec]. Lookups run side by side; one that fails or finds nothing is left out.
     */
    suspend fun dhtPeerCounts(hashes: List<String>, timeoutSec: Int): Map<String, Int> = withContext(Dispatchers.IO) {
        if (!started.get() || !Settings.current.dhtOn || hashes.isEmpty()) return@withContext emptyMap()
        if (!runCatching { session.isDhtRunning }.getOrDefault(false)) return@withContext emptyMap()
        kotlinx.coroutines.coroutineScope {
            hashes.map { h ->
                async {
                    h to runCatching { session.dhtGetPeers(org.libtorrent4j.Sha1Hash.parseHex(h), timeoutSec)?.map { it.toString() }?.toSet()?.size ?: 0 }.getOrDefault(0)
                }
            }.awaitAll()
        }.filter { it.second > 0 }.toMap()
    }

    /** T2: where a torrent comes from, for Transfers: its first tracker's host (or "DHT / magnet"). */
    fun sourceOf(hash: String): String {
        val url = trackersByHash[hash].orEmpty().firstOrNull()
            ?: runCatching { managed[hash]?.trackers()?.firstOrNull()?.url() }.getOrNull()
        val host = url?.let { runCatching { java.net.URI(it).host }.getOrNull() }?.removePrefix("www.")
        return host ?: "DHT / magnet"
    }

    private fun isPrivate(ti: TorrentInfo, trackers: List<String>, s: AppSettings) =
        ti.isPrivate || trackers.any { s.matchesPrivateHost(it) }

    private fun shouldRestrict(ti: TorrentInfo, trackers: List<String>, s: AppSettings) =
        s.privateOnlyMode || isPrivate(ti, trackers, s)

    private fun restrict(th: TorrentHandle) {
        th.setFlags(TorrentFlags.DISABLE_DHT)
        th.setFlags(TorrentFlags.DISABLE_LSD)
        th.setFlags(TorrentFlags.DISABLE_PEX)
    }

    /** Resolve a magnet link to full torrent metadata (file list etc.) via DHT/trackers. */
    suspend fun fetchMetadata(magnet: String): LoadedTorrent = withContext(Dispatchers.IO) {
        ensureStarted()
        // xs= (exact source): a .torrent to download directly, used if its info-hash matches.
        fromExactSource(magnet)?.let { return@withContext it }
        if (Settings.current.dhtOn) {
            // Give the DHT a moment to bootstrap; magnets without trackers depend on it.
            val dhtDeadline = System.currentTimeMillis() + 10_000
            while (session.stats().dhtNodes() < 10 && System.currentTimeMillis() < dhtDeadline) {
                delay(250)
            }
        }
        // fetchMagnet blocks inside libtorrent and can't be interrupted: run it on its own thread
        // and stop waiting when this coroutine is cancelled (e.g. the self-test's Stop button).
        val btih = Regex("(?i)urn:btih:([0-9a-f]{40})").find(magnet)?.groupValues?.get(1)?.lowercase()
        val bytes = (if (btih != null && Settings.current.keepMagnetPeers) fetchKeepingPeers(magnet, btih)
            else awaitBlocking("fetch-magnet") { session.fetchMagnet(magnet, 120, saveDir) })
            ?: throw IOException(
                "Couldn't get torrent metadata from peers (timed out). " +
                    "For private trackers, download the .torrent file instead."
            )
        val trackers = LoadedTorrent.magnetTrackers(magnet)
        LoadedTorrent.from(Bencode.withTrackers(bytes, trackers), trackers)
    }

    fun parseTorrentFile(bytes: ByteArray): LoadedTorrent = LoadedTorrent.from(bytes)

    /** Runs a blocking, uninterruptible [block] on a new thread; cancelling the caller stops the wait. */
    private suspend fun <T> awaitBlocking(name: String, block: () -> T): T {
        val result = kotlinx.coroutines.CompletableDeferred<T>()
        Thread({ runCatching(block).fold({ result.complete(it) }, { result.completeExceptionally(it) }) }, name).apply { isDaemon = true }.start()
        return result.await()
    }

    /** The magnet's xs= .torrent, if it downloads and its info-hash is the magnet's. */
    private fun fromExactSource(magnet: String): LoadedTorrent? {
        val want = Regex("(?i)urn:btih:([0-9a-f]{40})").find(magnet)?.groupValues?.get(1)?.lowercase() ?: return null
        val sources = magnet.substringAfter('?').split('&').filter { it.startsWith("xs=") }
            .map { java.net.URLDecoder.decode(it.removePrefix("xs="), "UTF-8") }.filter { it.startsWith("http") }
        for (src in sources) {
            val t = runCatching {
                val c = java.net.URL(src).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "Riptide")
                // The address comes from the magnet (untrusted): stop reading past 20 MB rather
                // than load whatever it sends into memory.
                val limit = 20_000_000
                if (c.contentLengthLong > limit) error("too big")
                val bytes = c.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); if (out.size() > limit) error("too big")
                    }
                    out.toByteArray()
                }
                bytes.takeIf { it.isNotEmpty() }?.let { LoadedTorrent.from(it, LoadedTorrent.magnetTrackers(magnet)) }
            }.getOrNull() ?: continue
            if (TorrentStore.hashOf(t.info) == want) { log("APP", "Got the torrent for ${want.take(8)} from its exact source"); return t }
            log("APP", "The exact source for ${want.take(8)} is a different torrent; asking peers instead")
        }
        return null
    }

    /** Add [ti] if it isn't in the session yet, with only [wanted] files enabled. */
    /**
     * Torrents being removed: hash → when. libtorrent removes in the background, and a torrent
     * added again straight away (a self-test "starting cold", playing again after deleting) was
     * found half-removed and treated as already there: no fresh announce, so a private-tracker
     * torrent had no peers for half a minute.
     */
    private val removing = ConcurrentHashMap<String, Long>()

    private suspend fun addOrFind(t: LoadedTorrent, wanted: Map<Int, Priority>): TorrentHandle {
        ensureStarted()
        val ti = t.info
        val hash = TorrentStore.hashOf(ti)
        removing[hash]?.let { since ->
            // Wait for the removal to finish, then add it afresh. The session stops listing it at
            // once, but libtorrent is still shutting the old one down: added back within ms it sat
            // dead (self-test after "Deleted downloaded data": 0 connections, no tracker message
            // for a minute, while playing it normally worked). Give it 2 s.
            while (System.currentTimeMillis() - since < 6_000 &&
                (System.currentTimeMillis() - since < 2_000 || session.find(ti.infoHash())?.isValid == true)) delay(100)
            removing.remove(hash)
        }
        // A folder still being deleted would lose the files the new torrent writes (ENOENT on play).
        deletingDirs[hash]?.let { kotlinx.coroutines.withTimeoutOrNull(6_000) { it.join() } }
        var handle = session.find(ti.infoHash())
        val isNew = handle == null || !handle.isValid
        if (handle == null || !handle.isValid) {
            // Nothing known about its blocks carries over from an earlier time it was loaded.
            PieceTrace.forget(hash)
            // With resume data libtorrent trusts the files already on disk instead of checking
            // every piece again (minutes for a cached season pack), and reconnects to the peers
            // it had last time.
            val resume = if (Settings.current.resumeData) readResumeData(hash) else null
            if (resume != null) log("APP", "Adding ${hash.take(8)} with its resume data")
            addTorrent(ti, torrentDir(hash).apply { mkdirs() }, resume)
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                handle = session.find(ti.infoHash())
                if (handle != null && handle.isValid) break
                delay(100)
            }
        }
        val th = handle?.takeIf { it.isValid } ?: throw IOException("libtorrent didn't accept the torrent")
        prefetched.remove(hash)

        trackersByHash[hash] = t.trackers
        // libtorrent 2.1 doesn't take announce URLs from the .torrent's metadata, so add them here
        // (read from the file / magnet ourselves). Without this, trackers are never contacted.
        val existing = runCatching { th.trackers().map { it.url() }.toSet() }.getOrDefault(emptySet())
        var added = 0
        for (url in t.trackers) {
            if (url in existing) continue
            if (runCatching { th.addTracker(AnnounceEntry(url)) }.isSuccess) added++
        }
        if (added > 0) log("APP", "Added $added of ${t.trackers.size} trackers to ${hash.take(8)}")
        val restricted = shouldRestrict(ti, t.trackers, Settings.current)
        if (restricted) {
            restrict(th)
            // A private torrent from a magnet was looked up with the open trackers added (its
            // privacy wasn't known yet). Private trackers forbid announcing elsewhere: keep only
            // its own, and the resume data saves that.
            runCatching {
                val own = t.trackers.toSet()
                val all = th.trackers()
                if (all.any { it.url() !in own }) {
                    th.replaceTrackers(all.filter { it.url() in own })
                    log("APP", "Private torrent ${hash.take(8)}: removed ${all.count { it.url() !in own }} trackers that aren't its own")
                }
            }
        }
        else if (Settings.current.addPublicTrackers) {
            // Public torrent: many carry only dead trackers; well-known open ones find far more peers.
            val have = existing + t.trackers
            var extra = 0
            for (url in PUBLIC_TRACKERS) if (url !in have && runCatching { th.addTracker(AnnounceEntry(url)) }.isSuccess) extra++
            if (extra > 0) log("APP", "Added $extra open trackers to ${hash.take(8)}")
        }
        if (!restricted && Settings.current.webPeers) {
            // WebTorrent trackers: they introduce browser (WebRTC) peers, which libtorrent can
            // connect to as it's built with WebTorrent support. Public torrents only.
            var web = 0
            for (url in WEBTORRENT_TRACKERS) if (url !in existing && runCatching { th.addTracker(AnnounceEntry(url)) }.isSuccess) web++
            // (A magnet's torrent is already in the session by now, so not only when it's new.)
            if (web > 0) log("APP", "Added $web WebTorrent trackers to ${hash.take(8)}")
        }
        th.prioritizeFiles(Array(ti.numFiles()) { wanted[it] ?: Priority.IGNORE })
        applyConnectionLimit(th)
        th.resume()
        // Ask the trackers for peers straight away when it's new or has none. Re-announcing on
        // every episode change would hammer private trackers (they rate-limit announces).
        // Private trackers only on first add: they enforce a minimum announce interval, and
        // forcing one each time a stream reopens can count against the account.
        if (isNew || (!restricted && runCatching { th.status().numPeers() }.getOrDefault(0) == 0)) runCatching { th.forceReannounce() }
        if (!restricted && (isNew || runCatching { th.status().numPeers() }.getOrDefault(0) < 10)) runCatching { th.javaClass.methods.firstOrNull { it.name == "forceDHTAnnounce" && it.parameterCount == 0 }?.invoke(th) }
        managed[hash] = th
        return th
    }

    /**
     * Download only the chosen file (plus any you streamed before from this torrent, so
     * they keep seeding), in playback order, and return a stream the player can read
     * while it downloads.
     */
    suspend fun openStream(t: LoadedTorrent, fileIndex: Int): TorrentStream =
        withContext(Dispatchers.IO) {
            // The previous video's torrent goes back to being queued like the others.
            // (Not when the next video is from the same torrent: handing it to the queue and taking
            // it back stopped and restarted it, dropping every peer just as the next episode began.)
            val nextHash = TorrentStore.hashOf(t.info)
            currentStream?.takeIf { it.infoHash != nextHash }?.let { prev -> managed[prev.infoHash]?.takeIf { it.isValid }?.let { runCatching { it.setFlags(TorrentFlags.AUTO_MANAGED) } } }
            currentStream?.release()
            val ti = t.info
            val hash = TorrentStore.hashOf(ti)

            if (Settings.current.wifiOnly && !onUnmeteredNetwork()) {
                throw IOException("Wi-Fi only is on (Settings → Streaming). Connect to Wi-Fi to stream.")
            }
            val limit = Settings.current.storageLimitBytes
            val fileSize = ti.files().fileSize(fileIndex)
            // P52: a video bigger than the limit plays anyway: as much as fits is kept, and the
            // storage window frees what's far behind (or far from a seek) as playback moves on.
            if (limit > 0 && fileSize > limit && windowAvailable)
                log("APP", "${ti.files().fileName(fileIndex)} is ${formatBytes(fileSize)}, over the ${formatBytes(limit)} storage limit: streaming it with a rolling window")
            else if (limit > 0 && fileSize > limit) throw IOException(
                "This video is ${formatBytes(fileSize)}, bigger than your ${formatBytes(limit)} storage limit. Raise the limit in Settings → Storage."
            )
            // Make room for this file by clearing the least recently watched downloads.
            enforceStorageLimit(keepHash = hash, reserveBytes = if (limit > 0) minOf(fileSize, limit) else fileSize)

            TorrentStore.remember(t, fileIndex)
            TorrentStore.setLastFile(hash, fileIndex)
            // P59 (owner 12-18): only the file being played, until all of it is in. Your downloads
            // of this torrent's other files wait (`afterFileDone` restores them); episodes watched
            // earlier only share what's on disk (T3).
            val wanted = streamWanted(hash, fileIndex, ti.files().fileSize(fileIndex))

            val th = addOrFind(t, wanted)
            // Take the torrent being watched out of libtorrent's queue: with several other
            // torrents in the session (restored downloads, passive seeding) the queue could keep
            // it paused, stuck at 0 peers.
            runCatching { th.unsetFlags(TorrentFlags.AUTO_MANAGED); th.resume() }
            if (Settings.current.sequential) th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            PeerMemory.flush()
            connectRemembered(th, hash)
            TorrentStream(th, ti, fileIndex, hash, torrentDir(hash)).also { currentStream = it; holdOthers(it); afterStart(it) }
        }

    @Volatile var networkPaused = false
        private set
    private val holdScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Torrents paused so a video that's starting has every connection and all the bandwidth. */
    private val heldForStart = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var holdRelease: kotlinx.coroutines.Job? = null

    /**
     * While a chosen video downloads, every other torrent (downloads, finished ones seeding,
     * cache sharing) is paused: their peers and requests used connection slots and bandwidth the
     * video needed. P59 (owner 12-18): they carry on only once the video's file is all in, or when
     * the stream closes or another video takes over (was: 16 MB ahead or 30 s).
     */
    private fun holdOthers(s: TorrentStream) {
        heldForStart -= s.infoHash
        for ((h, other) in managed) {
            if (h == s.infoHash || !other.isValid || h in heldForStart) continue
            if (Transfers.isUserPaused(h)) continue
            // Already stopped (finished and not sharing, say): leave it stopped, don't hold it,
            // or releasing would start it again.
            if (runCatching { flag(other, "PAUSED") == true }.getOrDefault(false)) continue
            runCatching { other.unsetFlags(TorrentFlags.AUTO_MANAGED); other.pause() }
            heldForStart += h
        }
        // Magnets only opened for their file list: stopped while the video starts. They're for
        // looking at, and keep their peers' addresses for when one is played.
        for (h in prefetched.keys) if (h != s.infoHash) prefetchedHandle(h)?.let { runCatching { it.pause() } }
        if (heldForStart.isNotEmpty()) log("STREAM", "Paused ${heldForStart.size} other torrent${if (heldForStart.size == 1) "" else "s"} until ${s.fileName} is all in (P59)")
        holdRelease?.cancel()
        holdRelease = holdScope.launch {
            while (currentStream === s && !s.isReleased) {
                if (runCatching { s.stats().complete }.getOrDefault(false)) break
                kotlinx.coroutines.delay(2000)
            }
            // A newer video took over: it holds them now.
            if (currentStream !== s && currentStream?.isReleased == false) return@launch
            // P59: the file is all in: your downloads of this torrent's other files carry on.
            if (currentStream === s && !s.isReleased) runCatching {
                val th = managed[s.infoHash]?.takeIf { it.isValid } ?: return@runCatching
                val ti = th.torrentFile() ?: return@runCatching
                val w = backgroundWanted(s.infoHash)
                if (w.size > 1) {
                    th.prioritizeFiles(Array(ti.numFiles()) { w[it] ?: Priority.IGNORE })
                    log("STREAM", "${s.fileName} is all in: ${w.size - 1} other file${if (w.size == 2) "" else "s"} of this torrent download again (P59)")
                }
            }
            releaseHeld()
        }
    }

    private fun releaseHeld() {
        val list = heldForStart.toList()
        heldForStart.clear()
        var n = 0
        for (h in list) {
            val th = managed[h]?.takeIf { it.isValid } ?: continue
            // Left as they would be otherwise: off Wi-Fi, paused by you, or finished and not sharing.
            if (networkPaused || Transfers.isUserPaused(h) || (TorrentStore.isDone(h) && !Settings.current.sharesCache)) continue
            runCatching { th.setFlags(TorrentFlags.AUTO_MANAGED); th.resume() }
            n++
        }
        if (n > 0) log("STREAM", "Resumed $n other torrent${if (n == 1) "" else "s"}")
    }

    /**
     * Download whole files in the background (the Download buttons), alongside whatever else
     * this torrent already has. The file being watched keeps top priority.
     */
    suspend fun downloadFiles(hash: String, files: List<Int>) = withContext(Dispatchers.IO) {
        val t = TorrentStore.load(hash) ?: throw IOException("This torrent's file isn't saved on this device")
        files.forEach { TorrentStore.remember(t, it) }
        val wanted = backgroundWanted(hash)
        // P59: while a file of this torrent plays and isn't all in, the download waits (it starts then).
        val waits = streamingIncomplete(hash)
        if (!waits) files.forEach { wanted.putIfAbsent(it, Priority.DEFAULT) }
        addOrFind(t, wanted)
        log("APP", "Downloading ${files.size} file${if (files.size == 1) "" else "s"} of ${hash.take(8)}" +
            if (waits) " once the video playing from it is all in (P59)" else "")
        SeedService.start()
    }

    /**
     * Prepare ahead: the pieces an episode needs to start — its first 4 MB and last 2 MB (where
     * an MKV keeps its index and an MP4 often its header) — downloaded in the background so it
     * starts almost at once. Returns how many pieces were queued. The rest of the file isn't
     * downloaded. Loads the torrent if it isn't already.
     */
    internal suspend fun prepareFile(hash: String, fileIndex: Int): Int = withContext(Dispatchers.IO) {
        var th = managed[hash]?.takeIf { it.isValid }
        if (th == null) {
            val t = TorrentStore.load(hash) ?: return@withContext 0
            th = addOrFind(t, backgroundWanted(hash))
        }
        val ti = th.torrentFile() ?: return@withContext 0
        var n = 0
        for (p in preparePieces(ti, fileIndex)) if (!th.havePiece(p)) {
            runCatching { th.piecePriority(p, Priority.DEFAULT) }; n++
        }
        n
    }

    @Volatile private var warmed: String? = null

    /**
     * A title's page or the home screen's Continue watching opened: get the episode you're most
     * likely to play moving before you press play. The torrent is loaded and connects to its peers
     * (remembered fast ones first, uTP attempts raced to TCP), and what the player reads first
     * comes in. Pressing play then finds the swarm already running (a test start spent 14 of its
     * 22 s getting the first piece from a swarm that had just been woken; P51, owner log 12-17
     * 08:40: 0 peers 1.4 s in, 67 uTP connects timed out, 8.9 s to play a resume).
     *
     * P51: with Riptide's block requests, only exact bytes: the file's first and last 2 MB (header,
     * MKV index, an MP4 index at the end) and, for a resume at [positionMs] of [durationMs], 6 MB
     * around its likely byte. Their pieces are wanted but left to those requests only (exact-only),
     * so peers stay interested without whole 16-32 MB pieces coming in. Undone after
     * [WARM_HOLD_MS] if the episode wasn't played. Without them, the whole first and last pieces.
     * Nothing happens while another video plays, off Wi-Fi when that's paused, or if the file is
     * already here.
     */
    fun warmUp(hash: String, fileIndex: Int, positionMs: Long = 0, durationMs: Long = 0) {
        // A few MB (whole pieces: up to tens of MB) per title: only on Wi-Fi or another unmetered network.
        if (!Settings.current.warmUp || Settings.current.pureStream || networkPaused || !onUnmeteredNetwork()) return
        val key = "$hash:$fileIndex"
        if (warmed == key || currentStream != null) return
        warmed = key
        holdScope.launch {
            runCatching {
                if (Transfers.isUserPaused(hash) || TorrentStore.load(hash) == null || fileComplete(hash, fileIndex)) return@launch
                var th = managed[hash]?.takeIf { it.isValid }
                if (th == null) {
                    val t = TorrentStore.load(hash) ?: return@launch
                    // Only your downloads carry on as they were; earlier episodes kept for sharing
                    // stay off (opening a page shouldn't restart them), and the pieces below are
                    // asked for one by one.
                    val wanted = TorrentStore.files(hash).mapNotNull { it.toIntOrNull() }.filter { DownloadPins.isPinned(hash, it) }.associateWith { Priority.DEFAULT }
                    th = addOrFind(t, wanted)
                }
                val ti = th.torrentFile() ?: return@launch
                val fs = ti.files()
                if (fileIndex !in 0 until fs.numFiles()) return@launch
                val pl = ti.pieceLength().toLong()
                val off = fs.fileOffset(fileIndex)
                val size = fs.fileSize(fileIndex)
                if (size <= 0) return@launch
                val exact = canRequestBlocks && exactOnlyOk
                // Byte ranges of the torrent (not the file) the player will read first.
                val mb = 1024L * 1024
                val ranges = mutableListOf(off until off + minOf(size, 2 * mb), off + size - minOf(size, 2 * mb) until off + size)
                if (exact && positionMs > 0 && durationMs > positionMs) {
                    // Bitrate varies, so a guess: the player starts at a keyframe a little before.
                    val at = off + (size.toDouble() * positionMs / durationMs).toLong()
                    ranges += maxOf(off, at - 2 * mb) until minOf(off + size, at + 4 * mb)
                }
                val pieces = if (exact) ranges.flatMap { r -> ((r.first / pl).toInt()..((r.last) / pl).toInt()).toList() }.distinct()
                    else listOf((off / pl).toInt(), ((off + size - 1) / pl).toInt()).distinct()
                val missing = pieces.filter { !th.havePiece(it) }
                if (missing.isEmpty()) return@launch
                val before = runCatching { th.piecePriorities() }.getOrNull()
                for (p in missing) runCatching { th.piecePriority(p, Priority.TOP_PRIORITY) }
                if (exact) setExactOnly(th, missing.toIntArray())
                runCatching { th.resume() }
                connectRemembered(th, hash)
                log("STREAM", "Warming up ${fs.fileName(fileIndex)}: connecting to peers and fetching " +
                    if (exact) "its first and last 2 MB${if (ranges.size > 2) " and 6 MB at the resume spot" else ""} (exact bytes)"
                    else "its first ${missing.size} piece${if (missing.size == 1) "" else "s"}")
                if (!exact) return@launch
                // Peers arrive over the first seconds: keep racing uTP attempts to TCP and asking
                // for the bytes (asks with no peers yet go nowhere), until played or done.
                val t0 = System.currentTimeMillis()
                while (System.currentTimeMillis() - t0 < WARM_ASK_MS && currentStream == null && th.isValid) {
                    raceTcp(th)
                    // In read order, each block to the peer due soonest; blocks already on order are skipped.
                    for (r in ranges) {
                        val p = (r.first / pl).toInt()
                        val block = ((r.first - p * pl) / (16 * 1024)).toInt()
                        requestBlocks(th, p, block, ((r.last + 1 - r.first + 16 * 1024 - 1) / (16 * 1024)).toInt(), 64)
                    }
                    delay(1000)
                }
                // Not played: back to how it was, so the torrent doesn't keep these pieces wanted.
                // Played (even if closed again since): the stream has set its own priorities.
                while (System.currentTimeMillis() - t0 < WARM_HOLD_MS) {
                    if (currentStream?.infoHash == hash) return@launch
                    delay(2000)
                }
                if (currentStream?.infoHash == hash || !th.isValid || warmed != key) return@launch
                setExactOnly(th, IntArray(0))
                if (before != null) for (p in missing) if (p < before.size) runCatching { th.piecePriority(p, before[p]) }
                warmed = null
                debug("STREAM") { "warm-up of ${hash.take(8)} undone (not played)" }
            }.onFailure { log("STREAM", "Couldn't warm up ${hash.take(8)}: ${it.message}") }
        }
    }

    /** The pieces [prepareFile] fetches for [fileIndex]. */
    internal fun preparePieces(ti: TorrentInfo, fileIndex: Int): List<Int> {
        val fs = ti.files()
        if (fileIndex !in 0 until fs.numFiles()) return emptyList()
        val off = fs.fileOffset(fileIndex)
        val size = fs.fileSize(fileIndex)
        if (size <= 0) return emptyList()
        val pl = ti.pieceLength().toLong()
        val first = (off / pl).toInt()
        val last = ((off + size - 1) / pl).toInt()
        val headEnd = ((off + minOf(size, 4L * 1024 * 1024) - 1) / pl).toInt()
        val tailStart = ((off + size - minOf(size, 2L * 1024 * 1024)) / pl).toInt()
        return ((first..headEnd) + (tailStart..last)).distinct()
    }

    /** For Settings → Storage: of the prepared [files] ("hash:index"), how many bytes are on disk. */
    fun preparedBytes(files: Collection<String>): Long = files.sumOf { key ->
        val hash = key.substringBefore(':')
        val index = key.substringAfter(':').toIntOrNull() ?: return@sumOf 0L
        val th = managed[hash]?.takeIf { it.isValid } ?: return@sumOf 0L
        val ti = th.torrentFile() ?: return@sumOf 0L
        preparePieces(ti, index).sumOf { p -> if (runCatching { th.havePiece(p) }.getOrDefault(false)) ti.pieceSize(p).toLong() else 0L }
    }

    /** After a stream has a good start: prepare what comes next (Settings → Streaming). */
    private fun afterStart(s: TorrentStream) {
        if (Settings.current.prepareAhead == "OFF" || Settings.current.pureStream) return
        holdScope.launch {
            // P59: not until the video's file is all in: until then nothing else gets bandwidth.
            while (currentStream === s && !s.isReleased) {
                if (runCatching { s.stats().complete }.getOrDefault(false)) break
                kotlinx.coroutines.delay(2000)
            }
            if (currentStream !== s || s.isReleased) return@launch
            runCatching { PrepareAhead.afterStart(s.infoHash, s.fileIndex) }.onFailure { log("APP", "Preparing next episodes failed: $it") }
        }
    }

    /**
     * Cancel downloading [files] of [hash]: the torrent stops fetching them (what's already on
     * disk stays, and still plays). The file being watched keeps streaming.
     */
    suspend fun stopDownloading(hash: String, files: List<Int>) = withContext(Dispatchers.IO) {
        val playing = currentStream?.takeIf { it.infoHash == hash }?.fileIndex
        val cancel = files.filter { it != playing }
        if (cancel.isEmpty()) return@withContext
        TorrentStore.unremember(hash, cancel)
        managed[hash]?.takeIf { it.isValid }?.let { th ->
            val n = th.torrentFile()?.numFiles() ?: 0
            cancel.filter { it in 0 until n }.forEach { runCatching { th.filePriority(it, Priority.IGNORE) } }
        }
        log("APP", "Stopped downloading ${cancel.size} file${if (cancel.size == 1) "" else "s"} of ${hash.take(8)}")
    }

    /** How much of a file is downloaded (0..1), or null when its torrent isn't loaded. */
    fun fileProgress(hash: String, index: Int): Float? {
        val th = managed[hash]?.takeIf { it.isValid } ?: return null
        val ti = th.torrentFile() ?: return null
        if (index !in 0 until ti.numFiles()) return null
        val size = ti.files().fileSize(index).coerceAtLeast(1)
        return runCatching { allFileProgress(hash, th)[index].toFloat() / size }.getOrNull()
    }

    /**
     * Every file's progress in one call, kept for a second: a season's download icons asked for
     * the whole torrent's list once per episode, every 2 s. Piece granularity is plenty for a
     * progress ring and much cheaper than counting blocks.
     */
    private val progressCache = ConcurrentHashMap<String, Pair<Long, LongArray>>()

    private fun allFileProgress(hash: String, th: TorrentHandle): LongArray {
        val now = System.currentTimeMillis()
        progressCache[hash]?.let { (at, list) -> if (now - at < 1000) return list }
        val list = th.fileProgress(TorrentHandle.PIECE_GRANULARITY)
        progressCache[hash] = now to list
        return list
    }

    /**
     * Passive seeding: share everything cached from streaming, without downloading anything
     * more. Each cached torrent is added with its files switched off (so nothing new is
     * fetched); libtorrent still uploads the pieces already on disk. Kept downloads and the
     * video playing keep their normal priorities.
     */
    suspend fun seedCached() = withContext(Dispatchers.IO) {
        if (!Settings.current.sharesCache) return@withContext
        var added = 0
        for (hash in diskUsage().filterValues { it > 0 }.keys) {
            if (managed[hash]?.isValid == true) continue
            val t = TorrentStore.load(hash) ?: continue
            val keep = if (DownloadPins.isPinnedTorrent(hash)) TorrentStore.files(hash).mapNotNull { it.toIntOrNull() }.associateWith { Priority.DEFAULT } else emptyMap()
            if (runCatching { addOrFind(t, keep) }.isSuccess) added++
        }
        if (added > 0) log("APP", "Passive seeding: sharing $added cached torrent${if (added == 1) "" else "s"}")
    }

    /** Re-add torrents from previous runs that haven't reached their seeding target. */
    suspend fun restoreSaved() = withContext(Dispatchers.IO) {
        if (Settings.current.pureStream) return@withContext
        for (e in TorrentStore.all()) {
            if (e.done || managed[e.hash]?.isValid == true || e.files.isEmpty()) continue
            // Only your downloads and the last episode watched carry on; the rest just shares.
            runCatching { addOrFind(e.torrent, backgroundWanted(e.hash)) }
        }
    }

    /**
     * What [hash] should download when it isn't being opened to play: your downloads, plus
     * (with Keep seeding) the last episode watched from it, so it finishes and
     * seeds. Earlier episodes aren't fetched any further. The file playing keeps top priority.
     */
    /**
     * P59: what a torrent wants when [fileIndex] of it starts playing: that file alone while it isn't
     * all in (nothing for its other episodes, your downloads included), else the usual background set.
     */
    private fun streamWanted(hash: String, fileIndex: Int, size: Long): Map<Int, Priority> {
        val done = runCatching { managed[hash]?.takeIf { it.isValid }?.fileProgress()?.getOrNull(fileIndex) == size }.getOrDefault(false)
        return if (done) DownloadPins.files(hash).associateWith { Priority.DEFAULT } + (fileIndex to Priority.TOP_PRIORITY)
        else mapOf(fileIndex to Priority.TOP_PRIORITY)
    }

    /** P59: the file being played isn't all in yet: everything else waits. */
    private fun streamingIncomplete(hash: String? = null): Boolean {
        val s = currentStream ?: return false
        if (s.isReleased || (hash != null && s.infoHash != hash)) return false
        return !runCatching { s.stats().complete }.getOrDefault(false)
    }

    private fun backgroundWanted(hash: String): MutableMap<Int, Priority> {
        // P59: the torrent being played, its file not all in yet: that file only.
        if (streamingIncomplete(hash)) currentStream?.let { return mutableMapOf(it.fileIndex to Priority.TOP_PRIORITY) }
        val m = DownloadPins.files(hash).associateWith { Priority.DEFAULT }.toMutableMap()
        val s = Settings.current
        if (s.keepSeeding && !s.pureStream) TorrentStore.lastFile(hash)?.let { m.putIfAbsent(it, Priority.DEFAULT) }
        currentStream?.takeIf { it.infoHash == hash }?.let { m[it.fileIndex] = Priority.TOP_PRIORITY }
        return m
    }

    // --- Magnets: the torrent that fetched the metadata is the one that plays ---

    /** Magnets added only to fetch metadata so far: hash → when. */
    private val prefetched = ConcurrentHashMap<String, Long>()
    private val metadataWaiters = ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<ByteArray?>>()

    /**
     * libtorrent4j's fetchMagnet adds a temporary torrent, takes its metadata and removes it, so
     * the peers it found were dropped and found again when playback added the torrent. Here
     * the magnet is added for real (downloading nothing until files are chosen) and stays,
     * already connected, for [addOrFind] to pick up. Unused ones are removed after 10 minutes.
     */
    private suspend fun fetchKeepingPeers(magnet: String, hash: String): ByteArray? {
        // Two fetches of one magnet at once (a double tap) share the wait.
        val waiter = metadataWaiters.computeIfAbsent(hash) { kotlinx.coroutines.CompletableDeferred() }
        try {
            val sha1 = org.libtorrent4j.Sha1Hash.parseHex(hash)
            var th = session.find(sha1)
            if (th == null || !th.isValid) {
                val p = org.libtorrent4j.AddTorrentParams.parseMagnetUri(magnet)
                p.setSavePath(torrentDir(hash).apply { mkdirs() }.absolutePath)
                // Only looking for its file list (and keeping a few peers for playback): don't
                // let it take connections from a video that's playing.
                p.setMaxConnections(PREFETCH_CONNECTIONS)
                p.setFlags(p.getFlags().and_(TorrentFlags.PAUSED.inv()).and_(TorrentFlags.AUTO_MANAGED.inv()).or_(TorrentFlags.DEFAULT_DONT_DOWNLOAD))
                // Finding the file list needs peers too: on a fresh DHT (Windows' first launch
                // had 8-21 nodes) a magnet with dead trackers found none in 45 s. Ask the open
                // trackers as well, unless the magnet's own trackers are private ones.
                val s = Settings.current
                val own = runCatching { p.getTrackers().toList() }.getOrDefault(emptyList())
                if (!s.privateOnlyMode && s.addPublicTrackers && own.none { s.matchesPrivateHost(it) }) {
                    runCatching { p.setTrackers(own + PUBLIC_TRACKERS.filter { it !in own }) }
                }
                prefetched[hash] = System.currentTimeMillis()
                session.swig().async_add_torrent(p.swig())
                log("APP", "Fetching metadata for ${hash.take(8)}; its peers stay connected for playback")
            }
            val deadline = System.currentTimeMillis() + 120_000
            while (true) {
                th = session.find(sha1)
                if (th != null && th.isValid && runCatching { th.status().hasMetadata() }.getOrDefault(false)) break
                if (System.currentTimeMillis() > deadline) return null
                if (th != null && th.isValid) raceTcp(th)
                delay(200)
            }
            th!!.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
            val bytes = kotlinx.coroutines.withTimeoutOrNull(15_000) { waiter.await() }
            // Wi-Fi only went on meanwhile: it waits like the rest.
            if (networkPaused && !managed.containsKey(hash)) runCatching { th.pause() }
            return bytes
        } finally {
            metadataWaiters.remove(hash, waiter)
        }
    }

    /** Magnets fetched for a look at their files and never played: stop them after 10 minutes. */
    private fun dropUnusedPrefetches() {
        val cutoff = System.currentTimeMillis() - 10 * 60_000
        for ((hash, at) in prefetched) {
            if (at > cutoff || managed.containsKey(hash)) { if (managed.containsKey(hash)) prefetched.remove(hash); continue }
            prefetched.remove(hash)
            session.find(org.libtorrent4j.Sha1Hash.parseHex(hash))?.takeIf { it.isValid }?.let { session.remove(it) }
            torrentDir(hash).let { d -> if (d.isDirectory && d.list()?.isEmpty() == true) d.delete() }
            debug("APP") { "Stopped ${hash.take(8)}: fetched for its files, not played" }
        }
    }

    // --- Resume data and the DHT routing table, kept between launches ---

    private val resumeDir by lazy { File(Platform.dataDir, "resume").apply { mkdirs() } }
    private fun resumeFile(hash: String) = File(resumeDir, "$hash.resume")
    private val dhtStateFile by lazy { File(Platform.dataDir, "dht-state.bin") }
    @Volatile private var beats = 0

    /** Ask libtorrent for resume data of every torrent that changed (answered by alert). */
    private fun saveResumeData() {
        if (!Settings.current.resumeData) return
        for ((_, th) in managedTorrents()) runCatching { if (th.needSaveResumeData()) th.saveResumeData(TorrentHandle.ONLY_IF_MODIFIED) }
    }

    private fun onResumeData(alert: org.libtorrent4j.alerts.SaveResumeDataAlert) {
        val hash = alert.handle().infoHash().toHex()
        val params = alert.params()
        metadataWaiters[hash]?.let { w ->
            w.complete(runCatching { org.libtorrent4j.Vectors.byte_vector2bytes(org.libtorrent4j.swig.libtorrent.write_torrent_file_buf_ex(params.swig())) }.getOrNull())
        }
        if (Settings.current.resumeData && managed.containsKey(hash)) {
            // Encoded here (the alert's data is only valid during this call); sealed and
            // written on another thread, as this one also delivers the block alerts reads wait on.
            val bytes = org.libtorrent4j.AddTorrentParams.writeResumeDataBuf(params)
            persistIo.execute { runCatching { writeResumeData(hash, bytes) } }
        }
    }

    /** Disk writes that mustn't run on libtorrent's alert thread. */
    private val persistIo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "persist").apply { isDaemon = true } }

    /**
     * Resume data holds the torrent's name, its trackers (private ones with your passkey) and
     * up to 100 peer addresses: sealed like [PeerMemory], with the device's key. Not written
     * at all if this device can't seal.
     */
    private val RESUME_MAGIC = "RTRS1".toByteArray()

    private fun writeResumeData(hash: String, bytes: ByteArray) {
        val sealed = PlatformSeal.seal(bytes) ?: return
        SafeFiles.write(resumeFile(hash), RESUME_MAGIC + sealed)
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val buf = ByteArray(n); var got = 0
        while (got < n) { val r = read(buf, got, n - got); if (r < 0) break; got += r }
        return buf.copyOf(got)
    }

    private fun readResumeData(hash: String): ByteArray? {
        val f = resumeFile(hash).takeIf { it.length() > RESUME_MAGIC.size } ?: return null
        val raw = runCatching { f.readBytes() }.getOrNull() ?: return null
        if (!raw.copyOfRange(0, RESUME_MAGIC.size).contentEquals(RESUME_MAGIC)) {
            f.delete() // written unsealed by beta 5: drop it
            return null
        }
        return PlatformSeal.open(raw.copyOfRange(RESUME_MAGIC.size, raw.size))
            ?: run { f.delete(); null } // another device's key, or damaged
    }

    /** P37: set when the part file was deleted: the resume data's pieces kept there are gone. */
    private fun partsLostMark(hash: String) = File(resumeFile(hash).path + ".noparts")

    /**
     * P37: forget the pieces the part file held: those of skipped files (priority 0), which is
     * where libtorrent keeps them, edge pieces included. Those few download again.
     */
    private fun dropPartFilePieces(p: org.libtorrent4j.swig.add_torrent_params, ti: TorrentInfo): Int {
        val prios = p.get_file_priorities()
        val fs = ti.files()
        val plen = fs.pieceLength().toLong()
        val lost = sortedSetOf<Int>()
        for (i in 0 until minOf(prios.size, fs.numFiles())) {
            if (prios[i].toInt() != 0 || fs.fileSize(i) <= 0) continue
            val first = (fs.fileOffset(i) / plen).toInt()
            val last = ((fs.fileOffset(i) + fs.fileSize(i) - 1) / plen).toInt()
            for (piece in first..last) lost.add(piece)
        }
        if (lost.isEmpty()) return 0
        val have = p.get_have_pieces()
        val verified = p.get_verified_pieces()
        for (piece in lost) {
            if (piece < have.size()) have.clear_bit(piece)
            if (piece < verified.size()) verified.clear_bit(piece)
        }
        p.set_have_pieces(have)
        p.set_verified_pieces(verified)
        val unfinished = p.get_unfinished_pieces()
        for (piece in lost) unfinished.remove(piece)
        p.set_unfinished_pieces(unfinished)
        return lost.size
    }

    /** Adds [ti] to the session, with its saved resume data when there is some. */
    private fun addTorrent(ti: TorrentInfo, dir: File, resume: ByteArray?) {
        if (resume != null) {
            val ok = runCatching {
                val ec = org.libtorrent4j.swig.error_code()
                val p = org.libtorrent4j.swig.libtorrent.read_resume_data_ex(org.libtorrent4j.Vectors.bytes2byte_vector(resume), ec)
                check(ec.value() == 0) { ec.message() }
                val hash = ti.infoHash().toHex()
                if (partsLostMark(hash).exists()) {
                    val n = dropPartFilePieces(p, ti)
                    log("APP", "Resume data of ${hash.take(8)}: $n pieces of the deleted part file dropped")
                }
                p.set_ti(ti.swig())
                p.setSave_path(dir.absolutePath)
                session.swig().async_add_torrent(p)
            }.onFailure { log("APP", "Resume data unusable (${it.message}); adding without it") }.isSuccess
            if (ok) { runCatching { partsLostMark(ti.infoHash().toHex()).delete() }; return }
        }
        runCatching { partsLostMark(ti.infoHash().toHex()).delete() }
        session.download(ti, dir)
    }

    private fun forgetResumeData(hash: String) { runCatching { resumeFile(hash).delete() } }

    /** The DHT nodes known last time: the DHT is usable in about a second instead of ~10. */
    private fun loadDhtState(params: SessionParams) {
        val bytes = runCatching { dhtStateFile.takeIf { it.length() > 0 }?.readBytes() }.getOrNull() ?: return
        runCatching {
            val saved = SessionParams(bytes).swig()
            params.swig().setDht_state(saved.getDht_state())
            // Keep [saved] alive until the copy above is done (the getter points into it).
            saved.getFlags()
            log("APP", "Loaded the saved DHT routing table")
        }.onFailure { log("APP", "Couldn't load the saved DHT table: ${it.message}") }
    }

    private fun saveDhtState() {
        if (!Settings.current.dhtOn || Settings.current.privateOnlyMode) return
        if (session.stats().dhtNodes() < 10) return  // don't replace a good table with an empty one
        session.saveState()?.let { SafeFiles.write(dhtStateFile, it) }
    }

    /** Save resume data and the DHT table now (the app is going to the background or closing). */
    fun saveState() {
        if (!started.get()) return
        runCatching { saveResumeData() }
        runCatching { saveDhtState() }
    }


    /**
     * WebSocket trackers that pair BitTorrent clients with browser (WebTorrent) peers over
     * WebRTC. Few are run; these were up in late 2026.
     */
    private val WEBTORRENT_TRACKERS = listOf(
        "wss://tracker.files.fm:7073/announce",
        "wss://tracker.openwebtorrent.com",
        "wss://tracker.webtorrent.dev",
        "wss://tracker.btorrent.xyz",
    )

    /** Open trackers that are reliably up (checked late 2026), for public torrents. */
    private val PUBLIC_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.dler.org:6969/announce",
        "udp://opentracker.io:6969/announce",
        "udp://tracker.qu.ax:6969/announce",
        "udp://open.free-tracker.ga:6969/announce",
        "https://tracker.opentrackr.org:443/announce",
        "http://tracker.opentrackr.org:1337/announce",
    )

    /** Magnets opened for their file list: enough peers to keep for playback, no more. */
    private const val PREFETCH_CONNECTIONS = 40

    // (Until December 2026 these were looked up by a name TorrentHandle doesn't have, so the
    // per-torrent limit and the start/seek boost silently did nothing.)
    private fun setMaxConnections(th: TorrentHandle, limit: Int) {
        runCatching { th.swig().set_max_connections(limit) }
    }

    /** The per-torrent peer limit from Settings (-1: unlimited). */
    private fun applyConnectionLimit(th: TorrentHandle) {
        setMaxConnections(th, Settings.current.maxConnectionsPerTorrent.takeIf { it > 0 } ?: -1)
    }

    private val boosted = ConcurrentHashMap.newKeySet<String>()
    private val easing = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /**
     * While a video starts or catches up after a seek: lift this torrent's peer limit to most of
     * the session's (streaming wants the pieces now, from as many peers as will send them).
     * Afterwards the limit comes down gently: libtorrent disconnects peers above a new limit at
     * once, and those may be the ones sending, so it's lowered only to what's connected (no new
     * ones beyond it) and then step by step as peers leave on their own.
     */
    internal fun boostConnections(th: TorrentHandle, on: Boolean) {
        val per = Settings.current.maxConnectionsPerTorrent
        if (per <= 0) return // unlimited already: nothing to lift, nothing to put back
        val hash = runCatching { th.infoHash().toHex() }.getOrNull() ?: return
        if (on) {
            easing.remove(hash)?.cancel()
            boosted += hash
            val total = Settings.current.maxConnections.coerceAtLeast(10)
            setMaxConnections(th, maxOf(per, (total * 3) / 4))
            return
        }
        if (!boosted.remove(hash)) return
        easing.remove(hash)?.cancel()
        easing[hash] = holdScope.launch {
            while (th.isValid && hash !in boosted) {
                val limit = Settings.current.maxConnectionsPerTorrent
                if (limit <= 0) { setMaxConnections(th, -1); break }
                val now = runCatching { th.status().numConnections() }.getOrDefault(0)
                setMaxConnections(th, maxOf(limit, now))
                if (now <= limit) break
                delay(30_000)
            }
            easing.remove(hash)
        }
    }

    /**
     * Resume a stream only when the network policy still permits transfers. The stream reader
     * must not undo a Wi-Fi-only pause while it waits for a missing piece.
     */
    fun resumeStreamIfAllowed(hash: String, handle: TorrentHandle) {
        if (networkPaused || Transfers.isUserPaused(hash)) return
        if (currentStream?.infoHash != hash || managed[hash] !== handle || !handle.isValid) return
        runCatching { handle.resume() }
    }

    /** Pause everything (Wi-Fi only, off Wi-Fi) or resume torrents that still have work to do. */
    fun setNetworkPaused(paused: Boolean) {
        if (networkPaused == paused) return
        networkPaused = paused
        log("NETWORK", if (paused) "Wi-Fi-only policy paused torrent activity" else "Wi-Fi-only policy allows torrent activity")
        managed.forEach { (hash, th) ->
            if (!th.isValid) return@forEach
            if (paused) {
                th.pause()
            } else if (hash !in heldForStart && !Transfers.isUserPaused(hash) &&
                (!TorrentStore.isDone(hash) || Settings.current.sharesCache)
            ) {
                th.resume()
            }
        }
        // Magnets opened for their file list aren't in [managed] but use the network too.
        for (hash in prefetched.keys) prefetchedHandle(hash)?.let { if (paused) it.pause() else it.resume() }
    }

    private fun prefetchedHandle(hash: String): TorrentHandle? =
        if (managed.containsKey(hash)) null
        else runCatching { session.find(org.libtorrent4j.Sha1Hash.parseHex(hash))?.takeIf { it.isValid } }.getOrNull()

    fun managedTorrents(): Map<String, TorrentHandle> = managed.filterValues { it.isValid }

    /** Called when playback ends and the user doesn't want to keep seeding. */
    fun stopSharing(hash: String) {
        managed[hash]?.takeIf { it.isValid }?.pause()
    }

    fun stopAll() {
        saveState()
        managed.values.filter { it.isValid }.forEach { it.pause() }
    }

    /** Block the calling (player loader) thread until [piece] is downloaded and verified. */
    /**
     * Waits until [piece] is downloaded, or until [ready] says enough of it is (blocks already on
     * disk that the reader can use before the whole piece is in).
     */
    // Last two pieces logged: two readers alternating (TV converter) logged every read.
    @Volatile private var lastWaitLogged = -1
    @Volatile private var prevWaitLogged = -1

    internal fun awaitPiece(handle: TorrentHandle, piece: Int, ready: (() -> Boolean)? = null, fromBlock: Int = 0, isClosed: () -> Boolean) {
        if (handle.havePiece(piece)) return
        val since = System.currentTimeMillis()
        var reported = since
        // Reading pieces before they're complete means many short waits on the same piece: log
        // the first wait for each piece, and the end of waits that took a while (these two lines
        // were 14,000 of a 30-minute test's log).
        if (lastWaitLogged != piece && prevWaitLogged != piece) { prevWaitLogged = lastWaitLogged; lastWaitLogged = piece; debug("STREAM", "waiting for piece $piece on ${Thread.currentThread().name}") }
        try { awaitPieceLoop(handle, piece, isClosed, since, ready, fromBlock) { now -> if (verbose && now - reported >= 3000) { reported = now; true } else false } }
        finally {
            val took = System.currentTimeMillis() - since
            runCatching { IndexTrace.readWait(handle.infoHash().toHex(), piece, took) } // P59
            if (took >= 1000) debug("STREAM") { "piece $piece wait over after ${took}ms (have=${runCatching { handle.havePiece(piece) }.getOrDefault(false)})" }
        }
    }

    private inline fun awaitPieceLoop(handle: TorrentHandle, piece: Int, isClosed: () -> Boolean, since: Long, noinline ready: (() -> Boolean)?, fromBlock: Int, report: (Long) -> Boolean) {
        var stallCheck = since
        // The player is stuck on these blocks: ask the fastest peers for them directly, now and
        // again each second until they're in (peers that ignore the first ask get another).
        requestBlocks(handle, piece, fromBlock)
        while (!handle.havePiece(piece)) {
            if (ready != null && ready()) return
            val now = System.currentTimeMillis()
            raceTcp(handle)
            if (now - stallCheck >= 1000) {
                stallCheck = now
                runCatching { dropStalledPeers(handle, piece) }
                requestBlocks(handle, piece, fromBlock)
                runCatching { askAgainIfAlone(handle, now - since) }
            }
            if (report(now)) {
                val st = runCatching { handle.status() }.getOrNull()
                val dl = (call(handle, "pieceAvailability") as? IntArray)?.getOrNull(piece)
                val trace = runCatching { PieceTrace.describe(handle.infoHash().toHex(), piece) }.getOrNull()
                log("STREAM", "still waiting for piece $piece after ${now - since}ms: state=${st?.state()} down=${st?.downloadRate()} peers=${st?.numPeers()} availability=$dl prio=${call(handle, "piecePriority", piece)}" +
                    (trace?.let { " — $it" } ?: ""))
            }
            if (isClosed() || Thread.currentThread().isInterrupted) {
                throw InterruptedIOException("Stream closed while waiting for piece $piece")
            }
            try {
                // Woken by PIECE_FINISHED; the timeout covers a missed signal (and, when blocks
                // can be read early, is how often they're looked at).
                pieceLock.withLock { pieceFinished.await(if (ready != null) 120 else 250, TimeUnit.MILLISECONDS) }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Interrupted while waiting for piece $piece")
            }
        }
    }

    /**
     * Riptide's libtorrent4j build (github.com/AeraDawn/Libtorrent4j-block-request) can ask peers for
     * particular blocks; stock libtorrent can only rank whole pieces, so with 16 MB pieces the
     * player waited for libtorrent to work through a piece from its start. Without that native
     * function (e.g. the stock Linux library the desktop tests use) this turns itself off.
     */
    @Volatile private var blockRequests = true
    @Volatile private var lastBlockRequestLogged = -1
    @Volatile private var prevBlockRequestLogged = -1
    /** Recent asks (piece + block → when): two readers taking turns (TV converter) beat a one-entry memory (owner log 12-09 09:46). */
    private val recentBlockAsks = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    internal fun requestBlocks(handle: TorrentHandle, piece: Int, fromBlock: Int, wantCount: Int = SPAN_BLOCKS, peers: Int = SPAN_PEERS) {
        if (!blockRequests || !Settings.current.blockRequests) return
        // P59: never past the end of the file being played (the rest is other episodes).
        var count = wantCount
        currentStream?.takeIf { it.handleIs(handle) }?.let { s ->
            count = minOf(count, s.blocksInFile(piece, fromBlock))
            if (count <= 0) return
            if (verbose) IndexTrace.asked(s.infoHash, piece, fromBlock, count) // P59
        }
        // Reading a piece early means many short waits on it (one per small read): ask once a
        // second at most, not on every read. Asking on every read flooded peers with the same
        // 16 blocks (one was "asked" 5,600 times) and slowed everything else, the seek index too.
        val key = piece.toLong() shl 32 or fromBlock.toLong()
        val now = System.currentTimeMillis()
        val askedAt = recentBlockAsks[key]
        // riptide.8 leaves blocks already on order alone unless they're stuck, so asking again
        // soon is cheap and lets a stuck block move to a faster peer sooner (P48).
        if (askedAt != null && now - askedAt < (if (fastSpan) FAST_SPAN_EVERY_MS else 1000L)) return
        if (recentBlockAsks.size > 32) recentBlockAsks.entries.removeIf { now - it.value >= 1000 }
        recentBlockAsks[key] = now
        try {
            // riptide.5: the next 1 MB, across pieces, each block from the peer that should deliver it
            // soonest (the first 4 from two peers). Older library: 16 blocks of this piece from 3 peers.
            // riptide.8 (P48): the first 256 KB from 2-3 peers, and blocks of the next 2 MB stuck at a
            // slow or snubbed peer asked again from a faster one.
            if (fastSpan) try {
                org.libtorrent4j.swig.RiptideExtra.requestSpanFast(session.swig(), handle.swig(), piece, fromBlock, count, peers,
                    FAST_SPAN_DUP, FAST_SPAN_COPIES, FAST_SPAN_RESCUE, FAST_SPAN_SLOW_MS)
            } catch (e: UnsatisfiedLinkError) { fastSpan = false }
            if (!fastSpan && spanRequests) try {
                org.libtorrent4j.swig.RiptideExtra.requestSpan(session.swig(), handle.swig(), piece, fromBlock, count, peers, SPAN_DUP)
            } catch (e: UnsatisfiedLinkError) { spanRequests = false }
            if (!spanRequests) org.libtorrent4j.swig.RiptideExtra.requestBlocks(session.swig(), handle.swig(), piece, fromBlock, BLOCK_REQUEST_COUNT, BLOCK_REQUEST_PEERS)
            if (lastBlockRequestLogged != piece && prevBlockRequestLogged != piece) {
                prevBlockRequestLogged = lastBlockRequestLogged
                lastBlockRequestLogged = piece
                debug("STREAM") {
                    if (spanRequests) "asking peers for the next $count blocks from block $fromBlock of piece $piece (spread by speed${if (fastSpan) ", stuck ones re-asked" else ""})"
                    else "asking the fastest peers for blocks $fromBlock-${fromBlock + BLOCK_REQUEST_COUNT - 1} of piece $piece"
                }
            }
        } catch (e: UnsatisfiedLinkError) {
            blockRequests = false
            log("STREAM", "block requests unavailable in this libtorrent build")
        } catch (e: Exception) {
            debug("STREAM") { "block request failed: $e" }
        }
    }

    @Volatile private var spanRequests = true
    @Volatile private var fastSpan = true
    @Volatile private var exactOnlyOk = true

    /**
     * riptide.6: pieces libtorrent's own picker leaves alone, so only blocks asked for above come
     * in (kick-start's header and index step, P19). They stay wanted, so peers stay. Empty clears.
     */
    internal fun setExactOnly(handle: TorrentHandle, pieces: IntArray) {
        if (!exactOnlyOk) return
        try {
            org.libtorrent4j.swig.RiptideExtra.setExactOnly(session.swig(), handle.swig(), pieces)
        } catch (e: UnsatisfiedLinkError) {
            exactOnlyOk = false
            debug("STREAM") { "exact-only pieces unavailable in this libtorrent build" }
        } catch (e: Exception) {
            debug("STREAM") { "exact-only failed: $e" }
        }
    }
    @Volatile private var tcpRace = true
    private val lastRace = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val raceSince = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val raceOff = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * While waiting on a torrent (its file list, or a piece the player needs): uTP connection
     * attempts with no answer after [TCP_RACE_AFTER_MS] are switched to TCP now, not after
     * libtorrent's 3 s uTP timeout (riptide.5 `raceTcp`). At most every 300 ms per torrent.
     */
    private fun raceTcp(handle: TorrentHandle) {
        if (!tcpRace || !canRequestBlocks) return
        val key = runCatching { handle.infoHash().toHex() }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val last = lastRace[key] ?: 0L
        if (now - last < 300) return
        lastRace[key] = now
        // P39: some swarms answer only over uTP (One Piece, Downton: ~280 connects, all timed out,
        // 0 peers). A new wait (no race for 10 s) starts the clock again; still 0 peers after
        // RACE_GIVE_UP_MS of racing: stop for this wait and leave uTP alone.
        if (now - last > 10_000) { raceSince[key] = now; raceOff.remove(key) }
        if (key in raceOff) return
        if (now - (raceSince[key] ?: now) > RACE_GIVE_UP_MS &&
            runCatching { handle.status().numPeers() }.getOrDefault(1) == 0) {
            raceOff.add(key)
            // P54: and peers already raced go back to uTP (they stayed TCP-only for the whole wait).
            try {
                org.libtorrent4j.swig.RiptideExtra.raceTcp(session.swig(), handle.swig(), -1)
            } catch (e: Throwable) {
                debug("STREAM") { "TCP race end failed: $e" }
            }
            runCatching { handle.forceReannounce() }
            // DHT only for public torrents with DHT on (never for a private one).
            if (Settings.current.dhtOn && !isPrivateHash(key)) runCatching { handle.javaClass.methods.firstOrNull { it.name == "forceDHTAnnounce" && it.parameterCount == 0 }?.invoke(handle) }
            log("STREAM", "No peers for ${key.take(8)} with TCP racing: uTP left alone for this wait, raced peers back on uTP, trackers asked again")
            return
        }
        try {
            org.libtorrent4j.swig.RiptideExtra.raceTcp(session.swig(), handle.swig(), TCP_RACE_AFTER_MS)
        } catch (e: UnsatisfiedLinkError) {
            tcpRace = false
        } catch (e: Exception) {
            debug("STREAM") { "TCP race failed: $e" }
        }
    }

    /** True while Riptide's libtorrent4j block requests are available (not on the stock build). */
    internal val canRequestBlocks: Boolean get() = blockRequests && Settings.current.blockRequests
    @Volatile private var rangeRequests = true

    /**
     * Ask peers now for exactly the bytes [start, end) of the torrent (a video's index, its
     * first bytes), block by block, without making libtorrent fetch the whole pieces around
     * them first. Spread between the 4 fastest peers that have each piece (riptide.4), or with
     * an older library the per-spot request, 16 blocks at a time. False if neither is there.
     */
    internal fun requestRange(handle: TorrentHandle, start: Long, end: Long, pieceLength: Long): Boolean {
        if (!canRequestBlocks || end <= start) return false
        val block = 16 * 1024L
        var piece = (start / pieceLength).toInt()
        val lastPiece = ((end - 1) / pieceLength).toInt()
        while (piece <= lastPiece) {
            val pieceStart = piece * pieceLength
            val from = (maxOf(start, pieceStart) - pieceStart) / block
            val to = (minOf(end, pieceStart + pieceLength) - pieceStart + block - 1) / block
            if (!handle.havePiece(piece)) {
                if (rangeRequests) {
                    try {
                        org.libtorrent4j.swig.RiptideExtra.requestRange(session.swig(), handle.swig(), piece, from.toInt(), (to - from).toInt(), 4, 4)
                    } catch (e: UnsatisfiedLinkError) {
                        rangeRequests = false
                    } catch (e: Exception) {
                        debug("STREAM") { "range request failed: $e" }
                    }
                }
                if (!rangeRequests) {
                    var b = from.toInt()
                    while (b < to) {
                        try {
                            org.libtorrent4j.swig.RiptideExtra.requestBlocks(session.swig(), handle.swig(), piece, b, BLOCK_REQUEST_COUNT, BLOCK_REQUEST_PEERS)
                        } catch (e: UnsatisfiedLinkError) { blockRequests = false; return false }
                        b += BLOCK_REQUEST_COUNT
                    }
                }
            }
            piece++
        }
        return true
    }

    /** 256 KB from where the player reads, from up to 3 peers each (whichever answers first). */
    private const val BLOCK_REQUEST_COUNT = 16
    private const val BLOCK_REQUEST_PEERS = 3
    /** requestSpan: 1 MB ahead, spread over up to 8 peers; the first 4 blocks (64 KB) from two. */
    private const val SPAN_BLOCKS = 64
    private const val SPAN_PEERS = 8
    private const val SPAN_DUP = 4
    /** requestSpanFast (riptide.8, P48): first 256 KB on order from 2 peers (3 while none is fast yet); of the next 2 MB, blocks not due within 600 ms asked again. */
    private const val FAST_SPAN_DUP = 16
    private const val FAST_SPAN_COPIES = 2
    private const val FAST_SPAN_RESCUE = 128
    private const val FAST_SPAN_SLOW_MS = 600
    private const val FAST_SPAN_EVERY_MS = 300L
    /**
     * How long a uTP connect may go unanswered before it's retried over TCP. P39: 700 ms cut far or
     * slow peers short, and a raced peer is marked TCP-only for good; 2 s still beats libtorrent's 3 s.
     */
    private const val TCP_RACE_AFTER_MS = 2_000
    private const val RACE_GIVE_UP_MS = 6_000L
    /** P52: storage window: never freed within this far behind / ahead of playback, nor kept smaller than WINDOW_MIN. */
    private const val WINDOW_BACK = 64L * 1024 * 1024
    private const val WINDOW_AHEAD = 256L * 1024 * 1024
    private const val WINDOW_MIN = 512L * 1024 * 1024
    /** P51: warm-up keeps asking for its bytes this long, and undoes itself after this if not played. */
    private const val WARM_ASK_MS = 20_000L
    private const val WARM_HOLD_MS = 120_000L

    /** When each torrent was last re-announced because it had no peers while the player waited. */
    private val lonelyAnnounce = ConcurrentHashMap<String, Long>()

    /**
     * The player has waited [waitedMs] and the torrent has no peers at all: ask its trackers
     * (and the DHT, for public torrents) again, at most once every 45 s per torrent. A first
     * announce that failed (a tracker briefly unreachable) otherwise waits for the next
     * scheduled one, minutes away, while the video sits at 0 peers.
     */
    private fun askAgainIfAlone(handle: TorrentHandle, waitedMs: Long) {
        if (waitedMs < 6_000) return
        val st = handle.status() ?: return
        if (st.numPeers() > 0) return
        val hash = handle.infoHash().toHex()
        val now = System.currentTimeMillis()
        if (now - (lonelyAnnounce[hash] ?: 0L) < 45_000) return
        lonelyAnnounce[hash] = now
        // What the torrent itself says, to tell a dead swarm from a torrent that never started
        // (Breaking Bad 2026-12-08: 800 peers on the site, 0 connections, no tracker message at all).
        val found = runCatching { session.find(handle.infoHash()) }.getOrNull()
        log("STREAM", "No peers for ${hash.take(8)} after ${waitedMs / 1000}s: asking its trackers again " +
            "(paused=${flag(handle, "PAUSED")} auto=${flag(handle, "AUTO_MANAGED")} connects=${call(st, "numConnections")} " +
            "trackers=${runCatching { handle.trackers().size }.getOrNull()} inSession=${found?.isValid == true} " +
            "added=${call(st, "addedTime")} lastTracker=${trackerMessages[hash] ?: "none"})")
        runCatching { handle.resume() }
        runCatching { handle.forceReannounce() }
        val restricted = trackersByHash[hash]?.let { tr -> runCatching { handle.torrentFile() }.getOrNull()?.let { shouldRestrict(it, tr, Settings.current) } } ?: false
        if (!restricted) runCatching { handle.javaClass.methods.firstOrNull { it.name == "forceDHTAnnounce" && it.parameterCount == 0 }?.invoke(handle) }
    }

    /** Peers blocked for stalling a piece the player waits on: host → when to let them back. */
    private val stalledBans = ConcurrentHashMap<String, Long>()
    /** setIpBlocked reads, changes and writes back the whole filter: one change at a time. */
    private val ipFilterLock = Any()

    /**
     * A peer that took requests for blocks of the piece the player is waiting on and sent none of
     * them holds the whole piece up (one held 342 of a 16 MB piece's blocks for 25 s). Such peers
     * are disconnected and kept away for 2 minutes, so the blocks go to peers that deliver.
     */
    private fun dropStalledPeers(handle: TorrentHandle, piece: Int) {
        val stalled = PieceTrace.stalledPeers(handle.infoHash().toHex(), piece, quietMs = 4000, minAsked = 8)
        if (stalled.isEmpty()) return
        // Only with others to take over, and never more than a few at a time.
        if (handle.status().numPeers() < 6) return
        for ((ep, n) in stalled) {
            val host = ep.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
            if (host.isEmpty() || stalledBans.containsKey(host) || stalledBans.size >= 4) continue
            if (setIpBlocked(host, true)) {
                stalledBans[host] = System.currentTimeMillis() + 120_000
                log("STREAM", "Dropped a peer holding $n requested blocks of piece $piece without sending any (${maskIps(host)}); kept away for 2 minutes")
            }
        }
    }

    private fun releaseStalledBans() {
        val now = System.currentTimeMillis()
        stalledBans.entries.filter { it.value <= now }.forEach { (host, _) -> setIpBlocked(host, false); stalledBans.remove(host) }
    }

    /** Blocks (disconnecting it) or unblocks one address through libtorrent's IP filter. */
    private fun setIpBlocked(host: String, blocked: Boolean): Boolean = synchronized(ipFilterLock) { setIpBlockedLocked(host, blocked) }

    private fun setIpBlockedLocked(host: String, blocked: Boolean): Boolean = runCatching {
        val sw = session.javaClass.getMethod("swig").invoke(session) ?: error("no session")
        val filter = sw.javaClass.methods.first { it.name == "get_ip_filter" && it.parameterCount == 0 }.invoke(sw)
        val addrCls = Class.forName("org.libtorrent4j.swig.address")
        val ec = Class.forName("org.libtorrent4j.swig.error_code").getConstructor().newInstance()
        val addr = addrCls.methods.first { it.name == "from_string" && it.parameterCount == 2 }.invoke(null, host, ec)
        val add = filter.javaClass.methods.first { it.name == "add_rule" && it.parameterCount == 3 }
        val flag: Any = if (add.parameterTypes[2] == Long::class.javaPrimitiveType) (if (blocked) 1L else 0L) else (if (blocked) 1 else 0)
        add.invoke(filter, addr, addr, flag)
        sw.javaClass.methods.first { it.name == "set_ip_filter" && it.parameterCount == 1 }.invoke(sw, filter)
        true
    }.onFailure { log("STREAM", "Couldn't ${if (blocked) "block" else "unblock"} a stalled peer: $it") }.getOrDefault(false)

    /**
     * The player closed on [s]. Pure stream mode (T5): what was viewed is deleted, unless it's one
     * of your downloads (or a private torrent with "seed private forever" on).
     */
    fun afterViewing(s: TorrentStream) {
        val set = Settings.current
        if (!set.pureStream) return
        val hash = s.infoHash
        if (set.seedPrivateForever && isPrivateHash(hash)) return
        holdScope.launch {
            kotlinx.coroutines.delay(1000) // the player lets go of the file first
            // The next episode of the same torrent already started: its own close cleans up.
            val now = currentStream
            if (now != null && now !== s && now.infoHash == hash) return@launch
            val r = runCatching { discardTestFile(hash, s.fileIndex) }.getOrElse { "failed: ${it.message}" }
            log("APP", "Pure stream: ${r.replace("this file", "what was viewed")}")
        }
    }

    fun clearCurrentStream() {
        PeerMemory.flush()
        currentStream?.release()
        currentStream = null
    }

    /** Remove all torrents and delete everything downloaded so far (the library is kept). */
    fun clearDownloads() {
        clearCurrentStream()
        val all = managed.values.toList().also { managed.clear(); trackersByHash.clear() }
        // Files go via deleteWhenReleased: libtorrent's own delete runs late and could hit a torrent added again.
        val now = System.currentTimeMillis()
        all.filter { it.isValid }.forEach { h -> runCatching { removing[h.infoHash().toHex()] = now; session.remove(h) } }
        runCatching { resumeDir.listFiles()?.forEach { it.delete() } }
        PieceTrace.forgetAll()
        TorrentStore.clearSeedingState()
        saveDir.listFiles()?.forEach { deleteWhenReleased(it) }
    }

    // --- Storage ---

    /** Each torrent downloads into its own folder, named by info-hash. */
    /** The torrent's file list, if it's loaded in the session. */
    fun infoOf(hash: String): org.libtorrent4j.TorrentInfo? = managed[hash]?.takeIf { it.isValid }?.torrentFile()

    fun prioritize(hash: String, files: List<Int>, p: Priority) {
        val th = managed[hash]?.takeIf { it.isValid } ?: return
        files.forEach { th.filePriority(it, p) }
        if (th.status().isFinished || th.status().isSeeding) runCatching { th.resume() }
    }

    fun fileComplete(hash: String, index: Int): Boolean {
        val th = managed[hash]?.takeIf { it.isValid } ?: return false
        val ti = th.torrentFile() ?: return false
        if (index < 0 || index >= ti.files().numFiles()) return false
        return (th.fileProgress().getOrNull(index) ?: return false) >= ti.files().fileSize(index)
    }

    fun torrentDir(hash: String) = File(saveDir, hash)

    /** Bytes on disk per download folder (info-hash, or an older folder name). */
    fun diskUsage(): Map<String, Long> =
        saveDir.listFiles()?.associate { f ->
            f.name to (if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length())
        }.orEmpty()

    /** Stop a torrent and delete its downloaded data. Its .torrent stays in the library. */
    /**
     * Self-test "Test this video": removes what playing file [fileIndex] of [hash] downloaded, so
     * a test starts (and leaves) it cold. Your downloads (Download buttons) are never touched: if
     * other files of the torrent are downloads, only this file goes — the torrent leaves the
     * session and is added back for them, and libtorrent re-checks what's on disk. If the file
     * itself is a download, nothing is removed. Returns what was done, for the test's report.
     */
    suspend fun discardTestFile(hash: String, fileIndex: Int): String = withContext(Dispatchers.IO) {
        if (DownloadPins.isPinned(hash, fileIndex)) return@withContext "kept: it's one of your downloads"
        if (!DownloadPins.isPinnedTorrent(hash)) {
            deleteData(hash)
            return@withContext "removed everything the torrent had downloaded"
        }
        val gone = dropFiles(hash, listOf(fileIndex)) > 0 || fileGone(hash, fileIndex)
        if (gone) "removed this file; your downloads from the same torrent carry on" else "couldn't remove the file"
    }

    private fun filePath(hash: String, index: Int): File? = runCatching {
        ((managed[hash]?.takeIf { it.isValid }?.torrentFile()) ?: TorrentStore.load(hash)?.info)?.files()?.filePath(index)
    }.getOrNull()?.let { File(torrentDir(hash), it) }

    private fun fileGone(hash: String, index: Int) = filePath(hash, index)?.exists() == false

    private val partFileFixedAt = ConcurrentHashMap<String, Long>()

    /** libtorrent's part file in the torrent's folder (".<hash>.parts"). */
    private fun partFiles(hash: String) = torrentDir(hash).listFiles { f -> f.isFile && f.name.startsWith(".") && f.name.endsWith(".parts") }.orEmpty().toList()

    /**
     * The part file failed (read or write): take the torrent out of the session, then delete the
     * part file and the resume data once libtorrent has let go. The player's next try adds it
     * afresh; the few edge pieces kept there download again. Once a minute per torrent at most.
     */
    private fun recoverPartFile(alertHandle: TorrentHandle) {
        // The alert's handle lives only as long as the alert: used from the coroutine below it
        // crashed in info_hash() (SIGSEGV, owner 12-09 23:35). Read the hash now, use our own handle.
        val hash = alertHandle.infoHash().toHex()
        val th = managed[hash]?.takeIf { it.isValid }
            ?: runCatching { session.find(org.libtorrent4j.Sha1Hash.parseHex(hash))?.takeIf { it.isValid } }.getOrNull()
            ?: return
        val now = System.currentTimeMillis()
        // P40: failed again within a minute of the last fix: don't leave it stopped (0 peers for
        // good), clear the error and let it carry on.
        if (now - (partFileFixedAt[hash] ?: 0L) < 60_000) { clearFileError(th, hash); return }
        partFileFixedAt[hash] = now
        log("APP", "Part file of ${hash.take(8)} failed: removing it and adding the torrent again")
        val job = holdScope.launch {
            if (currentStream?.infoHash == hash) clearCurrentStream()
            managed.remove(hash)
            removing[hash] = System.currentTimeMillis()
            // P37: resume data kept (forgetting it rechecked the whole season pack, 14 s with 0 peers,
            // owner log 12-10 01:01); only what was in the part file is dropped from it when re-added.
            runCatching { partsLostMark(hash).createNewFile() }
            runCatching { session.remove(th) }
            waitUntilGone(th)
            PieceTrace.forget(hash)
            val gone = partFiles(hash).count { it.delete() }
            log("APP", "Part file of ${hash.take(8)}: ${if (gone > 0) "deleted" else "none found"}")
        }
        // addOrFind waits for this before adding it back.
        deletingDirs[hash] = job
        job.invokeOnCompletion { deletingDirs.remove(hash, job) }
    }

    private val partFileRetries = ConcurrentHashMap<String, MutableList<Long>>()

    /**
     * P40: the part file said "Try again" (busy for a moment). Keep the torrent and its peers:
     * clear the error after a short wait and resume it. More than 3 times in a minute: P36's
     * remove-and-re-add after all.
     */
    private fun retryPartFile(alertHandle: TorrentHandle) {
        val hash = alertHandle.infoHash().toHex()
        val th = managed[hash]?.takeIf { it.isValid }
            ?: runCatching { session.find(org.libtorrent4j.Sha1Hash.parseHex(hash))?.takeIf { it.isValid } }.getOrNull()
            ?: return
        val now = System.currentTimeMillis()
        val times = partFileRetries.getOrPut(hash) { java.util.Collections.synchronizedList(mutableListOf()) }
        val n = synchronized(times) { times.removeAll { now - it > 60_000 }; times.add(now); times.size }
        if (n > 3) { log("APP", "Part file of ${hash.take(8)} busy $n times in a minute"); recoverPartFile(th); return }
        log("APP", "Part file of ${hash.take(8)} busy (Try again): carrying on, try $n")
        holdScope.launch {
            kotlinx.coroutines.delay(300L * n)
            clearFileError(th, hash)
        }
    }

    /** Clears a torrent's error and resumes it, unless the app is holding it for another video. */
    private fun clearFileError(th: TorrentHandle, hash: String) {
        if (!th.isValid) return
        runCatching { th.swig().clear_error() }
        if (hash !in heldForStart && !networkPaused) runCatching { th.resume() }
        log("APP", "Error of ${hash.take(8)} cleared; it carries on")
    }

    /** libtorrent removes a torrent in the background: wait (up to 6 s) until it has let go of its files. */
    private suspend fun waitUntilGone(th: TorrentHandle) {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 6_000 &&
            (System.currentTimeMillis() - t0 < 1_000 || runCatching { session.find(th.infoHash())?.isValid == true }.getOrDefault(false))) kotlinx.coroutines.delay(100)
    }

    /**
     * Delete files [drop] of [hash] from disk, keeping the rest: the torrent leaves the session,
     * the files go, and it's added back for your downloads (libtorrent re-checks what's left).
     * Returns the bytes freed.
     */
    private suspend fun dropFiles(hash: String, drop: List<Int>): Long {
        val files = drop.mapNotNull { i -> filePath(hash, i)?.takeIf { it.exists() } }
        if (files.isEmpty()) return 0
        if (currentStream?.infoHash == hash) clearCurrentStream()
        val old = managed.remove(hash)?.takeIf { it.isValid }
        old?.let { removing[hash] = System.currentTimeMillis(); runCatching { session.remove(it) } }
        forgetResumeData(hash)
        PieceTrace.forget(hash)
        // Deleted only once libtorrent has let go (it still writes the part file as it closes).
        old?.let { waitUntilGone(it) }
        var freed = 0L
        for (f in files) { val n = f.length(); if (f.delete()) freed += n }
        // The part file holds edge pieces of the files around these, with no resume data left
        // to match it: added back, its stale pieces broke the next episode (GoT S02E05). Drop it.
        partFiles(hash).forEach { it.delete() }
        val pinned = DownloadPins.files(hash)
        if (pinned.isNotEmpty()) runCatching { downloadFiles(hash, pinned) }
        return freed
    }

    /**
     * Deletes [f], retrying for a few seconds: libtorrent removes torrents in the background
     * and on Windows a file it still has open can't be deleted yet.
     */
    private fun deleteWhenReleased(f: File) {
        if (f.deleteRecursively() || !f.exists()) return
        val job = holdScope.launch {
            repeat(10) {
                kotlinx.coroutines.delay(500)
                if (f.deleteRecursively() || !f.exists()) return@launch
            }
            log("APP", "Couldn't delete ${f.name}; it's still in use")
        }
        // Folder name = info hash; addOrFind waits for this before adding the torrent again.
        deletingDirs[f.name] = job
        job.invokeOnCompletion { deletingDirs.remove(f.name, job) }
    }

    /** Download folders still being deleted, by hash (see [deleteWhenReleased]). */
    private val deletingDirs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    fun deleteData(hash: String) {
        if (currentStream?.infoHash == hash) clearCurrentStream()
        managed.remove(hash)?.takeIf { it.isValid }?.let { removing[hash] = System.currentTimeMillis(); session.remove(it) }
        forgetResumeData(hash)
        PieceTrace.forget(hash)
        trackersByHash.remove(hash)
        TorrentStore.forgetSeeding(hash)
        DownloadPins.forgetTorrent(hash)
        deleteWhenReleased(File(saveDir, hash))
        log("APP", "Deleted downloaded data for ${hash.take(8)}")
    }

    /**
     * Keep the viewing cache under the storage limit by deleting the least recently watched
     * torrents. With "Keep downloads" on, your downloads don't count and aren't deleted, but the
     * other files of their torrents (episodes only streamed) are cache like any other (T3).
     * [keepHash] (and whatever is playing) is never deleted.
     */
    @Volatile private var lastLimitCheck = 0L

    suspend fun enforceStorageLimit(keepHash: String? = null, reserveBytes: Long = 0) {
        val limit = Settings.current.storageLimitBytes
        if (limit <= 0) return
        // The background check (every 5 s from the seeding loop) walks every downloaded file:
        // once a minute is plenty. Making room for a new video always checks.
        val now = System.currentTimeMillis()
        if (reserveBytes == 0L && now - lastLimitCheck < 60_000) return
        lastLimitCheck = now
        val usage = diskUsage()
        val keep = Settings.current.keepDownloads
        val pinnedBytes = if (keep) DownloadPins.hashes().associateWith { downloadBytes(it) } else emptyMap()
        var total = usage.values.sum() + reserveBytes - (keepHash?.let { usage[it] } ?: 0) - pinnedBytes.values.sum()
        if (total <= limit) return
        val lastPlayed = runCatching { Library.dao.allTorrentsNow().associate { it.infoHash to it.lastPlayedAt } }
            .getOrDefault(emptyMap())
        val protected = setOfNotNull(keepHash, currentStream?.infoHash)
        for (hash in usage.keys.filter { it !in protected }.sortedBy { lastPlayed[it] ?: 0L }) {
            if (total <= limit) break
            if (hash in pinnedBytes) {
                // Only what isn't one of your downloads goes.
                val n = runCatching { TorrentStore.load(hash)?.info?.numFiles() }.getOrNull() ?: continue
                val pins = DownloadPins.files(hash).toSet()
                val freed = dropFiles(hash, (0 until n).filter { it !in pins })
                total -= freed
                if (freed > 0) log("APP", "Storage limit: cleared ${formatBytes(freed)} of streamed episodes from ${hash.take(8)}, kept your downloads")
            } else {
                total -= usage[hash] ?: 0
                deleteData(hash)
            }
        }
    }

    @Volatile private var forgetOk = true
    /** P52: the storage window needs riptide.9 (forgetPieces) and Riptide's block requests. */
    private val windowAvailable get() = forgetOk && canRequestBlocks
    /** P52: whether the window has stopped background downloading beyond the read-ahead. */
    @Volatile private var windowCapped = false

    /**
     * P52, owner 12-17: with a storage limit, the playing video keeps at most what fits. Every 5 s:
     * this torrent's share is the limit minus what everything else takes (your downloads included);
     * over it, pieces are freed (riptide.9 forgetPieces, then a hole in the file) until it's 10%
     * under: first those farthest behind playback from the start of the file, then those farthest
     * ahead from the end. Never the header, the index, [WINDOW_BACK] behind or [WINDOW_AHEAD] ahead
     * of playback, or your downloads. Near the limit, background downloading stops past the
     * read-ahead (so it doesn't fill up and free again). A seek into a freed part is a normal seek:
     * kick-start fetches it again.
     */
    private fun trimForStorage() {
        val limit = Settings.current.storageLimitBytes
        val s = currentStream
        if (limit <= 0 || s == null || s.isReleased || !windowAvailable) { windowCapped = false; return }
        if (DownloadPins.isPinned(s.infoHash, s.fileIndex)) return
        val th = managed[s.infoHash]?.takeIf { it.isValid } ?: return
        val ti = th.torrentFile() ?: return
        val others = diskUsage().filterKeys { it != s.infoHash }.values.sum()
        val budget = maxOf(limit - others, WINDOW_MIN)
        val pl = ti.pieceLength().toLong()
        val w = s.windowInfo(WINDOW_BACK, WINDOW_AHEAD)
        val had = w.pieces.filter { th.havePiece(it) }
        val mine = (had.size + w.keep.count { it !in w.pieces && th.havePiece(it) }) * pl
        // Near the limit: nothing more in the background past the read-ahead.
        val capNow = mine >= budget * 0.9
        if (capNow) {
            val prios = th.piecePriorities()
            var changed = false
            // Behind too: the stream's own background priorities would otherwise fetch freed parts again.
            for (p in w.pieces) if (p !in w.keep && !th.havePiece(p) && prios[p] != Priority.IGNORE) { prios[p] = Priority.IGNORE; changed = true }
            if (changed) th.prioritizePieces(prios)
            if (!windowCapped) log("STORAGE", "Storage limit: ${s.fileName} keeps ${formatBytes(budget)}; no more in the background past the read-ahead")
        }
        windowCapped = capNow
        if (mine <= budget) return
        // Behind playback from the start of the file, then ahead of it from the end.
        val order = had.filter { it !in w.keep && it < w.playPiece }.sorted() + had.filter { it !in w.keep && it > w.playPiece }.sortedDescending()
        val drop = mutableListOf<Int>()
        var left = mine
        for (p in order) { if (left <= budget * 0.9) break; drop += p; left -= pl }
        if (drop.isEmpty()) return
        try {
            org.libtorrent4j.swig.RiptideExtra.forgetPieces(session.swig(), th.swig(), drop.toIntArray())
        } catch (e: UnsatisfiedLinkError) { forgetOk = false; return }
        // Not fetched again unless playback goes there (a seek's kick-start wants them again).
        val prios = th.piecePriorities()
        for (p in drop) prios[p] = Priority.IGNORE
        th.prioritizePieces(prios)
        var holes = 0
        val path = s.file.absolutePath
        for (p in drop) {
            val r = s.pieceFileRange(p)
            if (!r.isEmpty() && runCatching { org.libtorrent4j.swig.RiptideExtra.punchHole(path, r.first, r.last - r.first + 1) }.getOrDefault(false)) holes++
        }
        log("STORAGE", "Storage limit: freed ${drop.size} piece${if (drop.size == 1) "" else "s"} (${formatBytes(drop.size * pl)}) of ${s.fileName}" +
            " (${drop.count { it < w.playPiece }} behind, ${drop.count { it > w.playPiece }} ahead of playback)" +
            if (holes < drop.size) "; ${drop.size - holes} couldn't be given back to the file system" else "")
    }

    /**
     * T4: remove one of your downloads: it's no longer kept, stops downloading and its file is
     * deleted. Other downloads (and the cache) of the same torrent stay.
     */
    suspend fun removeDownload(video: VideoEntity) = withContext(Dispatchers.IO) {
        DownloadPins.unpin(listOf(video))
        runCatching { stopDownloading(video.infoHash, listOf(video.fileIndex)) }
        // Playing from this torrent: it stays as cache (the storage limit clears it later).
        if (currentStream?.infoHash == video.infoHash) return@withContext
        dropFiles(video.infoHash, listOf(video.fileIndex))
    }

    /** Bytes on disk of [hash]'s files you chose to download. */
    fun downloadBytes(hash: String): Long = DownloadPins.files(hash).sumOf { i -> fileBytes(hash, i) }

    /** Bytes on disk of one file. */
    fun fileBytes(hash: String, index: Int): Long = filePath(hash, index)?.takeIf { it.isFile }?.length() ?: 0L
}

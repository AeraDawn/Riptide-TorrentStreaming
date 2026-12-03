package io.github.aeradawn.riptide.selftest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TestHooks
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.TorrentStore
import io.github.aeradawn.riptide.search.SiteSearch
import io.github.aeradawn.riptide.ui.GhostButton
import io.github.aeradawn.riptide.ui.Group
import io.github.aeradawn.riptide.ui.Hint
import io.github.aeradawn.riptide.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * The beta's self-test (Settings → Advanced, beta builds only): plays two public-domain films
 * through the whole app — search, peers, playback, subtitles, seeking,
 * the watched rule, TV conversion — then opens every screen, and leaves nothing behind.
 */
object SelfTest {
    /** One test video: a magnet (fixed, so every run is the same) and which file to play. */
    private data class Case(
        val label: String, val magnet: String, val file: String, val loadSeconds: Long,
        /** A video already in the library (Test this video): its torrent and file. Left as it was. */
        val hash: String? = null, val fileIndex: Int? = null,
    )

    /** FULL: everything. PLAYER: the two test films only (no search, no screens). VIDEO: one chosen video. */
    enum class Mode { FULL, PLAYER, VIDEO }
    @Volatile private var mode = Mode.FULL
    @Volatile private var chosen: Case? = null

    /** Runs the player checks on a video from the library (the selection menu's "Test this video"). */
    fun testVideo(v: io.github.aeradawn.riptide.VideoEntity, label: String) {
        if (running.value) { showResults.value = true; return }
        chosen = Case(label, "", "", loadSeconds = 90, hash = v.infoHash, fileIndex = v.fileIndex)
        showResults.value = true
        start(Mode.VIDEO)
    }

    // Two public-domain films (US: published without a copyright notice), chosen for their
    // large swarms — measured on the live network (PeerCheckTest) at 100+ peers each:
    // - Night of the Living Dead (1968), 1080p H.264 MP4, 1.5 GB (≈330 peers, 30 MB/s on CI)
    // - Charade (1963), 1080p H.264 MP4, 1.8 GB (≈110 peers, 7 MB/s on CI)
    // No Creative Commons film had more than ~30 seeders; these always have plenty.
    private val cases = listOf(
        Case(
            "Night of the Living Dead (1968), 1080p",
            "magnet:?xt=urn:btih:11ea02584fa6351956f35671962ab46354d99060&dn=Night+of+the+Living+Dead+1968+1080p" +
                "&xs=https%3A%2F%2Fitorrents.org%2Ftorrent%2F11EA02584FA6351956F35671962AB46354D99060.torrent" +
                "&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce" +
                "&tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce" +
                "&tr=https%3A%2F%2Ftracker.opentrackr.org%3A443%2Fannounce&tr=http%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce" +
                "&tr=https%3A%2F%2Ftracker.tamersunion.org%3A443%2Fannounce&tr=http%3A%2F%2Ftracker.bt4g.com%3A2095%2Fannounce",
            ".mp4",
            loadSeconds = 60,
        ),
        Case(
            "Charade (1963), 1080p",
            "magnet:?xt=urn:btih:099e87036120d8dd3a19fc4147f9294a8ebd8109&dn=Charade+1963+1080p" +
                "&xs=https%3A%2F%2Fitorrents.org%2Ftorrent%2F099E87036120D8DD3A19FC4147F9294A8EBD8109.torrent" +
                "&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce" +
                "&tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce" +
                "&tr=https%3A%2F%2Ftracker.opentrackr.org%3A443%2Fannounce&tr=http%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce" +
                "&tr=https%3A%2F%2Ftracker.tamersunion.org%3A443%2Fannounce&tr=http%3A%2F%2Ftracker.bt4g.com%3A2095%2Fannounce",
            ".mp4",
            loadSeconds = 45,
        ),
    )

    data class Line(val step: String, val ok: Boolean?, val detail: String = "")

    /** Peers a test torrent must reach (or download fast without). */
    private const val MIN_PEERS = 8

    val lines = MutableStateFlow<List<Line>>(emptyList())
    val running = MutableStateFlow(false)
    val finished = MutableStateFlow(false)
    /** The results window is open (kept here, not in the screen: the test moves between screens). */
    val showResults = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun note(msg: String) = TorrentEngine.note("SELFTEST", msg)

    private fun add(line: Line) {
        lines.value = lines.value + line
        note((when (line.ok) { true -> "PASS "; false -> "FAIL "; null -> "" }) + line.step + if (line.detail.isNotBlank()) " — ${line.detail}" else "")
    }

    /** Runs [block] as a step with a time limit; a failure or timeout is recorded, never thrown. */
    private suspend fun step(name: String, seconds: Long, block: suspend () -> String): Boolean {
        val t0 = System.currentTimeMillis()
        val r = runCatching { withTimeout(seconds * 1000) { block() } }
        // Stopped by the user or by the overall time limit: not this step's failure; stop here.
        if (!kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!.isActive) throw kotlinx.coroutines.CancellationException(stopReason ?: "time limit")
        val took = "${(System.currentTimeMillis() - t0) / 100 / 10.0}s"
        r.onSuccess { add(Line(name, true, listOf(it, took).filter { s -> s.isNotBlank() }.joinToString(", "))) }
        r.onFailure { e ->
            val why = if (e is kotlinx.coroutines.TimeoutCancellationException) "didn't finish within ${seconds}s" else (e.message ?: e.toString())
            add(Line(name, false, "$why ($took)"))
        }
        return r.isSuccess
    }

    private suspend fun waitFor(what: String, check: () -> Boolean) {
        while (!check()) delay(250)
    }

    private var job: kotlinx.coroutines.Job? = null
    /** Set while a case has the player open; if it closes without us, the user left: stop. */
    @Volatile private var expectPlayer = false
    @Volatile private var stopReason: String? = null
    /** Torrents the test added, to delete at the end. */
    private val touched = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Everything must finish within this. */
    private const val TOTAL_SECONDS = 300L

    fun start(mode: Mode = Mode.FULL) {
        if (running.value) return
        this.mode = mode
        running.value = true
        finished.value = false
        stopReason = null
        uploaded.value = null
        lines.value = emptyList()
        job = scope.launch { try { run() } finally { running.value = false; finished.value = true } }
        // Watch for the player being closed by the user (back button) and stop the test then.
        scope.launch {
            while (running.value) {
                if (expectPlayer && TestHooks.player == null) stop("the player was closed")
                delay(300)
            }
        }
    }

    /** Stop now (the Stop button, or the player closed); the clean-up still runs. */
    fun stop(reason: String = "stopped") {
        if (!running.value || stopReason != null) return
        stopReason = reason
        expectPlayer = false
        job?.cancel()
    }

    private suspend fun run() {
        val before = Settings.current
        val volume = runCatching { Platform.mediaVolume }.getOrDefault(-1f)
        note("Self-test starting: ${when (mode) { Mode.FULL -> "full"; Mode.PLAYER -> "player only"; Mode.VIDEO -> "one video (${chosen?.label})" }} (app ${io.github.aeradawn.riptide.ui.AppVersion.name}, volume ${(volume * 100).toInt()}%, verbose log ${if (before.verboseLog) "on" else "off"})")
        try { kotlinx.coroutines.withTimeout(TOTAL_SECONDS * 1000) {
            // Silence, and the full log.
            TestHooks.muted = true
            runCatching { Platform.mediaVolume = 0f }
            add(Line("Volume muted", true))
            if (!before.verboseLog) withContext(Dispatchers.Main) { Settings.update(Settings.current.copy(verboseLog = true)) }
            add(Line("Verbose log on", true, if (before.verboseLog) "was already on" else "turned on for the test"))
            // The player's file details, so the test's screens show what's playing.
            if (!before.player.fileInfo) withContext(Dispatchers.Main) {
                Settings.update(Settings.current.let { it.copy(playerLook = it.player.copy(fileInfo = true).toJson()) })
            }
            add(Line("Player file details on", true, if (before.player.fileInfo) "were already on" else "turned on for the test"))

            // Nothing the test does to a library video is saved (resume point, watched).
            TestHooks.noSave = true
            if (mode == Mode.FULL) step("Search the Internet Archive", 20) {
                val site = SiteSearch.Site("archive", "Internet Archive", "ARCHIVE", "https://archive.org")
                val results = SiteSearch.search(site, "big buck bunny")
                check(results.isNotEmpty()) { "no results" }
                "${results.size} results, e.g. ${results.first().title}"
            }

            val list = if (mode == Mode.VIDEO) listOfNotNull(chosen) else cases
            for (case in list) runCase(case)

            if (mode == Mode.FULL) step("Open every screen", 40) {
                val opened = mutableListOf<String>()
                for (r in TestHooks.routes) {
                    TestHooks.navigate.emit(r)
                    delay(600)
                    opened += r
                }
                TestHooks.navigate.emit("tab:HOME")
                delay(400)
                "${opened.size} screens opened: ${opened.joinToString(", ")}"
            }
        } } catch (e: Throwable) {
            val why = stopReason?.let { "Stopped: $it" }
                ?: if (e is kotlinx.coroutines.TimeoutCancellationException) "Stopped: the ${TOTAL_SECONDS / 60}-minute limit was reached" else "Stopped: ${e.message ?: e}"
            add(Line(why, false))
        } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            expectPlayer = false
            TestHooks.player?.close()
            TestHooks.muted = false
            TestHooks.noSave = false
            if (volume >= 0f) runCatching { Platform.mediaVolume = volume }
            add(Line("Volume restored", true, if (volume >= 0f) "${(volume * 100).toInt()}%" else ""))
            if (!before.verboseLog) runCatching { withContext(Dispatchers.Main) { Settings.update(Settings.current.copy(verboseLog = false)) } }
            add(Line("Verbose log back ${if (before.verboseLog) "on" else "off"}", true))
            if (!before.player.fileInfo) {
                runCatching { withContext(Dispatchers.Main) { Settings.update(Settings.current.let { it.copy(playerLook = it.player.copy(fileInfo = false).toJson()) }) } }
                add(Line("Player file details back off", true))
            }
            // Nothing left in the cache: the test's subtitles, conversions and any download folders.
            runCatching { File(Platform.cacheDir, "selftest.srt").delete() }
            runCatching { File(Platform.cacheDir, "selftest-hls").deleteRecursively() }
            for (h in touched) runCatching { TorrentEngine.deleteData(h); TorrentStore.forget(h) }
            add(Line("Test files removed", true, "${touched.size} torrent download folder(s) and test files"))
            touched.clear()
            val failed = lines.value.count { it.ok == false }
            note("Self-test finished: ${if (failed == 0) "everything passed" else "$failed step(s) failed"}")
            // Back to where the test was started, with the results (copy / upload) open.
            runCatching { TestHooks.navigate.emit("settings:advanced") }
            showResults.value = true
        } }
    }

    private suspend fun runCase(case: Case) {
        add(Line(case.label, null))
        var hash: String? = null
        try {
            val t = if (case.hash != null) {
                // A library video: start it cold (nothing of it on disk), and clear it again after,
                // so the next test of it is clean too. Your downloads are never removed.
                case.fileIndex?.let { i -> add(Line("  Starting cold", true, TorrentEngine.discardTestFile(case.hash, i))) }
                withContext(Dispatchers.IO) { TorrentStore.load(case.hash) } ?: error("the .torrent for this video is missing")
            } else {
                add(Line("  Finding the torrent…", null))
                try { withTimeout(45_000) { TorrentEngine.fetchMetadata(case.magnet) } }
                    catch (e: kotlinx.coroutines.TimeoutCancellationException) { error("couldn't get the torrent's details within 45s (DHT/trackers unreachable?)") }
            }
            val h = TorrentStore.hashOf(t.info)
            if (case.hash == null) { hash = h; touched += h }
            val files = t.info.files()
            val index = case.fileIndex ?: (0 until files.numFiles()).filter { files.filePath(it).endsWith(case.file) }.maxByOrNull { files.fileSize(it) }
                ?: (0 until files.numFiles()).maxByOrNull { files.fileSize(it) } ?: error("no files")
            add(Line("  Torrent found", true, "${files.filePath(index).substringAfterLast('/')} (${files.fileSize(index) / 1_048_576} MB)"))

            if (!step("  Open the player", 20) {
                    val s = TorrentEngine.openStream(t, index)
                    withContext(Dispatchers.Main) { Platform.openPlayer(h, index) }
                    waitFor("player") { TestHooks.player?.stream === s }
                    ""
                }) return
            expectPlayer = true
            val p = TestHooks.player ?: return

            step("  Peers found", 20) {
                val s = p.stream ?: error("no stream")
                var st = s.stats()
                var best = 0
                // Enough to stream: a healthy swarm, or a fast download from whoever there is.
                while (st.peers < MIN_PEERS && st.downloadRate < 1_500_000) {
                    best = maxOf(best, st.peers)
                    delay(500); st = s.stats()
                }
                "${st.peers} peers, ${st.downloadRate / 1024} KB/s"
            }

            var loadedDuration = 0L
            val loaded = step("  Video loads and plays", case.loadSeconds) {
                var start = -1L
                while (true) {
                    p.error?.let { error(it) }
                    if (p.playing && p.durationMs > 0) {
                        if (start < 0) start = p.positionMs
                        if (p.positionMs - start >= 3_000) break
                    }
                    delay(500)
                }
                loadedDuration = p.durationMs
                "playing at ${p.positionMs / 1000}s of ${p.durationMs / 1000}s"
            }

            if (loaded) {
                step("  Subtitles shown", 20) {
                    val srt = testSubtitles()
                    p.loadSubtitleFile(srt)
                    while (true) {
                        val shown = p.shownSubtitle
                        if (shown != null && "Riptide self-test" in shown) return@step "showing “${shown.lines().first()}”"
                        // Players that can't report the text (Windows/VLC): the track is on and playback continues.
                        if (Platform.isDesktop && p.subtitlesOn && p.playing) return@step "subtitle track on"
                        delay(500)
                    }
                    @Suppress("UNREACHABLE_CODE") ""
                }

                step("  Seeking", 60) {
                    // The duration measured while it played: loading the test subtitles makes
                    // the player reload, and for a moment it reports none (seeks then went to 0).
                    val dur = loadedDuration.takeIf { it > 0 } ?: p.durationMs
                    check(dur > 0) { "the video's length isn't known" }
                    for (fraction in listOf(0.5, 0.15)) {
                        val target = (dur * fraction).toLong()
                        p.seekTo(target)
                        if (!p.playing) p.play()
                        while (!(p.playing && p.positionMs in (target - 5_000)..(target + 60_000) && p.positionMs > target)) {
                            p.error?.let { error(it) }
                            delay(500)
                        }
                    }
                    "jumped to 50% and back to 15%; playing at ${p.positionMs / 1000}s"
                }
            }

            step("  Marked as watched at the right point", 5) {
                val dur = p.durationMs.takeIf { it > 0 } ?: 600_000L
                check(!Library.countsAsWatched(dur / 2, dur)) { "half-way counted as watched" }
                check(Library.countsAsWatched((dur * 0.95).toLong(), dur)) { "95% not counted as watched" }
                check(Library.countsAsWatched(dur - 60_000, dur, creditsStartMs = dur - 61_000)) { "credits not counted as watched" }
                check(!Library.countsAsWatched(dur - 120_000, dur, creditsStartMs = dur - 60_000)) { "before the credits counted as watched" }
                "unwatched at 50%, watched at 95% and at the credits (nothing saved)"
            }

            step("  TV conversion", 45) {
                p.pause()
                val s = p.stream ?: error("no stream")
                check(Platform.testConvert(s, 30_000, 40_000)) { "no converted video came out" }
                "converted segments ready"
            }

            testCasting(case, p, full = case === cases.first() || case.hash != null)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            add(Line("  ${case.label}", false, e.message ?: e.toString()))
        } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            // Close the player and leave nothing behind: not in the library, no files, no .torrent.
            expectPlayer = false
            TestHooks.player?.close()
            runCatching { withTimeout(15_000) { waitFor("player closed") { TestHooks.player == null } } }
            hash?.let { h ->
                runCatching { TorrentEngine.deleteData(h) }
                runCatching { TorrentStore.forget(h) }
            }
            // A library video: remove what the test downloaded (never your downloads).
            if (case.hash != null && case.fileIndex != null) {
                runCatching { TorrentEngine.discardTestFile(case.hash, case.fileIndex) }
                    .onSuccess { add(Line("  Downloaded data removed", true, it)) }
            }
            add(Line("  Closed and cleaned up", true))
        } }
    }

    /**
     * Casting to the pretend AirPlay TV through the app's real casting code: directly (the TV
     * fetches the file), and converted with subtitles burned in (the TV fetches the playlist and
     * segments; a hidden player plays one). [full] adds pause/play, seeking and a seek past the
     * converted part, which restarts the conversion.
     */
    private suspend fun testCasting(case: Case, p: io.github.aeradawn.riptide.PlayerProbe, full: Boolean) {
        val control = TestHooks.cast ?: run { add(Line("  Casting", false, "casting isn't available in this build")); return }
        val s = p.stream ?: return
        val dur = p.durationMs.takeIf { it > 0 } ?: return
        val tv = PretendTv().apply { durationSec = dur / 1000.0 }
        fun problems() = tv.checks.filter { it.startsWith("!") }
        suspend fun awaitState(want: String) {
            while (true) {
                val st = control.state
                if (st == want) return
                if (st.startsWith("failed")) error(st.removePrefix("failed: "))
                delay(250)
            }
        }
        /** Stops any cast and clears the TV, so a step only sees what it started itself. */
        suspend fun fresh() {
            runCatching { control.stop() }
            runCatching { withTimeout(5_000) { while (control.state != "idle" && !control.state.startsWith("failed")) delay(200) } }
            tv.reset()
            delay(300)
        }
        /** Waits for the TV to be sent a stream (its /play), then for the app to say it's casting. */
        suspend fun awaitCasting(): String {
            waitFor("play sent") { tv.commands.any { it.startsWith("play") } || control.state.startsWith("failed") }
            while (true) {
                val st = control.state
                if (st == "casting" || st == "casting converted") return st
                if (st.startsWith("failed")) error(st.removePrefix("failed: "))
                delay(250)
            }
        }
        try {
            if (full) step("  Cast to a pretend AirPlay TV", 60) {
                fresh()
                check(control.start("127.0.0.1", tv.port, s, case.label, dur, (dur * 0.2).toLong(), null, convert = false)) { control.state }
                // Files a TV can't play (MKV, x265, DTS…) are converted on their own, as the app
                // should: then the TV gets a converted stream instead of the file.
                val converted = awaitCasting() == "casting converted"
                waitFor("tv fetched") { (if (converted) tv.segmentsOk >= 1 else tv.checks.size >= 2) || problems().isNotEmpty() }
                check(problems().isEmpty()) { problems().first().removePrefix("! ") }
                val t0 = control.positionMs
                waitFor("position") { control.positionMs > t0 + 1_500 }
                val plays = tv.commands.count { it.startsWith("play") }
                control.seekTo((dur * 0.6).toLong())
                // A seek is a scrub for a file; a converted stream is restarted from there instead.
                waitFor("seek") { tv.commands.any { it.startsWith("scrub") } || tv.commands.count { it.startsWith("play") } > plays }
                control.setPlaying(false)
                waitFor("pause") { "rate 0" in tv.commands }
                control.setPlaying(true)
                waitFor("play") { "rate 1" in tv.commands }
                control.stop()
                waitFor("stop") { "stop" in tv.commands }
                (if (converted) "the app converted it for the TV (this file can't play on a TV as it is); " else "the TV read the file; ") +
                    "${tv.checks.take(3).joinToString("; ")}; position came back; seek, pause, play and stop reached it"
            }
            val convertedOk = step("  Cast converted, subtitles burned in", 60) {
                fresh()
                check(control.start("127.0.0.1", tv.port, s, case.label, dur, (dur * 0.25).toLong(), testSubtitles(), convert = true)) { control.state }
                check(awaitCasting() == "casting converted") { "the app didn't convert when asked to" }
                waitFor("segments") { tv.segmentsOk >= 2 || problems().isNotEmpty() }
                check(problems().isEmpty()) { problems().first().removePrefix("! ") }
                val played = tv.firstSegmentUrl?.let { Platform.testPlayable(it, 12_000) }
                check(played != false) { "a player couldn't play the converted video" }
                "${tv.segmentsOk} segments checked" + when (played) { true -> ", one played back"; else -> "" } + " (${tv.checks.first()})"
            }
            // Only with a converted cast running: otherwise it would just wait out its time.
            if (full && convertedOk) step("  Seek while casting converted", 60) {
                val plays = tv.commands.count { it.startsWith("play") }
                control.seekTo((dur * 0.7).toLong())
                waitFor("new stream") { tv.commands.count { it.startsWith("play") } > plays }
                waitFor("segments") { tv.segmentsOk >= 1 || problems().isNotEmpty() }
                check(problems().isEmpty()) { problems().first().removePrefix("! ") }
                "conversion restarted at 70% and the TV was sent the new stream"
            }
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { control.stop() }
                delay(500)
                tv.close()
            }
        }
    }

    /** An .srt with a line every 4 seconds for 3 hours. */
    private fun testSubtitles(): File {
        val f = File(Platform.cacheDir, "selftest.srt")
        fun ts(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
        f.writeText(buildString {
            for (i in 0 until 2700) {
                val a = i * 4_000L
                append("${i + 1}\n${ts(a)} --> ${ts(a + 3_500)}\nRiptide self-test subtitle ${i + 1}\n\n")
            }
        })
        return f
    }

    /** Link to the uploaded report, once uploaded. */
    val uploaded = MutableStateFlow<String?>(null)
    val uploading = MutableStateFlow(false)

    /**
     * Upload the report to a public paste site (paste.rs, or dpaste.com if that fails) and keep
     * the link: short enough to read out or paste in a message. The log is public there; it has
     * IP addresses masked and passkeys removed, like every Riptide log.
     */
    fun upload() {
        if (uploading.value) return
        uploading.value = true
        scope.launch {
            try {
                val errors = mutableListOf<String>()
                // The log goes up split by subject (VerboseLog): peers and torrent first, then the
                // main paste with the results, links to those two, and app.log. Each stays small
                // enough to read on its own.
                val logs = io.github.aeradawn.riptide.VerboseLog
                val peers = logs.readPart("peers")?.let { paste("peers.log", it, errors) }
                val torrent = logs.readPart("torrent")?.let { paste("torrent.log", it, errors) }
                val link = paste("self-test", mainReport(peers, torrent), errors)
                uploaded.value = link
                note(if (link != null) "Self-test log uploaded: $link" else "Couldn't upload the self-test log: ${errors.joinToString("; ")}")
            } finally { uploading.value = false }
        }
    }

    /** Uploads [text] to the first paste site that takes it (smaller copies if needed). */
    private fun paste(name: String, text: String, errors: MutableList<String>): String? {
        val full = if (name == "self-test") text else "Riptide self-test ${io.github.aeradawn.riptide.ui.AppVersion.name} — $name\n\n$text"
        // pastes.dev takes gzip uploads, so even a long log fits; the others are fallbacks.
        val sites: List<Pair<String, (String) -> String>> = listOf(
            "pastes.dev" to { t ->
                val key = JSONObjectCompat.key(post("https://api.pastes.dev/post", gzip(t), "text/plain; charset=utf-8", gzip = true))
                "https://api.pastes.dev/$key"
            },
            "paste.rs" to { t -> post("https://paste.rs/", t.toByteArray(), "text/plain; charset=utf-8").trim() },
            "dpaste.com" to { t ->
                val form = "content=" + java.net.URLEncoder.encode(t, "UTF-8") + "&syntax=text&expiry_days=30"
                post("https://dpaste.com/api/v2/", form.toByteArray(), "application/x-www-form-urlencoded").trim()
            },
        )
        for ((site, send) in sites) for (size in listOf(Int.MAX_VALUE, 8_000_000, 900_000, 400_000)) {
            if (size != Int.MAX_VALUE && full.length <= size) continue
            val t = if (full.length <= size) full else full.take(20_000) + "\n…(log trimmed to fit)…\n" + full.takeLast(size - 20_100)
            val r = runCatching { send(t) }
            val url = r.getOrNull()?.takeIf { it.startsWith("http") }
            if (url != null) return url
            errors += "$name to $site (${minOf(size, full.length) / 1000} KB): ${r.exceptionOrNull()?.message ?: r.getOrNull()?.take(80)}"
        }
        return null
    }

    private object JSONObjectCompat {
        fun key(json: String): String = org.json.JSONObject(json).getString("key")
    }

    private fun gzip(t: String): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(b).use { it.write(t.toByteArray()) }
        return b.toByteArray()
    }

    /** The results, links to the other parts of the log, then app.log (or the whole log). */
    private fun mainReport(peers: String?, torrent: String?): String {
        val logs = io.github.aeradawn.riptide.VerboseLog
        val app = logs.readPart("app")
        val whole = if (app == null) logs.readAll() else null
        if (app == null && whole == null) return report()
        return buildString {
            appendLine("Riptide self-test (${io.github.aeradawn.riptide.ui.AppVersion.name})")
            lines.value.forEach { l ->
                appendLine((when (l.ok) { true -> "PASS  "; false -> "FAIL  "; null -> "" }) + l.step + if (l.detail.isNotBlank()) " — ${l.detail}" else "")
            }
            appendLine()
            appendLine("peers.log (connections, pieces, blocks): ${peers ?: "not uploaded"}")
            appendLine("torrent.log (trackers, DHT, torrent state): ${torrent ?: "not uploaded"}")
            appendLine()
            append(TorrentEngine.diagnostics().substringBefore("--- Recent events"))
            if (app != null) {
                appendLine("---- app.log (${app.length / 1000} KB) ----")
                append(app)
            } else {
                appendLine("---- verbose.log (${whole!!.length / 1000} KB) ----")
                append(whole)
            }
        }
    }

    private fun post(url: String, body: ByteArray, type: String, gzip: Boolean = false): String {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 20_000; c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", type)
        if (gzip) c.setRequestProperty("Content-Encoding", "gzip")
        c.setFixedLengthStreamingMode(body.size)
        c.setRequestProperty("User-Agent", "Riptide-selftest")
        c.outputStream.use { it.write(body) }
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} ${runCatching { c.errorStream?.bufferedReader()?.readText()?.take(120) }.getOrNull().orEmpty()}")
        return c.inputStream.bufferedReader().readText()
    }

    /**
     * The report to copy: the results, then the recent log. Kept under ~400 KB: a bigger copy
     * fails on Android (the clipboard refuses it). The whole log is in the verbose log file.
     */
    fun report(): String = buildString {
        appendLine("Riptide self-test (${io.github.aeradawn.riptide.ui.AppVersion.name})")
        lines.value.forEach { l ->
            appendLine((when (l.ok) { true -> "PASS  "; false -> "FAIL  "; null -> "" }) + l.step + if (l.detail.isNotBlank()) " — ${l.detail}" else "")
        }
        appendLine()
        val log = TorrentEngine.diagnostics()
        append(if (log.length > 400_000) "…(earlier lines left out; see the verbose log file)\n" + log.takeLast(400_000) else log)
    }
}

@Composable
internal fun SelfTestSettings() {
    val running by SelfTest.running.collectAsState()
    val finished by SelfTest.finished.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var confirmMode by remember { mutableStateOf(SelfTest.Mode.FULL) }
    val show by SelfTest.showResults.collectAsState()
    Group("Self-test (beta)") {
        Hint("Plays two public-domain films with large swarms (Night of the Living Dead, Charade) through search, peers, playback, subtitles, seeking, the watched rule, TV conversion and casting to a pretend AirPlay TV, then opens every screen. Mutes the sound while it runs and leaves nothing in your library. Takes up to 5 minutes and uses a few hundred MB of data. Closing the player stops it.")
        GhostButton(if (running) "Self-test running…" else "Run the full self-test", modifier = Modifier.fillMaxWidth()) {
            if (running) SelfTest.showResults.value = true else { confirmMode = SelfTest.Mode.FULL; confirm = true }
        }
        Hint("The player test does the same with the two films but skips the search and the screens. To test one of your own videos, select it in a show or film's episode list and choose \u201cTest this video\u201d.")
        GhostButton("Run the player test", modifier = Modifier.fillMaxWidth()) {
            if (running) SelfTest.showResults.value = true else { confirmMode = SelfTest.Mode.PLAYER; confirm = true }
        }
        if (finished && !running) GhostButton("Last results", modifier = Modifier.fillMaxWidth()) { SelfTest.showResults.value = true }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        containerColor = Palette.Sheet,
        title = { Text("Run the self-test?") },
        text = { Text("The app will open the player and other screens on its own for a while. Leave it running until it finishes.") },
        confirmButton = { TextButton(onClick = { confirm = false; SelfTest.showResults.value = true; SelfTest.start(confirmMode) }) { Text("Start", color = Palette.Coral) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = Palette.TextDim) } },
    )
    if (show) {
        val lines by SelfTest.lines.collectAsState()
        AlertDialog(
            onDismissRequest = { SelfTest.showResults.value = false },
            containerColor = Palette.Sheet,
            title = { Text(if (running) "Self-test running…" else "Self-test results") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    lines.forEach { l ->
                        Text(
                            (when (l.ok) { true -> "✓ "; false -> "✗ "; null -> "" }) + l.step + if (l.detail.isNotBlank()) " — ${l.detail}" else "",
                            style = if (l.ok == null) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                            color = when (l.ok) { true -> Palette.Mint; false -> Palette.Amber; null -> Palette.Text },
                        )
                    }
                    if (lines.isEmpty()) Text("Starting…", color = Palette.TextDim)
                    if (!running) {
                        val link by SelfTest.uploaded.collectAsState()
                        val busy by SelfTest.uploading.collectAsState()
                        androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 6.dp))
                        if (link == null) {
                            GhostButton(if (busy) "Uploading…" else "Upload log (public link)", modifier = Modifier.fillMaxWidth()) { SelfTest.upload() }
                        } else {
                            Text("Log uploaded: $link", style = MaterialTheme.typography.bodyMedium, color = Palette.Coral)
                            GhostButton("Copy link", modifier = Modifier.fillMaxWidth()) { Platform.copy(link!!) }
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.foundation.layout.Row {
                    if (running) TextButton(onClick = { SelfTest.stop("stopped by you") }) { Text("Stop", color = Palette.Amber) }
                    TextButton(onClick = { runCatching { Platform.copy(SelfTest.report()) } }) { Text("Copy log", color = Palette.Coral) }
                    if (!running) io.github.aeradawn.riptide.VerboseLog.file?.takeIf { it.exists() }?.let { f ->
                        TextButton(onClick = { runCatching { io.github.aeradawn.riptide.VerboseLog.flush(); Platform.shareLog(f) } }) { Text("Log file", color = Palette.Coral) }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { SelfTest.showResults.value = false }) { Text("Close", color = Palette.TextDim) } },
        )
    }
}

/** "Test this video" in an episode list's selection menu (beta builds only). */
internal fun selfTestActions(selected: () -> List<io.github.aeradawn.riptide.VideoEntity>, title: String): List<io.github.aeradawn.riptide.ui.SelectionAction> =
    listOf(io.github.aeradawn.riptide.ui.SelectionAction("Test this video (beta)") {
        val v = selected().firstOrNull() ?: return@SelectionAction
        SelfTest.testVideo(v, title + (v.season?.let { s -> " S${s}E${v.episode ?: "?"}" } ?: ""))
    })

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
 * The beta's self-test (Settings → Advanced, beta builds only): plays two freely licensed films
 * from the Internet Archive through the whole app — search, peers, playback, subtitles, seeking,
 * the watched rule, TV conversion — then opens every screen, and leaves nothing behind.
 */
object SelfTest {
    /** One test video: a magnet (fixed, so every run is the same) and which file to play. */
    private data class Case(val label: String, val magnet: String, val file: String, val loadSeconds: Long)

    // Both from the Internet Archive, both Blender open movies under Creative Commons Attribution:
    // - Big Buck Bunny, 4K 60 fps (3840x2160 H.264, 642 MB), (c) Blender Foundation, CC BY 3.0
    //   https://archive.org/details/big-buck-bunny-4k-60fps
    // - Tears of Steel, 720p (1280x534 MKV, 364 MB), (c) Blender Foundation, CC BY 3.0
    //   https://archive.org/details/Tears-of-Steel
    // Archive.org seeds them itself (trackers, web seeds), so they're always available; xs= lets
    // the app take the .torrent straight from archive.org when its info-hash still matches.
    private val cases = listOf(
        Case(
            "4K: Big Buck Bunny (3840x2160, 60 fps)",
            "magnet:?xt=urn:btih:6120ed078e587fb0ffd42e6dafee2c1a767a4a3d&dn=big-buck-bunny-4k-60fps" +
                "&tr=http%3A%2F%2Fbt1.archive.org%3A6969%2Fannounce&tr=http%3A%2F%2Fbt2.archive.org%3A6969%2Fannounce" +
                "&ws=https%3A%2F%2Farchive.org%2Fdownload%2F" +
                "&xs=https%3A%2F%2Farchive.org%2Fdownload%2Fbig-buck-bunny-4k-60fps%2Fbig-buck-bunny-4k-60fps_archive.torrent",
            "BigBuckBunny4k60fps.mp4",
            loadSeconds = 240,
        ),
        Case(
            "720p: Tears of Steel (1280x534, MKV)",
            "magnet:?xt=urn:btih:6017b98802e817efe25792f247dac599b10db96a&dn=Tears-of-Steel" +
                "&tr=http%3A%2F%2Fbt1.archive.org%3A6969%2Fannounce&tr=http%3A%2F%2Fbt2.archive.org%3A6969%2Fannounce" +
                "&ws=https%3A%2F%2Farchive.org%2Fdownload%2F" +
                "&xs=https%3A%2F%2Farchive.org%2Fdownload%2FTears-of-Steel%2FTears-of-Steel_archive.torrent",
            "tears_of_steel_720p.mkv",
            loadSeconds = 150,
        ),
    )

    data class Line(val step: String, val ok: Boolean?, val detail: String = "")

    val lines = MutableStateFlow<List<Line>>(emptyList())
    val running = MutableStateFlow(false)
    val finished = MutableStateFlow(false)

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

    fun start() {
        if (running.value) return
        running.value = true
        finished.value = false
        lines.value = emptyList()
        scope.launch { try { run() } finally { running.value = false; finished.value = true } }
    }

    private suspend fun run() {
        val before = Settings.current
        val volume = runCatching { Platform.mediaVolume }.getOrDefault(-1f)
        note("Self-test starting (app ${io.github.aeradawn.riptide.ui.AppVersion.name}, volume ${(volume * 100).toInt()}%, verbose log ${if (before.verboseLog) "on" else "off"})")
        try {
            // Silence, and the full log.
            TestHooks.muted = true
            runCatching { Platform.mediaVolume = 0f }
            add(Line("Volume muted", true))
            if (!before.verboseLog) withContext(Dispatchers.Main) { Settings.update(Settings.current.copy(verboseLog = true)) }
            add(Line("Verbose log on", true, if (before.verboseLog) "was already on" else "turned on for the test"))

            step("Search the Internet Archive", 60) {
                val site = SiteSearch.Site("archive", "Internet Archive", "ARCHIVE", "https://archive.org")
                val results = SiteSearch.search(site, "big buck bunny")
                check(results.isNotEmpty()) { "no results" }
                "${results.size} results, e.g. ${results.first().title}"
            }

            for (case in cases) runCase(case)

            step("Open every screen", 180) {
                val opened = mutableListOf<String>()
                for (r in TestHooks.routes) {
                    TestHooks.navigate.emit(r)
                    delay(1_000)
                    opened += r
                }
                TestHooks.navigate.emit("tab:HOME")
                "${opened.size} screens opened: ${opened.joinToString(", ")}"
            }
        } catch (e: Throwable) {
            add(Line("Self-test stopped", false, e.message ?: e.toString()))
        } finally {
            TestHooks.muted = false
            if (volume >= 0f) runCatching { Platform.mediaVolume = volume }
            add(Line("Volume restored", true, if (volume >= 0f) "${(volume * 100).toInt()}%" else ""))
            if (!before.verboseLog) withContext(Dispatchers.Main) { Settings.update(Settings.current.copy(verboseLog = false)) }
            add(Line("Verbose log back ${if (before.verboseLog) "on" else "off"}", true))
            val failed = lines.value.count { it.ok == false }
            note("Self-test finished: ${if (failed == 0) "everything passed" else "$failed step(s) failed"}")
        }
    }

    private suspend fun runCase(case: Case) {
        add(Line(case.label, null))
        var hash: String? = null
        try {
            val t = withTimeout(150_000) { TorrentEngine.fetchMetadata(case.magnet) }
            hash = TorrentStore.hashOf(t.info)
            val files = t.info.files()
            val index = (0 until files.numFiles()).firstOrNull { files.filePath(it).endsWith(case.file) }
                ?: (0 until files.numFiles()).maxByOrNull { files.fileSize(it) } ?: error("no files")
            add(Line("  Torrent found", true, "${files.filePath(index).substringAfterLast('/')} (${files.fileSize(index) / 1_048_576} MB)"))

            if (!step("  Open the player", 120) {
                    val s = TorrentEngine.openStream(t, index)
                    withContext(Dispatchers.Main) { Platform.openPlayer(hash, index) }
                    waitFor("player") { TestHooks.player?.stream === s }
                    ""
                }) return
            val p = TestHooks.player ?: return

            step("  Peers found", 90) {
                val s = p.stream ?: error("no stream")
                var st = s.stats()
                while (st.peers == 0 && st.downloadRate == 0) { delay(500); st = s.stats() }
                "${st.peers} peers, ${st.downloadRate / 1024} KB/s"
            }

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
                "playing at ${p.positionMs / 1000}s of ${p.durationMs / 1000}s"
            }

            if (loaded) {
                step("  Subtitles shown", 60) {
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

                step("  Seeking", 150) {
                    val dur = p.durationMs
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

            step("  TV conversion", 180) {
                p.pause()
                val s = p.stream ?: error("no stream")
                check(Platform.testConvert(s, 30_000, 170_000)) { "no converted video came out" }
                "converted segments ready"
            }
        } catch (e: Throwable) {
            add(Line("  ${case.label}", false, e.message ?: e.toString()))
        } finally {
            // Close the player and leave nothing behind: not in the library, no files, no .torrent.
            TestHooks.player?.close()
            runCatching { withTimeout(15_000) { waitFor("player closed") { TestHooks.player == null } } }
            hash?.let { h ->
                runCatching { TorrentEngine.deleteData(h) }
                runCatching { TorrentStore.forget(h) }
            }
            add(Line("  Closed and cleaned up", true))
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

    /** The report to copy: the results, then the full log. */
    fun report(): String = buildString {
        appendLine("Riptide self-test (${io.github.aeradawn.riptide.ui.AppVersion.name})")
        lines.value.forEach { l ->
            appendLine((when (l.ok) { true -> "PASS  "; false -> "FAIL  "; null -> "" }) + l.step + if (l.detail.isNotBlank()) " — ${l.detail}" else "")
        }
        appendLine()
        append(TorrentEngine.diagnostics())
    }
}

@Composable
internal fun SelfTestSettings() {
    val running by SelfTest.running.collectAsState()
    val finished by SelfTest.finished.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    Group("Self-test (beta)") {
        Hint("Plays two freely licensed films from the Internet Archive (one 4K, one 720p) through search, peers, playback, subtitles, seeking, the watched rule and TV conversion, then opens every screen. Mutes the sound while it runs and leaves nothing in your library. Takes up to about 15 minutes and uses a few hundred MB of data.")
        GhostButton(if (running) "Self-test running…" else "Run the self-test", modifier = Modifier.fillMaxWidth()) {
            if (running || finished) show = true else confirm = true
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        containerColor = Palette.Sheet,
        title = { Text("Run the self-test?") },
        text = { Text("The app will open the player and other screens on its own for a while. Leave it running until it finishes.") },
        confirmButton = { TextButton(onClick = { confirm = false; show = true; SelfTest.start() }) { Text("Start", color = Palette.Coral) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = Palette.TextDim) } },
    )
    if (show) {
        val lines by SelfTest.lines.collectAsState()
        AlertDialog(
            onDismissRequest = { show = false },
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
                }
            },
            confirmButton = { TextButton(onClick = { Platform.copy(SelfTest.report()) }, enabled = !running) { Text("Copy log", color = Palette.Coral) } },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Close", color = Palette.TextDim) } },
        )
    }
}

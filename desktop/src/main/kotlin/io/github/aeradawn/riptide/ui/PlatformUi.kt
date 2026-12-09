package io.github.aeradawn.riptide.ui

import androidx.compose.runtime.setValue

import androidx.compose.runtime.getValue

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AddController
import io.github.aeradawn.riptide.addFile

/*
 * Windows versions of the few UI pieces that differ by platform (the Android app has the same
 * functions in its own PlatformUi.kt), so the screens using them can be shared.
 */

/** A sheet over the current screen: a centred card on a PC. */
@Composable
fun SheetSurface(onDismiss: () -> Unit, content: @Composable () -> Unit) = ModalCard(onDismiss = onDismiss, content = content)

/** Windows logs in through Edge (or Chrome), opened in its own window and profile. */
val LoginBrowserAvailable: Boolean get() = io.github.aeradawn.riptide.search.Cdp.findBrowser() != null

/**
 * Opens [start] in a separate Edge/Chrome window (its own profile, so logins are remembered for
 * next time but kept apart from your usual browser). After logging in (and passing any bot
 * check), "Use this login" reads that site's cookies from it.
 */
@Composable
internal fun LoginBrowser(start: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var cdp by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<io.github.aeradawn.riptide.search.Cdp?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var reading by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(start) {
        cdp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                io.github.aeradawn.riptide.search.Cdp.launch(
                    java.io.File(io.github.aeradawn.riptide.Platform.dataDir, "login-browser"), headless = false, startUrl = start,
                )
            }.onFailure { error = it.message }.getOrNull()
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { cdp?.let { c -> Thread { c.close() }.start() } } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Palette.Sheet,
        title = { androidx.compose.material3.Text("Log in in the browser window") },
        text = {
            androidx.compose.material3.Text(
                error?.let { "Couldn't open the browser: $it" }
                    ?: if (cdp == null) "Opening a browser window…"
                    else "A browser window opened at $start. Log in there (and complete any \"verify you are human\" check), " +
                        "then come back here and press Use this login. That window uses its own profile, so you stay logged in for next time.",
                color = Palette.TextDim,
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = cdp != null && !reading, onClick = {
                val c = cdp ?: return@TextButton
                reading = true
                scope.launch {
                    val cookie = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            runCatching { c.closeExtraTabs() } // pop-ups the site opened
                            val tab = c.firstTab()
                            val here = tab?.let { c.eval(it.second, "location.href") as? String } ?: start
                            val ua = tab?.let { c.eval(it.second, "navigator.userAgent") as? String }.orEmpty()
                            val cookies = c.cookiesFor(here).ifBlank { c.cookiesFor(start) }
                            io.github.aeradawn.riptide.search.Clearance.remember(here, cookies, ua)
                            cookies
                        }.getOrDefault("")
                    }
                    reading = false
                    onDone(cookie)
                }
            }) { androidx.compose.material3.Text(if (reading) "Reading…" else "Use this login", color = Palette.Coral) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onCancel) { androidx.compose.material3.Text("Cancel", color = Palette.TextDim) } },
    )
}

/** Windows has no permissions to set up on first run. */
const val PermissionsSetupAvailable = false

@Composable
internal fun PermissionsSetup() = Unit

/** Opens the Windows file picker for .torrent files and adds what's chosen. */
@Composable
fun rememberTorrentPicker(): () -> Unit = { pickTorrentFiles().forEach { AddController.addFile(it) } }


/** Windows file picker for one file; [onPicked] gets its name and bytes, or the error. */
@Composable
fun rememberFilePicker(onPicked: (Result<Pair<String, ByteArray>>) -> Unit): () -> Unit = {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Choose a file", java.awt.FileDialog.LOAD)
    d.isVisible = true
    d.files.firstOrNull()?.let { f -> onPicked(runCatching { f.name to f.readBytes() }) }
}

/** A font file as a Compose font family (S9 preview); null when it doesn't load. */
fun fontFamilyOf(file: java.io.File): androidx.compose.ui.text.font.FontFamily? = runCatching {
    androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Font(file))
}.getOrNull()

/** Windows file picker for .torrent files (several at once). */
fun pickTorrentFiles(): List<java.io.File> {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Choose .torrent files", java.awt.FileDialog.LOAD)
    d.isMultipleMode = true
    d.file = "*.torrent"
    d.setFilenameFilter { _, name -> name.endsWith(".torrent", ignoreCase = true) }
    d.isVisible = true
    return d.files.toList()
}

/** A centred dialog card over a dimmed window (Esc or clicking outside closes it). */
@Composable
fun ModalCard(onDismiss: () -> Unit, width: androidx.compose.ui.unit.Dp = 520.dp, content: @Composable () -> Unit) {
    BackHandler { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Scrim.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .widthIn(max = width)
                .fillMaxWidth()
                .padding(24.dp)
                .clip(RoundedCornerShape(r(28)))
                .background(Palette.Sheet)
                .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(28)))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = 8.dp)
        ) { content() }
    }
}

/**
 * Pointing at a result: the site opens in a separate Edge/Chrome window; you search it, press
 * "Pick a result" here, then click one result's title there. [onPicked] gets what was picked
 * (JSON, see Picked.Spec), or null.
 */
@Composable
internal fun ResultPicker(start: String, testWord: String, onPicked: (String?) -> Unit) {
    var cdp by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<io.github.aeradawn.riptide.search.Cdp?>(null) }
    var tab by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var armed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val script = io.github.aeradawn.riptide.search.Picked.SCRIPT
    androidx.compose.runtime.LaunchedEffect(start) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val c = io.github.aeradawn.riptide.search.Cdp.launch(java.io.File(io.github.aeradawn.riptide.Platform.dataDir, "login-browser"), headless = false, startUrl = start)
                val (_, session) = c.firstTab() ?: error("no browser tab")
                c.call("Runtime.enable", session = session)
                c.call("Page.enable", session = session)
                c.call("Runtime.addBinding", org.json.JSONObject().put("name", "__riptidePick"), session)
                c.call("Page.addScriptToEvaluateOnNewDocument", org.json.JSONObject().put("source", script), session)
                runCatching { c.eval(session, script) }
                cdp = c; tab = session
            }.onFailure { error = it.message }
        }
    }
    // Wait for the click in the browser.
    androidx.compose.runtime.LaunchedEffect(armed) {
        if (!armed) return@LaunchedEffect
        while (true) {
            val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { cdp?.closeExtraTabs() }; cdp?.takeBinding("__riptidePick") }
            if (got != null) { onPicked(got); break }
            kotlinx.coroutines.delay(300)
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { cdp?.let { c -> Thread { c.close() }.start() } } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { onPicked(null) },
        containerColor = Palette.Sheet,
        title = { androidx.compose.material3.Text("Point at a result") },
        text = {
            androidx.compose.material3.Text(
                error?.let { "Couldn't open the browser: $it" } ?: when {
                    cdp == null -> "Opening a browser window…"
                    !armed -> "In the browser window, search the site for “$testWord”. When the results show, press Pick a result here."
                    else -> "Now click one result's title in the browser window."
                },
                color = Palette.TextDim,
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = cdp != null && !armed, onClick = {
                val c = cdp ?: return@TextButton
                armed = true
                Thread {
                    runCatching {
                        val (_, session) = c.firstTab() ?: return@Thread
                        runCatching { c.call("Runtime.addBinding", org.json.JSONObject().put("name", "__riptidePick"), session) }
                        c.eval(session, script + "\nwindow.__riptideArm();")
                    }
                }.start()
            }) { androidx.compose.material3.Text(if (armed) "Waiting for your click…" else "Pick a result", color = Palette.Coral) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { onPicked(null) }) { androidx.compose.material3.Text("Cancel", color = Palette.TextDim) } },
    )
}

/**
 * Just a site's browser check ("Verify you are human"): opens the site in a small browser
 * window, and closes it by itself as soon as the check is passed, keeping the pass (cookies and
 * that browser's identity) for the site's searches.
 */
@Composable
internal fun CheckBrowser(url: String, siteName: String, onPassed: () -> Unit, onCancel: () -> Unit) {
    var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("Opening a browser window…") }
    var cdpRef by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<io.github.aeradawn.riptide.search.Cdp?>(null) }
    androidx.compose.runtime.LaunchedEffect(url) {
        val c = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                io.github.aeradawn.riptide.search.Cdp.launch(java.io.File(io.github.aeradawn.riptide.Platform.dataDir, "login-browser"), headless = false, startUrl = url)
            }.onFailure { status = "Couldn't open a browser: ${it.message}" }.getOrNull()
        } ?: return@LaunchedEffect
        cdpRef = c
        status = "A window opened at $siteName. Complete the check there; it closes by itself when it's done."
        // Watch only from the browser side (tab title, cookies) while the check runs: Cloudflare's
        // check fails at once when a debugger is attached to the page. The page is attached to
        // only to confirm and read the result, then let go.
        var sawCheck = false
        val began = System.currentTimeMillis()
        var lastLook = began // first look inside after the check had time to show
        val startPass = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { passCookie(c, url) }.getOrNull() }
        while (true) {
            kotlinx.coroutines.delay(800)
            val done = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    runCatching { c.closeExtraTabs() } // pop-ups the site opened
                    val (id, here, title) = c.pages().firstOrNull() ?: return@runCatching false
                    if (!here.startsWith("http")) return@runCatching false
                    val now = System.currentTimeMillis()
                    val pass = passCookie(c, here)
                    val checking = io.github.aeradawn.riptide.search.BotCheck.isCheckTitle(title) && (pass == null || pass == startPass)
                    if (checking) sawCheck = true
                    // Look inside only when it seems done, or now and then (a check page with an
                    // ordinary title, or a block page) — never in a tight loop.
                    val seemsDone = !checking && (sawCheck || now - began > 4_000)
                    if (!seemsDone && now - lastLook < 15_000) return@runCatching false
                    if (now - lastLook < 3_000) return@runCatching false
                    lastLook = now
                    val session = c.call("Target.attachToTarget", org.json.JSONObject().put("targetId", id).put("flatten", true)).getString("sessionId")
                    try {
                        val html = (c.eval(session, "document.documentElement ? document.documentElement.outerHTML : ''") as? String).orEmpty()
                        if (io.github.aeradawn.riptide.search.BotCheck.isBlock(html)) {
                            status = "$siteName blocks this connection (“you have been blocked”). There's no check to pass: try another of its addresses, or another network."
                            return@runCatching false
                        }
                        if (html.isEmpty() || io.github.aeradawn.riptide.search.BotCheck.isCheck(html)) { sawCheck = true; return@runCatching false }
                        val ua = (c.eval(session, "navigator.userAgent") as? String).orEmpty()
                        io.github.aeradawn.riptide.search.Clearance.remember(here, c.cookiesFor(here), ua, everything = true)
                        io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "$siteName: ${if (sawCheck) "browser check passed" else "no browser check shown"}; kept for its searches")
                        true
                    } finally { c.detach(session) }
                }.getOrDefault(false)
            }
            if (done) { Thread { c.close() }.start(); cdpRef = null; onPassed(); return@LaunchedEffect }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { cdpRef?.let { c -> Thread { c.close() }.start() } } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Palette.Sheet,
        title = { androidx.compose.material3.Text("$siteName check") },
        text = { androidx.compose.material3.Text(status, color = Palette.TextDim) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onCancel) { androidx.compose.material3.Text("Cancel", color = Palette.TextDim) } },
    )
}

/** Cloudflare's pass cookie for [url]'s site, if the browser holds one (read browser-side). */
private fun passCookie(c: io.github.aeradawn.riptide.search.Cdp, url: String): String? =
    c.cookiesFor(url).split(';').map { it.trim() }.firstOrNull { it.startsWith("cf_clearance=") }

/** The brand font (Syncopate Bold): the app's name and the R in its mark. Falls back to the default font. */
val BrandFont: androidx.compose.ui.text.font.FontFamily by lazy {
    runCatching {
        val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("fonts/Syncopate-Bold.ttf")!!.use { it.readBytes() }
        androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Font("Syncopate-Bold", bytes, androidx.compose.ui.text.font.FontWeight.Bold))
    }.getOrDefault(androidx.compose.ui.text.font.FontFamily.Default)
}

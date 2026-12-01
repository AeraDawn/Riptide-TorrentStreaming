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

package io.github.aeradawn.riptide.ui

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

/** Android can show a log-in page in the app and read its cookies; Windows can't. */
const val LoginBrowserAvailable = false

/** Not available on Windows (see [LoginBrowserAvailable]). */
@Composable
internal fun LoginBrowser(start: String, onDone: (String) -> Unit, onCancel: () -> Unit) = Unit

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

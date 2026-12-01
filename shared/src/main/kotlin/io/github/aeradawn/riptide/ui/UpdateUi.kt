package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.UpdateCheck
import io.github.aeradawn.riptide.UpdateCheck.State
import io.github.aeradawn.riptide.Updater

private fun availableLabel(ready: Boolean, inPlace: Boolean) = when {
    ready && inPlace -> "Restart now"
    ready -> if (Platform.isDesktop) "Install & restart" else "Install"
    else -> if (Platform.isDesktop) "Download" else "Download & install"
}

private fun mb(bytes: Long) = if (bytes > 0) " (${bytes / (1024 * 1024)} MB)" else ""

/** Asks to install a downloaded update (or to fetch one that couldn't be downloaded here). */
@Composable
fun UpdatePrompt() {
    val state by UpdateCheck.state.collectAsState()
    var dismissed by remember { mutableIntStateOf(Updater.dismissedBuild()) }
    val release = when (val st = state) { is State.Ready -> st.release; is State.Available -> st.release; else -> return }
    if (release.build <= dismissed) return
    val later = { Updater.dismiss(release.build); dismissed = release.build }
    AlertDialog(
        onDismissRequest = later,
        containerColor = Palette.Dusk,
        title = { Text("Update available") },
        text = {
            Text(
                when {
                    state !is State.Ready && Platform.isDesktop -> "${release.name} is out."
                    state !is State.Ready -> "${release.name} is out${mb(release.size)}. You're on mobile data, so it hasn't been downloaded yet."
                    Platform.isDesktop && (state as State.Ready).file.isFile -> "${release.name} is downloaded. Install it now? Riptide will close while the installer runs; your library and settings stay."
                    Platform.isDesktop -> "${release.name} is ready. Restart Riptide to finish updating (a few seconds), or it's applied next time you close Riptide."
                    else -> "${release.name} is downloaded and ready. Install it now? Your library and settings stay as they are."
                },
                color = Palette.TextDim,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                when (val st = state) {
                    is State.Ready -> Updater.install(st.file)
                    else -> Updater.takeAvailable(release)
                }
                later()
            }) { Text(availableLabel(state is State.Ready, (state as? State.Ready)?.file?.isDirectory == true), color = Palette.Coral) }
        },
        dismissButton = { TextButton(onClick = later) { Text("Later", color = Palette.TextDim) } },
    )
}

/** Settings → Advanced → Updates. */
@Composable
fun UpdateSettings(autoUpdate: Boolean, onAutoUpdate: (Boolean) -> Unit) {
    val state by UpdateCheck.state.collectAsState()
    Toggle("Check for updates automatically", "Looks for a new release every few hours and downloads it in the background${if (Platform.isDesktop) "" else " (on Wi-Fi)"}, then asks before installing.", autoUpdate, onChange = onAutoUpdate)
    Hint(
        "You have Riptide ${AppVersion.name.ifBlank { "(development build)" }}. " + when (val st = state) {
            State.Idle -> ""
            State.Checking -> "Checking…"
            State.UpToDate -> "That's the latest."
            is State.Available -> "${st.release.name} is available${mb(st.release.size)}."
            is State.Downloading -> "Downloading ${st.release.name}… ${(st.progress * 100).toInt()}%"
            is State.Ready -> if (st.file.isDirectory) "${st.release.name} is ready: it's applied when you restart or close Riptide." else "${st.release.name} is downloaded and ready to install."
            is State.Failed -> "Couldn't check: ${st.message}."
        }
    )
    (state as? State.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth(), color = Palette.Coral, trackColor = Palette.Haze) }
    when (val st = state) {
        is State.Ready -> GradientButton(if (st.file.isDirectory) "Restart to update" else "Install ${st.release.name}", modifier = Modifier.fillMaxWidth()) { Updater.install(st.file) }
        is State.Available -> GradientButton(availableLabel(false, false), modifier = Modifier.fillMaxWidth()) { Updater.takeAvailable(st.release) }
        else -> GhostButton("Check for updates now", modifier = Modifier.fillMaxWidth()) { if (st !is State.Checking && st !is State.Downloading) Updater.check(manual = true) }
    }
}

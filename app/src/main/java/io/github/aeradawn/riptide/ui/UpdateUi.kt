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
import androidx.compose.ui.platform.LocalContext
import io.github.aeradawn.riptide.UpdateCheck
import io.github.aeradawn.riptide.UpdateCheck.State
import io.github.aeradawn.riptide.Updater

private fun mb(bytes: Long) = if (bytes > 0) " (${bytes / (1024 * 1024)} MB)" else ""

/** Asks to install a downloaded update (or to download one found on mobile data). */
@Composable
fun UpdatePrompt() {
    val ctx = LocalContext.current
    val state by UpdateCheck.state.collectAsState()
    var dismissed by remember { mutableIntStateOf(Updater.dismissedBuild(ctx)) }
    val release = when (val st = state) { is State.Ready -> st.release; is State.Available -> st.release; else -> return }
    if (release.build <= dismissed) return
    val later = { Updater.dismiss(ctx, release.build); dismissed = release.build }
    AlertDialog(
        onDismissRequest = later,
        containerColor = Palette.Dusk,
        title = { Text("Update available") },
        text = {
            Text(
                if (state is State.Ready) "${release.name} is downloaded and ready. Install it now? Your library and settings stay as they are."
                else "${release.name} is out${mb(release.size)}. You're on mobile data, so it hasn't been downloaded yet.",
                color = Palette.TextDim,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                when (val st = state) {
                    is State.Ready -> Updater.install(ctx, st.file)
                    else -> Updater.check(ctx, manual = false, forceDownload = true)
                }
                later()
            }) { Text(if (state is State.Ready) "Install" else "Download", color = Palette.Coral) }
        },
        dismissButton = { TextButton(onClick = later) { Text("Later", color = Palette.TextDim) } },
    )
}

/** Settings → Advanced → Updates. */
@Composable
fun UpdateSettings(autoUpdate: Boolean, onAutoUpdate: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val state by UpdateCheck.state.collectAsState()
    Toggle("Check for updates automatically", "Looks for a new release every few hours and downloads it in the background (on Wi-Fi), then asks before installing.", autoUpdate, onChange = onAutoUpdate)
    Hint(
        "You have Riptide ${AppVersion.name.ifBlank { "(unknown version)" }}. " + when (val st = state) {
            State.Idle -> ""
            State.Checking -> "Checking…"
            State.UpToDate -> "That's the latest."
            is State.Available -> "${st.release.name} is available${mb(st.release.size)}."
            is State.Downloading -> "Downloading ${st.release.name}… ${(st.progress * 100).toInt()}%"
            is State.Ready -> "${st.release.name} is downloaded and ready to install."
            is State.Failed -> "Couldn't check: ${st.message}."
        }
    )
    (state as? State.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth(), color = Palette.Coral, trackColor = Palette.Haze) }
    when (val st = state) {
        is State.Ready -> GradientButton("Install ${st.release.name}", modifier = Modifier.fillMaxWidth()) { Updater.install(ctx, st.file) }
        is State.Available -> GradientButton("Download & install", modifier = Modifier.fillMaxWidth()) { Updater.check(ctx, manual = true, forceDownload = true) }
        else -> GhostButton("Check for updates now", modifier = Modifier.fillMaxWidth()) { if (st !is State.Checking && st !is State.Downloading) Updater.check(ctx, manual = true) }
    }
}

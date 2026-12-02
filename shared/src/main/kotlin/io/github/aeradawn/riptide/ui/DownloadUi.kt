package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.DownloadPins
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.VideoEntity
import io.github.aeradawn.riptide.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Download state of a group of videos: none kept, downloading (with progress), or all downloaded. */
private data class DlState(val pinned: Int, val total: Int, val progress: Float) {
    val none get() = pinned == 0
    val done get() = pinned == total && progress >= 0.999f
}

private fun progressOf(v: VideoEntity): Float =
    TorrentEngine.fileProgress(v.infoHash, v.fileIndex)
        ?: File(TorrentEngine.torrentDir(v.infoHash), v.path).let { f -> if (f.isFile && v.size > 0 && f.length() >= v.size) 1f else 0f }

@Composable
private fun rememberDlState(videos: List<VideoEntity>): DlState {
    val version by DownloadPins.version.collectAsState()
    var state by remember(videos) { mutableStateOf(DlState(0, videos.size, 0f)) }
    LaunchedEffect(videos, version) {
        while (true) {
            state = withContext(Dispatchers.IO) {
                val pinned = videos.filter { DownloadPins.isPinned(it.infoHash, it.fileIndex) }
                val bytes = pinned.sumOf { it.size }.coerceAtLeast(1)
                val have = pinned.sumOf { (progressOf(it) * it.size).toLong() }
                DlState(pinned.size, videos.size, if (pinned.isEmpty()) 0f else have.toFloat() / bytes)
            }
            // Refresh while something is still downloading.
            if (state.none || state.done) break
            delay(2000)
        }
    }
    return state
}

/** Icon button for one episode/film: download it, see progress, or remove it from downloads. */
@Composable
fun DownloadIcon(videos: List<VideoEntity>, modifier: Modifier = Modifier) {
    val st = rememberDlState(videos)
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    Box(modifier.size(34.dp).bouncyClickable {
        if (st.none) scope.launch { DownloadPins.download(videos) } else confirm = true
    }, contentAlignment = Alignment.Center) {
        when {
            st.none -> Icon(Icons.Rounded.Download, "Download", tint = Palette.Text.copy(alpha = 0.55f), modifier = Modifier.size(24.dp))
            st.done -> Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = Palette.Mint, modifier = Modifier.size(24.dp))
            else -> {
                CircularProgressIndicator(progress = { st.progress.coerceAtLeast(0.03f) }, modifier = Modifier.size(24.dp), color = Palette.Sky, strokeWidth = 2.5.dp, trackColor = Palette.glass(0.12f))
                Icon(Icons.Rounded.Download, "Downloading", tint = Palette.Sky, modifier = Modifier.size(13.dp))
            }
        }
    }
    if (confirm) RemoveDialog(videos) { confirm = false }
}

/** Wide button for a season or a whole show. */
@Composable
fun DownloadGroupButton(videos: List<VideoEntity>, what: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    if (videos.isEmpty()) return
    val st = rememberDlState(videos)
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val size = formatBytes(videos.sumOf { it.size })
    val label = when {
        st.none -> "Download $what ($size)"
        st.done -> "$what downloaded".replaceFirstChar { it.uppercase() }
        st.pinned < st.total -> "Download the rest of the $what"
        else -> "Downloading $what · ${(st.progress * 100).toInt()}%"
    }
    GhostButton(label, icon = if (st.done) Icons.Rounded.DownloadDone else Icons.Rounded.Download, modifier = modifier) {
        if (st.none || st.pinned < st.total) scope.launch { DownloadPins.download(videos) } else confirm = true
    }
    if (confirm) RemoveDialog(videos) { confirm = false }
}

@Composable
private fun RemoveDialog(videos: List<VideoEntity>, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        containerColor = Palette.Sheet,
        title = { Text("Remove from downloads?") },
        text = {
            Text(
                "It stays on this device for now, but can be cleared to stay under the storage limit, like anything you've streamed.",
                color = Palette.TextDim,
            )
        },
        confirmButton = {
            // (Not the dialog's own scope: it closes straight away.)
            TextButton(onClick = { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { DownloadPins.cancel(videos) }; onDone() }) {
                Text("Remove", color = Palette.Coral)
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

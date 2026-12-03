package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.formatBytes
import kotlinx.coroutines.launch

/**
 * The torrents a show or film's videos come from, each with a button to take it out of the
 * library (asks first). The show itself stays; episodes only that torrent had show as missing.
 */
@Composable
fun SourceTorrentsDialog(mediaId: Long, title: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Library.SourceTorrent>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf<Library.SourceTorrent?>(null) }
    LaunchedEffect(mediaId, reload) { list = Library.torrentsOf(mediaId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Dusk,
        title = { Text("Torrents for $title") },
        text = {
            val l = list
            when {
                l == null -> CircularProgressIndicator(color = Palette.Coral)
                l.isEmpty() -> Text("No torrents: everything in this title's page is waiting for one.", color = Palette.TextDim)
                else -> Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    l.forEach { t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(t.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${t.videos} video${if (t.videos == 1) "" else "s"} · ${formatBytes(t.bytes)}",
                                    style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                Icons.Rounded.Delete, "Remove this torrent",
                                tint = Palette.Coral,
                                modifier = Modifier.size(26.dp).bouncyClickable { asking = t },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done", color = Palette.TextDim) } },
    )

    asking?.let { t ->
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = Palette.Dusk,
            title = { Text("Remove this torrent?") },
            text = {
                Text(
                    "“${t.name}” is taken out of $title, with what it downloaded to this ${Platform.deviceName} " +
                        "(unless something else in your library uses it). $title stays in your library.",
                    color = Palette.TextDim,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    scope.launch { Library.removeTorrentFrom(mediaId, t.hash); reload++ }
                }) { Text("Remove", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel", color = Palette.TextDim) } },
        )
    }
}

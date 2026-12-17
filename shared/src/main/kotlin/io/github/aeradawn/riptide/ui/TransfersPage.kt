package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.LifetimeStats
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.Transfers
import io.github.aeradawn.riptide.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Transfers: every torrent downloading or seeding, live. */
@Composable
fun TransfersPage() {
    var list by remember { mutableStateOf<List<Transfers.Transfer>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(refresh) {
        while (true) {
            list = withContext(Dispatchers.IO) { runCatching { Transfers.list() }.getOrDefault(emptyList()) }
            loaded = true
            delay(1000)
        }
    }
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf<Transfers.Transfer?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel {
            SectionCaption("Right now")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Figure("Download", "${formatBytes(list.sumOf { it.downRate.toLong() })}/s", Palette.Sky)
                Figure("Upload", "${formatBytes(list.sumOf { it.upRate.toLong() })}/s", Palette.Mint)
                Figure("Active", "${list.count { !it.paused }} of ${list.size}", Palette.Text)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Figure("Lifetime down", formatBytes(LifetimeStats.downloaded), Palette.TextDim)
                Figure("Lifetime up", formatBytes(LifetimeStats.uploaded), Palette.TextDim)
                Figure("Ratio", if (LifetimeStats.downloaded > 0) "%.2f".format(java.util.Locale.US, LifetimeStats.ratio) else "–", Palette.Coral)
            }
        }
        if (loaded && list.isEmpty()) {
            Hint("Nothing is downloading or seeding. Torrents appear here while you stream, download for later, or share them.")
        }
        list.filter { !it.fromCache }.forEach { t -> TransferCard(t, onPause = { Transfers.pause(t.hash) }, onResume = { Transfers.resume(t.hash) }, onDelete = { confirmDelete = t }) }
        // Settings → Storage → "Seed everything cached": what's being shared, file by file.
        val cached = list.filter { it.fromCache }
        if (cached.isNotEmpty()) Panel {
            SectionCaption("Sharing from cache")
            Hint("Pieces left over from streaming, shared with no more downloading. ${cached.sumOf { it.files.size }} file${if (cached.sumOf { it.files.size } == 1) "" else "s"} in ${cached.size} torrent${if (cached.size == 1) "" else "s"}; ${formatBytes(cached.sumOf { it.upRate.toLong() })}/s up.")
            cached.forEach { t ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("↑ ${formatBytes(t.upRate.toLong())}/s · ${t.peers} peer${if (t.peers == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = Palette.Mint)
                        Spacer(Modifier.width(6.dp))
                        CircleIconButton(if (t.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (t.paused) "Resume" else "Pause") { if (t.paused) Transfers.resume(t.hash) else Transfers.pause(t.hash) }
                        Spacer(Modifier.width(6.dp))
                        CircleIconButton(Icons.Rounded.Delete, "Delete cached pieces") { confirmDelete = t }
                    }
                    t.files.take(12).forEach { (name, have, size) ->
                        Text(
                            "$name — ${formatBytes(have)} of ${formatBytes(size)}" + if (size > 0) " (${(have * 100 / size).toInt()}%)" else "",
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (t.files.size > 12) Text("and ${t.files.size - 12} more", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
                    Text("Uploaded ${formatBytes(t.uploaded)} · ${t.sourceLabel}", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                }
            }
        }
    }

    confirmDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Palette.Sheet,
            title = { Text("Delete download?") },
            text = { Text("Stops “${t.name}” and deletes its ${formatBytes(t.downloaded)} from this device. It stays in your library, and plays again by streaming.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch(Dispatchers.IO) { TorrentEngine.deleteData(t.hash) }
                    refresh++
                }) { Text("Delete", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TransferCard(t: Transfers.Transfer, onPause: () -> Unit, onResume: () -> Unit, onDelete: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (t.pinned) {
                        Icon(Icons.Rounded.PushPin, "Kept download", tint = Palette.Amber, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    listOfNotNull(
                        t.state,
                        "${t.peers} peer${if (t.peers == 1) "" else "s"}" + if (t.seeds > 0) " (${t.seeds} seeding)" else "",
                        t.etaSeconds?.let { "${eta(it)} left" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = stateColor(t),
                )
                Text(t.sourceLabel, style = MaterialTheme.typography.labelSmall, color = if (t.isPrivate) Palette.Amber else Palette.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CircleIconButton(if (t.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (t.paused) "Resume" else "Pause") { if (t.paused) onResume() else onPause() }
            Spacer(Modifier.width(8.dp))
            CircleIconButton(Icons.Rounded.Delete, "Delete download") { onDelete() }
        }
        // Progress of the files being downloaded.
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Palette.glass(0.08f))) {
            Box(Modifier.fillMaxWidth(t.progress).fillMaxHeight().background(BrandGradientH))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat(Icons.Rounded.ArrowDownward, "${formatBytes(t.downRate.toLong())}/s", Palette.Sky)
            Stat(Icons.Rounded.ArrowUpward, "${formatBytes(t.upRate.toLong())}/s", Palette.Mint)
            Text("${formatBytes(t.downloaded)} of ${formatBytes(t.wanted)} (${(t.progress * 100).toInt()}%)", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        }
        Text(
            "Uploaded ${formatBytes(t.uploaded)} · ratio ${"%.2f".format(java.util.Locale.US, t.ratio)}",
            style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
        )
        // Which files it's downloading or sharing.
        if (t.files.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            t.files.take(8).forEach { (name, have, size) ->
                Text(
                    "$name — ${formatBytes(have)} of ${formatBytes(size)}" + if (size > 0) " (${(have * 100 / size).toInt()}%)" else "",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (t.files.size > 8) Text("and ${t.files.size - 8} more", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
        }
    }
}

private fun stateColor(t: Transfers.Transfer): Color = when (t.state) {
    "Downloading", "Streaming" -> Palette.Sky
    "Seeding" -> Palette.Mint
    "Paused" -> Palette.TextFaint
    else -> Palette.TextDim
}

private fun eta(seconds: Long): String = when {
    seconds >= 3600 -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
    seconds >= 60 -> "${seconds / 60}m"
    else -> "${seconds}s"
}

@Composable
private fun Figure(label: String, value: String, color: Color) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium, color = color)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    }
}

@Composable
private fun Stat(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

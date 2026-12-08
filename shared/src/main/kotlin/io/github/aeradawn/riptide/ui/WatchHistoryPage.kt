package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.PlayLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * H2: Settings → Library → Watch history. Shows (most recently watched first) → episodes →
 * each sitting: the date, the clock times, and from where to where in the video.
 */
@Composable
internal fun WatchHistoryPage() {
    val version by PlayLog.version.collectAsState()
    val all = remember(version) { PlayLog.all() }
    var open by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    if (all.isEmpty()) {
        Group("Watch history") { Hint("Nothing yet. Every time you watch something, when and how far is noted here.") }
        return
    }
    // Newest first, so the first sitting of each title decides its order.
    val titles = all.groupBy { it.titleKey }
    Group("Watch history") {
        Hint("${all.size} sitting${if (all.size == 1) "" else "s"} across ${titles.size} title${if (titles.size == 1) "" else "s"}. Tap a title for its episodes.")
        GhostButton("Clear watch history", Icons.Rounded.Delete, Modifier.fillMaxWidth()) { confirmClear = true }
    }
    for ((key, sittings) in titles) {
        val first = sittings.first()
        val expanded = open == key
        Group(first.title) {
            Row(
                Modifier.fillMaxWidth().clickable { open = if (expanded) null else key }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${sittings.size} sitting${if (sittings.size == 1) "" else "s"} · last ${day(first.endedAt)}",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, modifier = Modifier.weight(1f),
                )
                Text(if (expanded) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = Palette.Sky)
            }
            if (expanded) {
                // Episodes in order; a film (no episode) is one group.
                val episodes = sittings.groupBy { (it.season ?: 0) to (it.episode ?: -1) }.toSortedMap(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
                for ((se, list) in episodes) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val e = list.first()
                        val head = if (se.second >= 0) "S${se.first} · E${se.second}" + (e.label.takeIf { it.isNotBlank() && !it.contains('.') }?.let { " — $it" } ?: "") else e.label
                        Text(head, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        for (s in list) {
                            Text(
                                "${day(s.startedAt)}, ${clock(s.startedAt)}–${clock(s.endedAt)} · ${pos(s.fromMs)} → ${pos(s.toMs)} of ${pos(s.durationMs)}",
                                style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        containerColor = Palette.Dusk,
        title = { Text("Clear watch history?") },
        text = { Text("Every sitting noted here is forgotten. Watched marks and where you stopped stay.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; PlayLog.clear() }) { Text("Clear", color = Palette.Coral) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

private fun day(t: Long) = SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(Date(t))
private fun clock(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

/** 1:02:03 or 42:10. */
private fun pos(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

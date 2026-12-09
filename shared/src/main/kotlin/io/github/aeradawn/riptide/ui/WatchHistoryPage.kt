package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.PlayLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * H2: Settings → Library → Watch history. Shows (most recently watched first) → episodes →
 * each sitting: the date, the clock times, and from where to where in the video. Each title
 * looks like its library list row (poster, year, genres). A sitting (✕) or a whole title can be removed.
 */
@Composable
internal fun WatchHistoryPage() {
    val version by PlayLog.version.collectAsState()
    val all = remember(version) { PlayLog.all() }
    var open by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmTitle by remember { mutableStateOf<Pair<String, String>?>(null) }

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
    // Titles still in the library show like their library list row (poster, year, genres).
    val library by io.github.aeradawn.riptide.Library.media.collectAsState()
    val byKey = remember(library) {
        library.orEmpty().associateBy { it.imdbId ?: ("name:" + io.github.aeradawn.riptide.NameParser.normalize(it.detectedTitle.ifBlank { it.title })) }
    }
    for ((key, sittings) in titles) {
        val first = sittings.first()
        val expanded = open == key
        val media = byKey[key]
        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .clip(RoundedCornerShape(r(14))).background(Palette.glass(0.04f)),
        ) {
            Row(
                Modifier.fillMaxWidth().bouncyClickable(pressedScale = 0.98f) { open = if (expanded) null else key }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(66.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(r(10)))) {
                    val poster = media?.posterUrl ?: sittings.firstNotNullOfOrNull { it.posterUrl }
                    if (media != null) PosterImage(media, Modifier.fillMaxSize(), textSize = 10)
                    else {
                        Box(Modifier.fillMaxSize().background(Palette.glass(0.08f)))
                        NetImage(poster, Modifier.fillMaxSize())
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(media?.title ?: first.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    media?.let { m ->
                        Text(
                            listOfNotNull(m.year?.toString(), if (m.anime) "Anime" else if (m.kind == io.github.aeradawn.riptide.Kind.SHOW) "Show" else "Movie", m.genreList.take(2).joinToString(", ").ifEmpty { null })
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 1,
                        )
                    }
                    Text(
                        "${sittings.size} sitting${if (sittings.size == 1) "" else "s"} · last ${day(first.endedAt)}",
                        style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 1,
                    )
                }
                Text(if (expanded) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = Palette.Sky)
            }
            if (expanded) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                // Episodes in order; a film (no episode) is one group.
                val episodes = sittings.groupBy { (it.season ?: 0) to (it.episode ?: -1) }.toSortedMap(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
                for ((se, list) in episodes) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val e = list.first()
                        val head = if (se.second >= 0) "S${se.first} · E${se.second}" + (e.label.takeIf { it.isNotBlank() && !it.contains('.') }?.let { " — $it" } ?: "") else e.label
                        Text(head, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        for (s in list) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${day(s.startedAt)}, ${clock(s.startedAt)}–${clock(s.endedAt)} · ${pos(s.fromMs)} → ${pos(s.toMs)} of ${pos(s.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, modifier = Modifier.weight(1f),
                                )
                                // Remove one sitting (a test run, a wrong episode).
                                Box(
                                    Modifier.size(32.dp).clip(CircleShape).bouncyClickable { PlayLog.remove(s) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Rounded.Close, "Remove this sitting", tint = Palette.TextFaint, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                }
                GhostButton("Remove this title's history", Icons.Rounded.Delete, Modifier.fillMaxWidth().padding(top = 4.dp)) { confirmTitle = key to (media?.title ?: first.title) }
            }
        }
    }

    confirmTitle?.let { (key, name) ->
        AlertDialog(
            onDismissRequest = { confirmTitle = null },
            containerColor = Palette.Dusk,
            title = { Text("Remove $name?") },
            text = { Text("Its sittings are forgotten. Watched marks and where you stopped stay.") },
            confirmButton = { TextButton(onClick = { confirmTitle = null; open = null; PlayLog.removeTitle(key) }) { Text("Remove", color = Palette.Coral) } },
            dismissButton = { TextButton(onClick = { confirmTitle = null }) { Text("Cancel") } },
        )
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

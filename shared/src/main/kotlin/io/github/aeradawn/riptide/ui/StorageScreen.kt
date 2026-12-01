package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.fillMaxHeight
import io.github.aeradawn.riptide.LifetimeStats
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StorageScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val torrents by remember { Library.dao.allTorrents() }.collectAsState(initial = emptyList())
    var usage by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var refresh by remember { mutableIntStateOf(0) }
    var lifetime by remember { mutableStateOf(Triple(LifetimeStats.downloaded, LifetimeStats.uploaded, LifetimeStats.ratio)) }
    var confirm by remember { mutableStateOf<Pair<String, String>?>(null) } // hash/"ALL" to label
    LaunchedEffect(refresh) {
        while (true) {
            usage = withContext(Dispatchers.IO) { TorrentEngine.diskUsage() }
            lifetime = Triple(LifetimeStats.downloaded, LifetimeStats.uploaded, LifetimeStats.ratio)
            delay(3000)
        }
    }
    val names = torrents.associate { it.infoHash to it.name }
    val total = usage.values.sum()
    val limit = Settings.current.storageLimitBytes
    val fraction by animateFloatAsState(
        if (limit > 0) (total.toFloat() / limit).coerceIn(0f, 1f) else 0f,
        spring(dampingRatio = 0.7f, stiffness = 192f),
        label = "usage",
    )

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.fillMaxWidth().height(260.dp), intensity = 0.6f)
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackButton(onClick = onBack)
                    Spacer(Modifier.width(12.dp))
                    Text("Downloads", style = MaterialTheme.typography.headlineMedium)
                }
            }
            item {
                Panel {
                    Text(formatBytes(total), style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (limit > 0) "used of your ${formatBytes(limit)} limit" else "used · no limit set (Settings → Storage)",
                        color = Palette.TextDim,
                    )
                    if (limit > 0) {
                        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Palette.Haze)) {
                            Box(Modifier.fillMaxWidth(fraction).height(12.dp).clip(CircleShape).background(BrandGradientH))
                        }
                    }
                    if (usage.isNotEmpty()) {
                        GhostButton("Delete all downloads", Icons.Rounded.Delete, Modifier.fillMaxWidth()) { confirm = "ALL" to "all downloads" }
                    }
                }
            }
            if (usage.isEmpty()) {
                item {
                // All-time totals, kept across restarts.
                Panel {
                    SectionCaption("Lifetime")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LifetimeFigure("Downloaded", formatBytes(lifetime.first), Palette.Sky)
                        LifetimeFigure("Uploaded", formatBytes(lifetime.second), Palette.Mint)
                        LifetimeFigure("Ratio", if (lifetime.first > 0) "%.2f".format(java.util.Locale.US, lifetime.third) else "–", Palette.Coral)
                    }
                    if (lifetime.first > 0) {
                        // Uploaded vs downloaded, at a glance.
                        val share = (lifetime.second.toFloat() / (lifetime.first + lifetime.second)).coerceIn(0f, 1f)
                        Row(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)) {
                            Box(Modifier.weight((1f - share).coerceAtLeast(0.001f)).fillMaxHeight().background(Palette.Sky))
                            Box(Modifier.weight(share.coerceAtLeast(0.001f)).fillMaxHeight().background(Palette.Mint))
                        }
                    }
                }
            }
            item { Text("Nothing downloaded yet.", color = Palette.TextDim, modifier = Modifier.padding(8.dp)) }
            }
            itemsIndexed(usage.entries.sortedByDescending { it.value }.toList(), key = { _, e -> e.key }) { i, (hash, bytes) ->
                val name = names[hash] ?: "Older download (${hash.take(12)})"
                Row(
                    Modifier
                        .fillMaxWidth()
                        .animateItem()
                        .entrance(i)
                        .clip(RoundedCornerShape(r(16)))
                        .background(Palette.Night)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatBytes(bytes), style = MaterialTheme.typography.labelMedium, color = Palette.Coral)
                    }
                    CircleIconButton(Icons.Rounded.Delete, "Delete download") { confirm = hash to name }
                }
            }
        }
    }

    confirm?.let { (target, label) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = Palette.Dusk,
            title = { Text("Delete $label?") },
            text = { Text("Downloaded video is removed from this ${io.github.aeradawn.riptide.Platform.deviceName}. It stays in your library and downloads again when you play it.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            if (target == "ALL") TorrentEngine.clearDownloads() else TorrentEngine.deleteData(target)
                        }
                        refresh++
                    }
                }) { Text("Delete", color = Palette.Coral) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}


@Composable
private fun LifetimeFigure(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, color = color)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    }
}

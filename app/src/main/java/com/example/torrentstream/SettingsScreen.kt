package com.example.torrentstream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(onClose: () -> Unit) {
    var s by remember { mutableStateOf(Settings.current) }
    // Text fields keep raw strings so partially typed numbers aren't rejected.
    var port by remember { mutableStateOf(s.listenPort.takeIf { it > 0 }?.toString() ?: "") }
    var ul by remember { mutableStateOf(s.uploadLimitKBps.toString()) }
    var dl by remember { mutableStateOf(s.downloadLimitKBps.toString()) }
    var ratio by remember { mutableStateOf(s.seedRatio.toString()) }
    var hours by remember { mutableStateOf(s.seedHours.toString()) }

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Cancel") }
                Button(onClick = {
                    Settings.update(
                        s.copy(
                            listenPort = port.toIntOrNull()?.coerceIn(0, 65535) ?: 0,
                            uploadLimitKBps = ul.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                            downloadLimitKBps = dl.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                            seedRatio = ratio.toFloatOrNull()?.coerceAtLeast(0f) ?: 0f,
                            seedHours = hours.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        )
                    )
                    onClose()
                }) { Text("Save") }
            }

            Section("Private trackers")
            Hint(
                "Torrents with the private flag never use DHT, PEX or local discovery, and the app " +
                    "never adds extra trackers to them. Use .torrent files from your tracker; " +
                    "magnet links usually won't work there."
            )
            Toggle(
                "Private-only mode",
                "Turn DHT and local discovery off for everything; peers come only from trackers.",
                s.privateOnlyMode,
            ) { s = s.copy(privateOnlyMode = it) }
            OutlinedTextField(
                value = s.privateTrackerHosts,
                onValueChange = { s = s.copy(privateTrackerHosts = it) },
                label = { Text("Treat these tracker hosts as private") },
                placeholder = { Text("iptorrents.com, empirehost.me") },
                supportingText = { Text("Comma-separated. Subdomains match too.") },
                modifier = Modifier.fillMaxWidth(),
            )
            Hint(
                "Client identity sent to trackers and peers: ${TorrentEngine.clientIdentity}. " +
                    "Many private trackers only allow approved clients — check your tracker's rules."
            )

            HorizontalDivider()
            Section("Seeding (ratio)")
            Toggle(
                "Keep seeding after watching",
                "Finishes the download and keeps uploading in the background so you don't get hit-and-run warnings.",
                s.keepSeeding,
            ) { s = s.copy(keepSeeding = it) }
            NumberField("Stop at ratio (0 = never)", ratio, KeyboardType.Decimal) { ratio = it }
            NumberField("…or after hours seeding (0 = never)", hours) { hours = it }
            Hint("Seeding stops when either target is reached. Set both to 0 to seed until you tap Stop.")

            HorizontalDivider()
            Section("Network")
            Toggle("DHT", "Find peers without a tracker (public torrents).", s.enableDht, enabled = !s.privateOnlyMode) {
                s = s.copy(enableDht = it)
            }
            Toggle("Local peer discovery", "Find peers on your Wi-Fi network.", s.enableLsd, enabled = !s.privateOnlyMode) {
                s = s.copy(enableLsd = it)
            }
            Toggle("UPnP / NAT-PMP", "Ask your router to open the listen port (helps being connectable).", s.enableUpnp) {
                s = s.copy(enableUpnp = it)
            }
            Text("Encryption", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Encryption.entries.forEach { e ->
                    FilterChip(
                        selected = s.encryption == e,
                        onClick = { s = s.copy(encryption = e) },
                        label = { Text(e.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            NumberField("Listen port (blank = automatic)", port) { port = it }
            NumberField("Upload limit KB/s (0 = unlimited)", ul) { ul = it }
            NumberField("Download limit KB/s (0 = unlimited)", dl) { dl = it }
            Hint("Port changes take effect immediately; restart the app if peers stop connecting.")
        }
    }
}

@Composable
private fun Section(title: String) =
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked && enabled, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun NumberField(label: String, value: String, type: KeyboardType = KeyboardType.Number, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth(),
    )
}

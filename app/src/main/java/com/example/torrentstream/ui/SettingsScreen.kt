package com.example.torrentstream.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette as PaletteIcon
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.torrentstream.Encryption
import com.example.torrentstream.Library
import com.example.torrentstream.Settings
import com.example.torrentstream.TorrentEngine

/** Storage limit steps in GB; 0 = unlimited. */
private val storageSteps = listOf(0, 2, 5, 10, 20, 30, 50, 75, 100, 200, 500)

@Composable
fun SettingsScreen(onBack: () -> Unit, onStorage: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    val original = remember { Settings.current }
    var s by remember { mutableStateOf(original) }
    var port by remember { mutableStateOf(s.listenPort.takeIf { it > 0 }?.toString() ?: "") }
    var ul by remember { mutableStateOf(s.uploadLimitKBps.toString()) }
    var dl by remember { mutableStateOf(s.downloadLimitKBps.toString()) }
    var ratio by remember { mutableStateOf(s.seedRatio.toString()) }
    var hours by remember { mutableStateOf(s.seedHours.toString()) }

    fun draft() = s.copy(
        listenPort = port.toIntOrNull()?.coerceIn(0, 65535) ?: 0,
        uploadLimitKBps = ul.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        downloadLimitKBps = dl.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        seedRatio = ratio.toFloatOrNull()?.coerceAtLeast(0f) ?: 0f,
        seedHours = hours.toIntOrNull()?.coerceAtLeast(0) ?: 0,
    )
    var saved by remember { mutableStateOf(original) }
    val dirty = draft() != saved
    /** Where to go once the user has answered "save changes?". */
    var pendingExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun leave(action: () -> Unit) { if (dirty) pendingExit = action else action() }
    BackHandler { leave(onBack) }

    fun save() {
        val next = draft()
        Settings.update(next)
        saved = next
        if (next.omdbKey.isNotBlank() && next.omdbKey != original.omdbKey) Library.refreshAll()
    }

    fun discard() {
        ThemeState.light = saved.lightTheme // undo the live theme preview
    }

    fun openUrl(url: String) = context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.fillMaxWidth().height(260.dp), intensity = 0.6f)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton { leave(onBack) }
                Spacer(Modifier.width(12.dp))
                Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                GradientButton("Save", enabled = dirty) { save(); onBack() }
            }

            Section("Appearance", Icons.Rounded.PaletteIcon) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Dark", selected = !s.lightTheme, icon = Icons.Rounded.DarkMode) {
                        s = s.copy(lightTheme = false); ThemeState.light = false
                    }
                    Chip("Light", selected = s.lightTheme, icon = Icons.Rounded.LightMode) {
                        s = s.copy(lightTheme = true); ThemeState.light = true
                    }
                }
                Hint("The player always stays dark. This doesn't follow your phone's light/dark setting.")
            }

            Section("Artwork & ratings", Icons.Rounded.Image) {
                Hint("Posters, summaries, episodes, IMDb ratings and trailers work automatically, with nothing to set up.")
                KeyField("OMDb key for Rotten Tomatoes & Metacritic (optional)", s.omdbKey) { s = s.copy(omdbKey = it) }
                LinkText("Get a free OMDb key: just an email address") { openUrl("https://www.omdbapi.com/apikey.aspx") }
                Toggle("Identify new torrents automatically", "Uses the torrent and file names.", s.autoMatch) { s = s.copy(autoMatch = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton("Match unidentified", modifier = Modifier.weight(1f)) { save(); Library.matchAllPending() }
                    GhostButton("Refresh all", modifier = Modifier.weight(1f)) { save(); Library.refreshAll() }
                }
            }

            Section("Playback", Icons.Rounded.PlayCircleFilled) {
                Toggle("Play next episode automatically", "Counts down at the end of an episode.", s.autoPlayNext) { s = s.copy(autoPlayNext = it) }
            }

            Section("Storage", Icons.Rounded.Storage) {
                val idx = storageSteps.indexOf(s.storageLimitGb).takeIf { it >= 0 }
                    ?: storageSteps.indexOfFirst { it >= s.storageLimitGb }.coerceAtLeast(0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Download size limit", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When full, the least recently watched downloads are deleted (they stay in your library).",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.TextDim,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        if (s.storageLimitGb == 0) "No limit" else "${s.storageLimitGb} GB",
                        style = MaterialTheme.typography.titleMedium,
                        color = Palette.Coral,
                    )
                }
                Slider(
                    value = idx.toFloat(),
                    onValueChange = { s = s.copy(storageLimitGb = storageSteps[it.toInt().coerceIn(0, storageSteps.lastIndex)]) },
                    valueRange = 0f..storageSteps.lastIndex.toFloat(),
                    steps = storageSteps.size - 2,
                    colors = SliderDefaults.colors(thumbColor = Palette.Coral, activeTrackColor = Palette.Coral, inactiveTrackColor = Palette.Haze),
                )
                NavRow("Manage downloads", "See what's using space and delete downloads") { leave(onStorage) }
            }

            Section("Private trackers", Icons.Rounded.Security) {
                Hint("Private torrents never use DHT, peer exchange or local discovery, and no extra trackers are added.")
                Toggle("Private-only mode", "Turn DHT and local discovery off for everything.", s.privateOnlyMode) { s = s.copy(privateOnlyMode = it) }
                Field("Treat these tracker hosts as private", s.privateTrackerHosts, "iptorrents.com, empirehost.me") { s = s.copy(privateTrackerHosts = it) }
                Hint("Client identity: ${TorrentEngine.clientIdentity}. Many private trackers only allow approved clients, so check your tracker's rules.")
            }

            Section("Seeding", Icons.Rounded.CloudUpload) {
                Toggle("Keep seeding after watching", "Avoids hit-and-run warnings on private trackers.", s.keepSeeding) { s = s.copy(keepSeeding = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Stop at ratio", ratio, "0 = never", KeyboardType.Decimal, Modifier.weight(1f)) { ratio = it }
                    Field("…or after hours", hours, "0 = never", KeyboardType.Number, Modifier.weight(1f)) { hours = it }
                }
            }

            Section("Network", Icons.Rounded.Public) {
                Toggle("DHT", "Find peers without a tracker (public torrents).", s.enableDht && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableDht = it) }
                Toggle("Local peer discovery", "Find peers on your Wi-Fi network.", s.enableLsd && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableLsd = it) }
                Toggle("UPnP / NAT-PMP", "Ask your router to open the port so peers can reach you.", s.enableUpnp) { s = s.copy(enableUpnp = it) }
                Text("Encryption", style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Encryption.entries.forEach { e ->
                        Chip(e.name.lowercase().replaceFirstChar { it.uppercase() }, s.encryption == e) { s = s.copy(encryption = e) }
                    }
                }
                Field("Listen port", port, "Automatic", KeyboardType.Number) { port = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Upload KB/s", ul, "0 = unlimited", KeyboardType.Number, Modifier.weight(1f)) { ul = it }
                    Field("Download KB/s", dl, "0 = unlimited", KeyboardType.Number, Modifier.weight(1f)) { dl = it }
                }
            }

            Section("Advanced", Icons.Rounded.BugReport) {
                Toggle("Show diagnostics", "Adds a diagnostics button to the library for troubleshooting.", s.showDiagnostics) { s = s.copy(showDiagnostics = it) }
                if (s.showDiagnostics) NavRow("Open diagnostics", "Live log of what the torrent engine is doing") { leave(onDiagnostics) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    pendingExit?.let { exit ->
        AlertDialog(
            onDismissRequest = { pendingExit = null },
            containerColor = Palette.Dusk,
            title = { Text("Save your changes?") },
            text = { Text("You changed some settings. Save them before leaving?") },
            confirmButton = {
                TextButton(onClick = { pendingExit = null; save(); exit() }) { Text("Save", color = Palette.Coral) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingExit = null }) { Text("Keep editing", color = Palette.TextDim) }
                    TextButton(onClick = { pendingExit = null; discard(); exit() }) { Text("Discard", color = Palette.Text) }
                }
            },
        )
    }
}

@Composable
private fun Section(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Panel(Modifier.entrance(0)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(BrandGradient),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        content()
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)

@Composable
private fun LinkText(text: String, onClick: () -> Unit) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = Palette.Sky, modifier = Modifier.bouncyClickable(onClick = onClick))

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Palette.Text else Palette.TextFaint)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Palette.Coral,
                uncheckedTrackColor = Palette.Haze,
                uncheckedBorderColor = Palette.Haze,
            ),
        )
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Text.copy(alpha = 0.05f))
            .bouncyClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextDim)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder, color = Palette.TextFaint) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = modifier,
    )
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Icon(
                if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                if (visible) "Hide" else "Show",
                Modifier.bouncyClickable { visible = !visible },
            )
        },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = Modifier.fillMaxWidth(),
    )
}

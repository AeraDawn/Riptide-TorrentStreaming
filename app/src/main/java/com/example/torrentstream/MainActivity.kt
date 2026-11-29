package com.example.torrentstream

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var crashReport by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            crashReport = CrashLog.takeReport(this)
            handleIntent(intent)
        }

        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val notifPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { /* seeding still works without it; the notification is just hidden */ }
                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                LaunchedEffect(Unit) {
                    viewModel.playEvents.collect {
                        startActivity(Intent(this@MainActivity, PlayerActivity::class.java))
                    }
                }
                MainScreen(viewModel)
                crashReport?.let { report ->
                    val clipboard = LocalClipboardManager.current
                    AlertDialog(
                        onDismissRequest = { crashReport = null },
                        title = { Text("The app crashed last time") },
                        text = {
                            Text(
                                report,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(report))
                                crashReport = null
                            }) { Text("Copy") }
                        },
                        dismissButton = { TextButton(onClick = { crashReport = null }) { Text("Close") } },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        when (data.scheme) {
            "magnet" -> viewModel.openMagnet(data.toString())
            "content", "file" -> viewModel.openTorrentFile(data)
        }
    }
}

@Composable
private fun MainScreen(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    if (showDiagnostics) {
        BackHandler { showDiagnostics = false }
        DiagnosticsScreen(onClose = { showDiagnostics = false })
        return
    }
    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(onClose = { showSettings = false })
        return
    }
    var magnet by rememberSaveable { mutableStateOf("") }
    val pickTorrent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openTorrentFile(uri)
    }

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("TorrentStream", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { showDiagnostics = true }) { Text("Diagnostics") }
                TextButton(onClick = { showSettings = true }) { Text("Settings") }
            }

            OutlinedTextField(
                value = magnet,
                onValueChange = { magnet = it },
                label = { Text("Magnet link") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.openMagnet(magnet) }, enabled = magnet.isNotBlank()) {
                    Text("Open magnet")
                }
                OutlinedButton(onClick = {
                    pickTorrent.launch(arrayOf("application/x-bittorrent", "application/octet-stream"))
                }) {
                    Text("Open .torrent file")
                }
            }

            HorizontalDivider()

            when (val s = state) {
                UiState.Idle -> Text(
                    "Paste a magnet link or open a .torrent file. Pick a video and it starts " +
                        "playing as soon as the first pieces arrive.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                is UiState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.size(12.dp))
                    Text(s.message)
                }

                is UiState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)

                is UiState.Files -> {
                    Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (s.isPrivate) {
                        Text(
                            "Private torrent — DHT, PEX and local discovery off; peers only from " +
                                s.trackers.joinToString().ifEmpty { "its trackers" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        items(s.files, key = { it.index }) { f -> FileRow(f, opening = s.opening == f.index) { vm.play(f) } }
                    }
                }
            }

            Spacer(Modifier.weight(if (state is UiState.Files) 0.001f else 1f))
            TextButton(onClick = vm::clearDownloads) { Text("Clear downloads") }
        }
    }
}

@Composable
private fun FileRow(f: FileEntry, opening: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = f.playable && !opening, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                f.path.substringAfterLast('/'),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (f.playable) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            )
            Spacer(Modifier.height(2.dp))
            Text(formatBytes(f.size), style = MaterialTheme.typography.bodySmall)
        }
        if (opening) CircularProgressIndicator(Modifier.size(20.dp))
        else if (f.playable) Text("▶", style = MaterialTheme.typography.titleLarge)
    }
}

fun formatBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$bytes B" else "%.1f %s".format(v, units[i])
}

package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.PublicLogUploader
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.VerboseLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** Live view of what libtorrent is doing, with a Copy button for sharing. */
@Composable
fun DiagnosticsScreen(onClose: () -> Unit) {
    var text by remember { mutableStateOf("Loading…") }
    var shown by remember { mutableStateOf("Loading…") }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var uploadLink by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            text = withContext(Dispatchers.IO) { runCatching { TorrentEngine.diagnostics() }.getOrElse { it.toString() } }
            // A verbose log runs to thousands of lines: show the latest, copy everything.
            shown = text.lines().let { if (it.size > 600) "… (${it.size - 600} earlier lines: use Copy or the log file)\n" + it.takeLast(600).joinToString("\n") else text }
            delay(2000)
        }
    }
    Column(
        Modifier.fillMaxSize().background(Palette.Ink).statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackButton(onClick = onClose)
            Spacer(Modifier.width(12.dp))
            Text("Diagnostics", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            GradientButton("Copy", icon = Icons.Rounded.ContentCopy) { clipboard.setText(AnnotatedString(text)) }
        }
        // Full width, so both edges line up with the Copy button above.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (TorrentEngine.verbose) GhostButton(if (Platform.isDesktop) "Log folder" else "Log files", icon = Icons.Rounded.FolderOpen, modifier = Modifier.weight(1f)) {
                VerboseLog.flush()
                VerboseLog.file?.takeIf { it.exists() }?.let { Platform.shareLog(it) }
            }
            GhostButton(if (uploading) "Uploading…" else "Upload log", icon = Icons.Rounded.CloudUpload, modifier = Modifier.weight(1f)) {
                if (!uploading) scope.launch {
                    uploading = true
                    uploadLink = null
                    exportMessage = null
                    try {
                        val result = withContext(Dispatchers.IO) {
                            VerboseLog.flushAndWait()
                            // D7: each playback and each torrent as its own paste, listed with its summary.
                            val sections = VerboseLog.sections()
                            PublicLogUploader.upload(
                                "diagnostics",
                                { links ->
                                    buildString {
                                        appendLine("Riptide diagnostics — ${AppVersion.name}")
                                        appendLine("Generated: ${java.util.Date()}")
                                        appendLine()
                                        appendLine(links["peers"]?.let { "peers.log: $it" } ?: "peers.log: not available")
                                        appendLine(links["torrent"]?.let { "torrent.log: $it" } ?: "torrent.log: not available")
                                        appendLine()
                                        if (sections.isNotEmpty()) {
                                            appendLine("Playbacks and torrents (this run):")
                                            sections.forEach { (sec, summary) ->
                                                appendLine("${sec.label}: ${links[sec.name] ?: "not available"}")
                                                summary?.let { appendLine("  $it") }
                                            }
                                            appendLine()
                                        }
                                        append(TorrentEngine.diagnostics())
                                        links["app"]?.let { appendLine("app.log: $it") }
                                    }
                                },
                                mapOf(
                                    "app" to VerboseLog.readPart("app"),
                                    "peers" to VerboseLog.readPart("peers"),
                                    "torrent" to VerboseLog.readPart("torrent"),
                                ) + sections.associate { (sec, _) -> sec.name to VerboseLog.readSection(sec.name) },
                            )
                        }
                        uploadLink = result.url
                        // Copied straight away: the link is what gets pasted into a message.
                        result.url?.let { Platform.copy(it) }
                        exportMessage = if (result.url != null) null else
                            "Couldn't upload the log. ${result.errors.joinToString("; ")}"
                    } catch (e: Throwable) {
                        exportMessage = "Couldn't upload the log: ${e.message ?: "unexpected error"}"
                    } finally {
                        uploading = false
                    }
                }
            }
        }
        exportMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
        uploadLink?.let { link ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Copied: $link", style = MaterialTheme.typography.bodySmall, color = Palette.Coral, modifier = Modifier.weight(1f))
                TextButton(onClick = { Platform.copy(link) }) { Text("Copy again", color = Palette.Coral) }
            }
        }
        Text(
            "Uploads hide tracker addresses, passkeys, keys, IP addresses and torrent hashes. Anyone with the link can read it; file names stay in.",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextDim,
        )
        SelectionContainer(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(r(16)))
                .background(Palette.Night)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            Text(shown, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, color = Palette.Text)
        }
    }
}

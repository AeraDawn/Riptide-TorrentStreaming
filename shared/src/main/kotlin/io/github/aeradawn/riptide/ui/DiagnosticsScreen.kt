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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
    var exporting by remember { mutableStateOf(false) }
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (TorrentEngine.verbose) GhostButton(if (Platform.isDesktop) "Log folder" else "Log files") {
                VerboseLog.flush()
                VerboseLog.file?.takeIf { it.exists() }?.let { Platform.shareLog(it) }
            }
            if (!Platform.isDesktop) GhostButton(if (exporting) "Preparing…" else "Share bundle") {
                if (!exporting) scope.launch {
                    exporting = true
                    exportMessage = null
                    val bundle = withContext(Dispatchers.IO) { Platform.createDiagnosticsBundle() }
                    if (bundle != null) Platform.shareDiagnosticsBundle(bundle)
                    else exportMessage = "Couldn't create the diagnostic bundle. Try again."
                    exporting = false
                }
            }
            if (!Platform.isDesktop) GhostButton(if (uploading) "Uploading…" else "Upload log (public link)") {
                if (!uploading) scope.launch {
                    uploading = true
                    uploadLink = null
                    exportMessage = null
                    try {
                        val result = withContext(Dispatchers.IO) {
                            VerboseLog.flushAndWait()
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
                                        append(TorrentEngine.diagnostics())
                                        links["app"]?.let { appendLine("app.log: $it") }
                                    }
                                },
                                mapOf(
                                    "app" to VerboseLog.readPart("app"),
                                    "peers" to VerboseLog.readPart("peers"),
                                    "torrent" to VerboseLog.readPart("torrent"),
                                ),
                            )
                        }
                        uploadLink = result.url
                        exportMessage = if (result.url != null) "Public log link ready." else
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
            Text(link, style = MaterialTheme.typography.bodySmall, color = Palette.Coral)
            GhostButton("Copy public link") { Platform.copy(link) }
        }
        Text(
            "Exports redact tracker URLs, passkeys, API tokens, IP addresses and torrent hashes. Public links can be viewed by anyone who has the URL; media/file names may remain. Review before sharing.",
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

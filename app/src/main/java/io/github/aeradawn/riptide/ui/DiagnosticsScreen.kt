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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aeradawn.riptide.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Live view of what libtorrent is doing, with a Copy button for sharing. */
@Composable
fun DiagnosticsScreen(onClose: () -> Unit) {
    var text by remember { mutableStateOf("Loading…") }
    var shown by remember { mutableStateOf("Loading…") }
    val clipboard = LocalClipboardManager.current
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
            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (TorrentEngine.verbose) GhostButton("Log file") {
                io.github.aeradawn.riptide.VerboseLog.file?.takeIf { it.exists() }?.let { f ->
                    io.github.aeradawn.riptide.VerboseLog.flush()
                    runCatching {
                        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        ctx.startActivity(android.content.Intent.createChooser(send, "Share verbose log"))
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            GradientButton("Copy", icon = Icons.Rounded.ContentCopy) { clipboard.setText(AnnotatedString(text)) }
        }
        Text("Passkeys are removed from this log, so it's safe to paste.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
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

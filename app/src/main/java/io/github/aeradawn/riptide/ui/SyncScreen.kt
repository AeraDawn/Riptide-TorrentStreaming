package io.github.aeradawn.riptide.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aeradawn.riptide.sync.Service
import io.github.aeradawn.riptide.sync.SyncManager
import kotlinx.coroutines.launch

@Composable
fun SyncScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by SyncManager.status.collectAsState()
    val pending by SyncManager.pending.collectAsState()
    val scope = rememberCoroutineScope()

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val ok = runCatching { io.github.aeradawn.riptide.sync.DriveAccess.handleConsent(context, res.data) }.getOrDefault(false)
        if (ok) SyncManager.driveSignedIn() else Toast.makeText(context, "Google Drive access wasn't granted.", Toast.LENGTH_LONG).show()
    }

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Text("Sync", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                if (SyncManager.anySignedIn) CircleIconButton(Icons.Rounded.Sync, "Sync now") { SyncManager.syncAllNow() }
            }
            Hint(
                "Google Drive is the main way to sync: your library's torrents, your settings and what you've watched " +
                    "carry over to every device running Riptide. Simkl and Trakt are optional, for keeping a watch history " +
                    "with other apps too."
            )

            // ---------------- Google Drive ----------------
            ServiceGroup(Service.DRIVE, status[Service.DRIVE]) {
                if (status[Service.DRIVE]?.signedIn != true) {
                    Hint(
                        "Stores a small file in a hidden folder of your Google Drive that only this app can see. " +
                            "Also syncs where you stopped, the torrents in your library and your settings, so everything carries over to your other devices. Only syncs between copies of this app."
                    )
                    val sha1 = remember { signingSha1(context) }
                    SetupSteps(
                        "One-time setup in Google Cloud (free):",
                        listOf(
                            "Create a project at console.cloud.google.com, then enable the Google Drive API for it.",
                            "Set up the OAuth consent screen (External). Add your Google account as a test user.",
                            "Create credentials → OAuth client ID → Android. Package name: ${context.packageName}. SHA-1: the value below.",
                            "Come back and tap Sign in. Nothing needs pasting into this app.",
                        ),
                        linkLabel = "Open Google Cloud console",
                        link = "https://console.cloud.google.com/apis/credentials",
                    )
                    CopyRow("Package name", context.packageName)
                    CopyRow("SHA-1", sha1 ?: "Unavailable")
                    GradientButton("Sign in with Google", Modifier.fillMaxWidth(), icon = Icons.Rounded.CloudSync) {
                        scope.launch {
                            try {
                                val pi = io.github.aeradawn.riptide.sync.DriveAccess.authorize(context)
                                if (pi == null) SyncManager.driveSignedIn()
                                else consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                            } catch (e: Exception) {
                                val msg = (e as? com.google.android.gms.common.api.ApiException)?.let {
                                    if (it.statusCode == 10) "Google says the app isn't set up: check the package name and SHA-1 in your OAuth client."
                                    else "Google sign-in failed (code ${it.statusCode})."
                                } ?: (e.message ?: "Google sign-in failed.")
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } else {
                    var torrents by remember { mutableStateOf(SyncManager.syncTorrents) }
                    Toggle(
                        "Sync library torrents",
                        "Torrents you add or remove here are added or removed on your other devices too (stored privately in your Drive, passkeys included).",
                        torrents,
                    ) { torrents = it; SyncManager.syncTorrents = it }
                    var settingsOn by remember { mutableStateOf(SyncManager.syncSettings) }
                    Toggle(
                        "Sync settings",
                        "Theme, player, subtitle, search and seeding settings follow you; the most recent change wins. Storage, network and text-size options stay per device.",
                        settingsOn,
                    ) { settingsOn = it; SyncManager.syncSettings = it }
                    SignedInActions(Service.DRIVE)
                }
            }
            SectionCaption("Watch history with other apps (optional)", Modifier.padding(top = 10.dp))
            // ---------------- Simkl ----------------
            ServiceGroup(Service.SIMKL, status[Service.SIMKL]) {
                var id by remember { mutableStateOf(SyncManager.clientId(Service.SIMKL)) }
                if (status[Service.SIMKL]?.signedIn != true) {
                    Hint("Free. Also works with Kodi, Plex, Jellyfin and Stremio. You sign in by entering a code at simkl.com/pin.")
                    SetupSteps(
                        "One-time setup: create a free Simkl app to get a client ID.",
                        listOf(
                            "Sign in at simkl.com and open Settings → Developer → New app.",
                            "Give it any name (e.g. Riptide). Choose the new (V2) app type if asked.",
                            "Copy the Client ID and paste it below.",
                        ),
                        linkLabel = "Open Simkl developer settings",
                        link = "https://simkl.com/settings/developer/new/",
                    )
                    KeyField("Simkl client ID", id) { id = it; SyncManager.setClientId(Service.SIMKL, it) }
                    GradientButton("Sign in to Simkl", Modifier.fillMaxWidth(), icon = Icons.Rounded.CloudSync, enabled = id.isNotBlank()) {
                        SyncManager.startSignIn(Service.SIMKL)
                    }
                } else SignedInActions(Service.SIMKL)
            }

            // ---------------- Trakt ----------------
            ServiceGroup(Service.TRAKT, status[Service.TRAKT]) {
                var id by remember { mutableStateOf(SyncManager.clientId(Service.TRAKT)) }
                var secret by remember { mutableStateOf(SyncManager.traktSecret()) }
                if (status[Service.TRAKT]?.signedIn != true) {
                    Hint("The best-known tracker. A free Trakt account can only stay connected to one outside app, so this would use that slot.")
                    SetupSteps(
                        "One-time setup: create a Trakt API app.",
                        listOf(
                            "Sign in at trakt.tv and open Settings → Your API Apps → New Application.",
                            "Name it anything. For Redirect URI enter: urn:ietf:wg:oauth:2.0:oob",
                            "Save, then copy the Client ID and Client Secret below.",
                        ),
                        linkLabel = "Open Trakt API apps",
                        link = "https://trakt.tv/oauth/applications/new",
                        copy = "urn:ietf:wg:oauth:2.0:oob",
                    )
                    KeyField("Trakt client ID", id) { id = it; SyncManager.setClientId(Service.TRAKT, it) }
                    KeyField("Trakt client secret", secret) { secret = it; SyncManager.setTraktSecret(it) }
                    GradientButton("Sign in to Trakt", Modifier.fillMaxWidth(), icon = Icons.Rounded.CloudSync, enabled = id.isNotBlank() && secret.isNotBlank()) {
                        SyncManager.startSignIn(Service.TRAKT)
                    }
                } else SignedInActions(Service.TRAKT)
            }

            // ---------------- Backup file ----------------
            Panel {
                SectionCaption("Backup file")
                Hint("Save your library's torrents, settings and watch history to a file, or restore from one. Restoring adds what's missing; nothing is removed. The file includes your keys and cookies, so keep it private.")
                var backupNote by remember { mutableStateOf<String?>(null) }
                val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                    if (uri != null) scope.launch {
                        backupNote = runCatching {
                            val (bytes, summary) = io.github.aeradawn.riptide.Backup.export()
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                            }
                            io.github.aeradawn.riptide.Backup.describe(summary, exported = true)
                        }.getOrElse { "Couldn't save the backup: ${it.message}" }
                    }
                }
                val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        backupNote = "Restoring…"
                        backupNote = runCatching {
                            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                            }
                            io.github.aeradawn.riptide.Backup.describe(io.github.aeradawn.riptide.Backup.import(bytes), exported = false)
                        }.getOrElse { it.message ?: "Couldn't restore that file." }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GhostButton("Export", modifier = Modifier.weight(1f)) { exportLauncher.launch(io.github.aeradawn.riptide.Backup.fileName()) }
                    GhostButton("Import", modifier = Modifier.weight(1f)) { importLauncher.launch(arrayOf("application/json", "text/*", "application/octet-stream", "*/*")) }
                }
                backupNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    pending?.let { code ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = Palette.Night,
            title = { Text("Sign in to ${code.service.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Go to ${code.displayUrl} on any device and enter this code:", color = Palette.TextDim)
                    Text(
                        code.userCode,
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 3.sp),
                        color = Palette.Text,
                        modifier = Modifier.clip(RoundedCornerShape(r(12))).background(Palette.glass(0.07f))
                            .bouncyClickable { copy(context, code.userCode) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                    Text("This page updates by itself once you approve.", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    copy(context, code.userCode)
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code.url))) }
                }) { Text("Copy code & open", color = Palette.Sky) }
            },
            dismissButton = { TextButton(onClick = { SyncManager.cancelSignIn() }) { Text("Cancel", color = Palette.TextDim) } },
        )
    }
}

@Composable
private fun ServiceGroup(s: Service, st: SyncManager.Status?, content: @Composable () -> Unit) {
    Panel(Modifier.entrance(s.ordinal)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                val signedIn = st?.signedIn == true
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (signedIn) Palette.Mint.copy(alpha = 0.18f) else Palette.glass(0.07f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(if (signedIn) "Connected" else "Off", style = MaterialTheme.typography.labelMedium, color = if (signedIn) Palette.Mint else Palette.TextDim)
                }
            }
            st?.let {
                val line = buildString {
                    if (it.syncing) append("Syncing…")
                    else {
                        it.message?.let { m -> append(m) }
                        if (it.signedIn && it.lastSync > 0 && !it.error) {
                            if (isNotEmpty()) append(" · ")
                            append("last synced ").append(android.text.format.DateUtils.getRelativeTimeSpanString(it.lastSync))
                        }
                    }
                }
                if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = if (it.error) Palette.Amber else Palette.TextDim)
            }
            content()
        }
    }
}

@Composable
private fun SignedInActions(s: Service) {
    var confirm by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GradientButton("Sync now", Modifier.weight(1f), icon = Icons.Rounded.Sync) { SyncManager.syncAllNow() }
        GhostButton("Sign out", Icons.AutoMirrored.Rounded.Logout) { confirm = true }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Palette.Night,
            title = { Text("Sign out of ${s.title}?") },
            text = { Text("Your watched history stays here and on ${s.title}; they just stop syncing.", color = Palette.TextDim) },
            confirmButton = { TextButton(onClick = { SyncManager.signOut(s); confirm = false }) { Text("Sign out", color = Palette.Coral) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = Palette.TextDim) } },
        )
    }
}

@Composable
private fun SetupSteps(title: String, steps: List<String>, linkLabel: String, link: String, copy: String? = null) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(r(14))).background(Palette.glass(0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
        steps.forEachIndexed { i, step ->
            Row {
                Text("${i + 1}.", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, modifier = Modifier.width(18.dp))
                Text(step, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.bouncyClickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }, verticalAlignment = Alignment.CenterVertically) {
                Text(linkLabel, style = MaterialTheme.typography.labelMedium, color = Palette.Sky)
                Spacer(Modifier.width(4.dp))
                androidx.compose.material3.Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = Palette.Sky, modifier = Modifier.size(14.dp))
            }
            copy?.let { LinkText("Copy redirect URI") { copy(context, it) } }
        }
    }
}

@Composable
private fun CopyRow(label: String, value: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(r(12))).background(Palette.glass(0.05f))
            .bouncyClickable(pressedScale = 0.98f) { copy(context, value) }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
            Text(value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = Palette.Text)
        }
        Text("Copy", style = MaterialTheme.typography.labelMedium, color = Palette.Sky)
    }
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Riptide", text))
    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

/** SHA-1 of the certificate this app is signed with (what Google Cloud asks for). */
@Suppress("DEPRECATION")
private fun signingSha1(context: Context): String? = runCatching {
    val pm = context.packageManager
    val sig = if (Build.VERSION.SDK_INT >= 28) {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.firstOrNull()
    } else {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
    } ?: return null
    java.security.MessageDigest.getInstance("SHA-1").digest(sig.toByteArray()).joinToString(":") { "%02X".format(it) }
}.getOrNull()

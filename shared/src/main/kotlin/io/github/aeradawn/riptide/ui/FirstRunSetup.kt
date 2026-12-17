package io.github.aeradawn.riptide.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.sync.Service
import io.github.aeradawn.riptide.sync.SyncManager

/**
 * First-run setup, shown over the app until it's finished or skipped: Google Drive sync, torrent
 * search sites and (on Android) the permissions Riptide uses. Settings → Advanced can run it again.
 */
@Composable
fun FirstRunSetup() {
    val settings by Settings.flow.collectAsState()
    if (settings.setupDone) return

    // The setup edits its own copy of the settings, saved when moving between steps.
    val draft = remember { mutableStateOf(Settings.current) }
    val steps = remember { listOfNotNull(Step.WELCOME, Step.SYNC, Step.SEARCH, Step.PERMISSIONS.takeIf { PermissionsSetupAvailable }, Step.DONE) }
    var index by remember { mutableIntStateOf(0) }
    fun save(done: Boolean = false) = Settings.update(draft.value.copy(setupDone = done))
    fun go(to: Int) { save(); index = to.coerceIn(0, steps.lastIndex) }
    fun finish() = save(done = true)
    val step = steps[index]

    BackHandler(enabled = index > 0) { go(index - 1) }

    Box(Modifier.fillMaxSize().background(Palette.Ink).clickable(enabled = false) {}) {
        Aurora(Modifier.backdropArea(320.dp), intensity = 0.7f)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top: progress dots and "Skip".
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    steps.forEachIndexed { i, _ ->
                        Box(
                            Modifier.size(width = if (i == index) 22.dp else 8.dp, height = 8.dp).clip(CircleShape)
                                .background(if (i <= index) Palette.Coral else Palette.Haze)
                        )
                    }
                }
                if (step != Step.DONE) LinkText("Skip setup") { finish() }
            }

            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn(tween(motionMs(220))) togetherWith fadeOut(tween(motionMs(150))) },
                modifier = Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(),
                label = "setup",
            ) { st ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (st) {
                        Step.WELCOME -> Welcome()
                        Step.SYNC -> SyncStep()
                        Step.SEARCH -> SearchStep(draft)
                        Step.PERMISSIONS -> PermissionsStep()
                        Step.DONE -> DoneStep()
                    }
                }
            }

            // Bottom: back / next.
            Row(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (index > 0 && step != Step.DONE) GhostButton("Back", modifier = Modifier.weight(1f)) { go(index - 1) }
                GradientButton(
                    when (step) { Step.WELCOME -> "Get started"; Step.DONE -> "Start using Riptide"; else -> "Next" },
                    Modifier.weight(1f),
                ) { if (step == Step.DONE) finish() else go(index + 1) }
            }
        }
    }
}

private enum class Step { WELCOME, SYNC, SEARCH, PERMISSIONS, DONE }

@Composable
private fun StepTitle(title: String, text: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, color = Palette.Text)
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.TextDim)
}

@Composable
private fun Welcome() {
    Spacer(Modifier.height(24.dp))
    Wordmark()
    Spacer(Modifier.height(8.dp))
    StepTitle(
        "Welcome",
        "Riptide streams torrents straight into a player: add a magnet link or .torrent, or search your own sites, and press play. " +
            "A couple of quick steps to set things up; everything here can be changed later in Settings.",
    )
}

@Composable
private fun SyncStep() {
    val status by SyncManager.status.collectAsState()
    StepTitle(
        "Sync with Google Drive",
        "Your library's torrents, settings and where you stopped watching follow you to every device running Riptide. Optional.",
    )
    Panel {
        if (status[Service.DRIVE]?.signedIn == true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Mint, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Connected to Google Drive", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
            }
            Hint("If another device already synced, its library and settings arrive in a moment.")
        } else {
            DriveSignIn()
        }
    }
    Hint("Prefer not to? Skip this; Settings → Sync has it, plus Simkl and Trakt for watch history.")
}

@Composable
private fun SearchStep(draft: androidx.compose.runtime.MutableState<io.github.aeradawn.riptide.AppSettings>) {
    StepTitle(
        "Add torrent sites",
        "Search looks through the sites you add, all at once, and shows only video. Add any site with an RSS feed or a search page " +
            "with magnet links, private trackers included. You can skip this and add magnets or .torrent files directly.",
    )
    val d = remember(draft) {
        SettingsDraft(
            state = draft, port = mutableStateOf(""), confirmReset = mutableStateOf(false),
            preview = { draft.value = it }, leave = { it() }, onStorage = {}, onDiagnostics = {},
            sub = mutableStateOf(null),
        )
    }
    SearchSettings(d)
}

@Composable
private fun PermissionsStep() {
    StepTitle(
        "Permissions",
        "Riptide asks only for what it uses. Each is optional and can be changed later in ${if (Platform.isDesktop) "Windows" else "Android"} settings.",
    )
    PermissionsSetup()
}

@Composable
private fun DoneStep() {
    Spacer(Modifier.height(24.dp))
    StepTitle("You're set", "A few things worth knowing:")
    Panel {
        Hint("Add torrents with the + button: paste a magnet link, pick a .torrent file${if (Platform.isDesktop) " or drop one on the window" else ", or open one from another app"}.")
        Hint("Search finds torrents on your sites; Riptide matches what you add to its show or movie, with artwork.")
        Hint("Playback starts after a few seconds of downloading. Videos you finish are marked watched, and the next episode is lined up.")
        Hint("Settings → Appearance has themes in light, dark and black.")
    }
}

/** One permission in the setup list: what it's for, and a button until it's granted. */
@Composable
internal fun PermissionRow(icon: ImageVector, title: String, text: String, granted: Boolean, onGrant: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (granted) Palette.Mint else Palette.Coral, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Text, modifier = Modifier.weight(1f))
            if (granted) Icon(Icons.Rounded.CheckCircle, "Allowed", tint = Palette.Mint, modifier = Modifier.size(20.dp))
        }
        Hint(text)
        if (!granted) GhostButton("Allow", modifier = Modifier.fillMaxWidth(), onClick = onGrant)
    }
}

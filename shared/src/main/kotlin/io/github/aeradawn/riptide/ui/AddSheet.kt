package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.TravelExplore

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AddController
import kotlinx.coroutines.launch
import io.github.aeradawn.riptide.Platform

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(onDismiss: () -> Unit, onFind: () -> Unit = {}, onOpenTitle: (Long) -> Unit = {}) {
    val clipboard = LocalClipboardManager.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<io.github.aeradawn.riptide.Metadata.SearchResult>?>(null) }
    var looking by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<String?>(null) }
    fun lookUp() {
        if (name.isBlank()) return
        looking = true
        scope.launch {
            found = runCatching { io.github.aeradawn.riptide.Metadata.search(name.trim(), null, null) }.getOrDefault(emptyList())
                .sortedByDescending { it.rank }.take(8)
            looking = false
        }
    }
    val state by AddController.state.collectAsState()
    var magnet by remember { mutableStateOf("") }

    val pickTorrents = rememberTorrentPicker()

    SheetSurface(onDismiss = { AddController.reset(); onDismiss() }) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add to library", style = MaterialTheme.typography.headlineSmall)
            if (Platform.isDesktop) Text("Tip: you can also drop .torrent files anywhere on the window.", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
            Text(
                "Private tracker? Use the .torrent file from the site: it carries your passkey.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextDim,
            )

            AnimatedContent(
                targetState = state,
                transitionSpec = { (fadeIn() + slideInVertically { it / 4 }) togetherWith fadeOut() },
                label = "add",
            ) { s ->
                when (s) {
                    is AddController.State.Working -> Column(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(s.message, style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(r(4))),
                            color = Palette.Coral,
                            trackColor = Palette.Haze,
                        )
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (s is AddController.State.Failed) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(r(14)))
                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(10.dp))
                                Text(s.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text("A show or film by name", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "It's added with every season and episode greyed out, and torrents are searched for straight away.",
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                        )
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = { Text("One Piece, Severance…") },
                            singleLine = true,
                            shape = RoundedCornerShape(r(16)),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { lookUp() }),
                            trailingIcon = { Icon(Icons.Rounded.TravelExplore, "Look up", Modifier.bouncyClickable { lookUp() }) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (looking) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Coral, trackColor = Palette.Haze)
                        found?.let { list ->
                            if (list.isEmpty()) Text("Nothing found by that name.", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
                            list.forEach { hit ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(r(12)))
                                        .bouncyClickable(pressedScale = 0.98f) {
                                            if (adding != null) return@bouncyClickable
                                            adding = hit.id
                                            scope.launch {
                                                val id = runCatching { io.github.aeradawn.riptide.Library.addTitle(hit) }.getOrNull()
                                                adding = null
                                                if (id != null) {
                                                    AddByName.findFor = id
                                                    onOpenTitle(id)
                                                }
                                            }
                                        }
                                        .padding(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    NetImage(hit.posterUrl, Modifier.width(40.dp).height(60.dp).clip(RoundedCornerShape(r(6))))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(hit.title, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            listOfNotNull(if (hit.kind == io.github.aeradawn.riptide.Kind.SHOW) "Show" else "Film", hit.year?.toString()).joinToString(" · "),
                                            style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint,
                                        )
                                    }
                                    if (adding == hit.id) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Coral, strokeWidth = 2.dp)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                            Text("  or  ", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                        }
                        GhostButton("Find new torrents", Icons.Rounded.TravelExplore, Modifier.fillMaxWidth()) {
                            AddController.reset()
                            onFind()
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                            Text("  or a .torrent file or magnet link  ", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                        }
                        GradientButton("Choose a .torrent file", Modifier.fillMaxWidth(), icon = Icons.Rounded.Description) {
                            pickTorrents()
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                            Text("  or a magnet link  ", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                        }
                        OutlinedTextField(
                            value = magnet,
                            onValueChange = { magnet = it },
                            placeholder = { Text("magnet:?xt=urn:btih:…") },
                            singleLine = true,
                            shape = RoundedCornerShape(r(16)),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze),
                            trailingIcon = {
                                Icon(
                                    Icons.Rounded.ContentPaste, "Paste",
                                    Modifier.bouncyClickable { clipboard.getText()?.text?.let { magnet = it.trim() } },
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GhostButton("Add magnet link", Icons.Rounded.Link, Modifier.fillMaxWidth()) {
                            AddController.addMagnet(magnet)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}



/** A title added by name: its page starts looking for torrents as soon as it opens. */
object AddByName {
    @Volatile var findFor: Long? = null
}

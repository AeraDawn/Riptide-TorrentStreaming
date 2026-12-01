package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.TravelExplore

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AddController

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(onDismiss: () -> Unit, onFind: () -> Unit = {}) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by AddController.state.collectAsState()
    var magnet by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) AddController.addFile(context, uri)
    }

    ModalBottomSheet(
        onDismissRequest = { AddController.reset(); onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Sheet,
        scrimColor = Palette.Scrim.copy(alpha = 0.6f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(r(2))).background(Palette.Haze))
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add to library", style = MaterialTheme.typography.headlineSmall)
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
                        GradientButton("Choose a .torrent file", Modifier.fillMaxWidth(), icon = Icons.Rounded.Description) {
                            pick.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                            Text("  or  ", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
                            HorizontalDivider(Modifier.weight(1f), color = Palette.Haze)
                        }
                        GhostButton("Find new torrents", Icons.Rounded.TravelExplore, Modifier.fillMaxWidth()) {
                            AddController.reset()
                            onFind()
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

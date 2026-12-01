package io.github.aeradawn.riptide.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AddController
import io.github.aeradawn.riptide.addFile

/*
 * Android versions of the few UI pieces that differ by platform (the Windows app has the same
 * functions in its own PlatformUi.kt), so the screens using them can be shared.
 */

/** A sheet over the current screen: slides up from the bottom on a phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetSurface(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Sheet,
        scrimColor = Palette.Scrim.copy(alpha = 0.6f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(r(2))).background(Palette.Haze))
        },
    ) { content() }
}

/** Opens the system file picker for .torrent files and adds what's chosen. */
@Composable
fun rememberTorrentPicker(): () -> Unit {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) AddController.addFile(context, uri)
    }
    return { pick.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) }
}

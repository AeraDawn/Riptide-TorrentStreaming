package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Multi-select: press and hold an item (right-click on Windows) to start, tap more to add or
 * remove them, then act on all of them from the bar's ⋮ menu. Back or ✕ ends it.
 */
class Selection<K> internal constructor(private val keys: SnapshotStateList<K>) {
    val active: Boolean get() = keys.isNotEmpty()
    val size: Int get() = keys.size
    val items: List<K> get() = keys.toList()
    operator fun contains(key: K) = key in keys
    fun toggle(key: K) { if (key in keys) keys.remove(key) else keys.add(key) }
    fun toggleAll(all: Collection<K>) { if (all.all { it in keys }) keys.removeAll(all.toSet()) else all.forEach { if (it !in keys) keys.add(it) } }
    fun setAll(all: Collection<K>) { keys.clear(); keys.addAll(all) }
    fun clear() = keys.clear()

    /** Click handling for an item: toggles while selecting, otherwise [open]s it. */
    fun click(key: K, open: () -> Unit) { if (active) toggle(key) else open() }
}

@Composable
fun <K> rememberSelection(): Selection<K> {
    val keys = remember { mutableStateListOf<K>() }
    return remember(keys) { Selection(keys) }
}

/** An action in the selection bar's menu. [confirm] asks first (for removing things). */
class SelectionAction(val label: String, val confirm: String? = null, val run: () -> Unit)

/** Replaces a screen's top bar while selecting: count, select all, ⋮ actions, close. */
@Composable
fun SelectionBar(selection: Selection<*>, actions: List<SelectionAction>, modifier: Modifier = Modifier, onSelectAll: (() -> Unit)? = null) {
    if (!selection.active) return
    BackHandler { selection.clear() }
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<SelectionAction?>(null) }
    Row(
        modifier
            .fillMaxWidth()
            .background(Palette.Dusk.copy(alpha = 0.97f))
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(Icons.Rounded.Close, "Stop selecting") { selection.clear() }
        Spacer(Modifier.width(12.dp))
        Text("${selection.size} selected", style = MaterialTheme.typography.titleMedium, color = Palette.Text, modifier = Modifier.weight(1f))
        if (onSelectAll != null) {
            CircleIconButton(Icons.Rounded.SelectAll, "Select all", onClick = onSelectAll)
            Spacer(Modifier.width(8.dp))
        }
        Box {
            CircleIconButton(Icons.Rounded.MoreVert, "Actions") { menu = true }
            DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = Palette.Dusk) {
                actions.forEach { a ->
                    DropdownMenuItem(
                        text = { Text(a.label, color = if (a.confirm != null) Palette.Coral else Palette.Text) },
                        onClick = {
                            menu = false
                            if (a.confirm != null) asking = a else { a.run(); selection.clear() }
                        },
                    )
                }
            }
        }
    }
    asking?.let { a ->
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = Palette.Dusk,
            title = { Text(a.label + "?") },
            text = { Text(a.confirm!!, color = Palette.TextDim) },
            confirmButton = { TextButton(onClick = { asking = null; a.run(); selection.clear() }) { Text(a.label, color = Palette.Coral) } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel", color = Palette.TextDim) } },
        )
    }
}

/** The tick in the corner of a selected item (and an empty ring on the others while selecting). */
@Composable
fun SelectionMark(selecting: Boolean, selected: Boolean, modifier: Modifier = Modifier) {
    if (!selecting) return
    Box(
        modifier
            .size(26.dp)
            .background(if (selected) Palette.Coral else Color.Black.copy(alpha = 0.35f), CircleShape)
            .border(2.dp, Color.White.copy(alpha = if (selected) 0f else 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

/** Outline drawn around a selected item. */
fun Modifier.selectedOutline(selected: Boolean): Modifier =
    if (selected) this.border(3.dp, Palette.Coral, RoundedCornerShape(r(16))) else this

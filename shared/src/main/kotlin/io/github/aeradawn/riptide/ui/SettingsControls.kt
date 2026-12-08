package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.layout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

// Building blocks shared by every settings page: groups, hints, switches, choices, fields.

// ---------------- Building blocks ----------------

@Composable
internal fun Group(title: String, content: @Composable () -> Unit) {
    Panel(Modifier.entrance(0)) {
        SectionCaption(title)
        content()
    }
}

@Composable
internal fun Hint(text: String) = Description(text, Modifier.tuck(6.dp))

/**
 * U8: a setting's description, two lines at most; when it's longer, tapping it shows the rest
 * (and tapping again folds it).
 */
@Composable
internal fun Description(text: String, modifier: Modifier = Modifier) {
    var expanded by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    var long by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextDim,
        maxLines = if (expanded) Int.MAX_VALUE else 2,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) long = it.hasVisualOverflow },
        modifier = modifier.then(
            if (long || expanded) Modifier.bouncyClickable(pressedScale = 0.99f) { expanded = !expanded } else Modifier
        ),
    )
}

@Composable
internal fun Label(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.tuck(4.dp))

/**
 * Items in a group are spaced evenly; a hint or a label belongs to the control next to it, so
 * this pulls it [by] closer to the item above without leaving a gap below.
 */
internal fun Modifier.tuck(by: androidx.compose.ui.unit.Dp) = this.then(
    Modifier.layout { m, c ->
        val p = m.measure(c)
        val dy = by.roundToPx()
        layout(p.width, (p.height - dy).coerceAtLeast(0)) { p.place(0, -dy) }
    }
)

@Composable
internal fun LinkText(text: String, onClick: () -> Unit) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = Palette.Sky, modifier = Modifier.bouncyClickable(onClick = onClick))

@Composable
internal fun Toggle(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // Same height whether or not there's a subtitle; the switch's extra touch padding is dropped
    // (the whole row is tappable instead) so rows line up with the other controls.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).bouncyClickable(pressedScale = 0.99f, enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Palette.Text else Palette.TextFaint)
            // A long description folds to two lines; tapping it expands it instead of switching.
            subtitle?.let { Description(it) }
        }
        Spacer(Modifier.width(12.dp))
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified) {
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Palette.Coral,
                uncheckedThumbColor = Palette.TextFaint,
                uncheckedTrackColor = Palette.Haze,
                uncheckedBorderColor = Palette.Haze,
            ),
        )
        }
    }
}

/** A setting with many options: the chosen one on a row, the rest in a dropdown. */
@Composable
internal fun Dropdown(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(r(14)))
                .background(Palette.glass(0.05f))
                .bouncyClickable(pressedScale = 0.98f) { open = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(options.firstOrNull { it.first == selected }?.second ?: selected, style = MaterialTheme.typography.bodyLarge, color = Palette.Coral)
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.ArrowDropDown, null, tint = Palette.TextDim)
        }
        // U7: the menu opens under the chosen value (right side), not under the setting's name.
        // A zero-size anchor at the row's bottom-right: the menu doesn't fit to its right, so it
        // lines up its right edge with the row's.
        androidx.compose.foundation.layout.Box(Modifier.align(Alignment.BottomEnd)) {
            androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Palette.Dusk) {
                options.forEach { (key, label) ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(label, color = if (key == selected) Palette.Coral else Palette.Text) },
                        onClick = { open = false; onSelect(key) },
                    )
                }
            }
        }
    }
}

/** A row of chips; one is selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Choice(
    options: List<Pair<String, String>>,
    selected: String,
    icons: Map<String, ImageVector> = emptyMap(),
    onSelect: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) -> Chip(label, selected = key == selected, icon = icons[key]) { onSelect(key) } }
    }
}

/** A slider over fixed steps with the current value shown on the right. */
@Composable
internal fun <T> Steps(title: String, values: List<T>, current: T, label: (T) -> String, onChange: (T) -> Unit) {
    val index = values.indexOf(current).takeIf { it >= 0 } ?: 0
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(label(values[index]), style = MaterialTheme.typography.titleSmall, color = Palette.Coral)
        }
        Slider(
            modifier = Modifier.height(32.dp),
            value = index.toFloat(),
            onValueChange = { onChange(values[it.toInt().coerceIn(0, values.lastIndex)]) },
            valueRange = 0f..values.lastIndex.toFloat(),
            steps = (values.size - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = Palette.Coral,
                activeTrackColor = Palette.Coral,
                inactiveTrackColor = Palette.Haze,
                activeTickColor = Color.White.copy(alpha = 0.5f),
                inactiveTickColor = Palette.TextFaint.copy(alpha = 0.5f),
            ),
        )
    }
}

@Composable
internal fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    // Same card as the Settings home rows (gloss, border), without the coloured icon.
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(20)))
            .background(Palette.Night)
            .aeroGloss(0.4f)
            .border(1.dp, Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(20)))
            .bouncyClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.TextFaint)
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    placeholder: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder, color = Palette.TextFaint) },
        singleLine = true,
        shape = RoundedCornerShape(r(14)),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = modifier,
    )
}

@Composable
internal fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(r(14)),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Text(
                if (visible) "Hide" else "Show",
                color = Palette.Sky,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(end = 12.dp).bouncyClickable { visible = !visible },
            )
        },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
        modifier = Modifier.fillMaxWidth(),
    )
}

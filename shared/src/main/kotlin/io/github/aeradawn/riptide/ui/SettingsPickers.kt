package io.github.aeradawn.riptide.ui

import androidx.compose.ui.geometry.Offset

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings

// Pickers used on the settings pages: theme, accent, colour, hue, language, subtitle preview.

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentPicker(selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccentChoices.forEach { (key, c1, c2) ->
            val scale by animateFloatAsState(if (key == selected) 1.12f else 1f, spring(dampingRatio = 0.45f), label = "acc")
            Box(
                Modifier
                    .size(44.dp)
                    .bouncyClickable { onSelect(key) }
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(c1, c2)))
                    .border(if (key == selected) 3.dp else 0.dp, Palette.Text, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (key == selected) Icon(Icons.Rounded.Check, key, tint = Color.White, modifier = Modifier.size((20 * scale).dp))
            }
        }
    }
}

internal val commonLanguages = listOf(
    "" to "Any", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
    "it" to "Italian", "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean",
)

@Composable
internal fun LanguagePicker(value: String, onChange: (String) -> Unit) {
    var other by remember { mutableStateOf(commonLanguages.none { it.first == value }) }
    Choice(commonLanguages + ("OTHER" to "Other…"), if (other) "OTHER" else value) { key ->
        if (key == "OTHER") {
            other = true
        } else {
            other = false
            onChange(key)
        }
    }
    if (other) Field("Language code", value, "e.g. nl, sv, zh") { onChange(it.trim().lowercase().take(8)) }
}

@Composable
private fun previewFont(name: String) = androidx.compose.runtime.remember(name) {
    io.github.aeradawn.riptide.FontStore.file(name)?.let { fontFamilyOf(it) }
}

/**
 * S9: the font for plain subtitles: the system's or one you imported (.ttf/.otf), plus import and
 * remove. Imported fonts are also given to styled (ASS) subtitles that ask for them by name.
 */
@Composable
internal fun SubtitleFontSetting(selected: String, onChange: (String) -> Unit) {
    val store = io.github.aeradawn.riptide.FontStore
    var names by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(store.names()) }
    var note by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val pick = rememberFilePicker { r ->
        r.mapCatching { (name, bytes) -> store.import(name, bytes) }
            .onSuccess { n -> names = store.names(); note = "Imported ${store.label(n)}."; onChange(n) }
            .onFailure { e -> note = if (e is IllegalArgumentException) e.message else "Couldn't import that file." }
    }
    Label("Subtitle font")
    Choice(listOf("" to "Phone's font") + names.map { it to store.label(it) }, selected.takeIf { it in names } ?: "") { onChange(it) }
    NavRow("Import a font…", ".ttf or .otf file") { pick() }
    if (selected in names) NavRow("Remove ${store.label(selected)}", "Subtitles go back to the phone's font") {
        store.remove(selected); names = store.names(); onChange("")
    }
    Hint(note ?: "Plain subtitles use it; styled (ASS) subtitles keep their own fonts but can use these when they name one.")
}

@Composable
internal fun SubtitlePreview(s: AppSettings) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(90.dp)
            .clip(RoundedCornerShape(r(14)))
            .background(Brush.linearGradient(listOf(Color(0xFF2B3A55), Color(0xFF6B4F3A)))),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            "This is how subtitles will look.",
            color = Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleColor).toLong()),
            style = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = previewFont(s.subtitleFont),
                fontSize = MaterialTheme.typography.bodyLarge.fontSize * s.subtitleScale,
                fontWeight = if (s.subtitleBold) androidx.compose.ui.text.font.FontWeight.Bold else null,
                shadow = if (s.subtitleEdge == "NONE") null else androidx.compose.ui.graphics.Shadow(
                    Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleEdgeColor, 0).toLong()),
                    if (s.subtitleEdge == "OUTLINE") Offset.Zero else if (s.subtitleEdge == "DEPRESSED") Offset(-2f, -2f) * s.subtitleEdgeWidth else Offset(3f, 3f) * s.subtitleEdgeWidth,
                    (if (s.subtitleEdge == "OUTLINE") 6f else 3f) * s.subtitleEdgeWidth,
                ),
            ),
            modifier = Modifier
                .padding(10.dp)
                .then(if (s.subtitleBackground) Modifier.background(Color(0xFF000000 or io.github.aeradawn.riptide.SubtitleColors.rgb(s.subtitleBackgroundColor, 0).toLong()).copy(alpha = s.subtitleBackgroundOpacity)) else Modifier)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemePicker(selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Presets.forEach { (key, t) ->
            val on = key == selected
            val a1 = Color(t.accent1 ?: 0xFFFF5C7A)
            val a2 = Color(t.accent2 ?: 0xFF8B5CFF)
            Column(
                Modifier
                    .width(104.dp)
                    .bouncyClickable { onSelect(key) }
                    .clip(RoundedCornerShape(r(14)))
                    .background(Color(t.ink))
                    .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Coral else Color(t.haze), RoundedCornerShape(r(14)))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(r(8))).background(Color(t.night))) {
                    Row(Modifier.align(Alignment.CenterStart).padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(a1))
                        Box(Modifier.size(10.dp).clip(CircleShape).background(a2))
                    }
                }
                Box(Modifier.fillMaxWidth(0.7f).height(5.dp).clip(CircleShape).background(Brush.horizontalGradient(t.brand?.map { Color(it) } ?: listOf(a1, a2))))
                Text(t.name, color = Color(t.text), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/** Pick any colour: common ones as swatches, or any hue, or a typed #RRGGBB. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorPicker(value: String, onChange: (String) -> Unit) {
    val current = io.github.aeradawn.riptide.SubtitleColors.rgb(value)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        io.github.aeradawn.riptide.SubtitleColors.presets.forEach { hex ->
            val rgb = io.github.aeradawn.riptide.SubtitleColors.rgb(hex)
            val on = rgb == current
            Box(
                Modifier
                    .size(34.dp)
                    .bouncyClickable { onChange(hex) }
                    .clip(CircleShape)
                    .background(Color(0xFF000000 or rgb.toLong()))
                    .border(if (on) 3.dp else 1.dp, if (on) Palette.Coral else Palette.Haze, CircleShape),
            )
        }
    }
    var hue by remember { mutableStateOf(run { val hsv = FloatArray(3); hsvOf(current, hsv); hsv[0].toInt() }) }
    HueSlider(hue) { h ->
        hue = h
        val c = Color.hsv(h.toFloat(), 0.75f, 1f)
        onChange(io.github.aeradawn.riptide.SubtitleColors.hex(((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()))
    }
    var text by remember(value) { mutableStateOf(io.github.aeradawn.riptide.SubtitleColors.hex(current)) }
    Field("Colour code", text, "#FFFFFF") { t ->
        text = t
        val clean = t.trim().removePrefix("#")
        if (clean.length == 6 && clean.toIntOrNull(16) != null) onChange("#" + clean.uppercase())
    }
}

internal fun hsvOf(rgb: Int, out: FloatArray) {
    val r = (rgb shr 16 and 255) / 255f; val g = (rgb shr 8 and 255) / 255f; val b = (rgb and 255) / 255f
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    out[0] = when { d == 0f -> 0f; max == r -> 60 * (((g - b) / d) % 6); max == g -> 60 * ((b - r) / d + 2); else -> 60 * ((r - g) / d + 4) }.let { if (it < 0) it + 360 else it }
    out[1] = if (max == 0f) 0f else d / max
    out[2] = max
}

/** A rainbow bar to pick the custom accent's hue. */
@Composable
internal fun HueSlider(hue: Int, onChange: (Int) -> Unit) {
    val colors = remember { (0..12).map { Color.hsv(it * 30f % 360f, 0.7f, 1f) } }
    Box(Modifier.fillMaxWidth().height(34.dp)) {
        Box(Modifier.fillMaxWidth().height(14.dp).align(Alignment.Center).clip(CircleShape).background(Brush.horizontalGradient(colors)))
        androidx.compose.material3.Slider(
            value = hue.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = 0f..359f,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = Color.hsv(hue.toFloat(), 0.7f, 1f),
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

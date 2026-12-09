package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.MediaEntity
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.ShowPrefs
import io.github.aeradawn.riptide.ShowPrefsStore

/**
 * P13: a show's (or film's) own video settings, from its page's menu. "Default" follows Settings
 * (and the anime settings for anime). The player's More menu can keep its current ones here too.
 */
@Composable
internal fun ShowVideoSettingsDialog(m: MediaEntity, onDismiss: () -> Unit) {
    val key = remember(m.id) { ShowPrefs.key(m.id, m.imdbId, m.tmdbId) }
    var p by remember(key) { mutableStateOf(ShowPrefsStore.get(key)) }
    val s = Settings.current
    val anime = m.anime
    val langs = s.languagesFor(anime)
    val defaultIntro = introLabel(s.introModeFor(anime)).lowercase()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Dusk,
        title = { Text("Video settings for this ${if (m.kind == io.github.aeradawn.riptide.Kind.SHOW) "show" else "film"}") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Hint("\"Default\" uses Settings → Player${if (anime) " (anime)" else ""}. The player's More menu can keep what's playing here too.")
                Label("Speed")
                Choice(
                    listOf("" to "Default (${speedLabel(s.defaultSpeed)})") + listOf(0.75f, 1f, 1.25f, 1.5f, 2f).map { it.toString() to if (it == 1f) "Normal" else "$it×" } +
                        listOfNotNull(p.speed?.takeIf { it !in listOf(0.75f, 1f, 1.25f, 1.5f, 2f) }?.let { it.toString() to "$it×" }),
                    p.speed?.toString() ?: "",
                ) { p = p.copy(speed = it.toFloatOrNull()) }
                Label("Picture")
                Choice(listOf("" to "Default", "FIT" to "Fit", "ZOOM" to "Zoom to fill", "STRETCH" to "Stretch"), p.resize ?: "") { p = p.copy(resize = it.ifEmpty { null }) }
                if (!io.github.aeradawn.riptide.Platform.isDesktop) {
                    Label("Colour look")
                    val looks = io.github.aeradawn.riptide.PictureLooks
                    val lutIds = io.github.aeradawn.riptide.LutStore.names().map { looks.lutId(it) }
                    Choice(
                        listOf("" to "Default (${looks.label(s.defaultLook)})") + (looks.PRESETS.map { it.id } + lutIds).map { it to looks.label(it) },
                        p.look ?: "",
                    ) { p = p.copy(look = it.ifEmpty { null }) }
                    Label("Effect")
                    val fx = io.github.aeradawn.riptide.PictureEffects
                    Choice(
                        listOf("" to "Default (${fx.label(s.defaultEffect)})") + fx.ALL.map { it.id to it.label },
                        p.effect ?: "",
                    ) { p = p.copy(effect = it.ifEmpty { null }) }
                }
                Label("Subtitles")
                Choice(listOf("" to "Default (${if (langs.subtitlesOn) "on" else "off"})", "ON" to "On", "OFF" to "Off"), p.subtitles ?: "") { p = p.copy(subtitles = it.ifEmpty { null }) }
                Label("Subtitle language")
                if (p.subtitleLanguage == null) LinkText("Default (${langs.subtitle.ifBlank { "your device's language" }}) · change") { p = p.copy(subtitleLanguage = langs.subtitle) }
                else {
                    LanguagePicker(p.subtitleLanguage.orEmpty()) { p = p.copy(subtitleLanguage = it) }
                    LinkText("Use the default") { p = p.copy(subtitleLanguage = null) }
                }
                Label("Audio language")
                if (p.audioLanguage == null) LinkText("Default (${langs.audio.ifBlank { "the video's own" }}) · change") { p = p.copy(audioLanguage = langs.audio) }
                else {
                    LanguagePicker(p.audioLanguage.orEmpty()) { p = p.copy(audioLanguage = it) }
                    LinkText("Use the default") { p = p.copy(audioLanguage = null) }
                }
                Label("Skip intro")
                Choice(listOf("" to "Default ($defaultIntro)") + INTRO_CHOICES, p.skipIntro ?: "") { p = p.copy(skipIntro = it.ifEmpty { null }) }
            }
        },
        confirmButton = { TextButton(onClick = { ShowPrefsStore.set(key, p); onDismiss() }) { Text("Save", color = Palette.Coral) } },
        dismissButton = {
            if (!p.isEmpty) TextButton(onClick = { ShowPrefsStore.set(key, ShowPrefs()); onDismiss() }) { Text("Reset all", color = Palette.Text) }
            else TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextDim) }
        },
    )
}

package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Settings

import io.github.aeradawn.riptide.Platform

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.material.icons.rounded.Add

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Encryption
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.formatBytes

// Settings → Player: playback, controls, look, subtitles, audio, anime, casting, performance (split from SettingsSections.kt).

@Composable
internal fun PlayerSettings(d: SettingsDraft) {
    var s by d.state
    Sub(d, "Playback", "${speedLabel(s.defaultSpeed).replaceFirstChar { it.uppercase() }} · ${if (s.autoPlayNext) "auto-play next" else "no auto-play"} · skip intro ${introLabel(s.skipIntro).lowercase()}") {
        Group("Playback") {
            Toggle("Resume where you left off", "Otherwise videos always start from the beginning.", s.resumeMode != "NEVER") {
                s = s.copy(resumeMode = if (it) "ALWAYS" else "NEVER")
            }
            Toggle("Pause other audio", "Music and podcast apps pause when a video starts.", s.pauseOtherAudio) { s = s.copy(pauseOtherAudio = it) }
            Toggle("Play next episode automatically", null, s.autoPlayNext) { s = s.copy(autoPlayNext = it) }
            if (s.autoPlayNext) {
                if (!Platform.isDesktop) Toggle(
                    "Count down at the end credits",
                    "Shows “Playing next episode in 5” as soon as the credits start (times from TheIntroDB, when known), on the phone and when casting.",
                    s.upNextAtCredits,
                ) { s = s.copy(upNextAtCredits = it) }
                Steps("Countdown before next episode", listOf(3, 5, 8, 10, 15), s.upNextSeconds, { "${it}s" }) { s = s.copy(upNextSeconds = it) }
            }
            Label("Skip intro")
            Choice(INTRO_CHOICES, s.skipIntro) { s = s.copy(skipIntro = it) }
            Hint("Intro times come from TheIntroDB, when someone has added them.")
            Steps("Default speed", listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), s.defaultSpeed, { if (it == 1f) "Normal" else "${it}×" }) { s = s.copy(defaultSpeed = it) }
            Label("Default picture")
            Choice(listOf("FIT" to "Fit", "ZOOM" to "Zoom to fill", "STRETCH" to "Stretch"), s.defaultResize) { s = s.copy(defaultResize = it) }
            if (!Platform.isDesktop) {
                Label("Default colour look")
                Choice(io.github.aeradawn.riptide.PictureLooks.PRESETS.map { it.id to it.label }, s.defaultLook) { s = s.copy(defaultLook = it) }
                Label("Default effect")
                Choice(io.github.aeradawn.riptide.PictureEffects.ALL.map { it.id to it.label }, s.defaultEffect) { s = s.copy(defaultEffect = it) }
                Hint("The player's More → Picture can change it per video, import .cube LUTs, and keep a look or effect for one show.")
            }
            if (Platform.isDesktop) {
                Toggle("Open videos full screen", "Start playback filling the whole screen (F or double-click toggles).", s.orientation == "LANDSCAPE") { s = s.copy(orientation = if (it) "LANDSCAPE" else "AUTO") }
            } else {
                Label("Screen rotation")
                Choice(listOf("LANDSCAPE" to "Landscape", "AUTO" to "Auto-rotate", "DEVICE" to "Follow phone"), s.orientation) { s = s.copy(orientation = it) }
            }
        }
    }
    val controlsTitle = if (Platform.isDesktop) "Controls & keyboard" else "Controls & gestures"
    Sub(d, controlsTitle, "${s.skipSeconds}s skip · ${s.seekBarStyle.lowercase()} seek bar") {
        Group(controlsTitle) {
            Label(if (Platform.isDesktop) "Skip buttons and ← → keys" else "Skip buttons and double-tap jump")
            Choice(listOf("5" to "5 s", "10" to "10 s", "30" to "30 s"), s.skipSeconds.toString()) { s = s.copy(skipSeconds = it.toInt()) }
            if (Platform.isDesktop) {
                Toggle("Scroll wheel changes volume", "Scroll over the video to turn it up or down.", s.gestureVolume) { s = s.copy(gestureVolume = it) }
                Hint("Space or K: play/pause · ← →: skip · ↑ ↓: volume · F or double-click: full screen · M: mute · C: subtitles · Esc: back")
            } else {
                Toggle("Double-tap to skip", "Double-tap the left or right side of the video.", s.doubleTapSeek) { s = s.copy(doubleTapSeek = it) }
                Toggle("Swipe for brightness", "Swipe up and down on the left side.", s.gestureBrightness) { s = s.copy(gestureBrightness = it) }
                Toggle("Swipe for volume", "Swipe up and down on the right side.", s.gestureVolume) { s = s.copy(gestureVolume = it) }
            }
            Steps("Hide controls after", listOf(2, 3, 4, 6, 8, 12), s.controlsTimeoutSec, { "${it}s" }) { s = s.copy(controlsTimeoutSec = it) }
            Toggle("Show download speed & peers", "The torrent info under the play button.", s.showPlayerStats) { s = s.copy(showPlayerStats = it) }
            Label("Seek bar")
            Choice(
                listOf("CLASSIC" to "Classic", "WAVE" to "Wave", "SHIMMER" to "Shimmer", "NEON" to "Neon", "DOTS" to "Dots"),
                s.seekBarStyle,
            ) { s = s.copy(seekBarStyle = it) }
            SeekBarPreview(s.seekBarStyle)
        }
    }
    Sub(d, "Player look", "Buttons, details and file info") { PlayerLookSettings(s) { s = it } }
    SubtitlesSettings(d)
    Sub(d, "Casting", "Convert ${when (s.castConvert) { "ALWAYS" -> "always"; "NEVER" -> "never"; else -> "when needed" }} · ${s.castQuality}p") {
        Group("Casting") {
            Label("Convert for the TV")
            Choice(listOf("AUTO" to "When needed", "ALWAYS" to "Always", "NEVER" to "Never"), s.castConvert) { s = s.copy(castConvert = it) }
            Hint("Apple TVs and most Chromecasts can't play MKV, x265 or DTS. Converting re-encodes the video on this ${Platform.deviceName} as it plays, so any file works, with a few seconds' delay.")
            Steps("Dim screen while casting", listOf(0, 10, 15, 30, 60, 120, 300), s.castDimSeconds, { if (it == 0) "Never" else if (it >= 60) "${it / 60} min" else "${it}s" }) { s = s.copy(castDimSeconds = it) }
            Hint("After this long without a touch, the phone fades to a black screen that saves battery. Tap to wake it.")
            Label("Converted quality")
            Choice(listOf("1080" to "1080p", "720" to if (Platform.isDesktop) "720p (lighter on the PC)" else "720p (cooler phone)"), s.castQuality) { s = s.copy(castQuality = it) }
            Steps("Converted audio timing", listOf(-600, -400, -250, -150, -75, 0, 75, 150, 250, 400, 600), s.castAudioOffsetMs,
                { when { it == 0 -> "In sync"; it < 0 -> "${-it} ms earlier"; else -> "$it ms later" } }) { s = s.copy(castAudioOffsetMs = it) }
            Hint("If the TV's sound lags the picture (common with soundbars), move it earlier. Takes effect on the next cast.")
        }
    }
    Sub(d, "Performance", "Buffer ${if (s.bufferSeconds >= 60) "${s.bufferSeconds / 60} min" else "${s.bufferSeconds}s"}${if (s.preferFfmpegAudio) " · FFmpeg audio" else ""}") {
        Group("Performance") {
            Steps("Video buffer", listOf(15, 30, 60, 120, 300), s.bufferSeconds, { if (it >= 60) "${it / 60} min" else "${it}s" }) { s = s.copy(bufferSeconds = it) }
            Hint("How far ahead the player tries to load. More smooths out slow torrents but uses more memory.")
            Toggle("Always decode audio with FFmpeg", "Try this if a file's audio is silent or crackles.", s.preferFfmpegAudio) { s = s.copy(preferFfmpegAudio = it) }
        }
    }
}

internal val INTRO_CHOICES = listOf("OFF" to "Off", "BUTTON" to "Button", "AUTO" to "Automatically")
internal fun introLabel(v: String) = INTRO_CHOICES.firstOrNull { it.first == v }?.second ?: "Same"

@Composable
internal fun SubtitlesSettings(d: SettingsDraft) {
    var s by d.state
    Sub(d, SUB_SUBTITLES, if (s.subtitlesOn) "On${s.subtitleLanguage.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""} · look and online search" else "Off by default · look and online search") {
        Group("Subtitles") {
            Toggle("Turn subtitles on by default", "Picks your language when the video has it.", s.subtitlesOn) { s = s.copy(subtitlesOn = it) }
            Label("Subtitle language")
            LanguagePicker(s.subtitleLanguage) { s = s.copy(subtitleLanguage = it) }
            Steps("Text size", listOf(0.75f, 0.9f, 1f, 1.2f, 1.4f, 1.7f), s.subtitleScale, { "${(it * 100).toInt()}%" }) { s = s.copy(subtitleScale = it) }
            if (!Platform.isDesktop) SubtitleFontSetting(s.subtitleFont) { s = s.copy(subtitleFont = it) }
            SubtitlePreview(s)
            if (!Platform.isDesktop) Toggle(
                "Styled ASS subtitles",
                "Anime and fansub subtitles (ASS/SSA) shown as their files style them: their fonts, sizes, colours, positions and signs. The size and colours here are for other subtitles. Off: their text only, in your style.",
                s.styledAss,
            ) { s = s.copy(styledAss = it) }
            Toggle(
                "Prefer styled (ASS) subtitles",
                "When a video has several subtitles in your language, pick ASS/SSA ones first (anime and fansubs), including ones that come as files with the torrent. Fonts in the torrent are used too.",
                s.preferAss,
            ) { s = s.copy(preferAss = it) }
            Toggle(
                "Prefer full subtitles",
                "Skip forced, Signs and Songs tracks (only the odd line) for full ones, and pick a track labelled Full or Dialogue first. Off: the video's own default track.",
                s.preferFullSubtitles,
            ) { s = s.copy(preferFullSubtitles = it) }
        }
        Group("Subtitle colours") {
            Label("Text colour")
            ColorPicker(s.subtitleColor) { s = s.copy(subtitleColor = it) }
            Toggle("Bold text", "All subtitle text in bold. Off: bold and italic show where the subtitles use them.", s.subtitleBold) { s = s.copy(subtitleBold = it) }
            Label("Edge")
            Choice(listOf("OUTLINE" to "Outline", "SHADOW" to "Drop shadow", "RAISED" to "Raised", "DEPRESSED" to "Depressed", "NONE" to "None"), s.subtitleEdge) { s = s.copy(subtitleEdge = it) }
            if (s.subtitleEdge != "NONE") {
                Steps("Edge thickness", listOf(0.5f, 1f, 1.5f, 2f, 3f), s.subtitleEdgeWidth, { when (it) { 0.5f -> "Thin"; 1f -> "Normal"; 1.5f -> "Thick"; 2f -> "Heavy"; else -> "Extra heavy" } }) { s = s.copy(subtitleEdgeWidth = it) }
                Label("Edge colour")
                ColorPicker(s.subtitleEdgeColor) { s = s.copy(subtitleEdgeColor = it) }
            }
            Toggle("Box behind text", "Easier to read over bright scenes.", s.subtitleBackground) { s = s.copy(subtitleBackground = it) }
            if (s.subtitleBackground) {
                Label("Box colour")
                ColorPicker(s.subtitleBackgroundColor) { s = s.copy(subtitleBackgroundColor = it) }
                Steps("Box opacity", listOf(0.25f, 0.4f, 0.5f, 0.63f, 0.75f, 0.9f, 1f), s.subtitleBackgroundOpacity, { "${(it * 100).toInt()}%" }) { s = s.copy(subtitleBackgroundOpacity = it) }
            }
            SubtitlePreview(s)
            LinkText("Reset to white") {
                s = s.copy(subtitleColor = "#FFFFFF", subtitleEdge = "OUTLINE", subtitleEdgeColor = "#000000", subtitleEdgeWidth = 1f, subtitleBold = false, subtitleBackground = false, subtitleBackgroundColor = "#000000", subtitleBackgroundOpacity = 0.63f)
            }
        }
        if (!Platform.isDesktop) Group("Find subtitles online") {
            Toggle(
                "Find subtitles automatically",
                "When subtitles are on and a video has none in your language (or only forced ones), the best match is downloaded and shown.",
                s.autoSubtitles,
            ) { s = s.copy(autoSubtitles = it) }
            Hint("Searches Podnapisi, which needs no account. Adding a free OpenSubtitles API key adds the biggest library, and matches by the file itself, so the timing fits your exact release.")
            KeyField("OpenSubtitles API key (optional)", s.openSubtitlesKey) { s = s.copy(openSubtitlesKey = it) }
            Field("OpenSubtitles username (optional)", s.openSubtitlesUser) { s = s.copy(openSubtitlesUser = it.trim()) }
            KeyField("OpenSubtitles password", s.openSubtitlesPassword) { s = s.copy(openSubtitlesPassword = it) }
            Hint("Get a key: sign up free at opensubtitles.com, open opensubtitles.com/consumers, create a consumer (any name, e.g. \"Riptide\") and copy its API key. Without a login OpenSubtitles allows only a handful of downloads a day; logging in raises that.")
        }
    }
    Sub(d, "Audio", s.audioLanguage.ifBlank { "Video's own audio" }) {
        Group("Audio") {
            Label("Preferred audio language")
            LanguagePicker(s.audioLanguage) { s = s.copy(audioLanguage = it) }
            Hint("Used when a video has several audio tracks, e.g. original and dubbed.")
        }
    }
    // P14: everything that can be set apart for anime, in one place.
    Sub(d, "Anime", listOf(
        "subtitles ${when (s.animeSubtitles) { "ON" -> "on"; "OFF" -> "off"; else -> "same" }}",
        "audio ${s.animeAudioLanguage.ifBlank { "same" }}",
        "skip intro ${introLabel(s.animeSkipIntro).lowercase()}",
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }) {
        Group("Anime") {
            Hint("For shows and films marked as anime. \"Same\" uses the choices for other videos.")
            Label("Subtitles for anime")
            Choice(listOf("SAME" to "Same", "ON" to "On", "OFF" to "Off"), s.animeSubtitles) { s = s.copy(animeSubtitles = it) }
            Label("Anime subtitle language")
            LanguagePicker(s.animeSubtitleLanguage) { s = s.copy(animeSubtitleLanguage = it) }
            Label("Anime audio language")
            LanguagePicker(s.animeAudioLanguage) { s = s.copy(animeAudioLanguage = it) }
            Hint("E.g. Japanese audio with English subtitles for anime, dubbed audio for everything else.")
            Label("Skip intro for anime")
            Choice(listOf("SAME" to "Same") + INTRO_CHOICES, s.animeSkipIntro) { s = s.copy(animeSkipIntro = it) }
            Hint("Openings are long and the same every episode, so many skip them automatically for anime only.")
        }
    }
}

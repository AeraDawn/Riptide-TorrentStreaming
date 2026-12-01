package io.github.aeradawn.riptide.ui

import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.SubtitleColors

/**
 * The subtitle look from Settings → Subtitles & audio. Used by the phone's player and by the
 * cast converter, so subtitles on the TV look exactly like they do on the phone.
 */
@androidx.annotation.OptIn(UnstableApi::class)
fun SubtitleView.applySubtitleSettings(prefs: AppSettings) {
    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * prefs.subtitleScale)
    setApplyEmbeddedStyles(true)
    val edge = when (prefs.subtitleEdge) {
        "NONE" -> CaptionStyleCompat.EDGE_TYPE_NONE
        "SHADOW" -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
        "RAISED" -> CaptionStyleCompat.EDGE_TYPE_RAISED
        "DEPRESSED" -> CaptionStyleCompat.EDGE_TYPE_DEPRESSED
        else -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
    }
    setStyle(
        CaptionStyleCompat(
            SubtitleColors.argb(prefs.subtitleColor),
            if (prefs.subtitleBackground) SubtitleColors.argb(prefs.subtitleBackgroundColor, prefs.subtitleBackgroundOpacity, 0x000000) else android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
            edge,
            SubtitleColors.argb(prefs.subtitleEdgeColor, 1f, 0x000000),
            null,
        )
    )
}

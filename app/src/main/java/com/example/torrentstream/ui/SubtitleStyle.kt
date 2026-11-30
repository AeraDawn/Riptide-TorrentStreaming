package com.example.torrentstream.ui

import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.example.torrentstream.AppSettings

/**
 * The subtitle look from Settings → Subtitles & audio. Used by the phone's player and by the
 * cast converter, so subtitles on the TV look exactly like they do on the phone.
 */
@androidx.annotation.OptIn(UnstableApi::class)
fun SubtitleView.applySubtitleSettings(prefs: AppSettings) {
    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * prefs.subtitleScale)
    setApplyEmbeddedStyles(true)
    setStyle(
        CaptionStyleCompat(
            if (prefs.subtitleColor == "YELLOW") android.graphics.Color.rgb(255, 230, 80) else android.graphics.Color.WHITE,
            if (prefs.subtitleBackground) android.graphics.Color.argb(160, 0, 0, 0) else android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
            if (prefs.subtitleBackground) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            android.graphics.Color.BLACK,
            null,
        )
    )
}

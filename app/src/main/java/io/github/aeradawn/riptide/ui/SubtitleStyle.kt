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
            // Bold only when asked: a bold typeface hid the subtitles' own bold (S5). Their
            // italics and bold come through as spans either way (setApplyEmbeddedStyles).
            subtitleTypeface(prefs),
        )
    )
    setEdgeWidth(prefs.subtitleEdgeWidth)
}

private val fontCache = HashMap<String, android.graphics.Typeface?>()

/**
 * The imported font picked for subtitles (S9), bold when asked; null = the system's. A font
 * that's gone or doesn't load falls back to the system's.
 */
internal fun subtitleTypeface(prefs: AppSettings): android.graphics.Typeface? {
    val font = io.github.aeradawn.riptide.FontStore.file(prefs.subtitleFont)?.let { f ->
        synchronized(fontCache) {
            fontCache.getOrPut(f.path + ":" + f.length()) {
                runCatching { android.graphics.Typeface.createFromFile(f) }
                    .onFailure { io.github.aeradawn.riptide.TorrentEngine.note("PLAYER", "Couldn't load subtitle font ${f.name}: ${it.message}") }
                    .getOrNull()
            }
        }
    }
    return when {
        font != null && prefs.subtitleBold -> android.graphics.Typeface.create(font, android.graphics.Typeface.BOLD)
        font != null -> font
        prefs.subtitleBold -> android.graphics.Typeface.DEFAULT_BOLD
        else -> null
    }
}

/**
 * Edge thickness (S6). Media3 draws outlines and shadows 2 dp wide, fixed in each of its
 * painters, with no setting for it; this sets them by reflection (names kept in
 * proguard-rules.pro). The painters are made ahead, so none is made later at the fixed width.
 * If Media3 changes, the edge simply stays at its normal width.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun SubtitleView.setEdgeWidth(scale: Float) {
    runCatching {
        val inner = SubtitleView::class.java.getDeclaredField("innerSubtitleView").apply { isAccessible = true }.get(this) ?: return
        @Suppress("UNCHECKED_CAST")
        val painters = inner.javaClass.getDeclaredField("painters").apply { isAccessible = true }.get(inner) as MutableList<Any?>
        val painter = Class.forName("androidx.media3.ui.SubtitlePainter")
        val make = painter.getDeclaredConstructor(android.content.Context::class.java).apply { isAccessible = true }
        while (painters.size < 8) painters.add(make.newInstance(context))
        val px = Math.round(2f * resources.displayMetrics.densityDpi / android.util.DisplayMetrics.DENSITY_DEFAULT) * scale.coerceIn(0.25f, 4f)
        val fields = listOf("outlineWidth", "shadowRadius", "shadowOffset").map { painter.getDeclaredField(it).apply { isAccessible = true } }
        for (p in painters) for (f in fields) f.setFloat(p, px)
        invalidate()
    }.onFailure { io.github.aeradawn.riptide.TorrentEngine.debug("PLAYER", "Subtitle edge thickness not applied: ${it.message}") }
}

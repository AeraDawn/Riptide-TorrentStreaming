package io.github.aeradawn.riptide.transcode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.ui.applySubtitleSettings

/**
 * Draws subtitle cues into bitmaps with the very same SubtitleView (and settings) the phone's
 * player uses, then hands the right one to each video frame so it can be burned in.
 * Cues arrive on the main thread; frames are drawn on the GL thread.
 */
@UnstableApi
class SubtitleBurner(context: Context, private val width: Int, private val height: Int) {

    private val view = SubtitleView(context).apply { applySubtitleSettings(Settings.current) }

    private class Entry(val timeUs: Long, val bitmap: Bitmap?)
    private val timeline = ArrayDeque<Entry>()
    private var lastText: List<Cue> = emptyList()

    /** Main thread: the cues showing from [timeUs] (media time) onwards. */
    fun onCues(cues: List<Cue>, timeUs: Long) {
        if (cues == lastText) return
        lastText = cues
        val bmp = if (cues.isEmpty()) null else render(cues)
        synchronized(timeline) {
            // A seek or reordered delivery: drop anything that would now come after this.
            while (timeline.isNotEmpty() && timeline.last().timeUs > timeUs) timeline.removeLast()
            timeline.addLast(Entry(timeUs, bmp))
        }
    }

    /** GL thread: the overlay for a frame at [frameUs] (media time), or null for none. */
    fun bitmapFor(frameUs: Long): Bitmap? = synchronized(timeline) {
        // Keep only the latest entry at or before this frame (frames only move forward).
        while (timeline.size >= 2 && timeline.elementAt(1).timeUs <= frameUs) timeline.removeFirst()
        timeline.firstOrNull()?.takeIf { it.timeUs <= frameUs }?.bitmap
    }

    private fun render(cues: List<Cue>): Bitmap? = runCatching {
        view.setCues(cues)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp
    }.getOrNull()
}

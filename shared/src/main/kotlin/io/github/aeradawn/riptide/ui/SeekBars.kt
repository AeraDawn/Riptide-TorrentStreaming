package io.github.aeradawn.riptide.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** The seek bar looks offered in Settings → Player. */
object SeekStyles {
    val animated = setOf("WAVE", "SHIMMER", "NEON", "DOTS")
}

/** 0→1 looping clock for the animated seek bar styles (still when motion is reduced). */
@Composable
fun rememberSeekPhase(style: String): Float {
    if (style !in SeekStyles.animated || ThemeState.reduceMotion) return 0.25f
    val t = rememberInfiniteTransition(label = "seek")
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (style == "WAVE") 1600 else 2400, easing = LinearEasing), RepeatMode.Restart), label = "phase").value
}

/**
 * Draws the bar: track, downloaded pieces, buffered part, played part and thumb, in [style].
 * [fg] is the colour of neutral parts (white over video, the theme's text elsewhere).
 */
fun DrawScope.drawSeekBar(
    style: String,
    fraction: Float,
    bufferedFraction: Float,
    pieces: BooleanArray,
    thicknessPx: Float,
    thumbPx: Float,
    dragging: Boolean,
    phase: Float,
    fg: Color = Color.White,
) {
    val y = size.height / 2
    val w = size.width
    val t = thicknessPx
    val r = t / 2
    val radius = CornerRadius(r)
    val played = Brush.horizontalGradient(listOf(Palette.Coral, Palette.Violet), startX = 0f, endX = w)
    val x = w * fraction

    /** Track, pieces and buffered part, from [from] (px) to the end. */
    fun background(alpha: Float = 1f, from: Float = 0f) {
        if (from >= w) return
        drawRoundRect(fg.copy(alpha = 0.16f * alpha), Offset(from, y - r), Size(w - from, t), radius)
        if (pieces.isNotEmpty()) {
            val seg = w / pieces.size
            pieces.forEachIndexed { i, have ->
                val px = i * seg
                if (have && px + seg > from) drawRect(Palette.Sky.copy(alpha = 0.38f * alpha), Offset(maxOf(px, from), y - r), Size(px + seg + 0.6f - maxOf(px, from), t))
            }
        }
        val bx = w * bufferedFraction
        if (bx > from) drawRoundRect(fg.copy(alpha = 0.38f * alpha), Offset(from, y - r), Size(bx - from, t), radius)
    }

    when (style) {
        "WAVE" -> {
            // Only the wave shows the played part: the bar starts after it (P11).
            background(from = x + t)
            // The played part is a travelling wave; it flattens while you drag for precision.
            val amp = if (dragging) t * 0.2f else t * 1.1f
            val wavelength = 30.dp.toPx()
            val path = Path()
            var px = 0f
            path.moveTo(0f, y)
            while (px < x) {
                val yy = y + amp * sin((px / wavelength - phase) * 2 * PI).toFloat()
                path.lineTo(px, yy)
                px += 2f
            }
            path.lineTo(x, y + amp * sin((x / wavelength - phase) * 2 * PI).toFloat())
            drawPath(path, played, style = Stroke(width = t, cap = StrokeCap.Round))
            drawRoundRect(Color.White, Offset(x - thumbPx * 0.35f, y - thumbPx * 1.3f), Size(thumbPx * 0.7f, thumbPx * 2.6f), CornerRadius(thumbPx))
        }
        "SHIMMER" -> {
            background()
            drawRoundRect(played, Offset(0f, y - r), Size(x, t), radius)
            // A bright band sweeping along the played part, and a soft glow beneath it.
            if (x > 4f) {
                val band = w * 0.18f
                val bx = -band + (x + band * 2) * phase
                drawRoundRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.75f), Color.Transparent), startX = bx - band, endX = bx + band),
                    Offset(0f, y - r), Size(x, t), radius,
                )
                drawRoundRect(Brush.verticalGradient(listOf(Palette.Coral.copy(alpha = 0.28f), Color.Transparent), startY = y, endY = y + t * 3), Offset(0f, y), Size(x, t * 3), radius)
            }
            drawCircle(Color.White, thumbPx, Offset(x, y))
        }
        "NEON" -> {
            // A thin glowing tube with a pulsing halo on the head.
            val thin = (t * 0.55f).coerceAtLeast(2f)
            drawLine(fg.copy(alpha = 0.18f), Offset(0f, y), Offset(w, y), strokeWidth = thin, cap = StrokeCap.Round)
            if (pieces.isNotEmpty()) {
                val seg = w / pieces.size
                pieces.forEachIndexed { i, have -> if (have) drawLine(Palette.Sky.copy(alpha = 0.35f), Offset(i * seg, y), Offset((i + 1) * seg, y), strokeWidth = thin) }
            }
            drawLine(fg.copy(alpha = 0.4f), Offset(0f, y), Offset(w * bufferedFraction, y), strokeWidth = thin, cap = StrokeCap.Round)
            for ((width, alpha) in listOf(thin * 6 to 0.08f, thin * 3.5f to 0.16f, thin * 2 to 0.3f)) {
                drawLine(Palette.Coral.copy(alpha = alpha), Offset(0f, y), Offset(x, y), strokeWidth = width, cap = StrokeCap.Round)
            }
            drawLine(Palette.Coral.copy(alpha = 1f), Offset(0f, y), Offset(x, y), strokeWidth = thin, cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.8f), Offset(0f, y), Offset(x, y), strokeWidth = thin * 0.4f, cap = StrokeCap.Round)
            val pulse = 0.5f + 0.5f * sin(phase * 2 * PI).toFloat()
            drawCircle(Palette.Coral.copy(alpha = 0.18f + 0.15f * pulse), thumbPx * (2f + pulse), Offset(x, y))
            drawCircle(Palette.Coral, thumbPx * 0.9f, Offset(x, y))
            drawCircle(Color.White, thumbPx * 0.45f, Offset(x, y))
        }
        "DOTS" -> {
            // A row of dots that light up as the video plays; the ones at the head ripple.
            val gap = 8.dp.toPx()
            val n = (w / gap).toInt().coerceAtLeast(2)
            val step = w / (n - 1)
            val dot = (t * 0.55f).coerceAtLeast(2f)
            for (i in 0 until n) {
                val cx = i * step
                val f = cx / w
                val have = pieces.isNotEmpty() && pieces[(f * pieces.size).toInt().coerceIn(0, pieces.lastIndex)]
                val near = (1f - kotlin.math.abs(cx - x) / (gap * 4)).coerceIn(0f, 1f)
                val wobble = near * (0.5f + 0.5f * sin((phase + i * 0.08f) * 2 * PI).toFloat())
                val color = when {
                    cx <= x -> androidx.compose.ui.graphics.lerp(Palette.Coral, Palette.Violet, f)
                    f <= bufferedFraction -> fg.copy(alpha = 0.45f)
                    have -> Palette.Sky.copy(alpha = 0.5f)
                    else -> fg.copy(alpha = 0.18f)
                }
                drawCircle(color, dot * (if (cx <= x) 1.15f else 0.85f) * (1f + 0.6f * wobble), Offset(cx, y - wobble * t * 0.8f))
            }
            drawCircle(Color.White, thumbPx, Offset(x, y))
        }
        else -> {
            background()
            drawRoundRect(played, Offset(0f, y - r), Size(x, t), radius)
            if (dragging) drawCircle(Palette.Coral.copy(alpha = 0.35f), thumbPx * 2f, Offset(x, y))
            drawCircle(Color.White, thumbPx, Offset(x, y))
            return
        }
    }
    if (dragging) drawCircle(Palette.Coral.copy(alpha = 0.3f), thumbPx * 2f, Offset(x, y))
}

/** A small animated sample of a seek bar style, for Settings. */
@Composable
fun SeekBarPreview(style: String) {
    val phase = rememberSeekPhase(style)
    val progress = if (ThemeState.reduceMotion) 0.45f else {
        val t = rememberInfiniteTransition(label = "preview")
        t.animateFloat(0.15f, 0.85f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse), label = "p").value
    }
    val pieces = remember { BooleanArray(60) { it < 40 || it % 7 == 0 } }
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        drawSeekBar(style, progress, (progress + 0.12f).coerceAtMost(1f), pieces, 4.dp.toPx(), 7.dp.toPx(), false, phase, fg = Palette.Text)
    }
}

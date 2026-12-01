package io.github.aeradawn.riptide.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.PI
import kotlin.math.sin

/**
 * The window / taskbar icon, drawn in the current theme's colours: a rounded square in the
 * theme's gradient with a white R over a wave. Redrawn whenever the theme changes.
 */
@Composable
fun themedAppIcon(): Painter {
    val colors = ThemeState.preset.brand?.map { Color(it) } ?: listOf(Palette.Coral, Palette.Violet)
    return remember(colors) { ThemedIconPainter(colors) }
}

private class ThemedIconPainter(private val colors: List<Color>) : Painter() {
    override val intrinsicSize = Size(256f, 256f)

    override fun DrawScope.onDraw() {
        val s = size.minDimension
        drawRoundRect(Brush.linearGradient(colors, Offset.Zero, Offset(s, s)), size = Size(s, s), cornerRadius = CornerRadius(s * 0.24f))
        // The R, as strokes: stem, bowl and leg.
        val w = s * 0.085f
        val left = s * 0.34f; val top = s * 0.22f; val bottom = s * 0.66f
        val bowlRight = s * 0.62f; val mid = s * 0.45f
        val r = Path().apply {
            moveTo(left, bottom); lineTo(left, top)
            lineTo(bowlRight - (mid - top) / 2, top)
            cubicTo(bowlRight + s * 0.02f, top, bowlRight + s * 0.02f, mid, bowlRight - (mid - top) / 2, mid)
            lineTo(left, mid)
            moveTo(s * 0.48f, mid); lineTo(s * 0.64f, bottom)
        }
        drawPath(r, Color.White, style = Stroke(width = w, cap = StrokeCap.Square))
        // Wave underneath.
        val wave = Path()
        val y0 = s * 0.78f
        for (i in 0..40) {
            val t = i / 40f
            val x = s * 0.28f + t * s * 0.44f
            val y = y0 + sin(t * 2 * PI * 1.5).toFloat() * s * 0.03f
            if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
        }
        drawPath(wave, Color.White, style = Stroke(width = s * 0.05f, cap = StrokeCap.Round))
    }
}

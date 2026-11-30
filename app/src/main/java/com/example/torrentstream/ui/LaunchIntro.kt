package com.example.torrentstream.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Plays once per launch. */
private object LaunchIntroState { var played = false }

/**
 * Opening animation drawn over the app at launch: the logo pops in, then the name folds out
 * from the centre of the screen ("torrent" opening to the left, "stream" to the right, like a
 * card unfolding), holds for a moment and lifts away. Tap to skip; off with Reduce motion.
 */
@Composable
fun LaunchIntro() {
    var visible by remember { mutableStateOf(!LaunchIntroState.played && !ThemeState.reduceMotion) }
    if (!visible) return
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        LaunchIntroState.played = true
        animate(0f, 1f, animationSpec = tween(1700, easing = LinearEasing)) { v, _ -> t = v }
        visible = false
    }
    fun stage(a: Float, b: Float): Float {
        val x = ((t - a) / (b - a)).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }
    val logo = stage(0f, 0.3f)
    val fold = stage(0.12f, 0.55f)
    val leave = stage(0.78f, 1f)

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - leave }
            .background(Palette.Ink)
            .pointerInput(Unit) { detectTapGestures { visible = false } },
        contentAlignment = Alignment.Center,
    ) {
        Aurora(Modifier.fillMaxSize(), intensity = 0.7f * (0.3f + 0.7f * fold))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.graphicsLayer {
                val s = 1f + 0.08f * leave
                scaleX = s; scaleY = s
                translationY = -24.dp.toPx() * leave
            },
        ) {
            // Logo: spins and grows into place.
            Box(
                Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        val s = 0.3f + 0.7f * logo
                        scaleX = s; scaleY = s
                        rotationZ = -120f * (1f - logo)
                        alpha = (logo * 2f).coerceAtMost(1f)
                    }
                    .clip(RoundedCornerShape(r(19)))
                    .background(BrandGradient),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(26.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.15f, 0f)
                        lineTo(size.width, size.height / 2)
                        lineTo(size.width * 0.15f, size.height)
                        close()
                    }
                    drawPath(p, Color.White)
                }
            }
            // Name: two halves hinged at the centre line, swinging open towards the viewer.
            val style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "torrent",
                    style = style,
                    color = Palette.Text,
                    modifier = Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        rotationY = 90f * (1f - fold)
                        cameraDistance = 14f * density
                        alpha = (fold * 1.6f).coerceAtMost(1f)
                    },
                )
                Text(
                    "stream",
                    style = style.merge(TextStyle(brush = BrandGradientH)),
                    modifier = Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        rotationY = -90f * (1f - fold)
                        cameraDistance = 14f * density
                        alpha = (fold * 1.6f).coerceAtMost(1f)
                    },
                )
            }
            // A thin line drawing outward from the seam underneath.
            Box(
                Modifier
                    .size(width = 180.dp, height = 3.dp)
                    .graphicsLayer { scaleX = stage(0.35f, 0.7f); alpha = 1f - stage(0.6f, 0.85f) }
                    .clip(RoundedCornerShape(2.dp))
                    .background(BrandGradientH),
            )
        }
    }
}

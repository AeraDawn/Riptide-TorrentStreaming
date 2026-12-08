package io.github.aeradawn.riptide.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Plays once per launch. */
private object LaunchIntroState { var played = false }

/** The app's version (e.g. "1.5.72"), set at startup; shown on the launch screen and in reports. */
object AppVersion { var name: String = "" }

/** The app's mark: a bold R on the theme's gradient. */
@Composable
fun RiptideMark(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size)) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(r((size.value * 0.3f).toInt()))).background(BrandGradient)
                .drawWithContent {
                    drawContent()
                    // The wave under the R, as on the launcher icons.
                    val s = this.size.minDimension
                    val wave = androidx.compose.ui.graphics.Path()
                    for (i in 0..40) {
                        val t = i / 40f
                        val x = s * 0.29f + t * s * 0.42f
                        val y = s * 0.8f + kotlin.math.sin(t * 2 * kotlin.math.PI * 1.5).toFloat() * s * 0.028f
                        if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                    }
                    drawPath(wave, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = s * 0.045f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "R",
                color = Color.White,
                style = TextStyle(fontSize = (size.value * 0.5f).sp, fontFamily = BrandFont, fontWeight = FontWeight.Bold, lineHeight = (size.value * 0.5f).sp),
                // Up a little to leave room for the wave.
                modifier = Modifier.offset(y = -size * 0.07f),
            )
        }
        // The beta app's mark carries a "B" badge, like its launcher icon.
        if (io.github.aeradawn.riptide.BuildChannel.BETA) {
            val b = size * 0.42f
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = b * 0.3f, y = -b * 0.3f).size(b)
                    .clip(androidx.compose.foundation.shape.CircleShape).background(Color.White).padding(b * 0.08f)
                    .clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFFFFB020)),
                contentAlignment = Alignment.Center,
            ) {
                Text("B", color = Color(0xFF181820), style = TextStyle(fontSize = (b.value * 0.62f).sp, fontWeight = FontWeight.Black, lineHeight = (b.value * 0.62f).sp))
            }
        }
    }
}

/**
 * Opening animation drawn over the app at launch, on black: the logo pops in, then the name folds
 * out from the centre of the screen ("RIP" opening to the left, "TIDE" to the right, like a card
 * unfolding), holds for a moment and lifts away. Tap to skip; off with Reduce motion.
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
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { visible = false } },
        contentAlignment = Alignment.Center,
    ) {
        if (AppVersion.name.isNotBlank()) Text(
            "Version ${AppVersion.name}",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp)
                .graphicsLayer { alpha = stage(0.3f, 0.6f) },
        )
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
            RiptideMark(
                64.dp,
                Modifier.graphicsLayer {
                    val sc = 0.3f + 0.7f * logo
                    scaleX = sc; scaleY = sc
                    rotationZ = -120f * (1f - logo)
                    alpha = (logo * 2f).coerceAtMost(1f)
                },
            )
            // Name: two halves hinged at the centre line, swinging open towards the viewer.
            // The brand font is wide: a little smaller than displaySmall so the name fits a phone.
            val style = MaterialTheme.typography.displaySmall.copy(fontFamily = BrandFont, fontWeight = FontWeight.Bold, fontSize = 30.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "RIP",
                    style = style,
                    color = Color.White,
                    modifier = Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        rotationY = if (fold >= 1f) 0f else 90f * (1f - fold)
                        cameraDistance = 14f * density
                        alpha = (fold * 1.6f).coerceAtMost(1f)
                    },
                )
                Text(
                    "TIDE",
                    style = style.merge(TextStyle(brush = BrandGradientH)),
                    modifier = Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        rotationY = if (fold >= 1f) 0f else -90f * (1f - fold)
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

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.withTransform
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
internal object LaunchIntroState {
    var played = false
    /** True while the intro covers the app; the header wordmark waits for it before folding out. */
    var running by mutableStateOf(false)
}

/** The app's version (e.g. "1.5.72"), set at startup; shown on the launch screen and in reports. */
object AppVersion { var name: String = "" }

/** The app's mark: a bold R on the theme's gradient. */
@Composable
fun RiptideMark(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size)) {
        // The R and its wave, placed exactly as on the app icon (measured from its artwork,
        // `ic_launcher_glyph.png`, as fractions of the visible square). The R is the brand
        // font's own outline ([R_OUTLINE]): drawn as text, its line spacing moved it around.
        Box(
            Modifier.size(size).clip(RoundedCornerShape(r((size.value * 0.3f).toInt()))).background(BrandGradient)
                .drawBehind {
                    val s = this.size.minDimension
                    val h = s * 0.3715f
                    withTransform({ translate(s * 0.3021f, s * 0.3056f); scale(h, h, androidx.compose.ui.geometry.Offset.Zero) }) {
                        drawPath(rOutline, Color.White)
                    }
                    // Wave: 1.5 waves, starting downwards, centre line at 75.5% down.
                    val x0 = s * 0.2777f
                    val len = s * 0.4446f
                    val wy = s * 0.7552f
                    val amp = s * 0.0245f
                    val wave = androidx.compose.ui.graphics.Path()
                    for (i in 0..40) {
                        val t = i / 40f
                        val y = wy + kotlin.math.sin(t * 2 * kotlin.math.PI * 1.5).toFloat() * amp
                        if (i == 0) wave.moveTo(x0, y) else wave.lineTo(x0 + t * len, y)
                    }
                    val stroke = s * 0.0417f
                    drawPath(wave, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                },
        )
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
    androidx.compose.runtime.DisposableEffect(visible) {
        LaunchIntroState.running = visible
        onDispose { LaunchIntroState.running = false }
    }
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
            // One gradient across the whole name (it was only on "TIDE"): both halves drawn white,
            // then tinted in one offscreen layer, like the Wordmark.
            Row(
                Modifier
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(BrandGradientH, blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                    style = style,
                    color = Color.White,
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

/** "R" from Syncopate Bold (the brand font), scaled to a box 1 high and [R_ASPECT] wide (y down). */
private const val R_OUTLINE = "M0.27 1H0V0H0.6769Q0.786 0 0.8621 0.0226Q0.9381 0.0451 0.9858 0.0866Q1.0335 0.1281 1.0549 0.1867Q1.0764 0.2453 1.0764 0.3173Q1.0764 0.3806 1.0586 0.4279Q1.0408 0.4753 1.0106 0.5091Q0.9803 0.5429 0.9403 0.5662Q0.9003 0.5895 0.8559 0.6048L1.1834 1H0.8675L0.5648 0.6317H0.27ZM0.8035 0.3159Q0.8035 0.2868 0.7959 0.2664Q0.7882 0.246 0.7693 0.2333Q0.7504 0.2205 0.7187 0.2147Q0.687 0.2089 0.6397 0.2089H0.27V0.4229H0.6397Q0.687 0.4229 0.7187 0.417Q0.7504 0.4112 0.7693 0.3985Q0.7882 0.3857 0.7959 0.3654Q0.8035 0.345 0.8035 0.3159Z"
private const val R_ASPECT = 1.1834f
private val rOutline: androidx.compose.ui.graphics.Path by lazy {
    androidx.compose.ui.graphics.vector.PathParser().parsePathString(R_OUTLINE).toPath()
}

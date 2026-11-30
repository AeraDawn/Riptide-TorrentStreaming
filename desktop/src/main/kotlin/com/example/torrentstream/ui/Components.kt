package com.example.torrentstream.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.example.torrentstream.MediaEntity
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

// ---------- Shared element plumbing ----------

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Lets a poster fly between the library grid and the details page. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedBounds(key: String, durationMs: Int = 250): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val nav = LocalNavScope.current ?: return this
    return with(shared) {
        this@sharedBounds.sharedElement(
            state = rememberSharedContentState(key),
            animatedVisibilityScope = nav,
            // A short, non-bouncy glide: a slow spring kept the poster floating above the page
            // (covering the ratings) if you scrolled straight away.
            boundsTransform = BoundsTransform { _, _ ->
                tween<Rect>(if (ThemeState.reduceMotion) 0 else durationMs, easing = FastOutSlowInEasing)
            },
        )
    }
}

// ---------- Motion helpers ----------

/** Springy press feedback instead of a ripple. */
fun Modifier.bouncyClickable(enabled: Boolean = true, pressedScale: Float = 0.94f, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // Remote / keyboard focus (TV, Chromebook, Windows): grow a little and draw an accent ring.
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else if (focused) 1.05f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 1120f),
        label = "press",
    )
    val ring = Palette.Coral
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .drawWithContent {
            drawContent()
            if (focused) drawRoundRect(
                ring, cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx()),
            )
        }
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/** Fly-in for list/grid items, staggered by [index]. Skipped when [animate] is false. */
fun Modifier.entrance(index: Int, animate: Boolean = true): Modifier = composed {
    val run = animate && !ThemeState.reduceMotion
    val progress = remember { Animatable(if (run) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (run) {
            delay((index % 12) * 28L)
            progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 288f))
        }
    }
    graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * 48.dp.toPx()
        scaleX = 0.92f + 0.08f * p
        scaleY = 0.92f + 0.08f * p
        rotationX = (1f - p) * 12f
    }
}

/** Moving highlight for loading placeholders. */
fun Modifier.shimmer(): Modifier = composed {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "x")
    drawWithContent {
        drawContent()
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent),
                start = Offset(size.width * x, 0f),
                end = Offset(size.width * (x + 0.7f), size.height),
            )
        )
    }
}

// ---------- Decorative ----------

/**
 * Frutiger Aero gloss: a bright reflection over the top half, like a glass or plastic button.
 * Does nothing in the other themes. Apply after clip() so it follows the shape.
 */
fun Modifier.aeroGloss(strength: Float = 1f): Modifier = composed {
    if (!ThemeState.isAero) this
    else this.drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.55f * strength),
                0.48f to Color.White.copy(alpha = 0.18f * strength),
                0.5f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.10f * strength),
            )
        )
    }
}

// ---------------- Animated backgrounds ----------------
// Every background takes its colours from the current theme, so any of them can be paired
// with any colour scheme: accents (Coral, Violet), Sky, Mint, Amber and the theme's base (Ink).

private fun mixC(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t.coerceIn(0f, 1f))
private val Color.lighter get() = mixC(this, Color.White, 0.45f)
private val Color.deeper get() = mixC(this, Color.Black, 0.55f)

/** Vaporwave: a striped sun sinking behind a scrolling perspective grid. */
@Composable
private fun VaporSky(modifier: Modifier, intensity: Float) {
    var t = 0.4f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "vapor")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(4000, easing = LinearEasing), RepeatMode.Restart), label = "grid").value
    }
    val hot = Palette.Coral
    val cool = Palette.Sky
    val glow = Palette.Amber
    val skyTop = mixC(Palette.Violet, Color.Black, 0.7f)
    val skyMid = mixC(Palette.Violet, hot, 0.4f).deeper.let { mixC(it, hot, 0.3f) }
    val ground = mixC(Palette.Ink, Palette.Violet, 0.12f)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        val horizon = h * 0.62f
        drawRect(Brush.verticalGradient(listOf(skyTop.copy(alpha = k), skyMid.copy(alpha = 0.75f * k), hot.copy(alpha = 0.35f * k)), endY = horizon))
        val r = w * 0.2f
        val c = Offset(w * 0.5f, horizon - r * 0.35f)
        drawCircle(Brush.verticalGradient(listOf(glow.lighter, mixC(glow, hot, 0.5f), hot), startY = c.y - r, endY = c.y + r), radius = r, center = c, alpha = 0.9f * k)
        for (i in 0 until 6) {
            val y = c.y + r * (0.05f + i * 0.16f)
            val gap = r * (0.025f + i * 0.018f)
            drawRect(skyMid.copy(alpha = k), topLeft = Offset(c.x - r, y), size = androidx.compose.ui.geometry.Size(r * 2, gap))
        }
        drawCircle(Brush.radialGradient(listOf(hot.copy(alpha = 0.35f * k), Color.Transparent), center = c, radius = r * 2.2f), radius = r * 2.2f, center = c)
        drawRect(ground.copy(alpha = k), topLeft = Offset(0f, horizon), size = androidx.compose.ui.geometry.Size(w, h - horizon))
        val line = cool.copy(alpha = 0.55f * k)
        drawLine(hot.copy(alpha = 0.9f * k), Offset(0f, horizon), Offset(w, horizon), strokeWidth = 2f)
        for (i in -12..12) drawLine(line, Offset(w * 0.5f + i * w * 0.02f, horizon), Offset(w * 0.5f + i * w * 0.14f, h), strokeWidth = 1.5f)
        for (j in 0 until 8) {
            val p = ((j + t) / 8f)
            val y = horizon + (h - horizon) * p * p
            drawLine(line.copy(alpha = line.alpha * (0.3f + 0.7f * p)), Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.55f, endY = h))
    }
}

/** Frutiger Aero: sky, sun glare, glossy ribbons and rising bubbles. */
@Composable
private fun AeroSky(modifier: Modifier, intensity: Float) {
    var t = 0.3f
    var w2 = 0.5f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "aero")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Restart), label = "bubbles").value
        w2 = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "wave").value
    }
    val light = ThemeState.isLight
    val sky = Palette.Sky
    val ribbonA = Palette.Coral
    val ribbonB = Palette.Mint
    val glare = if (light) 0.85f else 0.35f
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        val top = if (light) sky else mixC(sky, Color.Black, 0.45f)
        drawRect(Brush.verticalGradient(listOf(top.copy(alpha = 0.85f * k), (if (light) sky.lighter else sky.deeper).copy(alpha = 0.6f * k), Color.Transparent)))
        drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = glare * k), Color.White.copy(alpha = 0f)), center = Offset(w * 0.82f, h * 0.08f), radius = w * 0.5f),
            radius = w * 0.5f, center = Offset(w * 0.82f, h * 0.08f),
        )
        fun ribbon(color: Color, y0: Float, amp: Float, phase: Float, thick: Float) {
            val p = androidx.compose.ui.graphics.Path()
            val steps = 24
            for (i in 0..steps) {
                val x = w * i / steps
                val y = h * (y0 + amp * sin((i.toFloat() / steps * 2 * PI + phase * 2 * PI)).toFloat())
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            for (i in steps downTo 0) {
                val x = w * i / steps
                val y = h * (y0 + thick + amp * 0.7f * sin((i.toFloat() / steps * 2 * PI + phase * 2 * PI + 0.6)).toFloat())
                p.lineTo(x, y)
            }
            p.close()
            drawPath(p, Brush.verticalGradient(listOf(Color.White.copy(alpha = (if (light) 0.55f else 0.3f) * k), color.copy(alpha = 0.4f * k)), startY = h * y0, endY = h * (y0 + thick + amp)))
        }
        ribbon(ribbonA, 0.42f, 0.05f, w2, 0.06f)
        ribbon(ribbonB, 0.52f, 0.04f, 1f - w2, 0.05f)
        val seeds = listOf(0.08f to 0.9f, 0.22f to 0.35f, 0.37f to 0.7f, 0.55f to 0.15f, 0.68f to 0.55f, 0.83f to 0.8f, 0.93f to 0.3f)
        seeds.forEachIndexed { i, (sx, phase) ->
            val r = w * (0.025f + 0.018f * ((i * 37) % 5))
            val prog = (t + phase) % 1f
            val cx = w * sx + w * 0.02f * sin((prog * 4 * PI + i)).toFloat()
            val cy = h * (1.05f - prog * 1.1f)
            val fade = (1f - kotlin.math.abs(prog - 0.5f) * 2f).coerceIn(0f, 1f) * k
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.05f * fade), sky.lighter.copy(alpha = 0.35f * fade)), center = Offset(cx, cy), radius = r), radius = r, center = Offset(cx, cy))
            drawCircle(Color.White.copy(alpha = 0.7f * fade), radius = r, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.08f))
            drawCircle(Color.White.copy(alpha = 0.8f * fade), radius = r * 0.22f, center = Offset(cx - r * 0.38f, cy - r * 0.38f))
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.45f, endY = h))
    }
}

/** Northern lights: curtains of light rippling over a starry sky. */
@Composable
private fun BorealisSky(modifier: Modifier, intensity: Float) {
    var t = 0.3f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "borealis")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(30000, easing = LinearEasing), RepeatMode.Restart), label = "t").value
    }
    val night = mixC(Palette.Ink, Color.Black, 0.5f)
    val c1 = Palette.Mint
    val c2 = Palette.Violet
    val c3 = Palette.Sky
    val star = if (ThemeState.isLight) Palette.Text else Color.White
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        drawRect(Brush.verticalGradient(listOf(night.copy(alpha = k), mixC(night, c3, 0.12f).copy(alpha = 0.8f * k), Color.Transparent), endY = h * 0.8f))
        for (i in 0 until 60) {
            val sx = ((i * 7919) % 1000) / 1000f
            val sy = ((i * 104729) % 1000) / 1000f * 0.55f
            val tw = 0.5f + 0.5f * sin((t * 2 * PI * 6 + i * 1.7)).toFloat()
            drawCircle(star.copy(alpha = (0.25f + 0.5f * tw) * k), radius = 0.8f + (i % 3) * 0.5f, center = Offset(w * sx, h * sy))
        }
        fun curtain(color: Color, base: Float, amp: Float, speed: Float, phase: Float, height: Float) {
            val n = 48
            for (i in 0 until n) {
                val x = w * i / (n - 1)
                val wave = sin((i / (n - 1f)) * 2 * PI * 1.5 + t * 2 * PI * speed + phase).toFloat()
                val wave2 = sin((i / (n - 1f)) * 2 * PI * 3.2 - t * 2 * PI * speed * 1.3 + phase).toFloat()
                val y = h * (base + amp * wave + amp * 0.35f * wave2)
                val len = h * height * (0.7f + 0.3f * sin(i * 0.9 + t * 2 * PI * 2).toFloat())
                val a = (0.18f + 0.12f * wave2) * k
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, color.copy(alpha = a), color.copy(alpha = (a * 1.6f).coerceAtMost(1f))), startY = y - len, endY = y),
                    topLeft = Offset(x - w / n, y - len), size = androidx.compose.ui.geometry.Size(w / n * 2.2f, len),
                )
            }
        }
        curtain(c1, 0.30f, 0.05f, 1f, 0f, 0.22f)
        curtain(c2, 0.24f, 0.04f, 0.7f, 2f, 0.16f)
        curtain(c3, 0.36f, 0.03f, 1.4f, 4f, 0.12f)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.4f, endY = h))
    }
}

/** Deep sea: sunbeams through the surface, shimmering caustics and drifting particles. */
@Composable
private fun AbyssSky(modifier: Modifier, intensity: Float) {
    var t = 0.3f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "abyss")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(24000, easing = LinearEasing), RepeatMode.Restart), label = "t").value
    }
    val water = Palette.Sky
    val surface = mixC(water, Palette.Ink, 0.45f)
    val beam = water.lighter
    val particle = mixC(Palette.Coral, Color.White, 0.5f)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        drawRect(Brush.verticalGradient(listOf(surface.copy(alpha = 0.9f * k), mixC(surface, Palette.Ink, 0.5f).copy(alpha = 0.7f * k), Color.Transparent), endY = h * 0.85f))
        for (i in 0 until 7) {
            val sway = sin(t * 2 * PI * 2 + i * 1.3).toFloat()
            val x0 = w * (0.05f + i * 0.15f) + w * 0.03f * sway
            val x1 = x0 + w * (0.12f + 0.05f * sway) - w * 0.08f
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x0, 0f); lineTo(x0 + w * 0.06f, 0f); lineTo(x1 + w * 0.16f, h * 0.75f); lineTo(x1, h * 0.75f); close()
            }
            val a = (0.08f + 0.05f * sin(t * 2 * PI * 3 + i).toFloat()) * k
            drawPath(path, Brush.verticalGradient(listOf(beam.copy(alpha = a), Color.Transparent), startY = 0f, endY = h * 0.75f))
        }
        for (i in 0 until 14) {
            val cx = w * (((i * 37) % 100) / 100f) + w * 0.04f * sin(t * 2 * PI * 4 + i).toFloat()
            val cy = h * (0.03f + 0.12f * (((i * 53) % 100) / 100f))
            val r = (w * (0.05f + 0.03f * sin(t * 2 * PI * 5 + i * 2).toFloat())).coerceAtLeast(1f)
            drawCircle(Brush.radialGradient(listOf(beam.copy(alpha = 0.14f * k), Color.Transparent), center = Offset(cx, cy), radius = r), radius = r, center = Offset(cx, cy))
        }
        for (i in 0 until 26) {
            val sx = ((i * 7919) % 1000) / 1000f
            val prog = (t * (0.6f + (i % 5) * 0.2f) + ((i * 104729) % 1000) / 1000f) % 1f
            val cx = w * sx + w * 0.015f * sin(prog * 8 * PI + i).toFloat()
            val cy = h * (1.02f - prog * 1.05f)
            val fade = (1f - kotlin.math.abs(prog - 0.5f) * 2f).coerceIn(0f, 1f) * k
            if (i % 4 == 0) drawCircle(beam.copy(alpha = 0.55f * fade), radius = 3f + (i % 3) * 2f, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
            else drawCircle((if (i % 3 == 0) particle else beam).copy(alpha = 0.35f * fade), radius = 1.2f + (i % 3) * 0.6f, center = Offset(cx, cy))
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.45f, endY = h))
    }
}

/** Monsoon: rain streaking down, ripples below and the odd far-off flash of lightning. */
@Composable
private fun MonsoonSky(modifier: Modifier, intensity: Float) {
    var t = 0.3f
    var slow = 0.5f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "monsoon")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "rain").value
        slow = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(17000, easing = LinearEasing), RepeatMode.Restart), label = "flash").value
    }
    val cloud = mixC(Palette.Haze, Palette.Sky, 0.15f)
    val rain = mixC(Palette.Sky, Palette.Text, 0.5f)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        drawRect(Brush.verticalGradient(listOf(cloud.copy(alpha = 0.9f * k), mixC(cloud, Palette.Ink, 0.6f).copy(alpha = 0.7f * k), Color.Transparent), endY = h * 0.8f))
        val f = slow * 17f
        val flash = when { f in 6.0f..6.12f -> 1f; f in 6.25f..6.4f -> 0.6f; else -> 0f }
        if (flash > 0f) drawRect(Brush.verticalGradient(listOf(rain.lighter.copy(alpha = 0.22f * flash * k), Color.Transparent), endY = h * 0.6f))
        val slant = w * 0.04f
        for (layer in 0 until 3) {
            val count = 22 + layer * 12
            val len = h * (0.05f - layer * 0.012f)
            val speed = 1f + layer * 0.35f
            val a = (0.32f - layer * 0.08f) * k
            for (i in 0 until count) {
                val sx = ((i * 7919 + layer * 331) % 1000) / 1000f
                val off = ((i * 104729 + layer * 977) % 1000) / 1000f
                val p = (t * speed + off) % 1f
                val x = w * sx + slant * p
                val y = h * (p * 1.1f - 0.05f)
                drawLine(rain.copy(alpha = a), Offset(x, y), Offset(x - slant * 0.15f, y - len), strokeWidth = 1.4f - layer * 0.3f)
            }
        }
        for (i in 0 until 6) {
            val p = (t * 0.7f + i / 6f) % 1f
            val cx = w * (((i * 389) % 100) / 100f)
            val cy = h * (0.62f + 0.05f * (i % 3))
            drawOval(rain.copy(alpha = 0.28f * (1f - p) * k), topLeft = Offset(cx - w * 0.06f * p, cy - h * 0.006f * p),
                size = androidx.compose.ui.geometry.Size(w * 0.12f * p + 1f, h * 0.012f * p + 1f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.5f, endY = h))
    }
}

/** Lava lamp: warm blobs slowly rising, stretching and sinking. */
@Composable
private fun LavaSky(modifier: Modifier, intensity: Float) {
    var t = 0.3f
    if (!ThemeState.reduceMotion) {
        val tr = rememberInfiniteTransition(label = "lava")
        t = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(40000, easing = LinearEasing), RepeatMode.Restart), label = "t").value
    }
    val colors = listOf(Palette.Coral, Palette.Violet, Palette.Amber, mixC(Palette.Coral, Palette.Violet, 0.5f), mixC(Palette.Amber, Palette.Coral, 0.5f))
    val base = mixC(Palette.Ink, Palette.Coral, 0.18f)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val k = intensity.coerceIn(0f, 1f)
        drawRect(Brush.verticalGradient(listOf(base.copy(alpha = 0.9f * k), mixC(base, Palette.Ink, 0.5f).copy(alpha = 0.6f * k), Color.Transparent), endY = h * 0.85f))
        for (i in 0 until 7) {
            val c = colors[i % colors.size]
            val phase = t * 2 * PI * (1 + i % 3) + i * 1.9
            val cy = h * (0.42f - 0.32f * sin(phase).toFloat())
            val cx = w * (0.12f + 0.76f * (((i * 61) % 100) / 100f)) + w * 0.05f * sin(phase * 0.5 + i).toFloat()
            val r = w * (0.11f + 0.05f * ((i * 13) % 4))
            val stretch = 1f + 0.25f * kotlin.math.cos(phase).toFloat()
            drawOval(
                Brush.radialGradient(listOf(c.copy(alpha = 0.55f * k), c.copy(alpha = 0.25f * k), Color.Transparent), center = Offset(cx, cy), radius = r * 1.3f),
                topLeft = Offset(cx - r / stretch, cy - r * stretch), size = androidx.compose.ui.geometry.Size(2 * r / stretch, 2 * r * stretch),
            )
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.45f, endY = h))
    }
}

/** The animated background behind screens: the theme's own, or the one picked in Settings. */
@Composable
fun Aurora(modifier: Modifier = Modifier, intensity: Float = 1f) {
    if (!ThemeState.aurora) return
    @Suppress("NAME_SHADOWING") val intensity = intensity * ThemeState.glow
    when (ThemeState.backdrop) {
        Backdrop.AERO -> { AeroSky(modifier, intensity); return }
        Backdrop.VAPOR -> { VaporSky(modifier, intensity); return }
        Backdrop.BOREALIS -> { BorealisSky(modifier, intensity); return }
        Backdrop.ABYSS -> { AbyssSky(modifier, intensity); return }
        Backdrop.MONSOON -> { MonsoonSky(modifier, intensity); return }
        Backdrop.LAVA -> { LavaSky(modifier, intensity); return }
        Backdrop.NONE -> return // OLED: keep the background truly black
        Backdrop.AURORA -> Unit
    }
    GlowBlobs(modifier, intensity)
}

/** Slowly drifting glow blobs: the app's signature background. */
@Composable
private fun GlowBlobs(modifier: Modifier, intensity: Float) {
    var a = 0.35f
    var b = 0.6f
    var c = 0.2f
    if (!ThemeState.reduceMotion) {
        val t = rememberInfiniteTransition(label = "aurora")
        a = t.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing), RepeatMode.Reverse), label = "a").value
        b = t.animateFloat(0f, 1f, infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Reverse), label = "b").value
        c = t.animateFloat(0f, 1f, infiniteRepeatable(tween(23000, easing = LinearEasing), RepeatMode.Restart), label = "c").value
    }
    val glow = if (ThemeState.isLight) 0.55f else 1f
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun blob(color: Color, x: Float, y: Float, r: Float, alpha: Float) {
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = alpha * intensity * glow), Color.Transparent), center = Offset(x, y), radius = r),
                radius = r,
                center = Offset(x, y),
            )
        }
        blob(Palette.Coral, w * (0.1f + 0.55f * a), h * (0.15f + 0.25f * b), w * 0.65f, 0.42f)
        blob(Palette.Violet, w * (0.95f - 0.5f * b), h * (0.05f + 0.35f * a), w * 0.75f, 0.45f)
        blob(Palette.Mint, w * (0.5f + 0.35f * sin(c * 2 * PI).toFloat()), h * 0.55f, w * 0.45f, 0.16f)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = h * 0.35f, endY = h))
    }
}

@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(r(9)))
                .background(BrandGradient),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(12.dp)) {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * 0.15f, 0f)
                    lineTo(size.width, size.height / 2)
                    lineTo(size.width * 0.15f, size.height)
                    close()
                }
                drawPath(p, Color.White)
            }
        }
        Spacer(Modifier.width(10.dp))
        Text("torrent", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
        Text(
            "stream",
            style = MaterialTheme.typography.titleLarge.merge(
                androidx.compose.ui.text.TextStyle(brush = BrandGradientH, fontWeight = FontWeight.Black)
            ),
        )
    }
}

/** Two stable colours per title, for posters without artwork. */
fun titleColors(title: String): Pair<Color, Color> {
    val options = listOf(
        Palette.Coral to Palette.Violet, Palette.Violet to Palette.Sky, Palette.Mint to Palette.Sky,
        Palette.Amber to Palette.Coral, Palette.Sky to Palette.Violet, Palette.Coral to Palette.Amber,
    )
    return options[abs(title.hashCode()) % options.size]
}

@Composable
fun PosterImage(media: MediaEntity, modifier: Modifier = Modifier, textSize: Int = 18) {
    val (c1, c2) = titleColors(media.title)
    Box(
        modifier.background(Brush.linearGradient(listOf(c1.copy(alpha = 0.85f), c2.copy(alpha = 0.85f)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            media.title,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = textSize.sp, fontWeight = FontWeight.Black),
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            color = Color.White,
        )
        if (media.posterUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalPlatformContext.current).data(media.posterUrl).crossfade(400).build(),
                contentDescription = media.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun NetImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    if (url == null) return
    AsyncImage(
        model = ImageRequest.Builder(LocalPlatformContext.current).data(url).crossfade(500).build(),
        contentDescription = null,
        contentScale = contentScale,
        modifier = modifier,
    )
}

/** Thin gradient progress bar. */
@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.18f))
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(height)
                .clip(CircleShape)
                .background(BrandGradientH)
        )
    }
}

@Composable
fun CircleIconButton(icon: ImageVector, contentDescription: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (ThemeState.opaqueButtons) Palette.Sheet else Palette.Night.copy(alpha = 0.8f))
            .border(1.dp, Palette.Text.copy(alpha = 0.1f), CircleShape)
            .bouncyClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = Palette.Text, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun BackButton(modifier: Modifier = Modifier, onClick: () -> Unit) =
    CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", modifier, onClick)

/** Primary call-to-action with the brand gradient. */
@Composable
fun GradientButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(r(16)))
            .background(if (enabled) BrandGradientH else Brush.linearGradient(listOf(Palette.Haze, Palette.Haze)))
            .aeroGloss()
            .bouncyClickable(enabled = enabled && !loading, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                Spacer(Modifier.width(10.dp))
            } else if (icon != null) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Secondary action: glassy pill. */
@Composable
fun GhostButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(r(16)))
            .background(Palette.glass(0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.1f), RoundedCornerShape(r(16)))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            if (text.isNotEmpty()) Spacer(Modifier.width(8.dp))
        }
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.labelLarge, color = Palette.Text)
    }
}

@Composable
fun SectionCaption(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = CaptionStyle, color = Palette.TextFaint, modifier = modifier)
}

/** IMDb / Rotten Tomatoes / Metacritic / TMDB badges. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RatingBadges(media: MediaEntity, modifier: Modifier = Modifier) {
    val kinds = listOfNotNull(
        media.imdbRating?.let { "imdb" },
        media.rottenTomatoes?.let { "rt" },
        media.metacritic?.let { "mc" },
        media.tmdbRating?.let { "tmdb" },
    )
    if (kinds.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        kinds.forEachIndexed { i, kind ->
            Box(Modifier.entrance(i)) {
                when (kind) {
                    "imdb" -> Badge {
                        Box(Modifier.clip(RoundedCornerShape(r(4))).background(Color(0xFFF5C518)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                            Text("IMDb", color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.sp)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(media.imdbRating.orEmpty(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("/10", color = Palette.TextFaint, fontSize = 11.sp)
                    }
                    "rt" -> {
                        val rt = media.rottenTomatoes.orEmpty()
                        val score = rt.removeSuffix("%").toIntOrNull() ?: 0
                        Badge {
                            Text(if (score >= 60) "🍅" else "🥀", fontSize = 14.sp)
                            Spacer(Modifier.width(5.dp))
                            Text(rt, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.width(4.dp))
                            Text("Tomatometer", color = Palette.TextFaint, fontSize = 10.sp)
                        }
                    }
                    "mc" -> {
                        val mc = media.metacritic.orEmpty()
                        val score = mc.toIntOrNull() ?: 0
                        val color = when {
                            score >= 61 -> Color(0xFF66CC33)
                            score >= 40 -> Color(0xFFFFCC33)
                            else -> Color(0xFFFF0000)
                        }
                        Badge {
                            Box(Modifier.size(22.dp).clip(RoundedCornerShape(r(5))).background(color), contentAlignment = Alignment.Center) {
                                Text(mc, color = Color.Black, fontWeight = FontWeight.Black, fontSize = 11.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Metacritic", color = Palette.TextFaint, fontSize = 11.sp)
                        }
                    }
                    else -> Badge {
                        Text("TMDB", color = Color(0xFF01D277), fontWeight = FontWeight.Black, fontSize = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        Text("%.1f".format(media.tmdbRating ?: 0.0), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(r(10)))
            .background(Palette.glass(0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(10)))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** Card container used across settings and info blocks. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(22)))
            .background(Palette.Night)
            .aeroGloss(0.5f)
            .border(1.dp, when { ThemeState.isAero -> if (ThemeState.isLight) Color.White else Color.White.copy(alpha = 0.18f); ThemeState.isBlack -> Palette.Haze; else -> Palette.Text.copy(alpha = 0.07f) }, RoundedCornerShape(r(22)))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}


/** Content column for wide windows: full width up to a comfortable reading width, centred by the parent. */
fun Modifier.desktopContent(max: androidx.compose.ui.unit.Dp = 1180.dp): Modifier =
    this.widthIn(max = max).fillMaxWidth()

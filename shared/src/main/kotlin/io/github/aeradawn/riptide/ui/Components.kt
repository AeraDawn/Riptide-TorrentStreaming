package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Platform

import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.foundation.combinedClickable

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

// ---------- Shared element plumbing ----------

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Which library grid a poster was opened from. Only that grid's posters share keys with the
 * details page, so switching between tabs (Home, Shows, Movies) doesn't send every poster
 * flying across the screen; only the one you opened glides back.
 */
object PosterFlight {
    private val state = androidx.compose.runtime.mutableStateOf("")
    var from: String
        get() = state.value
        set(v) { state.value = v }
}

val LocalPosterGroup = compositionLocalOf { "" }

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
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.bouncyClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.94f,
    /** Press and hold (right-click on Windows): used to start selecting items. */
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // Remote / keyboard focus (TV, Chromebook, Windows): grow a little and draw an accent ring.
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (ThemeState.barebones) 1f else if (pressed) pressedScale else if (focused) 1.05f else 1f,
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
        .then(
            if (onLongClick == null) Modifier.clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            else Modifier.combinedClickable(interactionSource = source, indication = null, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
        )
        .then(if (onLongClick != null && Platform.isDesktop) Modifier.secondaryClick(onLongClick) else Modifier)
}

/** Right mouse button (Windows): does what press-and-hold does on a phone. */
private fun Modifier.secondaryClick(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                e.changes.forEach { it.consume() }
                action()
            }
        }
    }
}

/**
 * Entrance for list/grid items and panels, staggered by [index]: each one folds out downward from
 * its top edge (owner, 2026-12-09: fold-outs, not the old tilted card-flip fly-in; sleek, no bounce).
 * Skipped when [animate] is false.
 */
fun Modifier.entrance(index: Int, animate: Boolean = true): Modifier = composed {
    val run = animate && !ThemeState.reduceMotion
    val progress = remember { Animatable(if (run) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (run) {
            delay((index % 12) * 24L)
            progress.animateTo(1f, tween(motionMs(320), easing = FastOutSlowInEasing))
        }
    }
    graphicsLayer {
        val p = progress.value
        alpha = (p * 1.6f).coerceIn(0f, 1f)
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
        scaleY = 0.82f + 0.18f * p
        translationY = (1f - p) * 10.dp.toPx()
    }
}

/** Moving highlight for loading placeholders. */
fun Modifier.shimmer(): Modifier = composed {
    if (ThemeState.reduceMotion) return@composed this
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

/** The header wordmark folds out once per app run, after the launch intro. */
private object WordmarkState { var played = false }

/**
 * Logo + "RIPTIDE" (+ "BETA"). The letters' cap height matches the logo's height; when that's too wide
 * for the space, logo and letters shrink together so they still match. On the first showing each letter
 * folds out from its left edge, one after another, then a shine passes over the name.
 */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    val beta = io.github.aeradawn.riptide.BuildChannel.BETA
    val animate = remember { !WordmarkState.played && !ThemeState.reduceMotion }
    val fold = remember { Animatable(if (animate) 0f else 1f) }
    val shine = remember { Animatable(if (animate) 0f else 1f) }
    val letters = "RIPTIDE".length + if (beta) "BETA".length else 0
    val staggerMs = 55
    val foldMs = 420
    val totalMs = (letters - 1) * staggerMs + foldMs
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        // Wait for the launch intro (it covers the app) so the fold is actually seen.
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.snapshotFlow { LaunchIntroState.running }.first { !it }
        WordmarkState.played = true
        fold.animateTo(1f, tween(totalMs, easing = LinearEasing))
        delay(120)
        shine.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
    }
    // Per-letter progress, eased out.
    fun letter(i: Int): Float {
        val x = ((fold.value * totalMs - i * staggerMs) / foldMs).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }

    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        // Syncopate Bold: cap height 1374 of 2048 units; advances RIPTIDE 10728, BETA 7139.
        val cap = 1374f / 2048f
        val icon = 30f
        val em = icon / cap
        val natural = icon + 10f + em * 10728f / 2048f + if (beta) 8f + em * 7139f / 2048f else 0f
        val room = if (constraints.hasBoundedWidth) maxWidth.value * 0.98f else natural
        val k = (room / natural).coerceAtMost(1f)
        val density = androidx.compose.ui.platform.LocalDensity.current
        // In dp, not sp: the name is a logo and shouldn't grow with the system font size.
        val name = MaterialTheme.typography.titleLarge.copy(
            fontFamily = BrandFont, fontWeight = FontWeight.Bold,
            fontSize = with(density) { (em * k).dp.toSp() },
            // The font's own ascent/descent (titleLarge's fixed 28sp line would clip a big name).
            lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified,
            letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified,
        )
        // Caps sit above the line box's centre: nudge down so they centre on the logo.
        val nudge = (em * k * (1374f / 2f - (1556f - 426f) / 2f) / 2048f).dp

        @Composable
        fun Letters(word: String, first: Int, color: Color) {
            word.forEachIndexed { j, c ->
                Text(
                    c.toString(),
                    style = name,
                    color = color,
                    modifier = Modifier.graphicsLayer {
                        val p = letter(first + j)
                        rotationY = -90f * (1f - p)
                        alpha = p
                        cameraDistance = 14f * this.density
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            RiptideMark((icon * k).dp)
            Spacer(Modifier.width((10f * k).dp))
            Row(
                Modifier
                    .offset(y = nudge)
                    // Offscreen so the shine only lands on the letters.
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val t = shine.value
                        if (t > 0f && t < 1f) {
                            val w = size.width
                            val band = w * 0.14f
                            val cx = -band + (w + 2 * band) * t
                            drawRect(
                                Brush.linearGradient(
                                    0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.9f), 1f to Color.Transparent,
                                    start = Offset(cx - band, 0f), end = Offset(cx + band, size.height * 0.6f),
                                ),
                                blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop,
                            )
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // One gradient across the whole name: letters drawn white, then tinted in one layer.
                Row(
                    Modifier
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(BrandGradientH, blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn)
                        }
                ) { Letters("RIPTIDE", 0, Color.White) }
                if (beta) {
                    Spacer(Modifier.width((8f * k).dp))
                    // Orange, in the name's own font; no badge behind it.
                    Letters("BETA", "RIPTIDE".length, Color(0xFFFFB020))
                }
            }
        }
    }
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
fun SectionCaption(text: String, modifier: Modifier = Modifier) {
    // TextDim, not TextFaint: section headings ("Favourites", "Continue watching"…) were hard to read.
    Text(text.uppercase(), style = CaptionStyle, color = Palette.TextDim, modifier = modifier)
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

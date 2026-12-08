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

@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        RiptideMark(30.dp)
        Spacer(Modifier.width(10.dp))
        // The name in the brand font (wide, so a little smaller than titleLarge).
        val name = MaterialTheme.typography.titleLarge.copy(fontFamily = BrandFont, fontWeight = FontWeight.Bold, fontSize = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp))
        Text("RIP", style = name)
        Text("TIDE", style = name.merge(androidx.compose.ui.text.TextStyle(brush = BrandGradientH)))
        if (io.github.aeradawn.riptide.BuildChannel.BETA) {
            Spacer(Modifier.width(6.dp))
            Text(
                "BETA",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Black),
                color = Color(0xFF181820),
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFFFB020)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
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

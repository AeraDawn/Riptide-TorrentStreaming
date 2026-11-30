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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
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
fun Modifier.sharedBounds(key: String, durationMs: Int = 340): Modifier {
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
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
        label = "press",
    )
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/** Fly-in for list/grid items, staggered by [index]. Skipped when [animate] is false. */
fun Modifier.entrance(index: Int, animate: Boolean = true): Modifier = composed {
    val run = animate && !ThemeState.reduceMotion
    val progress = remember { Animatable(if (run) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (run) {
            delay((index % 12) * 40L)
            progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 180f))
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

/** Slowly drifting glow blobs: the app's signature background. */
@Composable
fun Aurora(modifier: Modifier = Modifier, intensity: Float = 1f) {
    if (!ThemeState.aurora) return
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
                .clip(RoundedCornerShape(9.dp))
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
                model = ImageRequest.Builder(LocalContext.current).data(media.posterUrl).crossfade(400).build(),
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
        model = ImageRequest.Builder(LocalContext.current).data(url).crossfade(500).build(),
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
            .background(Palette.Night.copy(alpha = 0.8f))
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
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) BrandGradientH else Brush.linearGradient(listOf(Palette.Haze, Palette.Haze)))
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
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Text.copy(alpha = 0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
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
                        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFFF5C518)).padding(horizontal = 5.dp, vertical = 1.dp)) {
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
                            Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(color), contentAlignment = Alignment.Center) {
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
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Text.copy(alpha = 0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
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
            .clip(RoundedCornerShape(22.dp))
            .background(Palette.Night)
            .border(1.dp, Palette.Text.copy(alpha = 0.07f), RoundedCornerShape(22.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}

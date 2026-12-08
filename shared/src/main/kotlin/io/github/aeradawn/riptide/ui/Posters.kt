package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.aeradawn.riptide.MediaEntity
import kotlin.math.abs

// Artwork: posters (with a lettered fallback), network images and rating badges.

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
                            Text(if (score >= 60) "🍅" else "🥀", fontSize = 14.sp, lineHeight = 14.sp)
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
    // U9: one fixed height, content centred: the 🍅 emoji and Metacritic's score box are taller
    // than plain text, so badges came out uneven and the row looked misaligned.
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(r(10)))
            .background(Palette.glass(0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(10)))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

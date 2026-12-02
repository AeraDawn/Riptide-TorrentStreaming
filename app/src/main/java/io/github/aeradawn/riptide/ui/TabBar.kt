package io.github.aeradawn.riptide.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Every bottom tab: route, label, icon. */
val AllTabs: List<Triple<String, String, ImageVector>> = listOf(
    Triple("library", "Home", Icons.Rounded.Home),
    Triple("search", "Search", Icons.Rounded.Search),
    Triple("shows", "Shows", Icons.Rounded.Tv),
    Triple("movies", "Movies", Icons.Rounded.Movie),
    Triple("anime", "Anime", Icons.Rounded.AutoAwesome),
    Triple("collection", "Library", Icons.Rounded.VideoLibrary),
    Triple("settings", "Settings", Icons.Rounded.Settings),
)

/** The tabs showing: Anime only when it's its own category (Settings → Library). */
val Tabs: List<Triple<String, String, ImageVector>>
    get() = visibleTabs(io.github.aeradawn.riptide.Settings.current)

/** Which tabs show: Library replaces Shows, Movies and Anime when it's on; Anime only as its own category. */
fun visibleTabs(s: io.github.aeradawn.riptide.AppSettings) = AllTabs.filter {
    when (it.first) {
        "shows", "movies" -> !s.combinedLibrary
        "anime" -> s.animeCategory && !s.combinedLibrary
        "collection" -> s.combinedLibrary
        else -> true
    }
}

/** Height the bar takes up above the navigation bar, so screens can leave room for it. */
val TabBarHeight = 84.dp

/** Floating pill tab bar with a gradient highlight that slides to the selected tab. */
@Composable
fun TabBar(current: String?, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    val tabs = visibleTabs(io.github.aeradawn.riptide.Settings.flow.collectAsState().value)
    val index = tabs.indexOfFirst { it.first == current }.coerceAtLeast(0)
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .shadow(18.dp, RoundedCornerShape(r(24)), clip = false)
                .clip(RoundedCornerShape(r(24)))
                .background(Palette.Night.copy(alpha = 0.97f))
                .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(24)))
                .padding(6.dp)
        ) {
            val slot = maxWidth / tabs.size
            val x by animateDpAsState(slot * index, spring(dampingRatio = 0.7f, stiffness = 608f), label = "tab")
            Box(
                Modifier
                    .offset(x = x)
                    .width(slot)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(r(18)))
                    .background(BrandGradientH)
            )
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly) {
                tabs.forEachIndexed { i, (route, label, icon) ->
                    val selected = i == index
                    val lift by animateFloatAsState(if (selected) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 800f), label = "lift")
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .bouncyClickable(pressedScale = 0.88f) { onSelect(route) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            icon,
                            label,
                            tint = if (selected) Color.White else Palette.TextDim,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    scaleX = 1f + 0.12f * lift
                                    scaleY = 1f + 0.12f * lift
                                    translationY = -2.dp.toPx() * lift
                                },
                        )
                        Text(
                            label,
                            color = if (selected) Color.White else Palette.TextDim,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }
    }
}

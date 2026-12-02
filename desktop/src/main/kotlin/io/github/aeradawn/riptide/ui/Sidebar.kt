package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Nav
import io.github.aeradawn.riptide.Screen
import io.github.aeradawn.riptide.SeedService
import io.github.aeradawn.riptide.Toasts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Full-screen toggle for the main window. */
object WindowControl {
    val fullscreen = mutableStateOf(false)
    fun toggleFullscreen() { fullscreen.value = !fullscreen.value }
}

/** "Open the add dialog" requests (Ctrl+O, the + buttons). */
object AddRequests {
    val flow = MutableStateFlow(0)
    fun open() { flow.value++ }
}

private data class NavItem(val label: String, val icon: ImageVector, val screen: Screen)

private val items = listOf(
    NavItem("Home", Icons.Rounded.Home, Screen.Tab(LibraryMode.HOME)),
    NavItem("Search", Icons.Rounded.Search, Screen.Tab(LibraryMode.SEARCH)),
    NavItem("Shows", Icons.Rounded.Tv, Screen.Tab(LibraryMode.SHOWS)),
    NavItem("Movies", Icons.Rounded.Movie, Screen.Tab(LibraryMode.MOVIES)),
    NavItem("Anime", Icons.Rounded.AutoAwesome, Screen.Tab(LibraryMode.ANIME)),
    NavItem("Library", Icons.Rounded.VideoLibrary, Screen.Tab(LibraryMode.LIBRARY)),
    NavItem("Find torrents", Icons.Rounded.TravelExplore, Screen.Find("")),
)

/** Left navigation: the phone's bottom tabs, as a desktop sidebar. Collapses to icons on narrow windows. */
@Composable
fun Sidebar(current: Screen, onSelect: (Screen) -> Unit, onAdd: () -> Unit) {
    BoxWithConstraints {
        val wide = maxWidth > 1100.dp
        val width by animateDpAsState(if (wide) 236.dp else 84.dp, tween(180), label = "sidebar")
        val root = io.github.aeradawn.riptide.Nav.stack.firstOrNull()
        Column(
            Modifier
                .width(width)
                .fillMaxHeight()
                .background(if (ThemeState.isAero) Palette.Night else Palette.Night.copy(alpha = 0.55f))
                .aeroGloss(0.25f)
                .padding(horizontal = 14.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (wide) Wordmark(Modifier.padding(start = 6.dp, bottom = 18.dp))
            else Box(Modifier.fillMaxWidth().padding(bottom = 18.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(r(11))).background(BrandGradient).aeroGloss(), contentAlignment = Alignment.Center) {
                    Text("TS", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
            // Library replaces Shows, Movies and Anime when it's on; Anime shows only as its own category.
            val st = io.github.aeradawn.riptide.Settings.flow.collectAsState().value
            items.filter {
                when (it.label) {
                    "Shows", "Movies" -> !st.combinedLibrary
                    "Anime" -> st.animeCategory && !st.combinedLibrary
                    "Library" -> st.combinedLibrary
                    else -> true
                }
            }.forEach { item ->
                SideItem(item.label, item.icon, selected = root == item.screen, wide = wide) { onSelect(item.screen) }
            }
            Spacer(Modifier.height(10.dp))
            SideItem("Settings", Icons.Rounded.Settings, selected = root is Screen.Settings, wide = wide) {
                onSelect(Screen.Settings(null))
            }
            Spacer(Modifier.weight(1f))
            val seeding by SeedService.status.collectAsState()
            seeding?.let { line ->
                if (wide) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(r(14))).background(Palette.glass(0.05f)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.CloudUpload, null, tint = Palette.Mint, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(line, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (wide) GradientButton("Add torrent", Modifier.fillMaxWidth(), icon = Icons.Rounded.Add, onClick = onAdd)
            else Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(r(16))).background(BrandGradientH).aeroGloss().bouncyClickable(onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Add, "Add torrent", tint = Color.White) }
        }
    }
}

@Composable
private fun SideItem(label: String, icon: ImageVector, selected: Boolean, wide: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) Palette.Coral.copy(alpha = 0.16f) else Color.Transparent, tween(140), label = "bg")
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(r(14)))
            .background(bg)
            .bouncyClickable(pressedScale = 0.96f, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (wide) Arrangement.Start else Arrangement.Center,
    ) {
        Icon(icon, label, tint = if (selected) Palette.Coral else Palette.TextDim, modifier = Modifier.size(22.dp))
        if (wide) {
            Spacer(Modifier.width(14.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) Palette.Text else Palette.TextDim)
        }
    }
}

/** Bottom-of-window messages (errors, "Copied", …). */
@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    val msg by Toasts.current.collectAsState()
    var visible by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(msg) {
        val m = msg ?: return@LaunchedEffect
        visible = m.second
        delay(3500)
        visible = null
    }
    AnimatedVisibility(visible != null, modifier, enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
        Text(
            visible.orEmpty(),
            color = Palette.Text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .clip(RoundedCornerShape(r(16)))
                .background(Palette.Dusk)
                .border(1.dp, Palette.Text.copy(alpha = 0.08f), RoundedCornerShape(r(16)))
                .padding(horizontal = 18.dp, vertical = 12.dp),
        )
    }
}

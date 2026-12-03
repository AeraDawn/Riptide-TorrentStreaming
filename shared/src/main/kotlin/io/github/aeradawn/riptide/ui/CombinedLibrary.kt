package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The Library tab (Settings → Library → "One Library button"): shows, movies and anime as three
 * sections side by side. Swipe sideways to move between them, or tap a section's name.
 */
@Composable
internal fun CombinedLibrary(
    onOpen: (Long) -> Unit,
    onAdd: () -> Unit,
    onDiagnostics: () -> Unit,
    onFind: (String) -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp,
) {
    // Anime gets its own section only with "Anime as its own category" on; otherwise it stays
    // in Shows and Movies like everything else.
    val anime = io.github.aeradawn.riptide.Settings.flow.collectAsState().value.animeCategory
    val pages = listOfNotNull(LibraryMode.SHOWS to "Shows", LibraryMode.MOVIES to "Movies", if (anime) LibraryMode.ANIME to "Anime" else null)
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        LibraryScreen(
            onOpen = onOpen, onAdd = onAdd, onDiagnostics = onDiagnostics, mode = pages[page].first, onFind = onFind, bottomInset = bottomInset,
            sections = {
                SectionSwitcher(pages.map { it.second }, pager.currentPage + pager.currentPageOffsetFraction) { i -> scope.launch { pager.animateScrollToPage(i) } }
            },
        )
    }
}

/** The section names as a heading; the one showing is bright, and it follows a swipe as it moves. */
@Composable
private fun SectionSwitcher(names: List<String>, position: Float, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        names.forEachIndexed { i, name ->
            val near = (1f - abs(i - position)).coerceIn(0f, 1f)
            Text(
                name,
                style = MaterialTheme.typography.displaySmall,
                color = Palette.Text.copy(alpha = 0.35f + 0.65f * near),
                modifier = Modifier
                    .graphicsLayer {
                        val k = 0.78f + 0.22f * near
                        scaleX = k; scaleY = k
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
                    }
                    .bouncyClickable { onPick(i) },
            )
        }
    }
}

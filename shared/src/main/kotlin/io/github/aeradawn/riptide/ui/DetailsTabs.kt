package io.github.aeradawn.riptide.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.MediaEntity
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.Metadata
import io.github.aeradawn.riptide.Related

/** The show page's tabs above the episode list (A8). */
internal enum class DetailsTab(val label: String) { EPISODES("Episodes"), RELATED("Related"), CAST("Cast") }

/** Opens a title found on a show page: its library page if it's in the library, else a preview page. */
internal fun openTitle(r: Metadata.SearchResult): Long =
    Library.media.value.orEmpty().firstOrNull { it.imdbId == r.id }?.id ?: io.github.aeradawn.riptide.Previews.open(r)

@Composable
internal fun DetailsTabRow(tabs: List<DetailsTab>, selected: DetailsTab, modifier: Modifier = Modifier, onSelect: (DetailsTab) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEach { t -> Chip(t.label, selected = t == selected) { onSelect(t) } }
    }
}

/** Shows and films like [m], as a row of posters. */
@Composable
internal fun RelatedTab(m: MediaEntity, modifier: Modifier = Modifier, onOpen: (Long) -> Unit) {
    var list by remember(m.imdbId) { mutableStateOf<List<Metadata.SearchResult>?>(null) }
    LaunchedEffect(m.imdbId, m.genres) { list = runCatching { Related.related(m) }.getOrDefault(emptyList()) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val l = list
        when {
            l == null -> Loading()
            l.isEmpty() -> Text("Nothing related found.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(l, key = { it.id }) { r ->
                    CatalogueTile(r, Modifier.width(if (Platform.isDesktop) 150.dp else 112.dp)) { onOpen(openTitle(r)) }
                }
            }
        }
    }
}

/** The cast: photo, actor, character. Tapping an actor (when TVmaze knows them) shows their other shows. */
@Composable
internal fun CastTab(m: MediaEntity, modifier: Modifier = Modifier, onOpen: (Long) -> Unit) {
    var list by remember(m.imdbId) { mutableStateOf<List<Related.CastMember>?>(null) }
    var open by remember(m.imdbId) { mutableStateOf<Related.CastMember?>(null) }
    LaunchedEffect(m.imdbId) { list = runCatching { Related.cast(m) }.getOrDefault(emptyList()) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val l = list
        when {
            l == null -> Loading()
            l.isEmpty() -> Text("No cast listed.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            else -> {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(l, key = { it.name }) { c ->
                        val tappable = c.tvmazeId != null
                        Column(
                            Modifier.width(92.dp).then(if (tappable) Modifier.bouncyClickable { open = if (open == c) null else c } else Modifier),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier.size(76.dp).clip(CircleShape).background(if (open == c) Palette.Coral else Palette.Night).padding(if (open == c) 2.dp else 0.dp),
                            ) {
                                NetImage(c.photoUrl, Modifier.size(76.dp).clip(CircleShape).background(Palette.Night))
                            }
                            Text(c.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            c.character?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                AnimatedVisibility(open != null) {
                    open?.let { c -> ActorWork(c, m.imdbId, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun ActorWork(c: Related.CastMember, except: String?, onOpen: (Long) -> Unit) {
    val id = c.tvmazeId ?: return
    var work by remember(id) { mutableStateOf<List<Metadata.SearchResult>?>(null) }
    LaunchedEffect(id) { work = runCatching { Related.work(id, except) }.getOrDefault(emptyList()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCaption("Also with ${c.name}")
        val w = work
        when {
            w == null -> Loading()
            w.isEmpty() -> Text("No other shows found.", color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(w, key = { it.id }) { r ->
                    CatalogueTile(r, Modifier.width(if (Platform.isDesktop) 130.dp else 100.dp)) { onOpen(openTitle(r)) }
                }
            }
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), color = Palette.Coral, strokeWidth = 2.dp)
    }
}

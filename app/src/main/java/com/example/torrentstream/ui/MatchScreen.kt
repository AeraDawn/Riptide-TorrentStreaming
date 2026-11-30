package com.example.torrentstream.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.torrentstream.Kind
import com.example.torrentstream.Library
import com.example.torrentstream.Metadata
import kotlinx.coroutines.launch

/** Manual matching: search TMDB and pick the right movie or show. */
@Composable
fun MatchScreen(mediaId: Long, onBack: () -> Unit, onMatched: (Long) -> Unit, onOpenSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(Kind.MOVIE) }
    var year by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Metadata.SearchResult>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search() {
        if (query.isBlank() || !Metadata.hasTmdb()) return
        scope.launch {
            searching = true
            error = null
            try {
                results = Metadata.search(query.trim(), kind, year.toIntOrNull())
            } catch (e: Exception) {
                error = e.message
            } finally {
                searching = false
            }
        }
    }

    LaunchedEffect(mediaId) {
        Library.dao.mediaNow(mediaId)?.let { m ->
            query = m.detectedTitle
            kind = m.kind
            year = m.year?.toString().orEmpty()
        }
        search()
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Palette.Coral,
        unfocusedBorderColor = Palette.Haze,
        cursorColor = Palette.Coral,
    )

    Column(Modifier.fillMaxSize().background(Palette.Ink).statusBarsPadding().imePadding()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text("Find the right match", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Title") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors,
                trailingIcon = { Icon(Icons.Rounded.Search, "Search", Modifier.bouncyClickable { search() }) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Movie", kind == Kind.MOVIE, Icons.Rounded.Movie) { kind = Kind.MOVIE; search() }
                Chip("Show", kind == Kind.SHOW, Icons.Rounded.Tv) { kind = Kind.SHOW; search() }
                Spacer(Modifier.weight(1f))
                OutlinedTextField(
                    value = year,
                    onValueChange = { year = it.filter(Char::isDigit).take(4) },
                    label = { Text("Year") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.width(110.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        if (!Metadata.hasTmdb()) {
            Panel(Modifier.padding(16.dp)) {
                Text("A TMDB key is needed to search", style = MaterialTheme.typography.titleSmall)
                Text("It's free. Add it in Settings → Metadata.", color = Palette.TextDim)
                GradientButton("Open settings", onClick = onOpenSettings)
            }
            return@Column
        }

        AnimatedContent(
            targetState = Triple(searching, results, error),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "results",
        ) { (busy, list, err) ->
            when {
                busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Palette.Coral)
                }
                err != null -> Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                list.isNullOrEmpty() -> Text(
                    if (list == null) "" else "No results. Try a shorter title or remove the year.",
                    color = Palette.TextDim,
                    modifier = Modifier.padding(16.dp),
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(list, key = { _, r -> "${r.kind}${r.tmdbId}" }) { i, r ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .entrance(i)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Palette.Night)
                                .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(18.dp))
                                .bouncyClickable(pressedScale = 0.97f, enabled = applying == null) {
                                    applying = r.tmdbId
                                    scope.launch {
                                        try {
                                            onMatched(Library.applyMatch(mediaId, r.tmdbId, r.kind, manual = true))
                                        } catch (e: Exception) {
                                            error = e.message
                                        } finally {
                                            applying = null
                                        }
                                    }
                                }
                                .padding(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .width(70.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Palette.Dusk)
                            ) {
                                NetImage(r.posterUrl, Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(r.year?.toString(), if (r.kind == Kind.SHOW) "Series" else "Film", r.rating?.let { "★ %.1f".format(it) }).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Palette.Coral,
                                )
                                Text(r.overview, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                            if (applying == r.tmdbId) {
                                CircularProgressIndicator(Modifier.size(20.dp).align(Alignment.CenterVertically), strokeWidth = 2.dp, color = Palette.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}

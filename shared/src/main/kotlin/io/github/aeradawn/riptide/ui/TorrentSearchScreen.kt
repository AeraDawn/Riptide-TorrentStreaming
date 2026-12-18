package io.github.aeradawn.riptide.ui

import androidx.compose.material.icons.rounded.Check
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.formatBytes
import io.github.aeradawn.riptide.search.TorrentHealth
import io.github.aeradawn.riptide.search.TorrentSearch
import kotlinx.coroutines.launch

private enum class ResultSort(val label: String) { HEALTH("Healthiest"), SEEDERS("Most seeders"), SIZE("Largest"), SMALL("Smallest"), NEWEST("Newest") }

/** Search the indexers set up in Jackett / Prowlarr and add results to the library. */
@Composable
fun TorrentSearchScreen(initialQuery: String, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<TorrentSearch.Result>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var addError by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(ResultSort.HEALTH) }
    var indexerFilter by remember { mutableStateOf<String?>(null) }
    // Results being added (spinner) and already added (check mark), by key; you can add several at once.
    val adding = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val added = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    // Opened from a show's missing episodes: search for them in several ways and label what each result holds.
    val target = remember { io.github.aeradawn.riptide.search.EpisodeFinder.claim(initialQuery) }
    var matches by remember { mutableStateOf<Map<TorrentSearch.Result, io.github.aeradawn.riptide.search.EpisodeFinder.Match>>(emptyMap()) }
    // Opened from a film's page: its IMDb id, also searched by id (F1).
    val filmId = remember { TorrentSearch.claimId(initialQuery) }
    // A search ending in a year ("Dune 2021"): hide results from other years (F1). Results naming no year stay.
    var searchedYear by remember { mutableStateOf<Int?>(null) }
    var yearOnly by remember { mutableStateOf(true) }
    // The target as searched (knows same-named shows), and a filter by kind of release.
    var searched by remember { mutableStateOf(target) }
    var packFilter by remember { mutableStateOf<io.github.aeradawn.riptide.search.EpisodeFinder.Pack?>(null) }
    var addingAll by remember { mutableStateOf(false) }
    // F3: live seeders/leechers from the results' own trackers (by info-hash), once a search is done.
    var live by remember { mutableStateOf<Map<String, TorrentHealth.Live>>(emptyMap()) }
    fun healthOf(r: TorrentSearch.Result) = TorrentHealth.of(r, TorrentHealth.hashOf(r)?.let { live[it] }, matches[r]?.episodes?.size?.takeIf { it > 1 })
    var autoDone by remember { mutableStateOf(false) }
    // Results from sites searched again after their browser check passed (kept when the main
    // search's later results arrive), and those searches.
    var extra by remember { mutableStateOf<List<TorrentSearch.Result>>(emptyList()) }
    val siteJobs = remember { mutableListOf<kotlinx.coroutines.Job>() }
    /** Adds Riptide's picks to the show the search is for. */
    fun addPicks(plan: io.github.aeradawn.riptide.search.EpisodeFinder.Plan, into: Long?) {
        if (addingAll) return
        addingAll = true
        scope.launch {
            for (r in plan.picks) {
                val key = "${r.indexer}:${r.title}"
                if (key in added || key in adding) continue
                adding += key
                try { TorrentSearch.add(r, into = into); added += key; addError = null } catch (e: Exception) { addError = "Couldn't add “${r.title}”: ${e.message ?: e}" }
                adding -= key
            }
            addingAll = false
        }
    }

    /** The finder's results plus those from sites searched again ([extra]). */
    fun withExtra(rs: List<TorrentSearch.Result>, ms: Map<TorrentSearch.Result, io.github.aeradawn.riptide.search.EpisodeFinder.Match>) {
        val t = searched
        if (extra.isEmpty() || t == null) { results = rs; matches = ms; return }
        val (all, m) = io.github.aeradawn.riptide.search.EpisodeFinder.merge(t, rs, extra)
        results = all; matches = m
    }

    fun run() {
        if (query.isBlank() || !TorrentSearch.configured) return
        searchJob?.cancel()
        siteJobs.forEach { it.cancel() }; siteJobs.clear(); extra = emptyList()
        loading = true; error = null; indexerFilter = null; packFilter = null; results = null; progress = 0 to 0; matches = emptyMap(); live = emptyMap()
        // Checks asked for by this search only (an old one isn't opened when you come back later).
        io.github.aeradawn.riptide.search.SiteSearch.needsCheck.value = emptyMap()
        val q = query
        searchedYear = if (target == null) Regex("""\b(19[0-9]{2}|20[0-9]{2})\s*$""").find(q.trim())?.groupValues?.get(1)?.toInt() else null
        if (target != null && q == initialQuery) {
            sort = ResultSort.HEALTH
            searchJob = scope.launch {
                try {
                    val (rs, ms) = io.github.aeradawn.riptide.search.EpisodeFinder.find(
                        target,
                        onPartial = { rs, ms -> scope.launch { withExtra(rs, ms) } },
                        onProgress = { d, t -> scope.launch { progress = d to t } },
                        onTarget = { t -> scope.launch { searched = t } },
                    )
                    withExtra(rs, ms)
                    // F3: live counts first (a few seconds at most), so picks go to the healthiest.
                    live = runCatching { TorrentHealth.check(ms.keys.toList()) }.getOrDefault(emptyMap())
                    // "Pick for me": add the picks now (once), without waiting to be asked.
                    val t = searched
                    if (t != null && t.auto && !autoDone) {
                        autoDone = true
                        val plan = io.github.aeradawn.riptide.search.EpisodeFinder.plan(t, ms, io.github.aeradawn.riptide.Settings.current.preferredResolution, live = live)
                        if (plan.picks.isNotEmpty()) addPicks(plan, t.mediaId)
                        else addError = "Nothing well seeded was found for these episodes. The results below are everything that turned up."
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (results.isNullOrEmpty()) error = e.message ?: e.toString() }
                loading = false
            }
            return
        }
        searchJob = scope.launch {
            // Results show as each site answers; the rest keep arriving below.
            try {
                results = TorrentSearch.search(
                    q,
                    onPartial = { rs -> scope.launch { if (rs.isNotEmpty() || results != null) results = TorrentSearch.merge(rs, extra) } },
                    onProgress = { d, t -> scope.launch { progress = d to t } },
                    imdbId = filmId?.takeIf { q == initialQuery },
                ).let { TorrentSearch.merge(it, extra) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (results.isNullOrEmpty()) error = e.message ?: e.toString() }
            loading = false
            // F3: live counts for the grades (results show at once; grades firm up after a few seconds).
            results?.takeIf { it.isNotEmpty() }?.let { rs -> live = runCatching { TorrentHealth.check(rs) }.getOrDefault(emptyMap()) }
        }
    }
    LaunchedEffect(Unit) { if (initialQuery.isNotBlank()) run() }

    /**
     * A site's browser check passed: search just that site again and add what it finds. (This
     * restarted the whole search, asking every site again.)
     */
    fun searchSiteAgain(host: String) {
        val q = query
        if (q.isBlank()) return
        siteJobs += scope.launch {
            val t = searched
            try {
                if (t != null && q == initialQuery) {
                    val rs = io.github.aeradawn.riptide.search.EpisodeFinder.find(t, onlyHost = host).first
                    extra = extra + rs
                    val (all, ms) = io.github.aeradawn.riptide.search.EpisodeFinder.merge(t, results.orEmpty(), rs)
                    results = all; matches = ms
                } else {
                    val rs = TorrentSearch.search(q, onlyHost = host)
                    extra = extra + rs
                    results = TorrentSearch.merge(results.orEmpty(), rs)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    var showLegend by remember { mutableStateOf(false) }
    if (showLegend) HealthLegend(onDismiss = { showLegend = false })
    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Aurora(Modifier.backdropArea(240.dp), intensity = 0.5f)
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Text("Find torrents", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                // Owner (12-17): "?" opens the health grade legend.
                CircleIconButton(Icons.Rounded.QuestionMark, "What the health grades mean", onClick = { showLegend = true })
                Spacer(Modifier.width(8.dp))
                CircleIconButton(Icons.Rounded.Settings, "Search settings", onClick = onOpenSettings)
            }
            // Sites whose browser check needs a person: open it (closes by itself once passed),
            // then search again.
            val checks by io.github.aeradawn.riptide.search.SiteSearch.needsCheck.collectAsState()
            var checking by remember { mutableStateOf<Pair<String, String>?>(null) }
            // Checks you closed without passing aren't opened again by themselves on this screen
            // (the chip stays, to open it when you like).
            val declined = remember { mutableStateListOf<String>() }
            // A search ran into a check the app couldn't pass: open it for you straight away.
            LaunchedEffect(checks, checking) {
                if (checking == null) checks.entries.firstOrNull { it.key !in declined }?.let { checking = it.key to it.value }
            }
            if (checks.isNotEmpty()) {
                val sites = remember { io.github.aeradawn.riptide.search.SiteSearch.sites(io.github.aeradawn.riptide.Settings.current.searchSites) }
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    checks.forEach { (host, url) ->
                        val name = sites.firstOrNull { host in it.url }?.name ?: host
                        Chip("$name needs a quick check · Open", selected = false, icon = Icons.Rounded.Security) { checking = host to url }
                    }
                }
            }
            checking?.let { (host, url) ->
                val name = remember(host) { io.github.aeradawn.riptide.search.SiteSearch.sites(io.github.aeradawn.riptide.Settings.current.searchSites).firstOrNull { host in it.url }?.name ?: host }
                CheckBrowser(url, name, onPassed = {
                    checking = null
                    io.github.aeradawn.riptide.search.SiteSearch.checkPassed(host)
                    searchSiteAgain(host)
                }, onCancel = { declined += host; checking = null })
            }
            if (target != null && query == initialQuery) {
                Text(
                    "Looking for ${target.show} · ${target.label}. Searching several ways; results holding what's missing come first." +
                        if (target.auto) " Riptide adds its picks when the search is done." else "",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp),
                )
            }
            if (!TorrentSearch.configured) {
                Column(Modifier.padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.TravelExplore, null, tint = Palette.Coral, modifier = Modifier.size(40.dp))
                    Text("No sites switched on", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Turn on or add the sites to search in Settings → Torrent search. The app searches them itself: " +
                            "any site with an RSS feed (private trackers included) or a search page with magnet links.",
                        color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium,
                    )
                    GradientButton("Open search settings", icon = Icons.Rounded.Settings, onClick = onOpenSettings)
                }
                return@Column
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Title, season, quality…") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(r(18)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { run() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze,
                    focusedContainerColor = if (ThemeState.opaqueSearch) Palette.Sheet else androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedContainerColor = if (ThemeState.opaqueSearch) Palette.Sheet else androidx.compose.ui.graphics.Color.Transparent,
                ),
                trailingIcon = {
                    Box(Modifier.padding(end = 6.dp).clip(RoundedCornerShape(r(12))).background(BrandGradientH).bouncyClickable { run() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Search", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            )
            val list = results
            if (list != null && list.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ResultSort.entries) { s -> Chip(s.label, selected = s == sort) { sort = s } }
                    item { Spacer(Modifier.width(8.dp)) }
                    // Finding a show's missing episodes: single episodes, season packs, or bigger batches.
                    if (target != null && matches.isNotEmpty()) {
                        item { Chip("Everything", selected = packFilter == null) { packFilter = null } }
                        items(io.github.aeradawn.riptide.search.EpisodeFinder.Pack.entries.filter { p -> matches.values.any { it.pack == p } }) { p ->
                            Chip("${p.label} (${matches.values.count { it.pack == p }})", selected = packFilter == p) { packFilter = if (packFilter == p) null else p }
                        }
                        item { Spacer(Modifier.width(8.dp)) }
                    }
                    searchedYear?.let { y ->
                        item { Chip("Only $y", selected = yearOnly) { yearOnly = !yearOnly } }
                        item { Spacer(Modifier.width(8.dp)) }
                    }
                    item { Chip("All sites", selected = indexerFilter == null) { indexerFilter = null } }
                    items(list.map { it.indexer }.distinct().sorted()) { ix -> Chip(ix, selected = indexerFilter == ix) { indexerFilter = ix } }
                }
            }
            if (loading && !list.isNullOrEmpty()) {
                val (d, t) = progress
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { if (t > 0) d.toFloat() / t else 0f },
                    color = Palette.Coral, trackColor = Palette.glass(0.08f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            // Cross-fade between states only, not on every batch of new results.
            val phase = when {
                loading && list.isNullOrEmpty() -> 0
                error != null -> 1
                list == null -> 2
                list.isEmpty() -> 3
                else -> 4
            }
            AnimatedContent(phase, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "results") { ph ->
                val busy = ph == 0; val err = error; val res = list
                when {
                    busy -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Palette.Coral)
                    }
                    ph == 1 && err != null -> Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
                    res == null || ph == 2 -> Text("Search your sites, then tap a result to add it to your library.", color = Palette.TextDim, modifier = Modifier.padding(20.dp))
                    res.isEmpty() || ph == 3 -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No results. Try fewer words, or check which sites are switched on in settings.", color = Palette.TextDim)
                        TorrentSearch.lastProblems.forEach { Text(it, color = Palette.Amber, style = MaterialTheme.typography.bodySmall) }
                    }
                    else -> {
                        val year = searchedYear?.takeIf { yearOnly }
                        val shown = res.filter {
                            (indexerFilter == null || it.indexer == indexerFilter) && (packFilter == null || matches[it]?.pack == packFilter) &&
                                (year == null || io.github.aeradawn.riptide.NameParser.parse(it.title).year.let { y -> y == null || kotlin.math.abs(y - year) <= 1 })
                        }.let { l ->
                            when (sort) {
                                // When finding missing episodes, the ones that hold some come first.
                                ResultSort.HEALTH -> l.sortedWith(compareByDescending<TorrentSearch.Result> { if (matches.isEmpty()) 0 else if (it in matches) 1 else 0 }.thenByDescending { healthOf(it).score }.thenByDescending { it.seeders })
                                ResultSort.SEEDERS -> l.sortedWith(compareByDescending<TorrentSearch.Result> { if (matches.isEmpty()) 0 else if (it in matches) 1 else 0 }.thenByDescending { healthOf(it).seeders })
                                ResultSort.SIZE -> l.sortedByDescending { it.size }
                                ResultSort.SMALL -> l.sortedBy { it.size }
                                ResultSort.NEWEST -> l.sortedByDescending { it.published.orEmpty() }
                            }
                        }
                        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${shown.size} result${if (shown.size == 1) "" else "s"}" + (if (loading) " so far, ${progress.first} of ${progress.second} sites answered…" else ""), style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
                                    TorrentSearch.lastProblems.forEach { Text(it, color = Palette.Amber, style = MaterialTheme.typography.bodySmall) }
                                    addError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                                    if (added.isNotEmpty()) Text("${added.size} added to your library", color = Palette.Mint, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            // Riptide's picks: good, seeded torrents that between them cover what's missing.
                            val t = searched
                            if (t != null && !loading && matches.isNotEmpty()) item {
                                val plan = remember(matches, t, live) { io.github.aeradawn.riptide.search.EpisodeFinder.plan(t, matches, io.github.aeradawn.riptide.Settings.current.preferredResolution, live = live) }
                                if (plan.picks.isNotEmpty()) PicksCard(plan, matches, ::healthOf, addingAll, plan.picks.all { "${it.indexer}:${it.title}" in added }) { addPicks(plan, t.mediaId) }
                            }
                            itemsIndexed(shown, key = { i, r -> "${r.indexer}:${r.title}:${r.magnet?.hashCode() ?: i}" }) { i, r ->
                                ResultRow(r, healthOf(r), "${r.indexer}:${r.title}" in adding, "${r.indexer}:${r.title}" in added, Modifier.entrance(i), matches[r]?.label, target != null && matches.isNotEmpty() && r !in matches) {
                                    val key = "${r.indexer}:${r.title}"
                                    if (key in adding || key in added) return@ResultRow
                                    adding += key
                                    scope.launch {
                                        try { TorrentSearch.add(r, into = searched?.mediaId); added += key; addError = null } catch (e: Exception) { addError = "Couldn't add “${r.title}”: ${e.message ?: e}" }
                                        adding -= key
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Riptide's picks for a show's missing episodes, with a button to add them all to the show. */
@Composable
private fun PicksCard(
    plan: io.github.aeradawn.riptide.search.EpisodeFinder.Plan,
    matches: Map<TorrentSearch.Result, io.github.aeradawn.riptide.search.EpisodeFinder.Match>,
    health: (TorrentSearch.Result) -> TorrentHealth.Health,
    busy: Boolean,
    done: Boolean,
    onAddAll: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(r(18))).background(Palette.Night).aeroGloss(0.3f)
            .border(1.dp, Palette.Mint.copy(alpha = 0.35f), RoundedCornerShape(r(18))).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Riptide's picks", style = MaterialTheme.typography.titleSmall)
        val n = plan.picks.size
        Text(
            "$n torrent${if (n == 1) "" else "s"} covering ${plan.covered} of ${plan.wanted} missing episode${if (plan.wanted == 1) "" else "s"}" +
                if (plan.covered < plan.wanted) ". The rest weren't found well seeded." else ".",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        plan.picks.take(8).forEach { r ->
            val q = io.github.aeradawn.riptide.search.ReleaseInfo.of(r.title).label
            Text(
                health(r).let { h -> listOfNotNull(matches[r]?.label, q.ifEmpty { null }, "Health ${h.grade}", if (h.seeders >= 0) "${h.seeders} seeders" else null) }.joinToString("  ·  "),
                style = MaterialTheme.typography.labelMedium, color = Palette.Mint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (n > 8) Text("and ${n - 8} more", style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint)
        Box(
            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(r(12))).background(BrandGradientH)
                .bouncyClickable { if (!done) onAddAll() }.padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                when { done -> "Added"; busy -> "Adding…"; n == 1 -> "Add it to the show"; else -> "Add all $n to the show" },
                color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun ResultRow(r: TorrentSearch.Result, health: TorrentHealth.Health, busy: Boolean, done: Boolean, modifier: Modifier, holds: String? = null, unrelated: Boolean = false, onAdd: () -> Unit) {
    Row(
        modifier
            .graphicsLayer { alpha = if (unrelated) 0.55f else 1f }
            .fillMaxWidth()
            .clip(RoundedCornerShape(r(18)))
            .background(Palette.Night)
            .aeroGloss(0.3f)
            .border(1.dp, Palette.Text.copy(alpha = 0.06f), RoundedCornerShape(r(18)))
            .bouncyClickable(pressedScale = 0.98f, onClick = onAdd)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val quality = remember(r.title) { io.github.aeradawn.riptide.search.ReleaseInfo.of(r.title).label }
            if (holds != null || quality.isNotEmpty()) Text(
                listOfNotNull(holds, quality.ifEmpty { null }).joinToString("  ·  "),
                style = MaterialTheme.typography.labelMedium, color = if (holds != null) Palette.Mint else Palette.TextDim,
            )
            Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.indexer, style = MaterialTheme.typography.labelMedium, color = Palette.Coral, maxLines = 1)
                if (r.size > 0) Text(formatBytes(r.size), style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
                if (health.seeders >= 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ArrowUpward, null, tint = Palette.Mint, modifier = Modifier.size(14.dp))
                    Text("${health.seeders}", style = MaterialTheme.typography.labelMedium, color = Palette.Mint)
                }
                if (r.leechers >= 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ArrowDownward, null, tint = Palette.TextFaint, modifier = Modifier.size(14.dp))
                    Text("${r.leechers.coerceAtLeast(0)}", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
                }
                publishedDay(r.published)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 1) }
            }
            // F3: why this grade (live or the site's seeders, and whether it keeps up with its size).
            // The "too slow to play" part in red (owner 12-17).
            val errorColor = MaterialTheme.colorScheme.error
            val whyText = remember(health.why, health.warn, errorColor) {
                androidx.compose.ui.text.buildAnnotatedString {
                    val w = health.warn
                    val at = if (w != null) health.why.indexOf(w) else -1
                    append(health.why)
                    if (w != null && at >= 0) addStyle(androidx.compose.ui.text.SpanStyle(color = errorColor), at, at + w.length)
                }
            }
            Text(whyText, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        // Owner (12-17): grade above the add button, letters only.
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HealthBadge(health)
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(r(12))).background(BrandGradient), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = androidx.compose.ui.graphics.Color.White, strokeWidth = 2.dp)
            else androidx.compose.animation.Crossfade(done, label = "added") { d ->
                Icon(if (d) Icons.Rounded.Check else Icons.Rounded.Add, if (d) "Added to library" else "Add to library", tint = androidx.compose.ui.graphics.Color.White)
            }
        }
        }
    }
}

/** A site's publish date as yyyy-MM-dd; some sites send Unix seconds (shown as a tall column of digits before). */
private fun publishedDay(p: String?): String? {
    val t = p?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    t.toLongOrNull()?.let { n ->
        val ms = if (n > 100_000_000_000L) n else n * 1000
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))
    }
    return t.take(10)
}

/** Owner (12-17): what the health grades mean, from the "?" button on the search screen. */
@Composable
private fun HealthLegend(onDismiss: () -> Unit) {
    val rows = listOf(
        "SS" to "Plenty of seeders, an active swarm, and fast enough for the file.",
        "S" to "Nearly as good: lots of seeders and keeps up easily.",
        "A+" to "Healthy. Should play smoothly.",
        "A" to "Good. Should play, maybe a short wait to start.",
        "B" to "Fair. Fewer seeders; may pause now and then.",
        "C" to "Weak. Likely to pause, or the swarm is slow for its size.",
        "D" to "Poor. Very few seeders; can drop out mid-play.",
        "F" to "Nobody sharing it, or far too slow for the file.",
        "?" to "The site didn't say how many seeders it has.",
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Night,
        title = { Text("Health grades") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "How likely a result is to stream well. It weighs how many seeders it has, whether they can keep up " +
                        "with the file's size, how active the swarm is, and how fast it or its release group streamed for you before.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                )
                rows.forEach { (g, text) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                            HealthBadge(TorrentHealth.Health(0.0, g, -1, false, ""))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(text, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                        HealthBadge(TorrentHealth.Health(0.0, "A", -1, true, ""))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("Dot: seeders checked live just now (public sites only), not the site's own count.", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "too slow to play",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    "Shown in red under a result when its peers probably can't send data as fast as the video plays. " +
                        "Expect stalls; pick a smaller file or one with more seeders.",
                    color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Got it", color = Palette.Coral) } },
    )
}

/** F3: the result's health grade (SS best … F worst, ? unknown): solid letters in the brand font (gold for SS/S)
 *  (gold ones with a shine passing over them), no box. */
@Composable
private fun HealthBadge(h: TorrentHealth.Health) {
    val i = TorrentHealth.GRADES.indexOf(h.grade)
    val gold = h.grade == "SS" || h.grade == "S"
    val color = when {
        gold -> GoldMid
        i < 0 -> Palette.TextFaint
        i <= 4 -> Palette.Sky // A+, A, B (owner 12-17)
        i <= 5 -> Palette.Amber // C
        else -> Palette.Coral
    }
    // Owner (12-17): solid letters; SS/S gold with a soft shine band passing over them only
    // (SrcAtop in its own layer). The band starts and ends fully off the letters, then rests, so
    // the loop has no visible jump. Still with Reduce motion or Barebones on.
    val pass = if (gold && !ThemeState.reduceMotion) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "shine").animateFloat(
            0f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(1400, delayMillis = 1800, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            ),
            label = "pass",
        ).value
    } else -1f
    val style = MaterialTheme.typography.titleLarge.copy(
        fontFamily = BrandFont, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = color,
    )
    Box(
        Modifier.widthIn(min = 40.dp)
            .semantics { contentDescription = "Health ${h.grade}" + if (h.live) ", checked live" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            h.grade, style = style, maxLines = 1, softWrap = false,
            modifier = Modifier
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (pass < 0f) return@drawWithContent
                    val band = size.width * 0.6f
                    // From fully left of the letters to fully right of them.
                    val x = -band + (size.width + 2 * band) * pass
                    val clear = androidx.compose.ui.graphics.Color.White.copy(alpha = 0f)
                    drawRect(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            0f to clear, 0.5f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), 1f to clear,
                            start = androidx.compose.ui.geometry.Offset(x - band / 2, 0f),
                            end = androidx.compose.ui.geometry.Offset(x + band / 2, size.height * 0.35f),
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop,
                    )
                },
        )
        // Dot: counts checked live (F3).
        if (h.live) Box(Modifier.align(Alignment.TopEnd).size(5.dp).clip(RoundedCornerShape(50)).background(color))
    }
}

private val GoldMid = androidx.compose.ui.graphics.Color(0xFFE6B422)

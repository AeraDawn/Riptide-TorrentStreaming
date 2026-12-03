package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Platform

import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.material.icons.rounded.Login
import androidx.compose.runtime.collectAsState

import androidx.compose.material.icons.rounded.Public

import androidx.compose.material.icons.rounded.Settings

import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TouchApp

import androidx.compose.material.icons.rounded.Add

import androidx.compose.runtime.LaunchedEffect

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Settings

// Settings for torrent search: Jackett/Prowlarr sites, sites searched directly, and the site editor.

/** Lists the sites set up in Jackett/Prowlarr (using the unsaved address/key) with on/off switches. */
@Composable
internal fun SearchSites(s: AppSettings, onChange: (AppSettings) -> Unit) {
    var sites by remember { mutableStateOf<List<io.github.aeradawn.riptide.search.TorrentSearch.Indexer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun load() {
        loading = true; error = null
        scope.launch {
            val saved = Settings.current
            try {
                // Try the address/key as typed, without saving them yet.
                Settings.preview(s)
                sites = io.github.aeradawn.riptide.search.TorrentSearch.indexers()
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                Settings.preview(saved)
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { if (s.searchUrl.isNotBlank() && s.searchApiKey.isNotBlank()) load() }
    val off = s.searchDisabled.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    GhostButton(if (loading) "Connecting…" else if (sites == null) "Connect & list sites" else "Refresh list", Icons.Rounded.Sync, Modifier.fillMaxWidth()) { load() }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    sites?.let { list ->
        if (list.isEmpty()) Hint("No sites are set up yet. Add some in Jackett/Prowlarr first.")
        list.forEach { site ->
            Toggle(site.name, if (site.private) "Private tracker" else "Public site", site.id !in off) { on ->
                val next = if (on) off - site.id else off + site.id
                onChange(s.copy(searchDisabled = next.joinToString(",")))
            }
        }
    }
}

/** The sites searched directly: on/off switches, edit, delete, add. */
@Composable
internal fun SiteList(s: AppSettings, onChange: (AppSettings) -> Unit) {
    val sites = io.github.aeradawn.riptide.search.SiteSearch.sites(s.searchSites)
    var editing by remember { mutableStateOf<io.github.aeradawn.riptide.search.SiteSearch.Site?>(null) }
    // Site changes are saved straight away (not only with the page's Save), so a site added
    // here is kept even when leaving settings without saving the rest.
    fun save(list: List<io.github.aeradawn.riptide.search.SiteSearch.Site>) {
        val encoded = io.github.aeradawn.riptide.search.SiteSearch.encode(list)
        onChange(s.copy(searchSites = encoded))
        io.github.aeradawn.riptide.Settings.update { it.copy(searchSites = encoded) }
    }
    fun move(index: Int, by: Int) {
        val to = index + by
        if (to !in sites.indices) return
        save(sites.toMutableList().apply { add(to, removeAt(index)) })
    }
    if (sites.size > 1) Hint("Sites are searched in this order: when the same torrent is on several sites, the higher one is used, and it comes first among equals. Use the arrows to reorder.")
    sites.forEachIndexed { index, site ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Cog on the left opens the site's settings (the built-in Internet Archive has none).
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .then(if (site.type != "ARCHIVE") Modifier.background(Palette.glass(0.07f)).bouncyClickable { editing = site } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (site.type == "ARCHIVE") Icons.Rounded.Public else Icons.Rounded.Settings,
                    if (site.type == "ARCHIVE") null else "Edit ${site.name}",
                    tint = if (site.type == "ARCHIVE") Palette.TextFaint else Palette.TextDim,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                Toggle(site.name, when (site.type) {
                    "ARCHIVE" -> "Built in · public-domain films and shows"
                    "RSS" -> "RSS feed"
                    "JSON" -> "Search API"
                    "DETAILS" -> "Search page + detail pages"
                    "JS" -> "Search page (read with a browser engine)"
                    "LIST" -> "List of torrents (searched by name)"
                    "DEF" -> "Community site description" + (site.definition.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
                    "PICKED" -> "Results pointed out by you"
                    else -> "Search page with magnet links"
                } + if (site.cookie.isNotBlank()) " · logged in" else "", site.enabled) { on ->
                    save(sites.map { if (it.id == site.id) it.copy(enabled = on) else it })
                }
            }
            if (sites.size > 1) Column(Modifier.padding(start = 6.dp)) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp, "Move ${site.name} up",
                    tint = if (index > 0) Palette.TextDim else Palette.TextFaint.copy(alpha = 0.3f),
                    modifier = Modifier.size(26.dp).clip(CircleShape).bouncyClickable(enabled = index > 0) { move(index, -1) },
                )
                Icon(
                    Icons.Rounded.KeyboardArrowDown, "Move ${site.name} down",
                    tint = if (index < sites.lastIndex) Palette.TextDim else Palette.TextFaint.copy(alpha = 0.3f),
                    modifier = Modifier.size(26.dp).clip(CircleShape).bouncyClickable(enabled = index < sites.lastIndex) { move(index, 1) },
                )
            }
        }
    }
    var catalog by remember { mutableStateOf(false) }
    GradientButton("Choose from the community list", Modifier.fillMaxWidth(), icon = Icons.Rounded.Public) { catalog = true }
    if (catalog) SiteCatalog(onAdd = { site -> save(sites + site); catalog = false }, onDismiss = { catalog = false })
    GhostButton("Add another site", Icons.Rounded.Add, Modifier.fillMaxWidth()) {
        editing = io.github.aeradawn.riptide.search.SiteSearch.Site(java.util.UUID.randomUUID().toString().take(8), "", "RSS", "")
    }
    editing?.let { site ->
        SiteEditor(
            site,
            isNew = sites.none { it.id == site.id },
            onSave = { edited ->
                save(if (sites.any { it.id == edited.id }) sites.map { if (it.id == edited.id) edited else it } else sites + edited)
                editing = null
            },
            onDelete = { save(sites.filter { it.id != site.id }); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
internal fun SiteEditor(
    site: io.github.aeradawn.riptide.search.SiteSearch.Site,
    isNew: Boolean,
    onSave: (io.github.aeradawn.riptide.search.SiteSearch.Site) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(site.name) }
    var type by remember { mutableStateOf(site.type) }
    var url by remember { mutableStateOf(site.url) }
    var pattern by remember { mutableStateOf(site.detailPattern) }
    var cookie by remember { mutableStateOf(site.cookie) }
    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral)
    var address by remember { mutableStateOf("") }
    var testWord by remember { mutableStateOf("1080p") }
    var detecting by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }
    var found by remember { mutableStateOf<Int?>(null) }
    var requests by remember { mutableStateOf<List<String>>(emptyList()) }
    var showRequests by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(!isNew) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Sheet,
        title = { Text(if (isNew) "Add a site" else "Edit ${site.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Automatic setup: paste the site's address, the app finds its feed or search.
                Label("Set up automatically")
                KeyField("Cookie (optional, for logged-in sites)", cookie) { cookie = it }
                var loginAt by remember { mutableStateOf<String?>(null) }
                val loginBase = (address.ifBlank { url }).let { a ->
                    runCatching { java.net.URL(if (a.startsWith("http")) a else "https://$a").let { "${it.protocol}://${it.host}/" } }.getOrNull()
                }
                if (LoginBrowserAvailable) {
                    GhostButton("Log in here to get the cookie", Icons.Rounded.Login, Modifier.fillMaxWidth()) {
                        loginAt = loginBase
                    }
                    if (loginBase == null) Hint("Enter the site address above first.")
                }
                loginAt?.let { start ->
                    LoginBrowser(start, onDone = { c -> if (c.isNotBlank()) cookie = c; loginAt = null }, onCancel = { loginAt = null })
                }
                CookieHelp()
                Hint("Enter the site's address, or paste the address of a search results page from your browser (search for something on the site, then copy the address).")
                androidx.compose.material3.OutlinedTextField(address, { address = it.trim() }, label = { Text("Site address") },
                    placeholder = { Text("example.org") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(testWord, { testWord = it }, label = { Text("Test search word") },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                var detectJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                GradientButton(if (detecting) "Looking…" else "Find search & test it", Modifier.fillMaxWidth(), icon = Icons.Rounded.Search,
                    enabled = address.isNotBlank() && testWord.isNotBlank() && !detecting, loading = detecting) {
                    detecting = true; report = emptyList(); found = null
                    detectJob = scope.launch {
                        val d = io.github.aeradawn.riptide.search.SiteSearch.detect(address, testWord.trim(), cookie)
                        report = d.log
                        requests = d.requests
                        found = d.results
                        d.site?.let { site ->
                            name = site.name; type = site.type; url = site.url; pattern = site.detailPattern
                        }
                        manual = true
                        detecting = false
                    }
                }
                // The site's browser check stopped the setup: pass it in a small window (closes by
                // itself), then set up again.
                val checks by io.github.aeradawn.riptide.search.SiteSearch.needsCheck.collectAsState()
                val checkHost = checks.keys.firstOrNull { h -> address.isNotBlank() && (h.removePrefix("www.") in address || address.removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.") in h) }
                var checkOpen by remember { mutableStateOf(false) }
                if (!detecting && checkHost != null && LoginBrowserAvailable) {
                    GhostButton("Pass the site's check, then try again", Icons.Rounded.Login, Modifier.fillMaxWidth()) { checkOpen = true }
                }
                if (checkOpen && checkHost != null) {
                    CheckBrowser(checks[checkHost]!!, checkHost, onPassed = {
                        checkOpen = false
                        io.github.aeradawn.riptide.search.SiteSearch.checkPassed(checkHost)
                        detecting = true; report = emptyList(); found = null
                        detectJob = scope.launch {
                            val d = io.github.aeradawn.riptide.search.SiteSearch.detect(address, testWord.trim(), cookie)
                            report = d.log; requests = d.requests; found = d.results
                            d.site?.let { site -> name = site.name; type = site.type; url = site.url; pattern = site.detailPattern }
                            manual = true
                            detecting = false
                        }
                    }, onCancel = { checkOpen = false })
                }
                if (detecting && detectJob != null) {
                    GhostButton("Stop looking", Icons.Rounded.Close, Modifier.fillMaxWidth()) {
                        detectJob?.cancel(); detectJob = null
                        detecting = false
                        report = listOf("Stopped. Try “Or point at a result on the site” below, or sign in to the site first if it asks you to.")
                    }
                }
                // Sites no automatic setup gets right: show it a result.
                var pickAt by remember { mutableStateOf<String?>(null) }
                GhostButton("Or point at a result on the site", Icons.Rounded.TouchApp, Modifier.fillMaxWidth()) {
                    pickAt = address.ifBlank { url }.let { a -> if (a.startsWith("http")) a else "https://$a" }.substringBefore("{query}")
                }
                pickAt?.let { start ->
                    ResultPicker(start, testWord.trim()) { json ->
                        pickAt = null
                        if (json == null) return@ResultPicker
                        detecting = true
                        scope.launch {
                            val spec = io.github.aeradawn.riptide.search.Picked.Spec.from(json)
                            val tpl = spec?.let { io.github.aeradawn.riptide.search.SiteDetector.templated(it.pageUrl, testWord.trim()) }
                            if (spec == null || tpl == null || "{query}" !in tpl) {
                                report = listOf("Search the site for “${testWord.trim()}” first, then pick a result on the results page (the address needs your search in it).")
                                found = 0
                            } else {
                                val nm = runCatching { java.net.URL(tpl).host.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() } }.getOrDefault("Site")
                                var picked = io.github.aeradawn.riptide.search.SiteSearch.Site(site.id, nm, "PICKED", tpl, io.github.aeradawn.riptide.search.Picked.pattern(spec, false), cookie)
                                var n = runCatching { io.github.aeradawn.riptide.search.SiteSearch.search(picked, testWord.trim()).size }.getOrDefault(0)
                                if (n == 0 && io.github.aeradawn.riptide.search.WebRenderer.available) {
                                    val js = picked.copy(detailPattern = io.github.aeradawn.riptide.search.Picked.pattern(spec, true))
                                    val nj = runCatching { io.github.aeradawn.riptide.search.SiteSearch.search(js, testWord.trim()).size }.getOrDefault(0)
                                    if (nj > 0) { picked = js; n = nj }
                                }
                                name = picked.name; type = picked.type; url = picked.url; pattern = picked.detailPattern
                                report = listOf(
                                    "You picked “${spec.sample}” (${spec.rows} results like it on that page).",
                                    if (n > 0) "Test search found $n result${if (n == 1) "" else "s"} read that way." else "Results were picked, but reading them again found no magnet or .torrent links; you can still save it and try.",
                                )
                                found = n
                                manual = true
                            }
                            detecting = false
                        }
                    }
                }
                Hint("Private tracker? Paste the RSS or Torznab feed address from its RSS page (it contains your key) as the site address: it needs no cookie and doesn't expire.")
                report.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = if (found != null && found!! > 0 && it == report.last()) Palette.Mint else Palette.TextDim) }
                if (requests.isNotEmpty()) {
                    LinkText(if (showRequests) "Hide diagnostics" else "Show diagnostics (${requests.size} requests)") { showRequests = !showRequests }
                    if (showRequests) {
                        val all = (report + "" + requests).joinToString("\n")
                        LinkText("Copy diagnostics") { Platform.copy(all) }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(r(10))).background(Palette.glass(0.05f)).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            requests.take(120).forEach {
                                Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = Palette.TextDim)
                            }
                        }
                    }
                }
                if (!manual) {
                    LinkText("Or set it up by hand") { manual = true }
                    return@Column
                }
                Label(if (found != null && found!! > 0) "Found: check and save" else "Site details")
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                Choice(listOf("RSS" to "RSS feed", "JSON" to "Search API", "PAGE" to "Search page", "JS" to "Page (JavaScript)", "DETAILS" to "Page + details", "LIST" to "Torrent list"), type) { type = it }
                Hint(
                    when (type) {
                        "RSS" -> "The site's RSS search feed. Put {query} where the search words go. Private trackers usually include your key in the feed address (copy it from the site's RSS page)."
                        "JSON" -> "A search address that answers with JSON (what many modern sites use behind the scenes), with {query} for the words. Titles, sizes, seeders and magnets or info-hashes are picked up automatically."
                        "LIST" -> "A page that lists torrents, for sites without a search: the app reads the list and keeps the ones whose names match your search. No {query} needed."
                        "JS" -> "A search results page that's built by JavaScript, with {query} where the words go. It's loaded in a browser engine (slower than a plain page), which also gets past Cloudflare-style checks."
                        "DETAILS" -> "The search results page, with {query} for the words, plus a pattern that links to each result's page (for example /torrent/\\d+/). The app opens those pages to find the magnet or .torrent."
                        else -> "The search results page, with {query} where the words go. Results need magnet links on that page."
                    }
                )
                androidx.compose.material3.OutlinedTextField(url, { url = it.trim() }, label = { Text("Search address") },
                    placeholder = { Text("https://example.org/search?q={query}") }, singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                if (type == "DETAILS") {
                    androidx.compose.material3.OutlinedTextField(pattern, { pattern = it }, label = { Text("Result link pattern (regex)") },
                        singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth())
                }
                if (!isNew) LinkText("Delete this site") { onDelete() }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = name.isNotBlank() && url.startsWith("http") && ("{query}" in url || type == "LIST"),
                onClick = { onSave(site.copy(name = name.trim(), type = type, url = url, detailPattern = pattern.trim(), cookie = cookie.trim())) },
            ) { Text("Save", color = Palette.Coral) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextDim) } },
    )
}

/** Step-by-step help for copying a site's login cookie (collapsed until asked for). */
@Composable
internal fun CookieHelp() {
    var open by remember { mutableStateOf(false) }
    LinkText(if (open) "Hide cookie help" else "How do I get my cookie?") { open = !open }
    if (!open) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(r(14))).background(Palette.glass(0.05f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("A cookie lets the app search a private tracker as you, while you're logged in.", style = MaterialTheme.typography.bodySmall, color = Palette.Text)
        Text("Tip: if the tracker offers an RSS feed with your key in it (many private trackers do), use that instead: no cookie needed, and it doesn't expire.", style = MaterialTheme.typography.bodySmall, color = Palette.Amber)
        Text("On a computer (Chrome, Edge or Firefox):", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        listOf(
            "Log in to the tracker and open its search or browse page.",
            "Press F12 to open the developer tools, then choose the Network tab.",
            "Press F5 to reload the page. Click the first entry in the list (the page itself).",
            "Under Request Headers, find the line called \"cookie\". Right-click its value → Copy value.",
            "Paste it into the Cookie box here. It looks like uid=12345; pass=abc123…",
        ).forEachIndexed { i, t -> Text("${i + 1}. $t", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
        Text(if (LoginBrowserAvailable) "In Riptide (easiest):" else "On a phone:", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
        Text(
            when {
                LoginBrowserAvailable && io.github.aeradawn.riptide.Platform.isDesktop ->
                    "Click \"Log in here to get the cookie\". A separate Edge/Chrome window opens: log in to the site there (and pass any " +
                        "\"verify you are human\" check), then press \"Use this login\". The app copies the cookie for you."
                LoginBrowserAvailable -> "Tap \"Log in here to get the cookie\", log in to the site in the page that opens, then tap \"Use this login\". " +
                    "The app copies the cookie for you."
                else -> "Mobile browsers hide cookies. The easiest way is to copy it on a computer as above and send it to yourself " +
                    "(for example in a note or email to yourself), then paste it here."
            },
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text(
            "Keep it private: anyone with this cookie can use your account. It stops working when you log out of the site or it expires; just copy a fresh one.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint,
        )
    }
}

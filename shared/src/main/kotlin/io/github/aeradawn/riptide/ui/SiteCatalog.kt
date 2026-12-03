package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.Settings
import io.github.aeradawn.riptide.search.Definitions
import io.github.aeradawn.riptide.search.SiteSearch
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Pick a site from the community's list (the definitions Jackett and Prowlarr use), then fill
 * in what it needs (nothing, for most public sites) and test it.
 */
@Composable
internal fun SiteCatalog(onAdd: (SiteSearch.Site) -> Unit, onDismiss: () -> Unit) {
    var entries by remember { mutableStateOf<List<Definitions.Entry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("public") }
    var chosen by remember { mutableStateOf<Definitions.Entry?>(null) }
    LaunchedEffect(Unit) {
        runCatching { Definitions.all() }.onSuccess { entries = it }.onFailure { error = it.message ?: "Couldn't load the site list" }
    }
    val hideAdult = Settings.current.hideAdult
    chosen?.let { e ->
        DefinitionSetup(e, onAdd = { onAdd(it); chosen = null }, onBack = { chosen = null })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Sheet,
        title = { Text("Choose a site") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Hint("Site descriptions kept up to date by the Jackett and Prowlarr communities: pick one and it works as they've written it. Downloaded from github.com/Prowlarr/Indexers.")
                OutlinedTextField(
                    filter, { filter = it }, label = { Text("Search sites") }, singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
                    modifier = Modifier.fillMaxWidth(),
                )
                Choice(listOf("public" to "Public", "private" to "Private", "all" to "All"), kind) { kind = it }
                when {
                    error != null -> Text(error!!, color = Palette.Amber, style = MaterialTheme.typography.bodySmall)
                    entries == null -> Hint("Downloading the site list…")
                    else -> {
                        val shown = entries!!.filter { e ->
                            (!hideAdult || !e.adult) &&
                                (kind == "all" || (kind == "public" && e.type == "public") || (kind == "private" && e.type != "public")) &&
                                (filter.isBlank() || e.name.contains(filter.trim(), true) || e.description.contains(filter.trim(), true) || e.links.any { it.contains(filter.trim(), true) })
                        }
                        Text("${shown.size} site${if (shown.size == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint)
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(shown, key = { it.id }) { e ->
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(r(12))).background(Palette.glass(0.05f))
                                        .bouncyClickable(pressedScale = 0.98f) { chosen = e }.padding(10.dp),
                                ) {
                                    Row {
                                        Text(e.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(e.type.replace('-', ' '), style = MaterialTheme.typography.labelSmall, color = if (e.type == "public") Palette.Mint else Palette.Amber)
                                    }
                                    if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Palette.TextDim) } },
    )
}

/** The chosen site's settings (login, API key, options), a test search, and Add. */
@Composable
private fun DefinitionSetup(entry: Definitions.Entry, onAdd: (SiteSearch.Site) -> Unit, onBack: () -> Unit) {
    val settings = remember(entry.id) { runCatching { Definitions.settings(entry.id) }.getOrDefault(emptyList()) }
    val values = remember(entry.id) { mutableStateMapOf<String, String>().apply { settings.forEach { put(it.name, it.default?.toString().orEmpty()) } } }
    var link by remember { mutableStateOf(entry.links.firstOrNull().orEmpty()) }
    var cookie by remember { mutableStateOf("") }
    var testWord by remember { mutableStateOf("1080p") }
    var testing by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    var worked by remember { mutableStateOf(false) }
    var loginAt by remember { mutableStateOf<String?>(null) }
    var checkAt by remember { mutableStateOf<String?>(null) }
    var checkOffered by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral)
    fun site() = SiteSearch.Site(
        java.util.UUID.randomUUID().toString().take(8), entry.name, "DEF", link.trim(),
        cookie = cookie.trim(), definition = entry.id,
        config = JSONObject().apply {
            settings.forEach { s -> values[s.name]?.let { v -> put(s.name, if (s.type == "checkbox") v == "true" else v) } }
            if (cookie.isNotBlank() && settings.any { it.name == "cookie" }) put("cookie", cookie.trim())
        }.toString(),
    )
    fun runTest() {
        testing = true; report = null
        scope.launch {
            // Bounded: a site behind a browser check (Cloudflare) or blocked on this
            // network never answers, and the test used to spin forever.
            val r = runCatching { io.github.aeradawn.riptide.search.waitAtMost(45_000) { SiteSearch.search(site(), testWord.trim()) } ?: error("timeout") }
            val host = runCatching { java.net.URL(link.trim()).host }.getOrDefault("")
            report = r.fold(
                { list ->
                    if (list.isNotEmpty()) "Found ${list.size} result${if (list.size == 1) "" else "s"}, e.g. ${list.first().title}"
                    else if (host in SiteSearch.needsCheck.value) "The site showed a browser check the app couldn't pass on its own: tap “Pass the site's check”."
                    else "No results for “$testWord” (the site may need you logged in, or try another word)."
                },
                { e ->
                    if (e.message == "timeout") "The site didn't answer within 45 seconds. It may be blocked on this network (try another of its addresses), " +
                        "or showing a browser check: tap “Pass the site's check”, then it tests again."
                    else "Didn't work: ${e.message}"
                },
            )
            worked = r.getOrNull()?.isNotEmpty() == true
            testing = false
            // Stopped by a check the app couldn't pass: open it for you (once; the button stays).
            if (!worked && host in SiteSearch.needsCheck.value && !checkOffered && LoginBrowserAvailable) { checkOffered = true; checkAt = link.trim() }
        }
    }
    loginAt?.let { start -> LoginBrowser(start, onDone = { c -> if (c.isNotBlank()) cookie = c; loginAt = null }, onCancel = { loginAt = null }) }
    checkAt?.let { start ->
        CheckBrowser(start, entry.name, onPassed = {
            checkAt = null
            runCatching { java.net.URL(start).host }.getOrNull()?.let { SiteSearch.checkPassed(it) }
            runTest()
        }, onCancel = { checkAt = null })
    }
    AlertDialog(
        onDismissRequest = onBack,
        containerColor = Palette.Sheet,
        title = { Text(entry.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entry.description.isNotBlank()) Hint(entry.description)
                OutlinedTextField(link, { link = it.trim() }, label = { Text("Address") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
                if (entry.links.size > 1) Hint("Other addresses for this site: ${entry.links.drop(1).joinToString(", ")}")
                settings.forEach { s ->
                    when {
                        s.type == "info" || s.name.startsWith("info") -> Unit // long explanations meant for Prowlarr
                        s.type == "checkbox" -> Toggle(s.label, "", values[s.name] == "true") { values[s.name] = it.toString() }
                        s.type == "select" && s.options.isNotEmpty() -> {
                            Label(s.label)
                            Choice(s.options.entries.take(8).map { it.key to it.value }, values[s.name].orEmpty()) { values[s.name] = it }
                        }
                        s.type == "password" || s.name in setOf("apikey", "passkey", "cookie", "pid", "rsskey") ->
                            KeyField(s.label, if (s.name == "cookie") cookie else values[s.name].orEmpty()) { v -> if (s.name == "cookie") cookie = v else values[s.name] = v }
                        else -> OutlinedTextField(values[s.name].orEmpty(), { values[s.name] = it }, label = { Text(s.label) }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (LoginBrowserAvailable) {
                    // Public sites too: one behind a browser check (Cloudflare) needs it passed
                    // once in the app's browser; its cookie is then used for searches.
                    if (entry.type != "public") GhostButton("Log in here to get the cookie", Icons.Rounded.Login, Modifier.fillMaxWidth()) { loginAt = link.ifBlank { null } }
                    // Just the browser check: a small window that closes by itself once it's passed.
                    GhostButton("Pass the site's check", Icons.Rounded.Login, Modifier.fillMaxWidth()) { checkAt = link.ifBlank { null } }
                }
                OutlinedTextField(testWord, { testWord = it }, label = { Text("Test search word") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
                GradientButton(if (testing) "Searching…" else "Test", Modifier.fillMaxWidth(), icon = Icons.Rounded.Search, enabled = !testing && link.startsWith("http"), loading = testing) { runTest() }
                report?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (worked) Palette.Mint else Palette.Amber) }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(site()) }, enabled = link.startsWith("http")) { Text("Add", color = Palette.Coral) } },
        dismissButton = { TextButton(onClick = onBack) { Text("Back", color = Palette.TextDim) } },
    )
}

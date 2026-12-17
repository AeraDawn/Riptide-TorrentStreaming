package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Settings

import io.github.aeradawn.riptide.Platform

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.material.icons.rounded.Add

import kotlinx.coroutines.launch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Encryption
import io.github.aeradawn.riptide.Library
import io.github.aeradawn.riptide.TorrentEngine
import io.github.aeradawn.riptide.formatBytes

// Settings pages for torrents: Streaming, Network (with Proxy), Seeding and Torrent search (split from SettingsSections.kt).

/** Torrent options (U10): the torrent settings, each former page a submenu (Network stays its own page). */
@Composable
internal fun TorrentSettings(d: SettingsDraft) {
    val s = d.state.value
    Sub(d, SUB_STREAMING, SettingsSection.STREAMING.summary(s)) { StreamingSettings(d) }
    Sub(d, SUB_SEEDING, SettingsSection.SEEDING.summary(s)) { SeedingSettings(d) }
    Sub(d, SUB_SEARCH, SettingsSection.SEARCH.summary(s)) { SearchSettings(d) }
}

@Composable
internal fun StreamingSettings(d: SettingsDraft) {
    var s by d.state
    Group("Streaming") {
        Steps("Read-ahead", listOf(4, 8, 16, 32, 64, 128), s.readaheadMb, { "$it MB" }) { s = s.copy(readaheadMb = it) }
        Hint("How much of the video ahead of you is fetched urgently. Raise it if playback stutters on fast connections.")
        Toggle("Download in order", "Fetches the video from start to end, best for streaming.", s.sequential) { s = s.copy(sequential = it) }
        Toggle("Fetch the start and end first", "Most video files keep their index there, so playback starts faster.", s.prioritizeEdges) { s = s.copy(prioritizeEdges = it) }
        if (!Platform.isDesktop) Toggle("Wi-Fi only", "Pauses downloading and seeding on mobile data.", s.wifiOnly) { s = s.copy(wifiOnly = it) }
    }
    Group("Faster starts and seeks") {
        Toggle(
            "Warm up what you'll play next",
            "Opening a show's or film's page, or the home screen with something in Continue watching, connects to the peers of what you'd play next and fetches the bytes it starts with (and where you left off), so pressing play doesn't wait for the swarm to wake up. Wi-Fi only, about 10 MB each.",
            s.warmUp,
        ) { s = s.copy(warmUp = it) }
        Toggle(
            "Play pieces as they arrive",
            "Plays the parts of a piece already downloaded instead of waiting for all of it. Much faster with torrents that use big pieces; a rare bad block from a peer can show as a brief glitch.",
            s.partialPieces,
        ) { s = s.copy(partialPieces = it) }
        Toggle(
            "Ask peers for what's playing",
            "When the player is waiting, asks the fastest peers for exactly the parts it needs next instead of letting them send a piece from its start. Mostly helps starting and seeking in torrents with big pieces.",
            s.blockRequests,
        ) { s = s.copy(blockRequests = it) }
        Toggle(
            "Skip re-checking downloaded files",
            "Remembers what's already downloaded, so torrents you've watched from start straight away after the app restarts instead of checking every piece on disk first.",
            s.resumeData,
        ) { s = s.copy(resumeData = it) }
        Toggle(
            "Keep magnet peers",
            "The peers found while reading a magnet link's file list stay connected for playback, instead of being dropped and searched for again.",
            s.keepMagnetPeers,
        ) { s = s.copy(keepMagnetPeers = it) }
        Toggle(
            "Browser peers (WebTorrent)",
            "Adds WebTorrent trackers to public torrents, so Riptide can also download from people sharing in a web browser. Never used for private trackers.",
            s.webPeers,
        ) { s = s.copy(webPeers = it) }
        Toggle(
            "Remember fast peers",
            "Notes which peers send each torrent's data fastest and connects to them first next time, before trackers answer. Kept encrypted on this ${io.github.aeradawn.riptide.Platform.deviceName}.",
            s.rememberPeers,
        ) { s = s.copy(rememberPeers = it) }
        if (s.rememberPeers) {
            var known by remember { mutableStateOf(io.github.aeradawn.riptide.PeerMemory.count()) }
            if (known > 0) GhostButton("Forget remembered peers ($known torrent${if (known == 1) "" else "s"})") { io.github.aeradawn.riptide.PeerMemory.clear(); known = 0 }
        }
        Label("Prepare episodes ahead")
        Choice(
            listOf("OFF" to "Off", "EPISODES" to "Next episodes", "SEASON" to "Rest of the season", "SHOW" to "Whole show"),
            s.prepareAhead,
        ) { s = s.copy(prepareAhead = it) }
        if (s.prepareAhead == "EPISODES") Steps("Episodes", listOf(1, 2, 3, 4, 5, 6, 8, 10), s.prepareCount, { "$it" }) { s = s.copy(prepareCount = it) }
        Hint("While an episode plays, the start and end of the next unwatched ones download in the background, so they begin almost at once. A few MB to about 30 MB each, depending on the torrent; the space used is shown in Settings → Storage.")
    }
    Group("Speed limits") {
        val rates = listOf(0, 128, 256, 512, 1024, 2048, 5120, 10240, 20480)
        Steps("Download limit", rates, s.downloadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(downloadLimitKBps = it) }
        Steps("Upload limit", rates, s.uploadLimitKBps, { if (it == 0) "Unlimited" else limitLabel(it) }) { s = s.copy(uploadLimitKBps = it) }
    }
    Group("Connections") {
        Steps("Total connections", listOf(50, 100, 200, 300, 500, 800), s.maxConnections, { "$it" }) { s = s.copy(maxConnections = it) }
        Steps("Per torrent", listOf(20, 40, 80, 150, 300, 0), s.maxConnectionsPerTorrent, { if (it == 0) "Unlimited" else "$it" }) { s = s.copy(maxConnectionsPerTorrent = it) }
        Hint(if (Platform.isDesktop) "Fewer connections can help on slow routers." else "Fewer connections can help on slow phones or routers.")
    }
}

@Composable
internal fun NetworkSettings(d: SettingsDraft) {
    var s by d.state
    var port by d.port
    Sub(d, "Private trackers", if (s.privateOnlyMode) "Private-only mode" else "Rules for private torrents") {
        Group("Private trackers") {
            Hint("Private torrents never use DHT, peer exchange or local discovery, and no extra trackers are added.")
            Toggle("Private-only mode", "Turn DHT and local discovery off for everything.", s.privateOnlyMode) { s = s.copy(privateOnlyMode = it) }
            Field("Treat these tracker hosts as private", s.privateTrackerHosts, "tracker.example.org, example.net") { s = s.copy(privateTrackerHosts = it) }
            Hint("Client identity: ${TorrentEngine.clientIdentity}. Many private trackers only allow approved clients, so check your tracker's rules.")
        }
    }
    Sub(d, "Finding peers", listOfNotNull(if (s.dhtOn) "DHT" else null, if (s.lsdOn) "local discovery" else null, if (s.addPublicTrackers) "open trackers" else null).joinToString(" · ").ifEmpty { "Trackers only" }) {
        Group("Finding peers") {
            Toggle("DHT", "Find peers without a tracker (public torrents).", s.enableDht && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableDht = it) }
            Toggle("Local peer discovery", "Find peers on your local network.", s.enableLsd && !s.privateOnlyMode, enabled = !s.privateOnlyMode) { s = s.copy(enableLsd = it) }
            Toggle("Announce to every tracker", "Contact all of a torrent's trackers instead of the first that works.", s.announceAllTrackers) { s = s.copy(announceAllTrackers = it) }
            Toggle("Add open trackers", "Public torrents also ask well-known open trackers for peers (never private ones).", s.addPublicTrackers) { s = s.copy(addPublicTrackers = it) }
        }
    }
    Sub(d, "Connectivity", "${if (port.isBlank()) "Automatic port" else "Port $port"} · encryption ${s.encryption.name.lowercase()}") {
        Group("Connectivity") {
            Toggle("UPnP / NAT-PMP", "Ask your router to open the port so peers can reach you.", s.enableUpnp) { s = s.copy(enableUpnp = it) }
            Toggle("µTP", "A congestion-friendly protocol; turn off if your network handles it badly.", s.enableUtp) { s = s.copy(enableUtp = it) }
            Field("Listen port", port, "Automatic", KeyboardType.Number) { port = it.filter(Char::isDigit).take(5) }
            Label("Encryption")
            Choice(Encryption.entries.map { it.name to it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, s.encryption.name) {
                s = s.copy(encryption = Encryption.valueOf(it))
            }
            Hint("\"Require\" only connects to encrypted peers, which can mean fewer peers.")
        }
    }
    Sub(d, "Proxy", if (s.proxyOn) "${if (s.proxyType == "HTTP") "HTTP" else "SOCKS5"} · ${s.proxyHost.trim()}:${s.proxyPort}" else "Off") { ProxySettings(d) }
}

/** U2: a proxy of your own. No list of free proxies is offered (they can read or change traffic). */
@Composable
private fun ProxySettings(d: SettingsDraft) {
    var s by d.state
    Group("Proxy") {
        Hint("Sends torrent traffic through a proxy you run or pay for. Use one you trust: a proxy sees and can change what goes through it.")
        Choice(listOf("NONE" to "Off", "SOCKS5" to "SOCKS5", "HTTP" to "HTTP"), s.proxyType) { s = s.copy(proxyType = it) }
        if (s.proxyType != "NONE") {
            Field("Address", s.proxyHost, "proxy.example.org") { s = s.copy(proxyHost = it.trim()) }
            Field("Port", s.proxyPort.takeIf { it > 0 }?.toString() ?: "", "1080", KeyboardType.Number) {
                s = s.copy(proxyPort = it.filter(Char::isDigit).take(5).toIntOrNull()?.coerceIn(0, 65535) ?: 0)
            }
            Field("Username (optional)", s.proxyUser, "") { s = s.copy(proxyUser = it.trim()) }
            KeyField("Password", s.proxyPassword) { s = s.copy(proxyPassword = it) }
            if (!s.proxyOn) Hint("Enter the address and port to turn the proxy on.")
            Toggle("Peers through the proxy too", "Off: only trackers use it, and peers see your own address.", s.proxyPeers) { s = s.copy(proxyPeers = it) }
            Toggle("Also for web requests", "Search sites, artwork, subtitles and sync go through it as well. Your TV and local network are always reached directly.", s.proxyWeb) { s = s.copy(proxyWeb = it) }
            if (s.proxyType == "HTTP") Hint("HTTP proxies can't carry DHT, µTP or UDP trackers, so fewer peers may be found. SOCKS5 carries everything.")
        }
    }
}

@Composable
internal fun SeedingSettings(d: SettingsDraft) {
    var s by d.state
    if (s.pureStream) Hint("Pure stream mode is on (Settings → Storage): nothing is shared after the player closes.")
    Group("After you watch") {
        Toggle("Keep seeding", "Finishes the episode you watched and keeps uploading in the background. Earlier episodes only share what's already here. Avoids hit-and-run warnings on private trackers.", s.keepSeeding) { s = s.copy(keepSeeding = it) }
        Toggle(
            "Seed everything cached",
            "Keeps sharing every video still on this device from streaming, in the background, with no end. Only what's already downloaded is shared: nothing more is fetched. Uses upload bandwidth and battery.",
            s.passiveSeeding,
        ) { s = s.copy(passiveSeeding = it) }
        if (s.keepSeeding) {
            Steps("Stop at ratio", listOf(0f, 0.5f, 1f, 1.5f, 2f, 3f, 5f), s.seedRatio, { if (it == 0f) "Never" else "$it" }) { s = s.copy(seedRatio = it) }
            Steps("…or after seeding for", listOf(0, 1, 6, 12, 24, 48, 72, 168), s.seedHours, {
                when { it == 0 -> "No limit"; it >= 24 -> "${it / 24} day${if (it >= 48) "s" else ""}"; else -> "${it}h" }
            }) { s = s.copy(seedHours = it) }
            Hint("Seeding stops when either target is reached. Private trackers usually ask for a ratio of 1 or a few days.")
            Toggle("Delete the download afterwards", "Frees space once seeding is done. It stays in your library.", s.deleteAfterSeeding) { s = s.copy(deleteAfterSeeding = it) }
        }
        Toggle(
            "Seed private torrents forever",
            "Private-tracker torrents never stop at the ratio or time above and aren't deleted afterwards. Public ones follow the targets. The storage limit still applies.",
            s.seedPrivateForever,
        ) { s = s.copy(seedPrivateForever = it) }
    }
    Group("Aggressive seeding") {
        Toggle(
            "Aggressive seeding",
            "Shares everything cached with no end (ignores the targets above), uploads to many more peers at once and lifts the upload speed limit. Uses much more upload bandwidth and battery.",
            s.aggressiveSeeding,
        ) { s = s.copy(aggressiveSeeding = it) }
    }
}

@Composable
internal fun SearchSettings(d: SettingsDraft) {
    var s by d.state
    val siteCount = io.github.aeradawn.riptide.search.SiteSearch.sites(s.searchSites).count { it.enabled }
    Sub(d, "Sites", "$siteCount site${if (siteCount == 1) "" else "s"} on") {
        Group("Sites") {
            Hint(
                "The app searches these sites itself, all at once. Add any site with an RSS feed (most trackers have one, " +
                    "private ones included) or a search page with magnet links."
            )
            SiteList(s) { s = it }
        }
    }
    Sub(d, "Jackett / Prowlarr", if (s.searchUrl.isBlank()) "Not set up (optional)" else if (s.searchBackend == "PROWLARR") "Prowlarr" else "Jackett") {
        Group("Jackett / Prowlarr (optional)") {
            Hint("Not needed. If you already run one of these, its sites are searched too.")
            Choice(listOf("JACKETT" to "Jackett", "PROWLARR" to "Prowlarr"), s.searchBackend) { s = s.copy(searchBackend = it) }
            androidx.compose.material3.OutlinedTextField(
                value = s.searchUrl,
                onValueChange = { s = s.copy(searchUrl = it.trim()) },
                label = { Text("Address (leave empty to skip)") },
                placeholder = { Text(if (s.searchBackend == "PROWLARR") "http://192.168.1.10:9696" else "http://192.168.1.10:9117") },
                singleLine = true,
                shape = RoundedCornerShape(r(14)),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Coral, unfocusedBorderColor = Palette.Haze, cursorColor = Palette.Coral),
                modifier = Modifier.fillMaxWidth(),
            )
            if (s.searchUrl.isNotBlank()) {
                KeyField("API key", s.searchApiKey) { s = s.copy(searchApiKey = it) }
                SearchSites(s) { s = it }
            }
        }
    }
    Sub(d, "Results", listOfNotNull(
        if (s.searchVideoOnly) "Video only" else null,
        if (s.searchMinSeeders > 0) "${s.searchMinSeeders}+ seeders" else null,
        io.github.aeradawn.riptide.search.ReleaseInfo.label(s.preferredResolution) + " first",
    ).joinToString(" · ")) {
    Group("Results") {
        Toggle("Movies and TV only", "Skip music, games, software and so on.", s.searchVideoOnly) { s = s.copy(searchVideoOnly = it) }
        Toggle("Filter Pornography", "Leaves out results from adult categories and with explicit names. Films and shows with adult ratings (R, M, 18) aren't affected.", s.hideAdult) { s = s.copy(hideAdult = it) }
        Steps("Minimum seeders", listOf(0, 1, 3, 5, 10, 25), s.searchMinSeeders, { if (it == 0) "Any" else "$it+" }) { s = s.copy(searchMinSeeders = it) }
        Label("Preferred quality")
        Choice(io.github.aeradawn.riptide.search.ReleaseInfo.CHOICES.map { it.toString() to io.github.aeradawn.riptide.search.ReleaseInfo.label(it) }, s.preferredResolution.toString()) { s = s.copy(preferredResolution = it.toInt()) }
        Hint("When Riptide picks torrents for missing episodes, it goes for this resolution first, then the closest one that's well seeded.")
    }
    }
}

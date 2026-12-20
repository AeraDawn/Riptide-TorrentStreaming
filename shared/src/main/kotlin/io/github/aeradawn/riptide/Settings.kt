package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.ui.ThemeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack
import java.net.URI

enum class Encryption { PREFER, REQUIRE, OFF }

/** libtorrent alert categories: error, peer, port mapping, storage, tracker, status, performance, piece progress. */
/**
 * Verbose log (libtorrent 2 category bits): error 0, peer 1, port mapping 2, storage 3, tracker 4,
 * connect 5, status 6, ip block 8, performance 9, dht 10, dht operations 18, piece progress 22
 * and block progress 24 (which peer was asked for which block: PieceTrace tallies them per piece).
 * Left out: the debug logs (session 13, torrent 14, peer 15, dht 17, port mapping 19, picker 20),
 * incoming requests 16, file progress 21 and uploads 23 — thousands of lines a second that buried
 * everything else. (The range 0..22 used before took those in and missed block progress.)
 */
private val VERBOSE_ALERT_MASK = listOf(0, 1, 2, 3, 4, 5, 6, 8, 9, 10, 18, 22, 24).fold(0) { m, b -> m or (1 shl b) }
// Block progress (24) is always on: early reads and spotting peers that stall a piece need it.
private const val ALERT_MASK = (1 shl 0) or (1 shl 1) or (1 shl 2) or (1 shl 3) or (1 shl 4) or
    (1 shl 6) or (1 shl 9) or (1 shl 22) or (1 shl 24)

data class AppSettings(
    // ---- Appearance ----
    /** Colour theme (a key of the themes in ui/Theme.kt). */
    val themeMode: String = "GALAXY",
    /** LIGHT, DARK or BLACK (pure black for OLED), for any theme. Independent of the system setting. */
    val brightness: String = "DARK",
    /** No animations, and only the plain theme. */
    val barebones: Boolean = false,
    /** Look for new releases on GitHub and download them in the background. */
    val autoUpdate: Boolean = true,
    /** SUNSET, OCEAN, FOREST, EMBER, ORCHID. */
    val accent: String = "SUNSET",
    val reduceMotion: Boolean = false,
    val auroraGlow: Boolean = true,
    /** Look & feel extras. */
    val customHue: Int = 200,
    val glowLevel: Float = 1f,
    val fontStyle: String = "DEFAULT",
    val textScale: Float = 1f,
    val cornerScale: Float = 1f,
    val headingStyle: String = "BOLD",
    val opaqueButtons: Boolean = true,
    /** Keep sharing whatever is cached from streaming, without downloading more, with no end. */
    val passiveSeeding: Boolean = false,
    /** Downloads you chose (Download buttons) don't count towards the storage limit and are never auto-deleted. */
    val keepDownloads: Boolean = true,
    /** Launcher icon in the theme's colours (Android). */
    val iconFollowsTheme: Boolean = true,
    /** Animated background: AUTO (the theme's own) or a Backdrop name. */
    val backgroundStyle: String = "AUTO",
    /** CLASSIC, WAVE, SHIMMER, NEON or DOTS. */
    val seekBarStyle: String = "CLASSIC",
    /** While casting, dim the phone to a black screen after this many idle seconds (0 = never). */
    val castDimSeconds: Int = 15,
    /** Torrent search through the user's own Jackett or Prowlarr. */
    val searchBackend: String = "JACKETT",
    val searchUrl: String = "",
    val searchApiKey: String = "",
    /** Indexer ids switched off, comma-separated. */
    val searchDisabled: String = "",
    val searchVideoOnly: Boolean = true,
    val searchMinSeeders: Int = 0,
    /** Resolution to prefer when Riptide picks torrents for missing episodes: one of ReleaseInfo.CHOICES. */
    val preferredResolution: Int = 1080,
    /** Sites searched directly by the app (JSON list); empty = the built-in defaults. */
    val searchSites: String = "",
    /** SMALL, MEDIUM, LARGE posters in the library. */
    val gridSize: String = "MEDIUM",
    val showContinueWatching: Boolean = true,
    val showRatings: Boolean = true,
    /** Show pages with several seasons: LIST (season cards) or TABS (chips above the episodes). */
    val seasonStyle: String = "LIST",
    /** Anime episodes in groups of [animeGroupSize] (1–50, 51–100…) instead of seasons. */
    val animeEpisodeGroups: Boolean = true,
    val animeGroupSize: Int = 50,
    /** Opening a title's page gets its next episode's torrent moving (peers, first pieces). */
    val warmUp: Boolean = true,
    /** Show pages list the episodes and seasons no torrent has, and ones still to air, greyed out. */
    val showMissingEpisodes: Boolean = true,
    /** The player's look (ui/Looks.kt PlayerLook as JSON; empty = Modern). */
    val playerLook: String = "",
    /** The home screen's look (ui/Looks.kt HomeLook as JSON; empty = from the older poster settings). */
    val homeLook: String = "",
    /** Read a piece's finished blocks before the whole piece is in (faster starts and seeks). */
    val partialPieces: Boolean = true,
    /** ASS/SSA subtitles drawn by libass, as the file styles them (Android; the PC's VLC always does). */
    val styledAss: Boolean = true,
    /** Ask the fastest peers directly for the blocks the player is waiting on. */
    val blockRequests: Boolean = true,
    /** Save libtorrent's resume data, so cached files aren't checked again at each launch. */
    val resumeData: Boolean = true,
    /** Keep the torrent that fetched a magnet's metadata (and its peers) for playback. */
    val keepMagnetPeers: Boolean = true,
    /** Add WebTorrent trackers to public torrents, to reach browser (WebRTC) peers. */
    val webPeers: Boolean = true,
    /** Remember each torrent's fastest peers and connect to them first next time. */
    val rememberPeers: Boolean = true,
    /** Download the start and end of upcoming episodes: OFF, EPISODES (next [prepareCount]), SEASON or SHOW. */
    val prepareAhead: String = "OFF",
    val prepareCount: Int = 3,
    /** One Library tab for shows, movies and anime (swipe between them) instead of separate tabs. */
    val combinedLibrary: Boolean = false,
    /** Anime gets its own tab (and leaves the Shows and Movies tabs). */
    val animeCategory: Boolean = false,
    /** Anime: English title, with the Japanese one in italics under it on the show's page. */
    val animeJapaneseTitle: Boolean = true,

    // ---- Player ----
    val autoPlayNext: Boolean = true,
    val upNextSeconds: Int = 5,
    /** Offer the next episode as soon as the end credits start (when their time is known). */
    val upNextAtCredits: Boolean = true,
    /** The opening (times from TheIntroDB): OFF, BUTTON (a "Skip intro" button) or AUTO. */
    val skipIntro: String = "BUTTON",
    /** ALWAYS or NEVER resume from the last position. */
    val resumeMode: String = "ALWAYS",
    val skipSeconds: Int = 10,
    val defaultSpeed: Float = 1f,
    /** FIT, ZOOM, STRETCH. */
    val defaultResize: String = "FIT",
    /** R1: colour look for every video (PictureLooks preset id), Android only. */
    val defaultLook: String = "OFF",
    /** Shader effect for every video (PictureEffects id), Android only. */
    val defaultEffect: String = "OFF",
    /** LANDSCAPE, AUTO (any rotation), DEVICE (follow the phone's rotation lock). */
    val orientation: String = if (Platform.isDesktop) "AUTO" else "LANDSCAPE",
    val gestureBrightness: Boolean = false,
    val gestureVolume: Boolean = false,
    val doubleTapSeek: Boolean = true,
    val controlsTimeoutSec: Int = 4,
    val showPlayerStats: Boolean = true,
    val preferFfmpegAudio: Boolean = false,
    val bufferSeconds: Int = 30,
    /** Take audio focus: other apps' music pauses while a video plays. */
    val pauseOtherAudio: Boolean = true,
    /** Casting: AUTO converts files the TV can't play, ALWAYS converts everything, NEVER sends files as they are. */
    val castConvert: String = "AUTO",
    /** Converted-stream resolution: "1080" or "720". */
    val castQuality: String = "1080",
    val castAudioOffsetMs: Int = 0,

    // ---- Subtitles & audio ----
    /** ISO 639 codes like "en"; empty = no preference. */
    val audioLanguage: String = "",
    val subtitleLanguage: String = "",
    val subtitlesOn: Boolean = false,
    /** Look for subtitles online when a video has none in your language (Android). */
    val autoSubtitles: Boolean = true,
    val openSubtitlesKey: String = "",
    val openSubtitlesUser: String = "",
    val openSubtitlesPassword: String = "",
    val subtitleScale: Float = 1f,
    val subtitleBackground: Boolean = false,
    /** WHITE or YELLOW. */
    val subtitleColor: String = "#FFFFFF",
    /** Box behind the text (when [subtitleBackground] is on). */
    val subtitleBackgroundColor: String = "#000000",
    val subtitleBackgroundOpacity: Float = 0.63f,
    /** NONE, OUTLINE, SHADOW, RAISED or DEPRESSED. */
    val subtitleEdge: String = "OUTLINE",
    val subtitleEdgeColor: String = "#000000",
    /** Edge thickness, 1 = normal (S6). */
    val subtitleEdgeWidth: Float = 1f,
    /** All subtitle text bold. Off, so bold and italic in the subtitles themselves show (S5). */
    val subtitleBold: Boolean = false,
    /** S9: an imported font's file name ([FontStore]) for plain subtitles; "" = the system's (Android). */
    val subtitleFont: String = "",
    /** Among subtitles in your language, pick styled ASS/SSA ones (anime/fansubs) first (S4). */
    val preferAss: Boolean = true,
    /** S10: skip forced / Signs / Songs tracks for full ones, and prefer a "Full" label. Off: the file's default wins. */
    val preferFullSubtitles: Boolean = true,
    /** Anime only (S7): audio and subtitle language ("" = as for other videos); subtitles SAME, ON or OFF. */
    val animeAudioLanguage: String = "",
    val animeSubtitleLanguage: String = "",
    val animeSubtitles: String = "SAME",
    /** Anime only (P14): skip intro SAME (as [skipIntro]), OFF, BUTTON or AUTO. */
    val animeSkipIntro: String = "SAME",

    // ---- Streaming engine ----
    val readaheadMb: Int = 16,
    val sequential: Boolean = true,
    val prioritizeEdges: Boolean = true,
    val maxConnections: Int = 400,
    val maxConnectionsPerTorrent: Int = 150,
    val uploadLimitKBps: Int = 0,
    val downloadLimitKBps: Int = 0,
    val wifiOnly: Boolean = false,

    // ---- Network & privacy ----
    /** Private-only mode: DHT and LSD off for the whole session; peers only from trackers. */
    val privateOnlyMode: Boolean = false,
    val enableDht: Boolean = true,
    val enableLsd: Boolean = true,
    val enableUpnp: Boolean = true,
    val enableUtp: Boolean = true,
    val announceAllTrackers: Boolean = true,
    /** Public torrents: also ask a set of well-known open trackers for peers. */
    val addPublicTrackers: Boolean = true,
    val encryption: Encryption = Encryption.PREFER,
    /** 0 = automatic. A fixed, port-forwarded port makes you "connectable". */
    val listenPort: Int = 0,
    /** Tracker hosts whose torrents are treated as private even without the private flag. */
    val privateTrackerHosts: String = "",
    /**
     * U2: a proxy of your own for torrent traffic: NONE, SOCKS5 or HTTP. [proxyPeers]: peer
     * connections go through it too (not only trackers). [proxyWeb]: the app's other web requests
     * (search sites, artwork, subtitles) too. Per device; never synced.
     */
    val proxyType: String = "NONE",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = "",
    val proxyPassword: String = "",
    val proxyPeers: Boolean = true,
    val proxyWeb: Boolean = false,

    // ---- Seeding ----
    val keepSeeding: Boolean = true,
    /** Stop seeding once upload ÷ downloaded reaches this. 0 = no ratio target. */
    val seedRatio: Float = 1.0f,
    /** Stop seeding after this many hours. 0 = no time target. */
    val seedHours: Int = 0,
    /** Delete the download once its seeding target is reached. */
    val deleteAfterSeeding: Boolean = false,
    /** T1: share everything cached, never stop at the ratio/time target, more upload slots, no upload cap. */
    val aggressiveSeeding: Boolean = false,
    /** T2: private-tracker torrents keep seeding (no ratio/time stop, not deleted afterwards). */
    val seedPrivateForever: Boolean = false,
    /** T5: stream only; what's viewed is deleted when the player closes, nothing is shared afterwards. */
    val pureStream: Boolean = false,

    // ---- Library ----
    val omdbKey: String = "",
    val autoMatch: Boolean = true,
    /** After adding a torrent, drop episodes the library already had (see Duplicates). */
    val autoRemoveDuplicates: Boolean = false,
    /** Cap on downloaded data, in GB. 0 = unlimited. */
    val storageLimitGb: Int = 0,

    // ---- Advanced ----
    val showDiagnostics: Boolean = false,
    /** Log everything (every libtorrent event, every read, player internals) for debugging. */
    val verboseLog: Boolean = false,
    /** Leave pornography out of torrent search results (on unless switched off). */
    val hideAdult: Boolean = true,
    /** First-run setup finished or skipped (saved settings from before it existed count as done). */
    val setupDone: Boolean = false,
) {
    /** Audio/subtitle choices for one video: anime can have its own (S7). */
    data class Languages(val audio: String, val subtitle: String, val subtitlesOn: Boolean)

    fun languagesFor(anime: Boolean): Languages =
        if (!anime) Languages(audioLanguage.trim(), subtitleLanguage.trim(), subtitlesOn)
        else Languages(
            animeAudioLanguage.trim().ifBlank { audioLanguage.trim() },
            animeSubtitleLanguage.trim().ifBlank { subtitleLanguage.trim() },
            when (animeSubtitles) { "ON" -> true; "OFF" -> false; else -> subtitlesOn },
        )

    /** Skip-intro mode for one video: anime can have its own (P14). */
    fun introModeFor(anime: Boolean): String = if (anime && animeSkipIntro != "SAME") animeSkipIntro else skipIntro

    /** A proxy is set up and complete. */
    val proxyOn get() = proxyType != "NONE" && proxyHost.isNotBlank() && proxyPort in 1..65535

    /** Share what's cached (passive or aggressive seeding), unless streaming only. */
    val sharesCache get() = (passiveSeeding || aggressiveSeeding) && !pureStream

    val storageLimitBytes: Long get() = storageLimitGb.toLong() * 1024 * 1024 * 1024
    val dhtOn get() = enableDht && !privateOnlyMode
    val lsdOn get() = enableLsd && !privateOnlyMode

    fun privateHostList(): List<String> =
        privateTrackerHosts.split(',', ' ', '\n', ';')
            .map { it.trim().lowercase().removePrefix("www.") }
            .filter { it.isNotEmpty() }

    fun matchesPrivateHost(announceUrl: String): Boolean {
        val host = runCatching { URI(announceUrl).host }.getOrNull()?.lowercase() ?: return false
        return privateHostList().any { host == it || host.endsWith(".$it") }
    }

    fun toSettingsPack(): SettingsPack {
        val sp = SettingsPack()
        sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), dhtOn)
        sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), lsdOn)
        sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), enableUpnp)
        sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), enableUpnp)
        sp.setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), enableUtp)
        sp.setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), enableUtp)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), announceAllTrackers)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), announceAllTrackers)

        // Alert categories: error, peer, port mapping, storage, tracker, status,
        // performance warnings, piece progress (needed for tracker messages and PIECE_FINISHED).
        sp.setInteger(settings_pack.int_types.alert_mask.swigValue(), if (verboseLog) VERBOSE_ALERT_MASK else ALERT_MASK)

        sp.setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), if (aggressiveSeeding) 0 else uploadLimitKBps * 1024)
        sp.setInteger(settings_pack.int_types.download_rate_limit.swigValue(), downloadLimitKBps * 1024)
        sp.setInteger(settings_pack.int_types.connections_limit.swigValue(), maxConnections.coerceAtLeast(10))
        // Queue limits: libtorrent's defaults (3 downloading, 5 seeding) are meant for a desktop
        // client with many queued torrents; here restored downloads and passive seeding would
        // fill them and leave new torrents paused. Connections stay capped by connections_limit.
        sp.setInteger(settings_pack.int_types.active_downloads.swigValue(), 12)
        sp.setInteger(settings_pack.int_types.active_seeds.swigValue(), if (aggressiveSeeding) 200 else 60)
        sp.setInteger(settings_pack.int_types.active_limit.swigValue(), if (aggressiveSeeding) 250 else 100)

        // More peers, sooner: try connections faster and give up on dead ones quicker, remember
        // more candidate peers, let a new torrent open more connections at once, accept peers on
        // low ports (a few clients use them), and unchoke more peers so more trade with us.
        sp.setInteger(settings_pack.int_types.connection_speed.swigValue(), 100)
        // P54: a raced peer (uTP cut, TCP tried) has 2 fails already; libtorrent's default of 3 then
        // dropped it at its next miss, before it could be tried over uTP again (Arcane, owner log 12-17 09:14).
        sp.setInteger(settings_pack.int_types.max_failcount.swigValue(), 5)
        sp.setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), 7)
        sp.setInteger(settings_pack.int_types.max_peerlist_size.swigValue(), 6000)
        sp.setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), 80)
        sp.setBoolean(settings_pack.bool_types.no_connect_privileged_ports.swigValue(), false)
        // Aggressive seeding: more peers get uploaded to at once.
        sp.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), if (aggressiveSeeding) 60 else 20)

        // Streaming: urgent pieces must not wait on one slow peer. (Self-test log: after a seek,
        // half of a needed piece sat with two peers that never sent it; the piece took 21 s at
        // 2-4 MB/s. A block not received within 5 s is now asked of another peer.) Keep more requests in flight
        // (the "max outstanding piece requests reached" warning), give up on a stalled request
        // sooner, and let several peers be asked for the same urgent block.
        // (Not deeper than the default: a deep queue at each peer, full of the rest of the file,
        // kept the piece the player needed waiting.)
        sp.setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), 500)
        sp.setInteger(settings_pack.int_types.max_allowed_in_request_queue.swigValue(), 2000)
        // Each peer is kept supplied with this many seconds' worth of requests (default 3). A
        // block the player suddenly needs is queued behind that at the peer: the self-test log
        // showed every needed piece waiting 3-5 s with 40 peers at 4-7 MB/s. With many peers,
        // one second's worth each still keeps the connection full.
        sp.setInteger(settings_pack.int_types.request_queue_time.swigValue(), 1)
        sp.setInteger(settings_pack.int_types.request_timeout.swigValue(), 5)
        sp.setInteger(settings_pack.int_types.piece_timeout.swigValue(), 5)
        sp.setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), false)
        // Don't hang up on seeds the moment a stream has, for a second, nothing left it wants
        // (between seeks); the next piece it needs is usually requested from them right after.
        sp.setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)

        val policy = when (encryption) {
            Encryption.REQUIRE -> settings_pack.enc_policy.pe_forced
            Encryption.PREFER -> settings_pack.enc_policy.pe_enabled
            Encryption.OFF -> settings_pack.enc_policy.pe_disabled
        }.swigValue()
        sp.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), policy)
        sp.setInteger(settings_pack.int_types.in_enc_policy.swigValue(), policy)
        sp.setInteger(settings_pack.int_types.allowed_enc_level.swigValue(), settings_pack.enc_level.pe_both.swigValue())

        if (listenPort in 1..65535) {
            sp.setString(settings_pack.string_types.listen_interfaces.swigValue(), "0.0.0.0:$listenPort,[::]:$listenPort")
        }

        // U2: your own proxy. Always written (also "none"), so turning it off takes effect.
        val auth = proxyUser.isNotBlank()
        val type = when {
            !proxyOn -> settings_pack.proxy_type_t.none
            proxyType == "HTTP" -> if (auth) settings_pack.proxy_type_t.http_pw else settings_pack.proxy_type_t.http
            else -> if (auth) settings_pack.proxy_type_t.socks5_pw else settings_pack.proxy_type_t.socks5
        }
        sp.setInteger(settings_pack.int_types.proxy_type.swigValue(), type.swigValue())
        sp.setString(settings_pack.string_types.proxy_hostname.swigValue(), if (proxyOn) proxyHost.trim() else "")
        sp.setInteger(settings_pack.int_types.proxy_port.swigValue(), if (proxyOn) proxyPort else 0)
        sp.setString(settings_pack.string_types.proxy_username.swigValue(), if (proxyOn) proxyUser else "")
        sp.setString(settings_pack.string_types.proxy_password.swigValue(), if (proxyOn) proxyPassword else "")
        // Names are looked up by the proxy, not here, so they don't leak through local DNS.
        sp.setBoolean(settings_pack.bool_types.proxy_hostnames.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.proxy_peer_connections.swigValue(), proxyPeers)
        sp.setBoolean(settings_pack.bool_types.proxy_tracker_connections.swigValue(), true)
        return sp
    }

    /** The player's look, parsed. */
    val player: io.github.aeradawn.riptide.ui.PlayerLook get() = io.github.aeradawn.riptide.ui.PlayerLook.parse(playerLook)
    /** The home screen's look, parsed. */
    val home: io.github.aeradawn.riptide.ui.HomeLook get() = io.github.aeradawn.riptide.ui.HomeLook.parse(homeLook, gridSize, showContinueWatching)

    fun toJson(): String = JSONObject().apply {
        put("themeMode", themeMode); put("brightness", brightness); put("barebones", barebones); put("autoUpdate", autoUpdate); put("accent", accent); put("reduceMotion", reduceMotion)
        put("auroraGlow", auroraGlow); put("customHue", customHue); put("glowLevel", glowLevel.toDouble())
        put("fontStyle", fontStyle); put("textScale", textScale.toDouble()); put("cornerScale", cornerScale.toDouble()); put("headingStyle", headingStyle); put("opaqueButtons", opaqueButtons); put("passiveSeeding", passiveSeeding); put("keepDownloads", keepDownloads); put("iconFollowsTheme", iconFollowsTheme); put("backgroundStyle", backgroundStyle); put("seekBarStyle", seekBarStyle); put("castDimSeconds", castDimSeconds)
        put("searchBackend", searchBackend); put("searchUrl", searchUrl); put("searchApiKey", searchApiKey)
        put("searchDisabled", searchDisabled); put("searchVideoOnly", searchVideoOnly); put("searchMinSeeders", searchMinSeeders); put("preferredResolution", preferredResolution)
        put("searchSites", searchSites)
        put("gridSize", gridSize); put("showContinueWatching", showContinueWatching)
        put("showRatings", showRatings); put("seasonStyle", seasonStyle); put("animeEpisodeGroups", animeEpisodeGroups); put("animeGroupSize", animeGroupSize); put("showMissingEpisodes", showMissingEpisodes); put("warmUp", warmUp)
        put("playerLook", playerLook); put("homeLook", homeLook)
        put("partialPieces", partialPieces); put("styledAss", styledAss); put("blockRequests", blockRequests); put("resumeData", resumeData); put("keepMagnetPeers", keepMagnetPeers); put("webPeers", webPeers); put("rememberPeers", rememberPeers); put("prepareAhead", prepareAhead); put("prepareCount", prepareCount)
        put("combinedLibrary", combinedLibrary)
        put("animeCategory", animeCategory); put("animeJapaneseTitle", animeJapaneseTitle)
        put("autoPlayNext", autoPlayNext); put("upNextSeconds", upNextSeconds); put("upNextAtCredits", upNextAtCredits); put("skipIntro", skipIntro); put("resumeMode", resumeMode)
        put("skipSeconds", skipSeconds); put("defaultSpeed", defaultSpeed.toDouble()); put("defaultResize", defaultResize); put("defaultLook", defaultLook); put("defaultEffect", defaultEffect)
        put("orientation", orientation); put("gestureBrightness", gestureBrightness); put("gestureVolume", gestureVolume)
        put("doubleTapSeek", doubleTapSeek); put("controlsTimeoutSec", controlsTimeoutSec)
        put("showPlayerStats", showPlayerStats); put("preferFfmpegAudio", preferFfmpegAudio); put("bufferSeconds", bufferSeconds)
        put("castConvert", castConvert); put("castQuality", castQuality); put("castAudioOffsetMs", castAudioOffsetMs); put("pauseOtherAudio", pauseOtherAudio)
        put("audioLanguage", audioLanguage); put("subtitleLanguage", subtitleLanguage); put("subtitlesOn", subtitlesOn)
        put("autoSubtitles", autoSubtitles); put("openSubtitlesKey", openSubtitlesKey)
        put("openSubtitlesUser", openSubtitlesUser); put("openSubtitlesPassword", openSubtitlesPassword)
        put("subtitleScale", subtitleScale.toDouble()); put("subtitleBackground", subtitleBackground); put("subtitleColor", subtitleColor)
        put("subtitleBackgroundColor", subtitleBackgroundColor); put("subtitleBackgroundOpacity", subtitleBackgroundOpacity.toDouble())
        put("subtitleEdge", subtitleEdge); put("subtitleEdgeColor", subtitleEdgeColor)
        put("subtitleEdgeWidth", subtitleEdgeWidth.toDouble()); put("subtitleBold", subtitleBold); put("subtitleFont", subtitleFont); put("preferAss", preferAss); put("preferFullSubtitles", preferFullSubtitles)
        put("animeAudioLanguage", animeAudioLanguage); put("animeSubtitleLanguage", animeSubtitleLanguage); put("animeSubtitles", animeSubtitles); put("animeSkipIntro", animeSkipIntro)
        put("readaheadMb", readaheadMb); put("sequential", sequential); put("prioritizeEdges", prioritizeEdges)
        put("maxConnections", maxConnections); put("maxConnectionsPerTorrent", maxConnectionsPerTorrent)
        put("uploadLimitKBps", uploadLimitKBps); put("downloadLimitKBps", downloadLimitKBps); put("wifiOnly", wifiOnly)
        put("privateOnlyMode", privateOnlyMode); put("enableDht", enableDht); put("enableLsd", enableLsd)
        put("enableUpnp", enableUpnp); put("enableUtp", enableUtp); put("announceAllTrackers", announceAllTrackers); put("addPublicTrackers", addPublicTrackers); put("peerTuning", 1)
        put("encryption", encryption.name); put("listenPort", listenPort); put("privateTrackerHosts", privateTrackerHosts)
        put("proxyType", proxyType); put("proxyHost", proxyHost); put("proxyPort", proxyPort); put("proxyUser", proxyUser); put("proxyPassword", proxyPassword)
        put("proxyPeers", proxyPeers); put("proxyWeb", proxyWeb)
        put("keepSeeding", keepSeeding); put("seedRatio", seedRatio.toDouble()); put("seedHours", seedHours)
        put("deleteAfterSeeding", deleteAfterSeeding); put("aggressiveSeeding", aggressiveSeeding)
        put("seedPrivateForever", seedPrivateForever); put("pureStream", pureStream)
        put("omdbKey", omdbKey); put("autoMatch", autoMatch); put("autoRemoveDuplicates", autoRemoveDuplicates); put("storageLimitGb", storageLimitGb)
        put("showDiagnostics", showDiagnostics); put("verboseLog", verboseLog); put("hideAdult", hideAdult); put("setupDone", setupDone)
    }.toString()

    companion object {
        fun fromJson(text: String): AppSettings {
            val j = JSONObject(text)
            val d = AppSettings()
            // Before light/dark/black were separate, they were part of the theme.
            val rawTheme = j.optString("themeMode", d.themeMode)
            val migrated = io.github.aeradawn.riptide.ui.migrateTheme(rawTheme)
            val (theme, bright) = when {
                !j.has("brightness") && j.has("themeMode") && migrated != null -> migrated
                migrated != null && rawTheme in setOf("DARK", "LIGHT", "BLACK", "AERO_DARK") -> migrated.first to j.optString("brightness", d.brightness)
                else -> rawTheme to j.optString("brightness", d.brightness)
            }
            return AppSettings(
                themeMode = theme,
                brightness = bright,
                barebones = j.optBoolean("barebones", d.barebones),
                autoUpdate = j.optBoolean("autoUpdate", d.autoUpdate),
                accent = j.optString("accent", d.accent),
                reduceMotion = j.optBoolean("reduceMotion", d.reduceMotion),
                auroraGlow = j.optBoolean("auroraGlow", d.auroraGlow),
                customHue = j.optInt("customHue", d.customHue),
                glowLevel = j.optDouble("glowLevel", d.glowLevel.toDouble()).toFloat(),
                fontStyle = j.optString("fontStyle", d.fontStyle),
                textScale = j.optDouble("textScale", d.textScale.toDouble()).toFloat(),
                cornerScale = j.optDouble("cornerScale", d.cornerScale.toDouble()).toFloat(),
                headingStyle = j.optString("headingStyle", d.headingStyle),
                opaqueButtons = j.optBoolean("opaqueButtons", d.opaqueButtons),
                passiveSeeding = j.optBoolean("passiveSeeding", d.passiveSeeding),
                keepDownloads = j.optBoolean("keepDownloads", d.keepDownloads),
                iconFollowsTheme = j.optBoolean("iconFollowsTheme", d.iconFollowsTheme),
                backgroundStyle = j.optString("backgroundStyle", d.backgroundStyle),
                seekBarStyle = j.optString("seekBarStyle", d.seekBarStyle),
                castDimSeconds = j.optInt("castDimSeconds", d.castDimSeconds),
                searchBackend = j.optString("searchBackend", d.searchBackend),
                searchUrl = j.optString("searchUrl", d.searchUrl),
                searchApiKey = j.optString("searchApiKey", d.searchApiKey),
                searchDisabled = j.optString("searchDisabled", d.searchDisabled),
                searchVideoOnly = j.optBoolean("searchVideoOnly", d.searchVideoOnly),
                searchMinSeeders = j.optInt("searchMinSeeders", d.searchMinSeeders),
                preferredResolution = j.optInt("preferredResolution", d.preferredResolution),
                searchSites = j.optString("searchSites", d.searchSites),
                gridSize = j.optString("gridSize", d.gridSize),
                showContinueWatching = j.optBoolean("showContinueWatching", d.showContinueWatching),
                showRatings = j.optBoolean("showRatings", d.showRatings),
                seasonStyle = j.optString("seasonStyle", d.seasonStyle),
                animeEpisodeGroups = j.optBoolean("animeEpisodeGroups", d.animeEpisodeGroups),
                animeGroupSize = j.optInt("animeGroupSize", d.animeGroupSize),
                showMissingEpisodes = j.optBoolean("showMissingEpisodes", d.showMissingEpisodes),
                warmUp = j.optBoolean("warmUp", d.warmUp),
                playerLook = j.optString("playerLook", d.playerLook),
                partialPieces = j.optBoolean("partialPieces", d.partialPieces),
                styledAss = j.optBoolean("styledAss", d.styledAss),
                blockRequests = j.optBoolean("blockRequests", d.blockRequests),
                resumeData = j.optBoolean("resumeData", d.resumeData),
                keepMagnetPeers = j.optBoolean("keepMagnetPeers", d.keepMagnetPeers),
                webPeers = j.optBoolean("webPeers", d.webPeers),
                rememberPeers = j.optBoolean("rememberPeers", d.rememberPeers),
                prepareAhead = j.optString("prepareAhead", d.prepareAhead),
                prepareCount = j.optInt("prepareCount", d.prepareCount),
                homeLook = j.optString("homeLook", d.homeLook),
                animeCategory = j.optBoolean("animeCategory", d.animeCategory),
                combinedLibrary = j.optBoolean("combinedLibrary", d.combinedLibrary),
                animeJapaneseTitle = j.optBoolean("animeJapaneseTitle", d.animeJapaneseTitle),
                autoPlayNext = j.optBoolean("autoPlayNext", d.autoPlayNext),
                upNextSeconds = j.optInt("upNextSeconds", d.upNextSeconds),
                upNextAtCredits = j.optBoolean("upNextAtCredits", d.upNextAtCredits),
                skipIntro = j.optString("skipIntro", d.skipIntro).takeIf { it in setOf("OFF", "BUTTON", "AUTO") } ?: d.skipIntro,
                resumeMode = j.optString("resumeMode", d.resumeMode),
                skipSeconds = j.optInt("skipSeconds", d.skipSeconds),
                defaultSpeed = j.optDouble("defaultSpeed", d.defaultSpeed.toDouble()).toFloat(),
                defaultResize = j.optString("defaultResize", d.defaultResize),
                defaultLook = j.optString("defaultLook", d.defaultLook),
                defaultEffect = j.optString("defaultEffect", d.defaultEffect),
                orientation = j.optString("orientation", d.orientation),
                gestureBrightness = j.optBoolean("gestureBrightness", d.gestureBrightness),
                gestureVolume = j.optBoolean("gestureVolume", d.gestureVolume),
                doubleTapSeek = j.optBoolean("doubleTapSeek", d.doubleTapSeek),
                controlsTimeoutSec = j.optInt("controlsTimeoutSec", d.controlsTimeoutSec),
                showPlayerStats = j.optBoolean("showPlayerStats", d.showPlayerStats),
                preferFfmpegAudio = j.optBoolean("preferFfmpegAudio", d.preferFfmpegAudio),
                bufferSeconds = j.optInt("bufferSeconds", d.bufferSeconds),
                castConvert = j.optString("castConvert", d.castConvert),
                pauseOtherAudio = j.optBoolean("pauseOtherAudio", d.pauseOtherAudio),
                castQuality = j.optString("castQuality", d.castQuality),
                castAudioOffsetMs = j.optInt("castAudioOffsetMs", d.castAudioOffsetMs),
                audioLanguage = j.optString("audioLanguage", d.audioLanguage),
                subtitleLanguage = j.optString("subtitleLanguage", d.subtitleLanguage),
                subtitlesOn = j.optBoolean("subtitlesOn", d.subtitlesOn),
                autoSubtitles = j.optBoolean("autoSubtitles", d.autoSubtitles),
                openSubtitlesKey = j.optString("openSubtitlesKey", d.openSubtitlesKey),
                openSubtitlesUser = j.optString("openSubtitlesUser", d.openSubtitlesUser),
                openSubtitlesPassword = j.optString("openSubtitlesPassword", d.openSubtitlesPassword),
                subtitleScale = j.optDouble("subtitleScale", d.subtitleScale.toDouble()).toFloat(),
                subtitleBackground = j.optBoolean("subtitleBackground", d.subtitleBackground),
                subtitleColor = SubtitleColors.hex(SubtitleColors.rgb(j.optString("subtitleColor", d.subtitleColor))),
                subtitleBackgroundColor = j.optString("subtitleBackgroundColor", d.subtitleBackgroundColor),
                subtitleBackgroundOpacity = j.optDouble("subtitleBackgroundOpacity", d.subtitleBackgroundOpacity.toDouble()).toFloat(),
                subtitleEdge = j.optString("subtitleEdge", d.subtitleEdge),
                subtitleEdgeColor = j.optString("subtitleEdgeColor", d.subtitleEdgeColor),
                subtitleEdgeWidth = j.optDouble("subtitleEdgeWidth", d.subtitleEdgeWidth.toDouble()).toFloat().coerceIn(0.25f, 4f),
                subtitleBold = j.optBoolean("subtitleBold", d.subtitleBold),
                subtitleFont = j.optString("subtitleFont", d.subtitleFont),
                preferAss = j.optBoolean("preferAss", d.preferAss),
                preferFullSubtitles = j.optBoolean("preferFullSubtitles", d.preferFullSubtitles),
                animeAudioLanguage = j.optString("animeAudioLanguage", d.animeAudioLanguage),
                animeSubtitleLanguage = j.optString("animeSubtitleLanguage", d.animeSubtitleLanguage),
                animeSubtitles = j.optString("animeSubtitles", d.animeSubtitles).takeIf { it in setOf("SAME", "ON", "OFF") } ?: d.animeSubtitles,
                animeSkipIntro = j.optString("animeSkipIntro", d.animeSkipIntro).takeIf { it in setOf("SAME", "OFF", "BUTTON", "AUTO") } ?: d.animeSkipIntro,
                readaheadMb = j.optInt("readaheadMb", d.readaheadMb),
                sequential = j.optBoolean("sequential", d.sequential),
                prioritizeEdges = j.optBoolean("prioritizeEdges", d.prioritizeEdges),
                // Settings saved before the peer tuning (peerTuning) move from the old defaults to the new ones.
                maxConnections = j.optInt("maxConnections", d.maxConnections).let { if (!j.has("peerTuning") && it == 200) d.maxConnections else it },
                maxConnectionsPerTorrent = j.optInt("maxConnectionsPerTorrent", d.maxConnectionsPerTorrent).let { if (!j.has("peerTuning") && it == 80) d.maxConnectionsPerTorrent else it },
                uploadLimitKBps = j.optInt("uploadLimitKBps", d.uploadLimitKBps),
                downloadLimitKBps = j.optInt("downloadLimitKBps", d.downloadLimitKBps),
                wifiOnly = j.optBoolean("wifiOnly", d.wifiOnly),
                privateOnlyMode = j.optBoolean("privateOnlyMode", d.privateOnlyMode),
                enableDht = j.optBoolean("enableDht", d.enableDht),
                enableLsd = j.optBoolean("enableLsd", d.enableLsd),
                enableUpnp = j.optBoolean("enableUpnp", d.enableUpnp),
                enableUtp = j.optBoolean("enableUtp", d.enableUtp),
                announceAllTrackers = if (j.has("peerTuning")) j.optBoolean("announceAllTrackers", d.announceAllTrackers) else d.announceAllTrackers,
                addPublicTrackers = j.optBoolean("addPublicTrackers", d.addPublicTrackers),
                encryption = runCatching { Encryption.valueOf(j.optString("encryption")) }.getOrDefault(d.encryption),
                listenPort = j.optInt("listenPort", d.listenPort),
                privateTrackerHosts = j.optString("privateTrackerHosts", d.privateTrackerHosts),
                proxyType = j.optString("proxyType", d.proxyType).takeIf { it in setOf("NONE", "SOCKS5", "HTTP") } ?: d.proxyType,
                proxyHost = j.optString("proxyHost", d.proxyHost),
                proxyPort = j.optInt("proxyPort", d.proxyPort),
                proxyUser = j.optString("proxyUser", d.proxyUser),
                proxyPassword = j.optString("proxyPassword", d.proxyPassword),
                proxyPeers = j.optBoolean("proxyPeers", d.proxyPeers),
                proxyWeb = j.optBoolean("proxyWeb", d.proxyWeb),
                keepSeeding = j.optBoolean("keepSeeding", d.keepSeeding),
                seedRatio = j.optDouble("seedRatio", d.seedRatio.toDouble()).toFloat(),
                seedHours = j.optInt("seedHours", d.seedHours),
                deleteAfterSeeding = j.optBoolean("deleteAfterSeeding", d.deleteAfterSeeding),
                aggressiveSeeding = j.optBoolean("aggressiveSeeding", d.aggressiveSeeding),
                seedPrivateForever = j.optBoolean("seedPrivateForever", d.seedPrivateForever),
                pureStream = j.optBoolean("pureStream", d.pureStream),
                omdbKey = j.optString("omdbKey", d.omdbKey),
                autoMatch = j.optBoolean("autoMatch", d.autoMatch),
                autoRemoveDuplicates = j.optBoolean("autoRemoveDuplicates", d.autoRemoveDuplicates),
                storageLimitGb = j.optInt("storageLimitGb", d.storageLimitGb),
                showDiagnostics = j.optBoolean("showDiagnostics", d.showDiagnostics),
                verboseLog = j.optBoolean("verboseLog", d.verboseLog),
                hideAdult = j.optBoolean("hideAdult", d.hideAdult),
                setupDone = j.optBoolean("setupDone", true),
            )
        }
    }
}

object Settings {
    private lateinit var prefs: Prefs
    private val _flow = MutableStateFlow(AppSettings())
    val flow = _flow.asStateFlow()
    val current get() = _flow.value

    fun init() {
        prefs = Prefs("settings")
        val json = prefs.getString("all", null)
        _flow.value = if (json != null) runCatching { AppSettings.fromJson(json) }.getOrDefault(AppSettings()) else legacy()
        applyTheme(_flow.value)
        WebProxy.apply(_flow.value)
    }

    /** Settings saved by earlier versions, one key per option. */
    private fun legacy(): AppSettings {
        val d = AppSettings()
        return d.copy(
            privateOnlyMode = prefs.getBoolean("private_only", d.privateOnlyMode),
            enableDht = prefs.getBoolean("dht", d.enableDht),
            enableLsd = prefs.getBoolean("lsd", d.enableLsd),
            enableUpnp = prefs.getBoolean("upnp", d.enableUpnp),
            encryption = runCatching { Encryption.valueOf(prefs.getString("enc", null)!!) }.getOrDefault(d.encryption),
            listenPort = prefs.getInt("port", d.listenPort),
            uploadLimitKBps = prefs.getInt("ul", d.uploadLimitKBps),
            downloadLimitKBps = prefs.getInt("dl", d.downloadLimitKBps),
            privateTrackerHosts = prefs.getString("private_hosts", d.privateTrackerHosts) ?: "",
            keepSeeding = prefs.getBoolean("keep_seeding", d.keepSeeding),
            seedRatio = prefs.getFloat("seed_ratio", d.seedRatio),
            seedHours = prefs.getInt("seed_hours", d.seedHours),
            omdbKey = prefs.getString("omdb_key", d.omdbKey) ?: "",
            autoMatch = prefs.getBoolean("auto_match", d.autoMatch),
            storageLimitGb = prefs.getInt("storage_limit_gb", d.storageLimitGb),
            autoPlayNext = prefs.getBoolean("auto_play_next", d.autoPlayNext),
            showDiagnostics = prefs.getBoolean("show_diagnostics", d.showDiagnostics),
        ).let { base ->
            // Only a real old install keeps the old plain theme. A fresh install has none of these keys
            // and gets the defaults (Galaxy); this used to force "DEFAULT" on every first run.
            val old = listOf("light_theme", "dht", "port", "enc", "ul", "dl").any { prefs.contains(it) }
            if (old) base.copy(themeMode = "DEFAULT", brightness = if (prefs.getBoolean("light_theme", false)) "LIGHT" else "DARK") else base
        }
    }

    /**
     * Change some settings based on the latest ones: use this rather than
     * update(current.copy(…)) from background work, so two changes made close together
     * (a site repair, a Drive sync, the settings screen) don't overwrite each other.
     */
    fun update(change: (AppSettings) -> AppSettings): Unit = synchronized(this) { update(change(current)) }

    fun update(s: AppSettings): Unit = synchronized(this) {
        val clean = s.copy(omdbKey = s.omdbKey.trim())
        prefs.edit().putString("all", clean.toJson()).apply()
        _flow.value = clean
        applyTheme(clean)
        TorrentEngine.applySettings(clean)
        WebProxy.apply(clean)
        io.github.aeradawn.riptide.sync.SettingsSync.noteLocalChange()
    }

    fun reset() = update(AppSettings(
        omdbKey = current.omdbKey, openSubtitlesKey = current.openSubtitlesKey,
        openSubtitlesUser = current.openSubtitlesUser, openSubtitlesPassword = current.openSubtitlesPassword,
    ))

    /** Use these settings for a moment without saving (e.g. to test a search connection). */
    fun preview(s: AppSettings) { _flow.value = s }

    /** Push appearance options into the live theme (also used for previews while editing). */
    fun applyTheme(s: AppSettings) {
        ThemeState.mode = s.themeMode
        ThemeState.brightness = s.brightness
        ThemeState.barebones = s.barebones
        ThemeState.accent = s.accent
        ThemeState.reduceMotion = s.reduceMotion || s.barebones
        ThemeState.aurora = s.auroraGlow && !s.barebones
        ThemeState.customHue = s.customHue
        ThemeState.glow = s.glowLevel
        ThemeState.font = s.fontStyle
        ThemeState.textScale = s.textScale
        ThemeState.corners = s.cornerScale
        ThemeState.headings = s.headingStyle
        ThemeState.opaqueButtons = s.opaqueButtons
        ThemeState.background = s.backgroundStyle
    }
}

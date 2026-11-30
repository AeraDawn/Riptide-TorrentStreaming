package com.example.torrentstream

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack
import java.net.URI

enum class Encryption { PREFER, REQUIRE, OFF }

data class AppSettings(
    /**
     * Private-tracker mode: turns DHT and Local Peer Discovery off for the whole session,
     * and applies "no DHT / LSD / PEX" to every torrent. Peers then come only from the
     * torrent's own trackers.
     */
    val privateOnlyMode: Boolean = false,
    val enableDht: Boolean = true,
    val enableLsd: Boolean = true,
    val enableUpnp: Boolean = true,
    val encryption: Encryption = Encryption.PREFER,
    /** 0 = let libtorrent pick. A fixed, port-forwarded port makes you "connectable". */
    val listenPort: Int = 0,
    val uploadLimitKBps: Int = 0,   // 0 = unlimited
    val downloadLimitKBps: Int = 0, // 0 = unlimited
    /**
     * Tracker hosts (e.g. "iptorrents.com, empirehost.me") whose torrents are treated as private
     * even if the torrent file's private flag is missing. Subdomains match too.
     */
    val privateTrackerHosts: String = "",
    /** Keep the torrent running in the background after you stop watching. */
    val keepSeeding: Boolean = true,
    /** Stop seeding once upload ÷ downloaded reaches this. 0 = no ratio target. */
    val seedRatio: Float = 1.0f,
    /** Stop seeding after this many hours of seeding. 0 = no time target. */
    val seedHours: Int = 0,
    /** TMDB API key (v3 key or v4 read access token): posters, summaries, episodes, trailers. */
    val tmdbKey: String = "",
    /** OMDb API key: IMDb, Rotten Tomatoes and Metacritic ratings. */
    val omdbKey: String = "",
    /** Look up artwork and details automatically when a torrent is added. */
    val autoMatch: Boolean = true,
    /** Cap on downloaded data, in GB. 0 = unlimited. Oldest-watched downloads are cleared first. */
    val storageLimitGb: Int = 0,
    val autoPlayNext: Boolean = true,
    val showDiagnostics: Boolean = false,
    /** App appearance; independent of the phone's own light/dark setting. */
    val lightTheme: Boolean = false,
) {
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

    private companion object {
        const val ALERT_MASK = (1 shl 0) or (1 shl 1) or (1 shl 2) or (1 shl 3) or (1 shl 4) or
            (1 shl 6) or (1 shl 9) or (1 shl 22)
    }

    fun toSettingsPack(): SettingsPack {
        val sp = SettingsPack()
        sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), dhtOn)
        sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), lsdOn)
        sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), enableUpnp)
        sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), enableUpnp)

        // Alert categories: error, peer, port mapping, storage, tracker, status,
        // performance warnings, piece progress (needed for tracker messages and PIECE_FINISHED).
        sp.setInteger(settings_pack.int_types.alert_mask.swigValue(), ALERT_MASK)

        sp.setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), uploadLimitKBps * 1024)
        sp.setInteger(settings_pack.int_types.download_rate_limit.swigValue(), downloadLimitKBps * 1024)

        val policy = when (encryption) {
            Encryption.REQUIRE -> settings_pack.enc_policy.pe_forced
            Encryption.PREFER -> settings_pack.enc_policy.pe_enabled
            Encryption.OFF -> settings_pack.enc_policy.pe_disabled
        }.swigValue()
        sp.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), policy)
        sp.setInteger(settings_pack.int_types.in_enc_policy.swigValue(), policy)
        sp.setInteger(
            settings_pack.int_types.allowed_enc_level.swigValue(),
            settings_pack.enc_level.pe_both.swigValue(),
        )

        if (listenPort in 1..65535) {
            sp.setString(
                settings_pack.string_types.listen_interfaces.swigValue(),
                "0.0.0.0:$listenPort,[::]:$listenPort",
            )
        }
        return sp
    }
}

object Settings {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow(AppSettings())
    val flow = _flow.asStateFlow()
    val current get() = _flow.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val d = AppSettings()
        _flow.value = AppSettings(
            privateOnlyMode = prefs.getBoolean("private_only", d.privateOnlyMode),
            enableDht = prefs.getBoolean("dht", d.enableDht),
            enableLsd = prefs.getBoolean("lsd", d.enableLsd),
            enableUpnp = prefs.getBoolean("upnp", d.enableUpnp),
            encryption = runCatching { Encryption.valueOf(prefs.getString("enc", null)!!) }
                .getOrDefault(d.encryption),
            listenPort = prefs.getInt("port", d.listenPort),
            uploadLimitKBps = prefs.getInt("ul", d.uploadLimitKBps),
            downloadLimitKBps = prefs.getInt("dl", d.downloadLimitKBps),
            privateTrackerHosts = prefs.getString("private_hosts", d.privateTrackerHosts)!!,
            keepSeeding = prefs.getBoolean("keep_seeding", d.keepSeeding),
            seedRatio = prefs.getFloat("seed_ratio", d.seedRatio),
            seedHours = prefs.getInt("seed_hours", d.seedHours),
            tmdbKey = prefs.getString("tmdb_key", d.tmdbKey)!!,
            omdbKey = prefs.getString("omdb_key", d.omdbKey)!!,
            autoMatch = prefs.getBoolean("auto_match", d.autoMatch),
            storageLimitGb = prefs.getInt("storage_limit_gb", d.storageLimitGb),
            autoPlayNext = prefs.getBoolean("auto_play_next", d.autoPlayNext),
            showDiagnostics = prefs.getBoolean("show_diagnostics", d.showDiagnostics),
            lightTheme = prefs.getBoolean("light_theme", d.lightTheme),
        )
        com.example.torrentstream.ui.ThemeState.light = _flow.value.lightTheme
    }

    fun update(s: AppSettings) {
        prefs.edit()
            .putBoolean("private_only", s.privateOnlyMode)
            .putBoolean("dht", s.enableDht)
            .putBoolean("lsd", s.enableLsd)
            .putBoolean("upnp", s.enableUpnp)
            .putString("enc", s.encryption.name)
            .putInt("port", s.listenPort)
            .putInt("ul", s.uploadLimitKBps)
            .putInt("dl", s.downloadLimitKBps)
            .putString("private_hosts", s.privateTrackerHosts)
            .putBoolean("keep_seeding", s.keepSeeding)
            .putFloat("seed_ratio", s.seedRatio)
            .putInt("seed_hours", s.seedHours)
            .putString("tmdb_key", s.tmdbKey.trim())
            .putString("omdb_key", s.omdbKey.trim())
            .putBoolean("auto_match", s.autoMatch)
            .putInt("storage_limit_gb", s.storageLimitGb)
            .putBoolean("auto_play_next", s.autoPlayNext)
            .putBoolean("show_diagnostics", s.showDiagnostics)
            .putBoolean("light_theme", s.lightTheme)
            .apply()
        _flow.value = s
        com.example.torrentstream.ui.ThemeState.light = s.lightTheme
        TorrentEngine.applySettings(s)
    }
}

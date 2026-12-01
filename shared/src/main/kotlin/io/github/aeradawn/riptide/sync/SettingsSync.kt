package io.github.aeradawn.riptide.sync

import io.github.aeradawn.riptide.AppSettings
import io.github.aeradawn.riptide.Settings
import org.json.JSONObject

/**
 * Settings travel with the library through Google Drive (settings.json in the app folder).
 * The most recent change wins: a change made here is sent; a newer change made on another
 * device is applied here. Options that only make sense per device (storage limit, network
 * port, speed limits, text size…) stay as they are on each device.
 */
object SettingsSync {
    /** Per-device options, never synced. */
    val local = setOf(
        "storageLimitGb", "listenPort", "wifiOnly", "enableUpnp", "maxConnections", "maxConnectionsPerTorrent",
        "uploadLimitKBps", "downloadLimitKBps", "readaheadMb", "bufferSeconds", "preferFfmpegAudio",
        "castAudioOffsetMs", "orientation", "textScale", "iconFollowsTheme", "passiveSeeding", "showDiagnostics", "verboseLog", "setupDone",
    )

    /** Set while applying settings from Drive, so that isn't mistaken for a local change. */
    @Volatile private var applying = false

    /** Called whenever settings are saved on this device. */
    fun noteLocalChange() {
        if (applying) return
        runCatching {
            SyncStore.put("settings.changedAt", System.currentTimeMillis().toString())
            if (SyncManager.syncSettings) SyncManager.requestSync(5_000)
        }
    }

    private fun shareable(s: AppSettings): JSONObject {
        val all = JSONObject(s.toJson())
        local.forEach { all.remove(it) }
        return all
    }

    /**
     * One round: [remote] is the settings.json on Drive (or null); returns the JSON to upload,
     * or null when Drive is already up to date. Applies newer remote settings here.
     */
    fun merge(remote: JSONObject?): Pair<JSONObject?, String?> {
        val changedHere = SyncStore.get("settings.changedAt").toLongOrNull() ?: 0L
        val lastSeen = SyncStore.get("settings.remoteAt").toLongOrNull() ?: 0L
        val remoteAt = remote?.optLong("updated") ?: 0L
        val remoteFrom = remote?.optString("device").orEmpty()

        // Newer settings from another device: apply them (keeping this device's own options).
        // (A device syncing settings for the first time takes Drive's, even if it was tweaked
        // already, so a fresh install can't overwrite everything with its defaults.)
        if (remote != null && remoteAt > lastSeen && (lastSeen == 0L || remoteAt > changedHere) && remoteFrom != deviceId()) {
            val mine = JSONObject(Settings.current.toJson())
            val theirs = remote.optJSONObject("settings") ?: JSONObject()
            theirs.keys().forEach { k -> if (k !in local) mine.put(k, theirs.get(k)) }
            applying = true
            try { Settings.update(AppSettings.fromJson(mine.toString())) } finally { applying = false }
            SyncStore.put("settings.remoteAt", remoteAt.toString())
            SyncStore.put("settings.changedAt", remoteAt.toString())
            return null to "settings updated from another device"
        }
        // Changed here since the last upload (or nothing on Drive yet): send them.
        if (remote == null || changedHere > remoteAt) {
            val at = maxOf(changedHere, System.currentTimeMillis().takeIf { remote == null } ?: changedHere)
            val doc = JSONObject().put("version", 1).put("updated", at).put("device", deviceId()).put("settings", shareable(Settings.current))
            SyncStore.put("settings.remoteAt", at.toString())
            SyncStore.put("settings.changedAt", at.toString())
            return doc to (if (remote == null) null else "settings sent")
        }
        return null to null
    }

    private fun deviceId(): String =
        SyncStore.get("settings.deviceId").ifBlank { java.util.UUID.randomUUID().toString().also { SyncStore.put("settings.deviceId", it) } }
}

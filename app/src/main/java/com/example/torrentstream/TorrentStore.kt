package com.example.torrentstream

import android.content.Context
import android.content.SharedPreferences
import org.libtorrent4j.TorrentInfo
import java.io.File

/**
 * Remembers which torrents (and which files in them) you've streamed, so they can be
 * re-added and keep seeding after the app restarts. Also tracks upload totals across
 * restarts for the ratio target.
 */
object TorrentStore {
    private lateinit var dir: File
    private lateinit var prefs: SharedPreferences

    data class Entry(val hash: String, val torrent: LoadedTorrent, val files: Set<Int>, val done: Boolean)

    fun init(context: Context) {
        dir = File(context.filesDir, "torrents").apply { mkdirs() }
        prefs = context.getSharedPreferences("torrents", Context.MODE_PRIVATE)
    }

    fun hashOf(ti: TorrentInfo): String = ti.infoHash().toHex()

    fun remember(t: LoadedTorrent, fileIndex: Int) {
        val hash = hashOf(t.info)
        val f = File(dir, "$hash.torrent")
        if (!f.exists()) f.writeBytes(t.bytes)
        prefs.edit()
            .putStringSet("files_$hash", files(hash) + fileIndex.toString())
            .putBoolean("done_$hash", false)
            .apply()
    }

    fun files(hash: String): Set<String> = prefs.getStringSet("files_$hash", emptySet())!!.toSet()

    fun all(): List<Entry> = dir.listFiles { f -> f.name.endsWith(".torrent") }.orEmpty().mapNotNull { f ->
        val hash = f.name.removeSuffix(".torrent")
        runCatching {
            Entry(
                hash = hash,
                torrent = LoadedTorrent.from(f.readBytes()),
                files = files(hash).mapNotNull { it.toIntOrNull() }.toSet(),
                done = prefs.getBoolean("done_$hash", false),
            )
        }.getOrNull()
    }

    fun isDone(hash: String) = prefs.getBoolean("done_$hash", false)
    fun markDone(hash: String) = prefs.edit().putBoolean("done_$hash", true).apply()

    fun uploaded(hash: String) = prefs.getLong("up_$hash", 0L)
    fun addUploaded(hash: String, bytes: Long) {
        if (bytes > 0) prefs.edit().putLong("up_$hash", uploaded(hash) + bytes).apply()
    }

    fun seedStart(hash: String): Long? = prefs.getLong("seed_$hash", 0L).takeIf { it > 0 }
    fun setSeedStart(hash: String, time: Long) = prefs.edit().putLong("seed_$hash", time).apply()

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        prefs.edit().clear().apply()
    }
}

package io.github.aeradawn.riptide

import org.libtorrent4j.TorrentInfo
import java.io.File

/**
 * Keeps the original .torrent files (the library is built on them) plus per-torrent seeding
 * state: which files were streamed, whether the seeding target was reached, upload totals.
 */
object TorrentStore {
    private lateinit var dir: File
    private lateinit var prefs: Prefs

    data class Entry(val hash: String, val torrent: LoadedTorrent, val files: Set<Int>, val done: Boolean)

    fun init() {
        dir = File(Platform.dataDir, "torrents").apply { mkdirs() }
        prefs = Prefs("torrents")
    }

    fun hashOf(ti: TorrentInfo): String = ti.infoHash().toHex()

    /** Save the .torrent so it can be re-opened later (library, seeding after restart). */
    fun saveTorrent(t: LoadedTorrent) {
        val f = File(dir, "${hashOf(t.info)}.torrent")
        if (!f.exists()) f.writeBytes(t.bytes)
    }

    fun load(hash: String): LoadedTorrent? =
        File(dir, "$hash.torrent").takeIf { it.exists() }?.let { runCatching { LoadedTorrent.from(it.readBytes()) }.getOrNull() }

    fun deleteTorrentFile(hash: String) {
        File(dir, "$hash.torrent").delete()
    }

    /** Forget a torrent completely: its .torrent and everything noted about it. */
    fun forget(hash: String) {
        deleteTorrentFile(hash)
        prefs.edit().remove("files_$hash").remove("done_$hash").remove("last_$hash").apply()
        forgetSeeding(hash)
    }

    fun remember(t: LoadedTorrent, fileIndex: Int) {
        val hash = hashOf(t.info)
        saveTorrent(t)
        prefs.edit()
            .putStringSet("files_$hash", files(hash) + fileIndex.toString())
            .putBoolean("done_$hash", false)
            .apply()
    }

    /** Stop wanting [indices] of [hash] (cancelled downloads). */
    fun unremember(hash: String, indices: Collection<Int>) {
        val left = files(hash) - indices.map { it.toString() }.toSet()
        prefs.edit().putStringSet("files_$hash", left).apply()
    }

    /** The file last opened to play from [hash]: with Keep seeding, the one that finishes in the background. */
    fun lastFile(hash: String): Int? = prefs.getInt("last_$hash", -1).takeIf { it >= 0 }
    fun setLastFile(hash: String, index: Int) = prefs.edit().putInt("last_$hash", index).apply()

    fun files(hash: String): Set<String> = prefs.getStringSet("files_$hash", emptySet())!!.toSet()

    /** Torrents with seeding state (i.e. something was streamed from them). */
    fun all(): List<Entry> = dir.listFiles { f -> f.name.endsWith(".torrent") }.orEmpty().mapNotNull { f ->
        val hash = f.name.removeSuffix(".torrent")
        val files = files(hash).mapNotNull { it.toIntOrNull() }.toSet()
        if (files.isEmpty()) return@mapNotNull null
        runCatching {
            Entry(hash, LoadedTorrent.from(f.readBytes()), files, prefs.getBoolean("done_$hash", false))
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

    /** Forget seeding state for one torrent (its data was deleted); the .torrent is kept. */
    fun forgetSeeding(hash: String) {
        prefs.edit().remove("files_$hash").remove("done_$hash").remove("up_$hash").remove("seed_$hash").remove("last_$hash").apply()
    }

    /** Forget all seeding state; .torrent files (the library) are kept. */
    fun clearSeedingState() = prefs.edit().clear().apply()
}

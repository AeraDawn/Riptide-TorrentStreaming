package io.github.aeradawn.riptide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import java.io.File
import java.util.Locale

/**
 * Subtitle and font files that come with a torrent, next to its videos: which belong to a
 * video, and fetching them (they're tiny). Shared by both players (S3); each attaches them its
 * own way (Android: ExternalSubtitles, Windows: VLC).
 */
object TorrentSubFiles {
    data class SubFile(val file: File, val label: String, val language: String?)

    private val EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "ttml", "dfxp")

    fun isSubtitle(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    private val EPISODE = Regex("(?i)s(\\d{1,2})[ ._-]?e(\\d{1,3})")

    /** Subtitle files in the torrent that belong to [stream]'s video, best matches first. */
    fun inTorrent(stream: TorrentStream): List<Pair<Int, String>> {
        val ti = TorrentEngine.infoOf(stream.infoHash) ?: return emptyList()
        val fs = ti.files()
        val videoPath = fs.filePath(stream.fileIndex)
        val stem = File(videoPath).nameWithoutExtension.lowercase()
        val episode = EPISODE.find(stem)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val videoCount = (0 until fs.numFiles()).count { fs.fileName(it).substringAfterLast('.').lowercase() in setOf("mkv", "mp4", "avi", "m4v", "webm", "mov", "ts") }
        return (0 until fs.numFiles()).mapNotNull { i ->
            val path = fs.filePath(i)
            if (!isSubtitle(path)) return@mapNotNull null
            val p = path.lowercase()
            val score = when {
                File(p).name.startsWith(stem) -> 3
                File(p).parentFile?.name == stem -> 3
                episode != null && EPISODE.find(File(p).name + " " + (File(p).parentFile?.name ?: ""))?.let { m ->
                    m.groupValues[1].toInt() to m.groupValues[2].toInt()
                } == episode -> 2
                videoCount == 1 -> 1
                else -> 0
            }
            if (score == 0) null else Triple(i, path, score)
        }.sortedByDescending { it.third }.map { it.first to it.second }
    }

    /** Download (they're tiny) and return the torrent's subtitle files for this video. */
    suspend fun fetch(stream: TorrentStream, onStatus: (String) -> Unit): List<SubFile> = withContext(Dispatchers.IO) {
        val found = inTorrent(stream)
        if (found.isEmpty()) return@withContext emptyList()
        val dir = TorrentEngine.torrentDir(stream.infoHash)
        val ti = TorrentEngine.infoOf(stream.infoHash)!!
        val missing = found.filter { (i, path) -> File(dir, path).length() != ti.files().fileSize(i) }
        if (missing.isNotEmpty()) {
            onStatus("Downloading ${missing.size} subtitle file${if (missing.size == 1) "" else "s"} from the torrent…")
            TorrentEngine.prioritize(stream.infoHash, missing.map { it.first }, Priority.TOP_PRIORITY)
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline &&
                missing.any { (i, path) -> File(dir, path).length() != ti.files().fileSize(i) || !TorrentEngine.fileComplete(stream.infoHash, i) }) delay(1000)
        }
        val ready = found.filter { (i, path) -> TorrentEngine.fileComplete(stream.infoHash, i) && File(dir, path).isFile }
        TorrentEngine.note("PLAYER", "Subtitle files in the torrent for this video: ${found.size}, ready: ${ready.size}")
        ready.map { (_, path) ->
            val name = File(path).name
            val folder = File(path).parentFile?.name
            val label = if (folder != null && folder.equals("subs", true).not() && name.length < 12) "$folder/$name" else name.substringBeforeLast('.')
            SubFile(File(dir, path), label, languageOf(name))
        }
    }

    fun isAss(path: String) = path.substringAfterLast('.').lowercase() in setOf("ass", "ssa")

    /** Same language, whether written as "en", "eng" or "English". */
    fun sameLanguage(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        fun iso3(x: String) = x.lowercase().substringBefore('-').let { t ->
            runCatching { Locale(t).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: Locale.getISOLanguages().firstOrNull { Locale(it).getDisplayLanguage(Locale.ENGLISH).equals(t, true) }?.let { Locale(it).isO3Language }
                ?: t
        }
        return iso3(a) == iso3(b)
    }

    /** The best of [subs] for [lang]: same language (else unknown), ASS first when [preferAss]. */
    fun best(subs: List<SubFile>, lang: String, preferAss: Boolean, preferFull: Boolean = true): SubFile? {
        val same = subs.filter { sameLanguage(it.language, lang) }.ifEmpty { subs.filter { it.language == null } }
            // S10: "Signs"/"Songs" files only carry the odd line; full ones first.
            .sortedBy { preferFull && SubtitleChoice.isPartial(it.label) }
        return if (preferAss) same.firstOrNull { isAss(it.file.name) } ?: same.firstOrNull() else same.firstOrNull()
    }

    private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc")
    private const val FONTS_MAX_BYTES = 80L * 1024 * 1024

    /** Font files in the torrent (fansub releases ship them in a "Fonts" folder), up to 80 MB in all. */
    private fun fontsInTorrent(stream: TorrentStream): List<Pair<Int, String>> {
        val fs = TorrentEngine.infoOf(stream.infoHash)?.files() ?: return emptyList()
        var total = 0L
        return (0 until fs.numFiles()).filter { fs.filePath(it).substringAfterLast('.').lowercase() in FONT_EXTENSIONS }
            .sortedBy { fs.fileSize(it) }
            .takeWhile { total += fs.fileSize(it); total <= FONTS_MAX_BYTES }
            .map { it to fs.filePath(it) }
    }

    /**
     * The torrent's font files that are on disk; with [download], fetches the missing ones first
     * (at most 60 s). Only worth it when ASS subtitles are shown.
     */
    suspend fun fonts(stream: TorrentStream, download: Boolean): List<File> = withContext(Dispatchers.IO) {
        val found = runCatching { fontsInTorrent(stream) }.getOrDefault(emptyList())
        if (found.isEmpty()) return@withContext emptyList()
        val dir = TorrentEngine.torrentDir(stream.infoHash)
        fun done(i: Int) = runCatching { TorrentEngine.fileComplete(stream.infoHash, i) }.getOrDefault(false)
        val missing = found.filter { (i, _) -> !done(i) }
        if (download && missing.isNotEmpty()) {
            TorrentEngine.prioritize(stream.infoHash, missing.map { it.first }, Priority.TOP_PRIORITY)
            val deadline = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < deadline && missing.any { (i, _) -> !done(i) }) delay(1000)
        }
        val ready = found.filter { (i, path) -> done(i) && File(dir, path).isFile }.map { (_, path) -> File(dir, path) }
        TorrentEngine.note("PLAYER", "Fonts in the torrent: ${found.size}, ready: ${ready.size}")
        ready
    }

    /** Guess a language from names like "2_English.srt" or "Show.S01E01.eng.srt". */
    fun languageOf(name: String): String? {
        val iso = Locale.getISOLanguages()
        val byIso3 = iso.associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") }
        val byName = iso.associateBy { Locale(it).getDisplayLanguage(Locale.ENGLISH).lowercase() }
        val tokens = name.lowercase().substringBeforeLast('.').split(Regex("[^a-z]+")).filter { it.isNotBlank() }.reversed()
        for (t in tokens) {
            when {
                t.length >= 4 -> byName[t]?.let { return it }
                t.length == 3 -> byIso3[t]?.let { return it }
                t.length == 2 && t in iso && tokens.size > 1 -> return t
            }
        }
        return null
    }

}

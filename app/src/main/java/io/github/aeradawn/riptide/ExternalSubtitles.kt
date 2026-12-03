package io.github.aeradawn.riptide

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import java.io.File
import java.util.Locale

/** A subtitle file shown alongside the video (from the torrent, or loaded from the phone). */
data class ExternalSub(val path: String, val label: String, val language: String?) {
    val mime: String get() = ExternalSubtitles.mimeFor(path)
}

/**
 * Subtitles that aren't inside the video file: .srt/.ass/.vtt files that come with the torrent,
 * or ones the user picks on the phone. Both the phone player and the cast converter build their
 * media through [mediaSource], so the same subtitles can be shown or burned in.
 */
@OptIn(UnstableApi::class)
object ExternalSubtitles {
    private val EXTENSIONS = setOf("srt", "ass", "ssa", "vtt", "ttml", "dfxp")
    /** Labels start with this so the player can tell loaded subtitles from built-in ones. */
    const val TAG = " "

    fun mimeFor(path: String) = when (path.substringAfterLast('.').lowercase()) {
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "vtt" -> MimeTypes.TEXT_VTT
        "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    fun isSubtitle(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /** Media for [stream] with [subs] attached as extra subtitle tracks; [ass]: styled ASS (see [AssSupport]). */
    fun mediaSource(stream: TorrentStream, uri: Uri, subs: List<ExternalSub>, ass: AssSupport? = null): MediaSource {
        val item = MediaItem.Builder().setUri(uri)
            .setSubtitleConfigurations(subs.map { s ->
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(File(s.path)))
                    .setId("ext:" + s.path)
                    .setMimeType(s.mime)
                    .setLanguage(s.language)
                    .setLabel(TAG + s.label)
                    .build()
            }).build()
        val factory = if (ass != null) DefaultMediaSourceFactory(RoutingFactory(stream), ass.extractors()).setSubtitleParserFactory(ass.subtitleParsers)
            else DefaultMediaSourceFactory(RoutingFactory(stream))
        return factory.createMediaSource(item)
    }

    /** torrent:// URIs read from the torrent; everything else (subtitle files) from disk. */
    private class RoutingFactory(private val stream: TorrentStream) : DataSource.Factory {
        override fun createDataSource(): DataSource = Routing(stream)
    }

    private class Routing(private val stream: TorrentStream) : DataSource {
        private var current: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
        override fun open(dataSpec: DataSpec): Long {
            val d = if (dataSpec.uri.scheme == "torrent") TorrentDataSource(stream) else FileDataSource()
            listeners.forEach(d::addTransferListener)
            current = d
            return d.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = current!!.read(buffer, offset, length)
        override fun getUri(): Uri? = current?.uri
        override fun close() { current?.close(); current = null }
    }

    // ---- Remembered per video ----

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("external_subs", Context.MODE_PRIVATE)

    fun saved(ctx: Context, hash: String, index: Int): List<ExternalSub> =
        prefs(ctx).getString("$hash:$index", null).orEmpty().lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split('\t')
            ExternalSub(parts[0], parts.getOrElse(1) { File(parts[0]).name }, parts.getOrNull(2)?.ifBlank { null })
                .takeIf { File(it.path).isFile }
        }

    fun save(ctx: Context, hash: String, index: Int, subs: List<ExternalSub>) {
        prefs(ctx).edit().putString("$hash:$index", subs.joinToString("\n") { "${it.path}\t${it.label}\t${it.language.orEmpty()}" }).apply()
    }

    /** Copy a subtitle file the user picked into app storage. */
    suspend fun importFromPhone(ctx: Context, uri: Uri): ExternalSub = withContext(Dispatchers.IO) {
        val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitles.srt"
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").let { if (isSubtitle(it)) it else "$it.srt" }
        val dir = File(ctx.filesDir, "subtitles").apply { mkdirs() }
        val out = File(dir, "${System.currentTimeMillis()}-$safe")
        ctx.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
        if (out.length() == 0L) { out.delete(); error("That file is empty") }
        ExternalSub(out.absolutePath, name.substringBeforeLast('.'), languageOf(name))
    }

    // ---- Files that come with the torrent ----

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
    suspend fun fetchFromTorrent(stream: TorrentStream, onStatus: (String) -> Unit): List<ExternalSub> = withContext(Dispatchers.IO) {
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
            ExternalSub(File(dir, path).absolutePath, label, languageOf(name))
        }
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

    fun isExternal(label: String?) = label?.startsWith(TAG) == true
    fun pathFor(subs: List<ExternalSub>, label: String?) = subs.firstOrNull { TAG + it.label == label }?.path
}

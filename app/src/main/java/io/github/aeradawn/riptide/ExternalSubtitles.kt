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
import kotlinx.coroutines.withContext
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
    /** Labels start with this so the player can tell loaded subtitles from built-in ones. */
    const val TAG = " "

    fun mimeFor(path: String) = when (path.substringAfterLast('.').lowercase()) {
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "vtt" -> MimeTypes.TEXT_VTT
        "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    fun isSubtitle(name: String) = TorrentSubFiles.isSubtitle(name)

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

    // ---- Files that come with the torrent (found and fetched by the shared TorrentSubFiles) ----

    fun inTorrent(stream: TorrentStream): List<Pair<Int, String>> = TorrentSubFiles.inTorrent(stream)

    suspend fun fetchFromTorrent(stream: TorrentStream, onStatus: (String) -> Unit): List<ExternalSub> =
        TorrentSubFiles.fetch(stream, onStatus).map { ExternalSub(it.file.absolutePath, it.label, it.language) }

    suspend fun fontsFromTorrent(stream: TorrentStream, download: Boolean): List<File> = TorrentSubFiles.fonts(stream, download)

    fun isAss(path: String) = path.substringAfterLast('.').lowercase() in setOf("ass", "ssa")

    /**
     * The best of [subs] for [lang]: same language (or unknown), styled ASS first when
     * [preferAss] (S4). Null when none is in that language.
     */
    fun best(subs: List<ExternalSub>, lang: String, preferAss: Boolean): ExternalSub? {
        val same = subs.filter { SubtitleSearch.sameLanguage(it.language, lang) }.ifEmpty { subs.filter { it.language == null } }
            // S10: "Signs"/"Songs" files only carry the odd line; full ones first.
            .sortedBy { Settings.current.preferFullSubtitles && SubtitleChoice.isPartial(it.label) }
        return if (preferAss) same.firstOrNull { isAss(it.path) } ?: same.firstOrNull() else same.firstOrNull()
    }

    fun languageOf(name: String): String? = TorrentSubFiles.languageOf(name)

    fun isExternal(label: String?) = label?.startsWith(TAG) == true
    fun pathFor(subs: List<ExternalSub>, label: String?) = subs.firstOrNull { TAG + it.label == label }?.path
}

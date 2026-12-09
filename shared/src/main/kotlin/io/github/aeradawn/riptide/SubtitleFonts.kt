package io.github.aeradawn.riptide

import java.io.File

/**
 * S9: fonts you imported for subtitles (.ttf/.otf/.ttc), kept in the app's data folder like
 * [LutStore]. The one picked in Settings ([AppSettings.subtitleFont], a file name; "" = the
 * system's) draws plain subtitles; all of them are given to libass, so ASS subtitles that name
 * one of them find it. Android only for now (VLC on Windows needs fonts installed in Windows).
 */
object FontStore {
    internal var dir: () -> File = { File(Platform.dataDir, "fonts") }
    private val EXTENSIONS = setOf("ttf", "otf", "ttc")
    private const val MAX_BYTES = 40L * 1024 * 1024

    fun files(): List<File> =
        dir().listFiles { f -> f.isFile && f.extension.lowercase() in EXTENSIONS }?.sortedBy { it.name.lowercase() }.orEmpty()

    /** File names, as kept in Settings. */
    fun names(): List<String> = files().map { it.name }

    /** A name to show: the file name without its extension. */
    fun label(name: String) = name.substringBeforeLast('.')

    fun file(name: String): File? = name.takeIf { it.isNotBlank() }?.let { File(dir(), it) }?.takeIf { it.isFile }

    /** Checks and saves a font; returns its file name. Throws IllegalArgumentException when it isn't one. */
    fun import(fileName: String, bytes: ByteArray): String {
        require(bytes.size in 12..MAX_BYTES) { "That file is too big or too small for a font." }
        require(isFont(bytes)) { "That isn't a font file (.ttf, .otf or .ttc)." }
        val ext = fileName.substringAfterLast('.', "").lowercase().takeIf { it in EXTENSIONS }
            ?: if (bytes[0] == 'O'.code.toByte()) "otf" else if (bytes[0] == 't'.code.toByte()) "ttc" else "ttf"
        val base = fileName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").trim().take(40).ifBlank { "Font" }
        val f = File(dir().apply { mkdirs() }, "$base.$ext")
        SafeFiles.write(f, bytes)
        return f.name
    }

    fun remove(name: String) {
        file(name)?.delete()
    }

    /** TrueType (00 01 00 00 or "true"), OpenType ("OTTO") or a collection ("ttcf"). */
    internal fun isFont(b: ByteArray): Boolean {
        if (b.size < 4) return false
        val tag = String(b, 0, 4, Charsets.ISO_8859_1)
        return tag == "OTTO" || tag == "ttcf" || tag == "true" ||
            (b[0] == 0.toByte() && b[1] == 1.toByte() && b[2] == 0.toByte() && b[3] == 0.toByte())
    }
}

package io.github.aeradawn.riptide

import java.io.File

/** Saving small JSON files so a crash or power cut mid-save never loses them. */
object SafeFiles {
    /**
     * Writes [text] to a temporary file next to [file], then puts it in place. On Windows a
     * plain rename can't replace an existing file (and delete-then-rename leaves a gap where a
     * crash loses both), so it falls back to an atomic replace.
     */
    fun write(file: File, text: String) = write(file, text.toByteArray())

    fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        // Forced to disk before it replaces the old file: after a power cut the replaced file
        // could otherwise come back empty.
        java.io.FileOutputStream(tmp).use { out -> out.write(bytes); out.fd.sync() }
        if (tmp.renameTo(file)) return
        try {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The file to read: [file], or the temporary copy a save left behind if [file] is missing. */
    fun readable(file: File): File? = when {
        file.exists() -> file
        File(file.parentFile, file.name + ".tmp").exists() -> File(file.parentFile, file.name + ".tmp")
        else -> null
    }
}

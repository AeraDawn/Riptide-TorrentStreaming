package io.github.aeradawn.riptide

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Saves uncaught exceptions so the next launch can show what happened (and avoid crash loops). */
object CrashLog {
    private val file get() = File(Platform.dataDir, "last-crash.txt")
    private val marker get() = File(Platform.dataDir, "running.lock")

    /** True if the app didn't shut down cleanly last time. */
    var previousRunCrashed = false
        private set

    /** The saved crash report, if any (shown once). */
    var lastCrash: String? = null
        private set

    fun install() {
        previousRunCrashed = marker.exists() && file.exists()
        lastCrash = file.takeIf { it.exists() }?.readText()
        marker.writeText(System.currentTimeMillis().toString())
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                file.writeText("Thread: ${t.name}\n$sw")
            }
            previous?.uncaughtException(t, e)
        }
    }

    fun clear() {
        file.delete()
        lastCrash = null
    }

    /** Call on a normal exit. */
    fun cleanExit() {
        marker.delete()
    }
}

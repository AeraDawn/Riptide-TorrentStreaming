package io.github.aeradawn.riptide

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Saves crash details so they can be shown (and copied) the next time the app opens —
 * there's no logcat when you only have a phone.
 */
object CrashLog {
    private lateinit var file: File

    /** True if the previous run ended in a crash; used to avoid crash loops on startup. */
    var previousRunCrashed = false
        private set

    fun init(context: Context) {
        file = File(context.filesDir, "last_crash.txt")
        previousRunCrashed = file.exists() || (Build.VERSION.SDK_INT >= 30 && runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            val seen = context.getSharedPreferences("crashlog", Context.MODE_PRIVATE).getLong("seen", 0)
            last != null && last.timestamp > seen && last.reason in setOf(
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
            )
        }.getOrDefault(false))
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                file.writeText(
                    "App ${BuildInfo.text}\nCrash in thread '${thread.name}':\n${e.stackTraceToString()}"
                )
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Report about the previous run's crash, or null. Each crash is reported once. */
    fun takeReport(context: Context): String? {
        val sb = StringBuilder()
        if (file.exists()) {
            sb.append(file.readText().take(6000))
            file.delete()
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val prefs = context.getSharedPreferences("crashlog", Context.MODE_PRIVATE)
            val am = context.getSystemService(ActivityManager::class.java)
            val last = runCatching {
                am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            }.getOrNull()
            if (last != null && last.timestamp > prefs.getLong("seen", 0)) {
                prefs.edit().putLong("seen", last.timestamp).apply()
                val reason = when (last.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash (inside libtorrent or a decoder)"
                    ApplicationExitInfo.REASON_CRASH -> "app crash"
                    ApplicationExitInfo.REASON_ANR -> "app froze (ANR)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: low memory"
                    else -> null
                }
                if (reason != null) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append("Android exit reason: $reason\n${last.description ?: ""}")
                    if (Build.VERSION.SDK_INT >= 31 && last.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                        nativeTraceSummary(last)?.let { sb.append("\n--- native trace ---\n").append(it) }
                    }
                    sb.append("\nApp ${BuildInfo.text}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
                }
            }
        }
        val report = sb.toString().takeIf { it.isNotBlank() }
        if (report != null) runCatching {
            val logs = File(context.filesDir, "logs").apply { mkdirs() }
            File(logs, "last_crash_report.txt").writeText(report)
        }
        return report
    }
}

/**
 * Native crash traces are binary (protobuf tombstones); pull out the readable lines that
 * matter: signal/abort message and stack frames naming libraries and functions.
 */
@androidx.annotation.RequiresApi(31)
private fun nativeTraceSummary(info: ApplicationExitInfo): String? = runCatching {
    val bytes = info.traceInputStream?.use { it.readBytes() } ?: return@runCatching null
    val strings = mutableListOf<String>()
    val cur = StringBuilder()
    for (b in bytes) {
        val c = b.toInt() and 0xff
        if (c in 32..126) cur.append(c.toChar()) else {
            if (cur.length >= 6) strings += cur.toString()
            cur.setLength(0)
        }
    }
    if (cur.length >= 6) strings += cur.toString()
    strings.filter {
        it.contains("SIG") || it.contains("Abort", true) || it.contains(".so") || it.contains("::") ||
            it.contains("fault", true) || it.contains("Cause", true)
    }.distinct().take(60).joinToString("\n").take(5000)
}.getOrNull()

private object BuildInfo {
    val text = "Riptide " + io.github.aeradawn.riptide.ui.AppVersion.name
}

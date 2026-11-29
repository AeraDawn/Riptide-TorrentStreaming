package com.example.torrentstream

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

    fun init(context: Context) {
        file = File(context.filesDir, "last_crash.txt")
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
                    sb.append("\nApp ${BuildInfo.text}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
                }
            }
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }
}

private object BuildInfo {
    val text = "TorrentStream 1.0"
}

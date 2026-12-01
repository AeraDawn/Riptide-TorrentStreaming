package io.github.aeradawn.riptide

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Android side of the small platform layer the shared code uses (the Windows app has its own
 * `Platform` with the same members). Set up first thing in [App.onCreate].
 */
@SuppressLint("StaticFieldLeak") // application context only
object Platform {
    lateinit var context: Context
        private set

    fun init(app: Context) { context = app.applicationContext }

    const val isDesktop = false
    /** "phone" in user-facing text (the Windows app says "PC"). */
    const val deviceName = "phone"

    val appVersion: String by lazy {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0"
    }

    /** A plain-language message for errors only this platform produces (Google sign-in). */
    fun describeError(e: Throwable): String? = (e as? com.google.android.gms.common.api.ApiException)?.let {
        if (it.statusCode == 10) "Google rejected this app (developer error). Check the package name and SHA-1 in your Google Cloud OAuth client."
        else "Google sign-in failed (code ${it.statusCode})."
    }

    val dataDir: File get() = context.filesDir
    val cacheDir: File get() = context.cacheDir

    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Offers a log file to another app (email, chat, files). */
    fun shareLog(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** A named key/value store: SharedPreferences here, a JSON file on Windows. */
class Prefs(name: String) : SharedPreferences by Platform.context.getSharedPreferences(name, Context.MODE_PRIVATE)

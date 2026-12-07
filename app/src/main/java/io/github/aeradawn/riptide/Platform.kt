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

    /**
     * Encrypts a small private file's contents with a key in the Android Keystore (it can't be
     * copied off the phone); null if the Keystore won't, so the caller doesn't write it out.
     */
    fun seal(plain: ByteArray): ByteArray? = KeystoreSeal.seal(plain)

    /** Decrypts what [seal] made; null if it can't be (key reset, damaged file). */
    fun open(sealed: ByteArray): ByteArray? = KeystoreSeal.open(sealed)

    /**
     * App-private internal storage: libtorrent 2.x memory-maps files while writing, and mmap on
     * Android's shared/external storage (FUSE) can crash the app with SIGBUS.
     */
    val downloadsRoot: File get() = File(context.filesDir, "downloads").apply { mkdirs() }

    /** True on Wi-Fi/Ethernet (or any unmetered network). */
    fun onUnmeteredNetwork(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }
    val cacheDir: File get() = context.cacheDir

    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Opens the player activity for a file that's ready to stream. */
    fun openPlayer(hash: String, fileIndex: Int) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_HASH, hash)
                .putExtra(PlayerActivity.EXTRA_INDEX, fileIndex)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Media volume, 0..1 (the phone's music volume). Used by the beta self-test. */
    var mediaVolume: Float
        get() {
            val a = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            return a.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        }
        set(v) {
            val a = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            runCatching { a.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (v.coerceIn(0f, 1f) * max).roundToIntCompat(), 0) }
        }

    private fun Float.roundToIntCompat() = kotlin.math.round(this).toInt()

    /**
     * Beta self-test: convert [stream] for a TV (no TV needed) from [fromMs] until the first
     * segments are ready; true if they were. Cleans up after itself.
     */
    suspend fun testConvert(stream: TorrentStream, fromMs: Long, timeoutMs: Long): Boolean {
        val dir = java.io.File(context.cacheDir, "selftest-hls").apply { deleteRecursively(); mkdirs() }
        val t = io.github.aeradawn.riptide.transcode.HlsTranscoder(context, stream, fromMs, dir, 720)
        t.onStatus = { TorrentEngine.note("SELFTEST", "converter: $it") }
        return try {
            t.start()
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { runCatching { t.ready.await() }.isSuccess } == true
        } finally {
            t.stop()
            kotlinx.coroutines.delay(1_000)
            dir.deleteRecursively()
        }
    }

    /**
     * Beta self-test: play [url] (a converted TV segment) silently for a moment in a hidden
     * player; true once it has played past 1.5 s, false on an error, null if it couldn't tell.
     */
    suspend fun testPlayable(url: String, timeoutMs: Long): Boolean? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        val p = androidx.media3.exoplayer.ExoPlayer.Builder(context).build()
        try {
            p.volume = 0f
            p.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
            p.prepare()
            p.play()
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                while (true) {
                    if (p.playerError != null) return@withTimeoutOrNull false
                    if (p.currentPosition > 1_500) return@withTimeoutOrNull true
                    kotlinx.coroutines.delay(200)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } finally { p.release() }
    }

    /** Puts text on the clipboard and says so. */
    fun copy(text: String) {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Riptide", text))
        android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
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

    /** Creates a filtered ZIP and opens Android's share sheet for it. */
    fun createDiagnosticsBundle(): File? = DiagnosticBundle.create(context)

    fun shareDiagnosticsBundle(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newUri(context.contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share Riptide diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** A named key/value store: SharedPreferences here, a JSON file on Windows. */
class Prefs(name: String) : SharedPreferences by Platform.context.getSharedPreferences(name, Context.MODE_PRIVATE)

/** A .torrent file opened from another app or picked in the add sheet. */
fun AddController.addFile(context: Context, uri: Uri) =
    addFile("torrent file") { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }

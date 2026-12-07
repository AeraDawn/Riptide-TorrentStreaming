package io.github.aeradawn.riptide

import android.content.Context
import android.os.Build
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds a shareable, privacy-filtered snapshot without including torrent data or settings files.
 * The archive is written under files/logs so the existing FileProvider can share it safely.
 */
object DiagnosticBundle {
    private val secretValue = Regex(
        """(?i)\b(passkey|pid|authkey|torrent_pass|apikey|api_key|rsskey|rss_key|token|access_token|auth|secret|sig|signature|cookie|password|authorization|key)=([^&\s"'<>]+)"""
    )
    private val bearer = Regex("""(?i)(\bBearer\s+)[A-Za-z0-9._~+/=-]+""")
    private val url = Regex("""(?i)\b(?:https?|udp|wss?)://[^\s"'<>]+""")
    private val ipv4 = Regex("""(?<![\w.])\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}(?![\w.])""")
    private val ipv6 = Regex("""\[(?:[0-9a-fA-F]{1,4}:){2,}[0-9a-fA-F:]*]""")
    private val longHex = Regex("""(?i)\b[0-9a-f]{24,}\b""")
    private val hashLabel = Regex("""(?i)\b(?:torrent|infohash|hash)(?:\s+|=|:)\s*[0-9a-f]{6,40}\b""")
    private val magnet = Regex("""(?i)\bmagnet:\?[^\s"'<>]+""")
    private val torrentHash = Regex("""(?i)(Torrent\s+)[0-9a-f]{6,}(:)""")
    private val trackerHosts = Regex("""trackers=\[[^]]*]""")
    private val trackerMessage = Regex("""Last tracker message:.*""")
    private val trackerLogLine = Regex("""^(\S+\s+TRACKER_[A-Z_]+:).*""")

    fun create(context: Context): File? = runCatching {
        VerboseLog.flushAndWait()
        val logs = File(context.filesDir, "logs").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val version = Platform.appVersion.replace(Regex("[^A-Za-z0-9._-]"), "_").take(24).ifBlank { "unknown" }
        val archive = File(logs, "riptide-diagnostics-$version-$stamp.zip")
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            addText(zip, "README.txt", """
                Riptide diagnostic bundle
                Generated: ${Date()}

                Contents:
                - summary.txt: app, Android and device version details
                - recent-events.txt: current torrent/player diagnostic snapshot
                - crash-report.txt: most recently captured crash report, when available
                - logs/: current and previous verbose logs, when available

                Privacy filtering:
                - Tracker URLs/hosts, passkeys, API keys, tokens, long torrent hashes and IP addresses are redacted.
                - Torrent payloads, downloads, library databases, account data and settings files are not included.
                - Event text can still contain media/file names or other contextual details. Review the archive before sharing it publicly.
                - Enable Settings > Advanced > Verbose log before reproducing an issue to capture more detail.
            """.trimIndent())

            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val legacyVersionCode = info.versionCode.toLong()
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else legacyVersionCode
            addText(zip, "summary.txt", buildString {
                appendLine("Generated: ${Date()}")
                appendLine("App: ${BuildChannel.APP_NAME}")
                appendLine("App version: ${Platform.appVersion}")
                appendLine("Version code: $versionCode")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
                appendLine("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
                appendLine("Locale: ${Locale.getDefault().toLanguageTag()}")
                appendLine("Time zone: ${TimeZone.getDefault().id}")
            })
            addText(zip, "recent-events.txt", sanitize(TorrentEngine.diagnostics(), diagnostics = true))
            File(logs, "last_crash_report.txt").takeIf { it.isFile }?.let {
                addSanitizedFile(zip, "crash-report.txt", it)
            }
            listOf("verbose.log", "previous.log", "app.log", "peers.log", "torrent.log").forEach { name ->
                File(logs, name).takeIf { it.isFile && it.length() > 0 }?.let { file ->
                    addSanitizedFile(zip, "logs/$name", file)
                }
            }
        }
        logs.listFiles()?.filter { it.name.startsWith("riptide-diagnostics-") && it.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
        archive.takeIf { it.isFile && it.length() > 0 }
    }.getOrNull()

    private fun addText(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun addSanitizedFile(zip: ZipOutputStream, name: String, file: File) {
        zip.putNextEntry(ZipEntry(name))
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                zip.write(sanitize(line).toByteArray(Charsets.UTF_8))
                zip.write('\n'.code)
            }
        }
        zip.closeEntry()
    }

    private fun sanitize(text: String, diagnostics: Boolean = false): String = text.lineSequence().joinToString("\n") { raw ->
        var line = raw
        if (diagnostics) {
            line = trackerHosts.replace(line, "trackers=[redacted]")
            line = trackerMessage.replace(line, "Last tracker message: [redacted]")
            line = torrentHash.replace(line, "$1[hash]$2")
        }
        line = trackerLogLine.replace(line, "$1 [tracker details redacted]")
        line = magnet.replace(line, "[magnet link redacted]")
        line = hashLabel.replace(line, "torrent [hash redacted]")
        line = secretValue.replace(line, "$1=[redacted]")
        line = bearer.replace(line, "$1[redacted]")
        line = url.replace(line, "[URL redacted]")
        line = ipv4.replace(line, "[IPv4 redacted]")
        line = ipv6.replace(line, "[IPv6 redacted]")
        longHex.replace(line, "[hex redacted]")
    }
}

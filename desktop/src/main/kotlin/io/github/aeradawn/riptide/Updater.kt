package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.UpdateCheck.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.prefs.Preferences
import java.util.zip.ZipFile

/**
 * Windows updates, applied in place without an installer.
 *
 * Each release carries a manifest (Riptide-update.json: every file of the app with its size and
 * SHA-256) and the app split into three zips that change at different rates: `app` (Riptide's own
 * code, every release), `vlc` (the bundled player, rarely) and `runtime` (Java and the launcher,
 * rarely). The updater compares the manifest with the files on disk, downloads only the parts
 * holding changed files, and stages just those files. A small PowerShell helper swaps them in once
 * Riptide has closed (backing up what it replaces, restoring it if anything fails), then starts
 * Riptide again. Either "Restart now" or simply closing Riptide applies a staged update.
 *
 * Copies installed somewhere this user can't write (e.g. Program Files) fall back to the MSI.
 */
object Updater {
    private const val MANIFEST = "Riptide-update.json"
    private val MSI = if (BuildChannel.BETA) "Riptide-Beta-Setup.msi" else "Riptide-Setup.msi"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = Preferences.userRoot().node("riptide/updates")
    @Volatile private var running = false

    private val dir get() = File(Platform.cacheDir, "updates")
    val currentBuild: Int get() =
        if (BuildChannel.BETA) BuildChannel.BUILD else UpdateCheck.buildOf(io.github.aeradawn.riptide.ui.AppVersion.name)

    /** The folder Riptide runs from (holds Riptide.exe), or null when not a packaged build. */
    private val installDir: File? get() = System.getProperty("jpackage.app-path")?.let { File(it).parentFile }
    private val launcher: File? get() = System.getProperty("jpackage.app-path")?.let(::File)

    /** Updates only make sense for a packaged build. */
    val supported: Boolean get() = currentBuild > 0 && installDir != null

    /** Whether files can be replaced where Riptide is installed (per-user installs and portable copies). */
    private val inPlace: Boolean by lazy {
        val d = installDir ?: return@lazy false
        runCatching { File.createTempFile("riptide-write-test", null, d).delete() }.getOrDefault(false)
    }

    fun dismissedBuild() = prefs.getInt("dismissed", 0)
    fun dismiss(build: Int) = prefs.putInt("dismissed", build)

    fun onLaunch() {
        if (!supported) return
        scope.launch { if (!running) cleanup(keepBuild = null) }
        val last = prefs.getLong("lastCheck", 0)
        if (Settings.current.autoUpdate && System.currentTimeMillis() - last >= CHECK_EVERY_MS) check(manual = false)
    }

    fun check(manual: Boolean, forceDownload: Boolean = false) {
        if (running) return
        running = true
        scope.launch {
            try {
                UpdateCheck._state.value = State.Checking
                if (!supported) throw IllegalStateException("this isn't an installed build")
                val r = UpdateCheck.newest(if (inPlace) MANIFEST else MSI, currentBuild)
                prefs.putLong("lastCheck", System.currentTimeMillis())
                if (r == null) { cleanup(keepBuild = null); UpdateCheck._state.value = State.UpToDate; return@launch }
                cleanup(keepBuild = r.build)
                val staged = if (inPlace) stage(r) else downloadMsi(r)
                TorrentEngine.note("APP", "Update ${r.name} ready")
                UpdateCheck._state.value = State.Ready(r, staged)
            } catch (e: Exception) {
                TorrentEngine.note("APP", "Update check failed: $e")
                UpdateCheck._state.value = if (manual || forceDownload) State.Failed(e.message ?: "Couldn't check for updates") else State.Idle
            } finally {
                running = false
            }
        }
    }

    /** Nothing to do on Windows for a found-but-not-downloaded release (updates always download). */
    fun takeAvailable(r: UpdateCheck.Release) = check(manual = true)

    /** "Restart now": swap the files in after Riptide closes, then start it again. */
    fun install(staged: File) = apply(staged, relaunch = true)

    /** On close: a staged update is applied quietly so the next start is up to date. */
    fun applyOnExit() {
        val st = UpdateCheck.state.value as? State.Ready ?: return
        if (st.file.isDirectory) runCatching { launchHelper(st.file, relaunch = false) }
    }

    // ---- Staging an in-place update ----

    private class Entry(val path: String, val size: Long, val sha256: String, val part: String)

    /** Downloads the parts with changed files and stages those files; returns the stage folder. */
    private fun stage(r: UpdateCheck.Release): File {
        val install = installDir!!
        val stage = File(dir, "build-${r.build}")
        val ready = File(stage, "ready")
        if (ready.exists()) return stage
        stage.deleteRecursively(); stage.mkdirs()

        val manifestFile = File(stage, MANIFEST)
        UpdateCheck.download(r.url, r.size, manifestFile) {}
        val json = JSONObject(manifestFile.readText().removePrefix("﻿"))
        val files = json.getJSONArray("files").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { Entry(it.getString("path"), it.getLong("size"), it.getString("sha256").lowercase(), it.getString("part")) }
        }

        // Which files differ from what's installed (size first, then hash).
        val changed = files.filter { e ->
            val local = File(install, e.path)
            !local.isFile || local.length() != e.size || sha256(local) != e.sha256
        }
        val parts = changed.map { it.part }.toSet()
        val total = parts.sumOf { r.assets["Riptide-update-$it.zip"]?.size ?: 0L }.coerceAtLeast(1)
        TorrentEngine.note("APP", "Update ${r.name}: ${changed.size} changed files in ${parts.joinToString().ifEmpty { "nothing" }} (${total / (1024 * 1024)} MB)")

        var done = 0L
        val files0 = File(stage, "files")
        for (part in parts) {
            val asset = r.assets["Riptide-update-$part.zip"] ?: throw java.io.IOException("Release is missing its $part update")
            val zip = File(stage, "$part.zip")
            UpdateCheck.download(asset.url, asset.size, zip) { p -> UpdateCheck._state.value = State.Downloading(r, (done + p * asset.size) / total) }
            done += asset.size
            val wanted = changed.filter { it.part == part }.associateBy { it.path }
            ZipFile(zip).use { z ->
                for (entry in z.entries()) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    val e = wanted[name] ?: continue
                    val out = File(files0, name)
                    require(out.canonicalPath.startsWith(files0.canonicalPath + File.separator)) { "Bad path in update: $name" }
                    out.parentFile.mkdirs()
                    z.getInputStream(entry).use { inp -> out.outputStream().use { inp.copyTo(it) } }
                    if (sha256(out) != e.sha256) throw java.io.IOException("Update file didn't match: $name")
                }
            }
            zip.delete()
            val missing = wanted.keys.filter { !File(files0, it).isFile }
            if (missing.isNotEmpty()) throw java.io.IOException("Update is missing ${missing.size} files (${missing.first()})")
        }

        // Riptide's own libraries that this release no longer has.
        val keep = files.map { it.path }.toSet()
        val obsolete = File(install, "app").listFiles { f -> f.isFile && f.name.endsWith(".jar") }.orEmpty()
            .map { "app/" + it.name }.filter { it !in keep }
        File(stage, "delete.txt").writeText(obsolete.joinToString("\n"))
        ready.writeText(r.name)
        return stage
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { inp ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Fallback for installs this user can't write to: the MSI (Windows asks for permission). */
    private fun downloadMsi(r: UpdateCheck.Release): File {
        val dest = File(dir, "Riptide-${r.build}.msi")
        UpdateCheck.download(r, dest)
        return dest
    }

    private fun apply(staged: File, relaunch: Boolean) {
        runCatching {
            if (staged.isFile) {
                ProcessBuilder("msiexec", "/i", staged.absolutePath).start()
            } else {
                launchHelper(staged, relaunch)
            }
            CrashLog.cleanExit()
            Runtime.getRuntime().halt(0)
        }.onFailure { UpdateCheck._state.value = State.Failed("Couldn't start the update: ${it.message}") }
    }

    /** Starts the PowerShell helper that waits for this process to end and swaps the files in. */
    private fun launchHelper(stage: File, relaunch: Boolean) {
        val script = File(stage, "apply.ps1")
        script.writeText(HELPER)
        val args = mutableListOf(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
            "-File", script.absolutePath,
            "-WaitPid", ProcessHandle.current().pid().toString(),
            "-Stage", stage.absolutePath,
            "-Target", installDir!!.absolutePath,
        )
        if (relaunch) launcher?.let { args += listOf("-Relaunch", it.absolutePath) }
        ProcessBuilder(args).redirectErrorStream(true).redirectOutput(File(stage, "apply-output.txt")).start()
        TorrentEngine.note("APP", "Applying update after exit${if (relaunch) ", then restarting" else ""}")
    }

    /** Remove staged updates that are installed now or superseded. */
    private fun cleanup(keepBuild: Int?) {
        dir.listFiles()?.forEach { f ->
            val build = f.name.removePrefix("build-").removePrefix("Riptide-").removeSuffix(".msi").toIntOrNull() ?: 0
            if (build <= currentBuild || (keepBuild != null && build != keepBuild)) f.deleteRecursively()
        }
    }

    /** The helper: wait, back up, copy, delete obsolete files, restore on failure, restart. */
    private val HELPER = """
        param([int]${'$'}WaitPid, [string]${'$'}Stage, [string]${'$'}Target, [string]${'$'}Relaunch = "")
        ${'$'}ErrorActionPreference = "Stop"
        ${'$'}log = Join-Path ${'$'}Stage "apply.log"
        function Log(${'$'}m) { "${'$'}(Get-Date -Format o) ${'$'}m" | Out-File -Append -Encoding utf8 ${'$'}log }
        ${'$'}files = Join-Path ${'$'}Stage "files"
        ${'$'}backup = Join-Path ${'$'}Stage "backup"
        Log "waiting for ${'$'}WaitPid"
        try { Wait-Process -Id ${'$'}WaitPid -Timeout 120 -ErrorAction SilentlyContinue } catch {}
        Start-Sleep -Milliseconds 700
        ${'$'}copied = @()
        try {
            ${'$'}items = @(Get-ChildItem ${'$'}files -Recurse -File -ErrorAction SilentlyContinue)
            foreach (${'$'}f in ${'$'}items) {
                ${'$'}rel = ${'$'}f.FullName.Substring(${'$'}files.Length).TrimStart('\')
                ${'$'}dst = Join-Path ${'$'}Target ${'$'}rel
                if (Test-Path ${'$'}dst) {
                    ${'$'}b = Join-Path ${'$'}backup ${'$'}rel
                    New-Item -ItemType Directory -Force (Split-Path ${'$'}b) | Out-Null
                    Copy-Item ${'$'}dst ${'$'}b -Force
                }
            }
            foreach (${'$'}f in ${'$'}items) {
                ${'$'}rel = ${'$'}f.FullName.Substring(${'$'}files.Length).TrimStart('\')
                ${'$'}dst = Join-Path ${'$'}Target ${'$'}rel
                New-Item -ItemType Directory -Force (Split-Path ${'$'}dst) | Out-Null
                for (${'$'}i = 0; ${'$'}i -lt 30; ${'$'}i++) {
                    try { Copy-Item ${'$'}f.FullName ${'$'}dst -Force; break }
                    catch { if (${'$'}i -eq 29) { throw }; Start-Sleep -Milliseconds 500 }
                }
                ${'$'}copied += ${'$'}rel
            }
            ${'$'}del = Join-Path ${'$'}Stage "delete.txt"
            if (Test-Path ${'$'}del) {
                Get-Content ${'$'}del | Where-Object { ${'$'}_ } | ForEach-Object {
                    ${'$'}p = Join-Path ${'$'}Target ${'$'}_
                    if (Test-Path ${'$'}p) { Remove-Item ${'$'}p -Force -ErrorAction SilentlyContinue }
                }
            }
            Log "updated ${'$'}(${'$'}copied.Count) files"
            Set-Content (Join-Path ${'$'}Stage "applied") "ok"
        } catch {
            Log "failed: ${'$'}_ - restoring"
            if (Test-Path ${'$'}backup) {
                Get-ChildItem ${'$'}backup -Recurse -File | ForEach-Object {
                    ${'$'}rel = ${'$'}_.FullName.Substring(${'$'}backup.Length).TrimStart('\')
                    try { Copy-Item ${'$'}_.FullName (Join-Path ${'$'}Target ${'$'}rel) -Force } catch { Log "restore failed: ${'$'}rel" }
                }
            }
        }
        if (${'$'}Relaunch) { Start-Process -FilePath ${'$'}Relaunch }
    """.trimIndent()
}

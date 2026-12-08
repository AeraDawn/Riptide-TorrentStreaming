> 2026-12-08: the ZIP bundle (`DiagnosticBundle.kt`, Share bundle button) was removed at the owner's request; only the public log link remains. Notes below about the ZIP are history.

# Task Context: Diagnostic Bundle Export

## User workflow
1. Open Settings → Advanced → Troubleshooting → Open diagnostics (or the Diagnostics shortcut on the library).
2. Reproduce the issue first. For detailed playback/torrent traces, enable Settings → Advanced → Verbose log before opening the affected video.
3. Return to Diagnostics and choose **Share bundle** for a ZIP, or **Upload log (public link)** to publish the current snapshot and available split logs.
4. Choose a destination for the ZIP, or copy the generated paste URL. Public URLs can be viewed by anyone who obtains them.
5. Review the ZIP or paste content before public sharing; media/file names and contextual details may remain.

## Android implementation
- app/src/main/java/io/github/aeradawn/riptide/DiagnosticBundle.kt builds a ZIP in the app-private files/logs/ directory.
- app/src/main/java/io/github/aeradawn/riptide/Platform.kt creates the bundle and shares it through the existing FileProvider.
- app/src/main/java/io/github/aeradawn/riptide/CrashLog.kt retains the latest crash report at files/logs/last_crash_report.txt after the one-time startup dialog consumes it.
- shared/src/main/kotlin/io/github/aeradawn/riptide/VerboseLog.kt exposes a synchronous flush and the shared PublicLogUploader used by both the beta self-test and regular Diagnostics screen.
- shared/src/main/kotlin/io/github/aeradawn/riptide/ui/DiagnosticsScreen.kt exposes Upload log (public link) on Android and Windows, plus Share bundle on Android. Windows retains its existing log-folder workflow; ZIP export is not implemented there.

## Bundle contents
- README.txt: contents, privacy notes and capture instructions.
- summary.txt: app version/build code, Android version/API level, device model/manufacturer, supported ABIs, locale and time zone.
- recent-events.txt: a point-in-time TorrentEngine.diagnostics() snapshot.
- crash-report.txt: most recently captured Java/native/ANR report, if one exists.
- logs/verbose.log, previous.log, app.log, peers.log, torrent.log: only files that exist and are non-empty.

The archive does not include torrent payloads, downloads, library databases, account data or settings files. Only the three most recent exported ZIPs are retained in app-private storage.

## Privacy handling
The export redacts tracker URLs and tracker-tagged log details, tracker hosts in the diagnostic snapshot, magnet links, passkeys/API keys/tokens, long hexadecimal identifiers, labelled short torrent hashes, and IPv4/IPv6 addresses. The live Diagnostics screen already receives passkey/IP-filtered engine events. The ZIP and public paste may still include media/file names and contextual details; the ZIP also includes stack frames and device model details. Users are told to review content before public sharing. Do not add raw settings, credentials, tracker lists, magnet links or unfiltered identifiers to the bundle.

## Validation status
- The earlier ZIP-only revision passed quick checks, changed-code checks and Android compilation. The shared public-uploader changes are undergoing a fresh PR validation run.
- Device validation is still required: verify export with verbose logging both off and on, crash-report retention, ZIP contents/redaction, and Android chooser/FileProvider access.

## Device validation checklist
- Confirm the Diagnostics screen shows Share bundle and Upload log (public link) even when verbose logging is off.
- Upload with verbose logging off: the current snapshot should still produce a main paste, with split-log links omitted.
- Upload with verbose logging on: app, peers and torrent parts should upload and the main paste should preserve their generated links.
- Inspect public pastes for passkeys, API tokens, tracker URLs/hosts, IP addresses and torrent hashes; verify that only the generated part URLs are preserved.
- Export with verbose logging off: summary and recent-events files should still be present; verbose logs are optional.
- Export after enabling verbose logging: current and split logs should be included and flushed.
- Trigger/capture a crash, relaunch, and confirm crash-report.txt survives after dismissing the startup crash dialog.
- Inspect a generated ZIP: expected entries only; no tracker URLs, passkeys, API tokens, torrent hashes or IP addresses; media/file-name disclosure warning present.
- Verify sharing via Android chooser/FileProvider and that the receiving app can read the ZIP.
- Windows compilation must still succeed because the DiagnosticsScreen calls the platform-neutral Platform contract; Windows export itself is intentionally not part of this change.

## Risks / caveats
- A crash report is retained until a later crash replaces it; it is app-private and only included when the user explicitly exports a bundle.
- Verbose logs are bounded by the existing 50 MB rollover behavior; export may take time and produce a sizeable ZIP.
- A native crash that prevents Riptide from relaunching cannot be exported until the next successful launch.


## Public paste upload
- PublicLogUploader in shared VerboseLog.kt owns the single uploader implementation used by both SelfTest and DiagnosticsScreen.
- It tries pastes.dev first, then paste.rs, then dpaste.com; it uploads app/peer/torrent parts separately and links them from the main report.
- Upload is always user-initiated. The returned URL is public to anyone who obtains it; the UI offers a copy-link action.
- Sanitization is applied immediately before every public upload. This is separate from the ZIP export, which retains its own filtering and includes the optional crash report/device metadata.
- The public paste contains the live diagnostic snapshot and available verbose log parts; it does not currently include the retained crash report or full device metadata. Use Share bundle when those are needed.

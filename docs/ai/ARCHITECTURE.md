# Architecture Overview

> Maintained with the AI development workflow in `docs/ai/AI_INSTRUCTIONS.md`.

> First-pass architectural notes from the `Riptide-Beta` branch. Validate details against current code before making design decisions.

## Application structure
Riptide has Android (`app/`) and Windows desktop (`desktop/`) applications, with a substantial shared Kotlin source area (`shared/`). The shared sources are included by the application builds rather than maintained as a standalone Gradle module.

## Major subsystems

### Torrent engine and streaming
- `TorrentEngine.kt` is the primary entry point for the libtorrent session/engine integration.
- `TorrentStream.kt` handles reading torrent-backed files for playback, including piece access and seeking.
- The project uses a modified/custom libtorrent4j distribution. Treat its API and native behavior as a critical dependency; do not replace or upgrade it casually.
- Streaming, seeding, privacy, resume data, storage limits and piece prioritisation are tightly coupled. Changes require careful regression checks.

### Playback
- Android uses Media3/ExoPlayer with a custom torrent-backed `TorrentDataSource`.
- Windows uses VLC through vlcj and a local streaming/serving path.
- Playback UI and some control concepts may be shared, but engine integration, data sources, subtitle handling and lifecycle behavior are platform-specific.
- Verify behavior when the app is backgrounded, casting, seeking, switching apps, and resuming playback.

### Metadata and anime
- Metadata/title handling is in shared code, with episode matching supported by episode guide/finder and release-name parsing components.
- Torrent release parsing, title normalization, season/episode extraction, resolution filtering, metadata matching and preview lookup can interact. Diagnose the data flow end-to-end rather than treating every symptom as a display-only issue.

### Library, history and storage
- Library/history persistence is represented by `Library.kt` and `LibraryDb.kt`.
- Torrent storage and download pinning have separate components, including `TorrentStore.kt` and `DownloadPins.kt`.
- Streaming cache, explicitly downloaded content, retained watch history and torrent lifecycle must be distinguished. Removing a torrent should not implicitly erase user history unless explicitly intended.

### Search
- Torrent search has orchestration and parsing components, including `TorrentSearch.kt`, `SiteSearch.kt`, and `ResultParser.kt`.
- Search results feed metadata and episode matching; changes to parsing can affect anime titles and resolution/quality selection.

### Settings and UI
- Settings are represented by an `AppSettings` model serialized as JSON and persisted through platform preferences.
- The settings UI currently uses an editable draft/preview/commit flow. Automatic-save plus revert behavior should preserve a clear original-value snapshot and handle validation and dependent settings.
- Shared Compose UI is used for substantial parts of the interface; platform-specific capabilities still need explicit handling.

### Diagnostics and log sharing
- `VerboseLog.kt` writes the full verbose log and app/peer/torrent split logs. `PublicLogUploader` in the same shared source owns the explicit public-paste upload flow used by the beta player self-test and Android Diagnostics screen.
- Android `DiagnosticBundle.kt` creates a separate privacy-filtered ZIP with app/device metadata, current events, available verbose logs and the retained crash report. The ZIP is shared via Android FileProvider; public paste upload does not include the crash report or full device metadata.
- Public uploads are user-initiated and must pass through `PublicLogUploader` sanitization. A paste URL is public to anyone who obtains it; media/file names and contextual details may remain.

### Casting and local serving
- Shared casting and stream-server components exist. The Windows and Android playback/serving paths should be checked independently when changing stream behavior.

### Diagnostics and crash reporting
- Shared `DiagnosticsScreen.kt` displays the current `TorrentEngine.diagnostics()` snapshot and can copy it.
- `VerboseLog.kt` writes verbose app/torrent/peer logs under the platform data directory; the Android app stores these in its private `files/logs/` directory.
- Android `CrashLog.kt` captures uncaught Java crashes and Android historical process exit details, including readable native tombstone summaries where supported.
- Android `DiagnosticBundle.kt` assembles a privacy-filtered ZIP containing app/device metadata, a current event snapshot, the latest retained crash report and available verbose logs. It is shared through the existing FileProvider.
- The shared diagnostics screen exposes ZIP export on Android. Windows keeps its existing log-folder workflow; ZIP export is not currently implemented for Windows.
- The bundle deliberately excludes torrent payloads, library databases, account data and settings files. Review `docs/ai/tasks/diagnostics.md` for exact contents and redaction limits.

## Cross-platform change checklist
- Does the change belong in shared code, Android, desktop, or more than one?
- Are platform-specific lifecycle, filesystem, network, player, or permission APIs involved?
- Do Android and Windows expose the same settings and user-visible behavior?
- Does the shared API change compile for both consumers?
- Are serialization defaults and backwards compatibility preserved?
- Are tests or build checks available for both platforms?

## Architectural cautions
- Treat torrent engine, streaming, player lifecycle, storage cleanup and private-tracker behavior as high-risk.
- Avoid broad refactors of large files during feature work.
- Preserve existing custom libtorrent4j integration unless a task specifically targets it.
- Do not assume all code under `shared/` is platform-neutral merely because it is located there.

# Project Map

> AI development documentation lives under `docs/ai/`; see `docs/ai/AI_INSTRUCTIONS.md` for the workflow and `docs/ai/tasks/index.md` for task context maps.

> Initial map based on a first-pass inspection of the `Riptide-Beta` branch. Verify exact paths and symbols against the checked-out revision before editing; this is a navigation aid, not a substitute for source inspection.

## Repository layout
- `app/` — Android application.
- `desktop/` — Windows desktop application.
- `shared/` — Kotlin source consumed by both applications; currently included by the app builds rather than treated as an independent Gradle module.
- `.github/workflows/` — GitHub Actions build/release automation.
- `scripts/` — local checks and developer scripts.
- `gradle/` — Gradle wrapper and shared build support.

## Key source areas

| Concern | Starting points | Notes |
|---|---|---|
| Torrent session/engine | `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentEngine.kt` | Core libtorrent integration; large/high-risk file. |
| Torrent file streaming | `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentStream.kt` | Piece access, seeking and stream behavior. |
| Library/history | `shared/src/main/kotlin/io/github/aeradawn/riptide/Library.kt`, `LibraryDb.kt` | Library and persisted viewing state; verify exact responsibilities. |
| Settings model/storage | `shared/src/main/kotlin/io/github/aeradawn/riptide/Settings.kt` | App settings model and persistence-related logic. |
| Torrent search | `shared/src/main/kotlin/io/github/aeradawn/riptide/search/TorrentSearch.kt`, `ResultParser.kt`, `SiteSearch.kt` | Search orchestration and result parsing. |
| Anime matching | `shared/src/main/kotlin/io/github/aeradawn/riptide/search/EpisodeFinder.kt`, `EpisodeGuide.kt`, `NameParser.kt` | Episode identification and release-name parsing. |
| Metadata | `shared/src/main/kotlin/io/github/aeradawn/riptide/Metadata.kt` | Metadata integration and title data. |
| Previews | `shared/src/main/kotlin/io/github/aeradawn/riptide/Previews.kt` | Episode preview-related entry point; verify callers. |
| Android playback | `app/src/main/java/io/github/aeradawn/riptide/PlayerController.kt`, `TorrentDataSource.kt` | Media3/ExoPlayer path and torrent data source. |
| Windows playback | `desktop/src/main/kotlin/io/github/aeradawn/riptide/PlayerController.kt`, `player/Vlc.kt` | VLC/vlcj-based playback path. |
| Subtitles | `app/src/main/java/io/github/aeradawn/riptide/SubtitleSearch.kt`, shared `ExternalSubtitles.kt` | Verify platform ownership and subtitle flow before changes. |
| Diagnostics and log sharing | `shared/.../VerboseLog.kt`, `shared/.../ui/DiagnosticsScreen.kt`, Android `DiagnosticBundle.kt` | Shared public paste uploader plus Android ZIP bundle export. See `docs/ai/tasks/diagnostics.md`. |
| Casting/serving | Shared `CastManager.kt`, `StreamServer.kt` | Casting and local stream serving. |
| Diagnostics and crash reporting | `shared/.../ui/DiagnosticsScreen.kt`, `shared/.../VerboseLog.kt`, Android `CrashLog.kt`, `DiagnosticBundle.kt` | Live event snapshot, verbose log files, crash capture and Android ZIP export. See `docs/ai/tasks/diagnostics.md`. |
| Settings UI | Shared `SettingsScreen.kt`, `SettingsSections.kt` | Settings screen and sections. |
| Storage UI | Shared `StorageScreen.kt`, `TorrentStore.kt`, `DownloadPins.kt` | Storage presentation and download pinning; verify ownership. |
| Large detail/library UI | Shared `DetailsScreen.kt`, `LibraryScreen.kt` | Large UI files; use focused symbol/range reads. |

## Platform model
- Android and Windows have separate application entry points, platform integration and playback engines.
- A large portion of application logic lives under `shared/`.
- A change in shared code must be checked against both Android and desktop consumers.
- Do not assume that similarly named platform files are interchangeable; compare their APIs and behavior.

## Efficient navigation recipe
1. Identify the feature in the table above.
2. Search for the exact symbol, then inspect its declaration and direct call sites.
3. Inspect the platform counterpart if the code is shared or player-related.
4. Inspect focused tests and build configuration only when relevant.
5. Add a missing or corrected mapping here after verifying it.

## Known large files
The initial tree scan identified these as relatively large and likely to be expensive to read wholesale: `TorrentEngine.kt`, `DetailsScreen.kt`, `LibraryScreen.kt`, Android `PlayerController.kt`, `TorrentStream.kt`, `ResultParser.kt`, `HlsTranscoder.kt`, `Settings.kt`, `SiteSearch.kt`, and `SettingsSections.kt`. Prefer symbol/range reads. File sizes change; do not treat this as a permanent ranking.

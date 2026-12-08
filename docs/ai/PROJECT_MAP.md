# Project map

Which files own which feature. For every file with its size and purpose, see `FILE_INDEX.md`.
Paths below are under `shared/src/main/kotlin/io/github/aeradawn/riptide/` unless they start with
`app/` (= `app/src/main/java/io/github/aeradawn/riptide/`) or `desktop/` (= `desktop/src/main/kotlin/io/github/aeradawn/riptide/`).

## Layout
- `shared/` — common logic + Compose UI, compiled into both apps (not its own Gradle module).
  `shared/src/beta` = beta-only code (self-test); `shared/src/stable` = stable stand-ins.
- `app/` — Android. `desktop/` — Windows (separate Gradle project, also runs the shared unit tests).
- `.github/workflows/` — `beta.yml` → `build-app.yml` (meta → quick + test + build → windows); `check.yml` for PRs.
- `scripts/check.sh` (hygiene, runs on commit), `scripts/file-index.sh` (regenerates `FILE_INDEX.md`).

## Engine
| Feature | Files |
|---|---|
| libtorrent session, add/find torrents, resume + DHT state, limits, block requests, re-announce, alerts, Wi-Fi-only policy | `TorrentEngine.kt` (large) |
| Streaming a file: priorities/deadlines, MP4 moov / MKV Cues exact fetch, early reads, seek | `TorrentStream.kt` (large), `MkvCues.kt` |
| Block tracing, next-episode prep, peer memory, torrent files, transfers/user pause | `PieceTrace.kt`, `PrepareAhead.kt`, `PeerMemory.kt`, `TorrentStore.kt`, `Transfers.kt` |
| Downloads chosen by the user, storage screen | `DownloadPins.kt`, `ui/StorageScreen.kt` |
| Android background service (seeding, Wi-Fi-only poll) | `app/SeedService.kt` |
| Logs, self-test hooks, public log upload | `VerboseLog.kt` (+ `PublicLogUploader`), `TestHooks.kt`, `shared/src/beta/.../selftest/` |
| Android diagnostic ZIP, crash capture | `app/DiagnosticBundle.kt`, `app/CrashLog.kt` |

## Library and metadata
| Feature | Files |
|---|---|
| Adding torrents, files → episodes, matching, anime absolute mapping, one-time reparse (`reparseEpisodes`), episode names/pictures (`fetchEpisodes`) | `Library.kt` |
| Release/file name → title, year, season, episode | `NameParser.kt` |
| Cinemeta details/search, AniList anime titles | `Metadata.kt` |
| Episode list, missing episodes, anime absolute numbers + labels (`EpisodeGuide.label`) | `EpisodeGuide.kt` |
| Catalogue titles not in library, duplicates, favourites | `Previews.kt`, `Duplicates.kt`, `Favorites.kt` |
| Credits start time (TheIntroDB) | `Credits.kt` |
| Settings model (all fields, JSON) | `Settings.kt` |
| Safe file saves, local encryption, backup | `SafeFiles.kt`, `LocalSeal.kt`, `Backup.kt` |
| Library database (Room on Android, own store on Windows) | `app/LibraryDb.kt`, `desktop/LibraryDb.kt` |

## Search (`search/`)
| Feature | Files |
|---|---|
| Site types and requests; community definitions | `SiteSearch.kt`, `Cardigann.kt`, `GoTemplate.kt` |
| Parsing results, detecting site type, Cloudflare passes, timeouts | `ResultParser.kt`, `SiteDetector.kt`, `WebAccess.kt`, `Timeouts.kt` |
| Running searches, adding results | `TorrentSearch.kt` |
| Missing-episode queries, matching, pack kinds, auto `plan()` | `EpisodeFinder.kt` |
| Quality scoring, resolution reading | `ReleaseInfo.kt` |

## UI (`ui/`)
| Screen | Files |
|---|---|
| Show/film page, episodes, anime groups, Find torrents dialog, resume button | `DetailsScreen.kt` (large) |
| Library, search, community sites, diagnostics, transfers, storage | `LibraryScreen.kt`, `TorrentSearchScreen.kt`, `SiteCatalog.kt`, `DiagnosticsScreen.kt`, `TransfersPage.kt`, `StorageScreen.kt` |
| Settings (draft + Save flow), sections, controls (dropdown, descriptions), pickers | `SettingsScreen.kt`, `SettingsSections.kt`, `SettingsControls.kt`, `SettingsPickers.kt` |
| Rating badges, seek bars (wave), backgrounds, theme | `Posters.kt`, `SeekBars.kt`, `Backdrops.kt`, `Theme.kt` |

## Players (duplicated — fix both)
| Part | Android (`app/`) | Windows (`desktop/`) |
|---|---|---|
| Screen / activity | `PlayerActivity.kt`, `MainActivity.kt` | `Main.kt` |
| Controller (tracks, subtitles, credits, up next, reloads) | `PlayerController.kt` (large) | `PlayerController.kt` |
| Engine | Media3/ExoPlayer, `TorrentDataSource.kt`, `AssSupport.kt` (libass) | `player/Vlc.kt` (VLC) |
| Controls / overlay | `ui/PlayerControls.kt`, `ui/PlayerUi.kt` | `ui/PlayerControls.kt`, `ui/PlayerUi.kt` |
| Subtitles (files, online search) | `ExternalSubtitles.kt`, `SubtitleSearch.kt` | in `PlayerController.kt` / VLC |
| Casting | `cast/` (`CastManager.kt`, `StreamServer.kt`), `transcode/` (TV HLS + burn-in) | `cast/` |

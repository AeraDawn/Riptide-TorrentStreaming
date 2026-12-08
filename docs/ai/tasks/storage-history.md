# Task Context: Storage and Watch History

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/Library.kt`
- `app/src/main/java/io/github/aeradawn/riptide/LibraryDb.kt` (Room), `desktop/src/main/kotlin/io/github/aeradawn/riptide/LibraryDb.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentStore.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/DownloadPins.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/ui/StorageScreen.kt`

## Inspect for a task
Trace database schema/migrations, watch-history writes, resume-position updates, torrent removal, cached data cleanup, explicit download pins and storage accounting.

## Regression checklist
- Removing every torrent for a title does not erase retained watch history/seek points.
- Explicit downloads are distinguishable from viewing cache.
- Storage maximum cleanup does not delete pinned content unexpectedly.
- Unpinned/non-downloaded cache is reclaimed according to policy.
- Pure Stream Mode leaves no retained viewing cache after playback.
- Private tracker seeding/privacy warnings are accurate.
- Database migrations preserve existing users' data.

## Guardrails
Treat history retention and storage cleanup as separate policies. Never conflate torrent metadata removal with deletion of viewing history. Test migration and cleanup behavior with existing data.

## Findings (2026-12-04)
- Watch state (watched, positionMs, lastPlayedAt) lives on library video rows; `Library.remove`,
  `removeTorrent`, `removeVideos`, `removeTorrentFrom` deleted it. Wip patch: `WatchHistory.kt` keeps it
  in `watch-history.json` keyed by IMDb id (or detected name) + "season:episode"/"film", restores it in
  `fillEpisodes` / `applyMatch` / `add`, and missing-episode rows show "Watched"/"Stopped at".
## Findings (2026-12-08, group 4)
- T3: `TorrentStore.files` (every file ever opened) drove what downloads; now only `DownloadPins` +
  `TorrentStore.lastFile` (`TorrentEngine.backgroundWanted`). The limit trims cache files of pinned torrents.
- Sizes use file lengths (as `diskUsage` does): files are full size from the start, so the Storage screen shows download % from `fileProgress`.
- H2 done as `PlayLog.kt`. Old notes:
- A watch-history viewer (H2) needs a session log (start/end position + time per play), not just the
  last state. Store it alongside, append-only, trimmed by age.

## Watch profiles — ideas (H3, research only)
- **Model:** a profile id on watch state. Library stays shared; `watched`, `positionMs`, `lastPlayedAt`
  move to a per-profile store (JSON keyed profile → title → episode, like `WatchHistory`). Default
  profile "Me" holds today's data, so nothing changes for one person.
- **Switching:** a chip on the show page ("Watching as: Me ▾") and in the player menu; optionally per
  show ("This show: with Sam") so one show follows the shared watch-through while others stay personal.
- **Continue watching row:** shows the active profile's progress; a small avatar marks which profile.
- **Extras:** "copy progress from…" (start a rewatch from where the other left off), mark-both on
  finish when watching together, profiles included in Backup.
- **Cost:** moderate. Main work is moving watch state out of video rows and updating every reader
  (show page, library rows, player resume, sync/backup).

# Task Context: Storage and Watch History

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/Library.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/LibraryDb.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentStore.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/DownloadPins.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/StorageScreen.kt`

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

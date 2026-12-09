# Task Context: Torrent Engine and Streaming

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentEngine.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/TorrentStream.kt`

## Related areas
- Storage and download lifecycle: `TorrentStore.kt`, `DownloadPins.kt`
- Playback consumers: Android `TorrentDataSource.kt`; desktop player/local stream server.
- Custom libtorrent4j dependency and platform Gradle configuration.

## Inspect for a task
1. Locate the relevant engine/stream symbols and their call sites.
2. Trace torrent/file lifecycle, piece priorities, deadlines, seek/read behavior and resume-data handling.
3. Check Android and desktop consumers.
4. Inspect focused tests and the custom libtorrent4j API/version actually resolved by each platform.

## Current investigation: Wi-Fi-only pause/resume coordination
- Android `SeedService` polls `wifiOnly && !TorrentEngine.onUnmeteredNetwork()` every five seconds and applies the result through `TorrentEngine.setNetworkPaused`.
- `TorrentEngine` pauses all managed torrents under that policy, but `TorrentStream.awaitData` previously called `handle.resume()` directly when a requested piece was missing. That could undo a policy pause while the reader waited.
- The service-local policy state previously started as `false` on every service instance, so a recreated service could fail to reapply a still-blocked engine state.
- Policy recovery previously resumed all eligible managed torrents without checking the Transfers screen's explicit user-pause set.
- Candidate fix routes stream resumes through an engine guard, reapplies policy on the first service poll, preserves user-paused/held torrents on policy recovery, and logs policy transitions. PR/device validation required; this is not yet confirmed as the cause of the reported stutter.

## Risk checklist
- Stream startup latency and buffering.
- Seeking and read-ahead correctness.
- Piece prioritisation and index availability.
- Resume data and torrent removal.
- Cache limits, explicit downloads and cleanup.
- Seeding and private-tracker privacy.
- Android/Windows native dependency compatibility.

## Guardrails
Treat these files as high-risk and expensive to read. Use symbol/range reads. Do not refactor or change libtorrent dependencies as part of an unrelated feature.

## P26c write-up: block-level kick-start for big pieces (built 12-09 10:2x, see TASKS.md P26)
Problem: after a seek, `setFocus` makes whole pieces `around..kickLast` TOP + `setPieceDeadline`, so libtorrent
fetches all of the seek piece, including the part before the play position. Owner log 10:02 (Breaking Bad S03E02,
16 MB pieces): seek to 50% landed at block 785 of piece 207 (3.8 MB to the piece end) → 4.75 s; seek to 14% landed at
block 981 (0.7 MB left) → 2.7 s. GoT's 32 MB pieces are worse (7.4/8.5 s). Reading early (`partialPieces`, `readyInPiece`)
already works, so only the fetch order is wrong.
Plan:
1. Seek piece (the one holding `playPosition`): not TOP + deadline. Keep it LOW and `setExactOnly` it (riptide.6), so
   the picker skips it; `watchFocus`' 1/s pump (`requestBlocks`, 64 blocks from the first missing one) plus a
   `requestRange` for the next ~4 MB from the play position bring only the bytes ahead.
2. Following pieces in the 16 MB stay TOP with deadlines (they are read from their start anyway).
3. When focus lifts (16 MB ready), clear exact-only so libtorrent fills the skipped front part (needed for the hash
   check and for seeding). Clear on `release` and on a new seek too.
4. Only when piece size ≥ 8 MB and block requests are available (`canRequestBlocks`); otherwise today's behaviour.
Expected: the 50% seek above needs ~4 MB instead of 16 MB; on 32 MB pieces up to 8× less before playing.
Risks: no end-game in an exact-only piece (a slow peer holds blocks; the dropped-peer guard covers this); the piece is
checked later, so more bytes are read unverified (the `onPieceFailed`/`takeBadRead` reload covers it); exact-only
must be cleared on every exit path or the piece never completes; the second-reader spot (`addToFocus`) gets the same
treatment. Files: `TorrentStream.setFocus`/`addToFocus`/`watchFocus`/`release`, `TorrentEngine.setExactOnly`
(now one list per torrent, so it must merge with the index step's `markExactOnly`). No library change.

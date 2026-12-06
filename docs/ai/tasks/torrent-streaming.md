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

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
- Candidate fix routes stream resumes through an engine guard, reapplies policy on the first service poll, preserves user-paused/held torrents on policy recovery, and logs policy transitions.
- Latest beta device self-test (2026-12-06) was reviewed from the raw log supplied in chat. Both 1080p titles passed torrent discovery, player startup, playback, subtitles, seeking, watched-state checks and cleanup. TV conversion passed for both. Ordinary cast controls and converted subtitle casting passed for *Night of the Living Dead*; the *Charade* converted subtitle-cast attempt timed out waiting for the self-test TV.
- The excerpt shows active streaming piece reads/completions, 9 peers and 9 seeds, and multi-MB/s throughput. It does not show `TORRENT_PAUSED`/`TORRENT_RESUMED` or network-policy transition events. Treat this as positive general streaming regression evidence, not a direct Wi-Fi-only policy-transition verification.

## Findings from latest beta self-test
- Core player and torrent-streaming test coverage passed for two 1080p titles.
- One converted subtitle-cast check failed only because the self-test TV did not respond within the five-second timeout. The converter had started, received first audio/video frames, and produced a segment. Investigate cast target reachability/response separately; do not attribute this to torrent starvation based on this excerpt.
- The captured heartbeat reported 9 peers/9 seeds and approximately 5–6 MB/s session download throughput; requested pieces were completing. No explicit decoder dropped-frame counters were included.
- No Wi-Fi-only policy transition or torrent pause/resume events are visible in this excerpt. A test that explicitly changes between unmetered and metered networks is still required to verify the policy fix.

## Log review checklist for future policy-transition tests
- Correlate playback stalls/buffering with `TORRENT_PAUSED`, `TORRENT_RESUMED`, and network-policy transition messages.
- Check whether the active stream torrent is paused while the player is requesting data.
- Check network classification (Wi-Fi/unmetered/metered/unavailable) around transitions.
- Separate torrent availability/read starvation from MediaCodec/ExoPlayer dropped-frame or decoder errors.
- Note that a torrent marked complete does not by itself prove the decoder/render path is healthy.
- Record test conditions: beta version/commit, Wi-Fi-only setting, network type, whether content is complete, playback resolution and observed symptom.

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

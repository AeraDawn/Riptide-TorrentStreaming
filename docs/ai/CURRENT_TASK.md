# Current Task

**Status:** Candidate fix has encouraging beta player-test evidence; Wi-Fi-policy transition coverage remains unverified.

## Active work
Investigate intermittent Android playback stutter associated in time with enabling Wi-Fi-only. Earlier torrent diagnostics showed repeated pause/resume events. Source inspection identified a policy conflict: the stream reader could resume a torrent that the network policy had paused.

## Scope
- Keep changes on a short-lived branch based on `Riptide-Beta`.
- Coordinate Wi-Fi-only enforcement with stream reads and service recreation.
- Preserve explicit user pauses and startup-hold behavior when network policy changes.
- Do not conflate this stutter investigation with the separate Android native-crash investigation.

## Changes proposed
- Route missing-piece stream resumes through `TorrentEngine.resumeStreamIfAllowed`, which respects network policy, explicit user pause, stream identity and handle identity.
- Reapply network policy on the first SeedService poll after service creation.
- On policy recovery, do not resume explicitly user-paused, startup-held or completed torrents.
- Log the policy decision and engine pause/resume transitions for future diagnosis.

## Verification
- Static source review performed against `Riptide-Beta`.
- `scripts/check.sh` was inspected; it runs repository checks, shared/Windows tests, Android compilation and lint depending on mode.
- Reviewed the user-supplied latest-beta self-test log (2026-12-06). Core playback, torrent discovery, subtitle display, seeking, watched-state detection, TV conversion, ordinary cast controls, converted subtitle casting on the first title, and cleanup passed for the two test films.
- One converted subtitle-cast check for *Charade* failed after five seconds because the self-test TV did not respond. The converter initialized, received audio/video frames, and produced a segment before the cast target timeout; this points to the cast target/network response path, not an observed torrent starvation failure. It is isolated from the Wi-Fi-only policy fix unless further evidence links them.
- During the captured log window, the torrent heartbeat showed 9 peers/9 seeds and multi-MB/s download throughput; requested pieces completed. No `TORRENT_PAUSED`/`TORRENT_RESUMED` or network-policy transition events appear in the supplied excerpt. Therefore this is encouraging playback regression evidence, but it does not directly verify behavior across metered/unmetered transitions or prove the Wi-Fi-only race is fixed.
- No decoder dropped-frame metrics or explicit playback-stutter/buffering report is present. Device verification of the policy transition itself remains pending.

## Remaining investigation
- Re-test with Wi-Fi-only enabled while deliberately switching between unmetered Wi-Fi and a metered network; capture policy classification and pause/resume transitions.
- Confirm active-stream continuity and explicit user-pause preservation during those transitions.
- Re-test stutter on fully downloaded content and while streaming incomplete content; collect ExoPlayer/MediaCodec dropped-frame and buffering metrics.
- Continue separate investigation of the SIGABRT native crash during app switching; no crash-specific code change is included in this PR.

## Session handoff
Branch: `ai/fix-wifi-only-stream-pause-race` (based on `Riptide-Beta`). Application changes: `TorrentEngine.kt`, `TorrentStream.kt`, `SeedService.kt`. Documentation updated alongside source. Latest beta self-test log reviewed: core player/streaming checks passed; one Charade converted-cast test timed out waiting for the simulated TV. The excerpt contains no network-policy transition evidence, so directly test Wi-Fi-only behavior across network changes next. Do not merge to `main`; beta-first workflow applies.

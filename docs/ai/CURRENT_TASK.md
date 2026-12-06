# Current Task

**Status:** Candidate fix is in beta testing; latest player-test log supplied, but its contents could not be retrieved for review yet.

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
- User reports testing a latest beta containing the Wi-Fi-only changes and supplied a player-test log: https://api.pastes.dev/y2uqGpo8O5
- The paste endpoint was inaccessible from the review environment, so no claims are made about playback outcome, log contents, or whether the fix worked. Request the raw log text or an alternate accessible paste before drawing conclusions.
- Device verification remains pending review of the supplied evidence, including Wi-Fi and metered-network transitions.

## Remaining investigation
- Review the latest beta player-test log for policy transitions, torrent pause/resume, buffering, decoder dropped frames and playback timing.
- Confirm whether the device was classified as metered/unavailable during any reported pauses.
- Re-test stutter on fully downloaded content and while streaming incomplete content.
- Continue separate investigation of the SIGABRT native crash during app switching; no crash-specific code change is included in this PR.

## Session handoff
Branch: `ai/fix-wifi-only-stream-pause-race` (based on `Riptide-Beta`). Application changes: `TorrentEngine.kt`, `TorrentStream.kt`, `SeedService.kt`. Documentation updated alongside source. Latest beta player-test evidence has been supplied but is not yet reviewed because the paste content could not be fetched. Next: obtain the raw log, inspect it, then update this status with evidence-based findings. Do not merge to `main`; beta-first workflow applies.

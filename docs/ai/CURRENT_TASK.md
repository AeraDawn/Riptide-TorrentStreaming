# Current Task

**Status:** Implementation proposed; awaiting CI and device verification.

## Active work
Investigate intermittent Android playback stutter associated in time with enabling Wi-Fi-only. A torrent diagnostic log showed repeated pause/resume events. Source inspection identified a policy conflict: the stream reader could resume a torrent that the network policy had paused.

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
- CI/device checks: pending. Do not mark stutter resolved until tested on the affected Android device, including Wi-Fi and metered-network transitions.

## Remaining investigation
- Confirm whether the device was actually classified as metered/unavailable during the reported pause/resume events.
- Re-test stutter on fully downloaded content and while streaming incomplete content.
- Continue separate investigation of the SIGABRT native crash during app switching; no crash-specific code change is included in this PR.

## Session handoff
Branch: `ai/fix-wifi-only-stream-pause-race` (based on `Riptide-Beta`). Application changes: `TorrentEngine.kt`, `TorrentStream.kt`, `SeedService.kt`. Documentation updated alongside source. Next: review the diff, run/inspect CI, then request device verification. Do not merge to `main`; beta-first workflow applies.

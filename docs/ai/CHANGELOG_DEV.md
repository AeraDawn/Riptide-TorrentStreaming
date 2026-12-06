# Development Changelog

A concise record of meaningful development work. This is not a replacement for Git history.

## Unreleased
- Reviewed latest beta player self-test (2026-12-06): two 1080p titles passed core playback, subtitles, seeking, watched-state, conversion and cleanup checks. One Charade converted subtitle-cast attempt timed out waiting for the simulated TV after converter startup/first frames; track separately as cast-target responsiveness. The excerpt showed healthy peer/piece activity but no Wi-Fi-only policy transition or torrent pause/resume events, so direct policy-fix verification remains pending.
- Proposed a Wi-Fi-only pause/resume coordination fix: stream reads now defer to the engine network policy, SeedService reapplies policy after recreation, user-paused torrents remain paused on policy recovery, and network-policy transitions are logged. Device verification is still required.
- Added initial AI development documentation and task-navigation structure on `ai/development-infrastructure`.
- Captured the supplied Riptide development roadmap in `docs/ai/TASKS.md`.
- Recorded first-pass architecture, project map, workflow instructions, build notes and reported issues.
- No application source code, dependencies or build configuration intentionally changed as part of this documentation setup.

## Entry format
For future entries:
- Date:
- Task / issue:
- Summary:
- Files/subsystems:
- Verification:
- Commit / PR:

- Relocated AI/development documentation from the repository root into `docs/ai/` to keep the root directory focused.
- Documented the beta-first implementation and verification policy, with main reserved for explicitly approved stable promotion.

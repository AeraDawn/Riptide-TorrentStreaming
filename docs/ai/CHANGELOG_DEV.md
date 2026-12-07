# Development Changelog

A concise record of meaningful development work. This is not a replacement for Git history.

## Unreleased
- Added Android one-tap diagnostic ZIP export from the Diagnostics screen. Bundles app/device metadata, recent engine/player events, available verbose logs and the latest retained crash report; filters tracker URLs/hosts, credentials, long torrent hashes and IP addresses. Latest PR revision passed quick checks, changed-code checks and Android compilation; device validation remains pending.
- Updated CI path selection: every change receives quick repository checks, while docs-only beta pushes skip Gradle setup; PR checks select Gradle checks and Android compilation from changed paths. Workflow validation is pending.
- Proposed a Wi-Fi-only pause/resume coordination fix: stream reads now defer to the engine network policy, SeedService reapplies policy after recreation, user-paused torrents remain paused on policy recovery, and network-policy transitions are logged. Device verification is still required.
- Added initial AI development documentation and task-navigation structure on `ai/development-infrastructure`.
- Captured the supplied Riptide development roadmap in `docs/ai/TASKS.md`.
- Recorded first-pass architecture, project map, workflow instructions, build notes and reported issues.
- No application source code or dependencies changed as part of this CI optimization.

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

# Development Changelog

A concise record of meaningful development work. This is not a replacement for Git history.

## Unreleased
- Added Android diagnostic ZIP export and a public-link log upload action to the Diagnostics screen. The shared PublicLogUploader now powers normal diagnostics on Android and Windows as well as the beta player self-test, using pastes.dev with paste.rs/dpaste.com fallbacks, split log parts and centralized redaction of tracker details, credentials, hashes and IP addresses. The Android ZIP additionally includes app/device metadata and the retained crash report. New uploader/UI changes await GitHub Actions validation and device testing.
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

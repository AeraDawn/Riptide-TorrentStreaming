# Build and Verification Guide

> Commands below are starting points collected from the repository's documented scripts and Gradle layout. Confirm the current workflow files and local environment before running them. Build scripts may execute arbitrary code; inspect scripts before execution.

## Build layout
- Android project: `app/`
- Windows desktop project: `desktop/`
- Shared Kotlin source: `shared/`
- Gradle wrapper: repository root and/or platform-specific wrapper configuration; verify which wrapper each workflow uses.

## Existing checks
- `scripts/check.sh` — repository's local pre-commit/check entry point. Inspect its contents before running. Initial audit indicated it supports changed-file checks and selects relevant tests/lint based on affected areas.
- `scripts/install-hooks.sh` — inspect before use; do not install hooks without user approval.

## Typical Gradle task discovery
Use the wrapper and inspect available tasks before choosing a build:
- Android: `./gradlew :app:tasks`
- Desktop: inspect `desktop/settings.gradle.kts`, then use the wrapper/configuration expected by that project to list tasks.
- Tests: identify module/source-set test tasks from Gradle task output before assuming task names.

## CI
GitHub Actions are under `.github/workflows/`. Check the current workflow definitions for:
- Trigger branches and paths.
- JDK/Gradle versions.
- Dependency caching.
- Android and Windows build matrix.
- Tests/lint/checks.
- Artifact and release publication.
- How the last successful build is selected for change comparison.

## Verification expectations
1. Start with static review and focused tests for the changed subsystem.
2. For shared code, validate both Android and desktop consumers where possible.
3. For player changes, test lifecycle transitions, background/foreground, seeking, casting and subtitle behavior as relevant.
4. For torrent/storage changes, test resume, cache cleanup, explicit downloads, seeding and private-tracker behavior as relevant.
5. Report exactly which commands ran and whether they passed, failed, or were not run.

## Environment notes
- Windows builds may require a Windows runner or compatible environment.
- Native libtorrent/VLC components can make platform builds environment-sensitive.
- Do not claim local verification from CI configuration alone; inspect actual run results.

# Build and Verification Guide

> Commands below are starting points collected from the repository's documented scripts and Gradle layout. Confirm the current workflow files and local environment before running them. Build scripts may execute arbitrary code; inspect scripts before execution.

## Build layout
- Android project: `app/`
- Windows desktop project: `desktop/`
- Shared Kotlin source: `shared/`
- Gradle wrapper: repository root and/or platform-specific wrapper configuration; verify which wrapper each workflow uses.

## Existing checks
- `scripts/check.sh --quick` — repository hygiene, workflow/YAML validation, and static source checks; no Gradle setup or build.
- `scripts/check.sh --ci` — changed-file-aware checks; shared/Windows tests and Android lint run only when matching paths change. Android compilation is handled separately by the applicable workflow.
- `scripts/check.sh` — broader local check including Android compilation; inspect the script before running.
- `scripts/install-hooks.sh` — inspect before use; do not install hooks without user approval.

## CI change selection
- Beta builds compare changes with the last successful beta build, so failed/cancelled build changes are not accidentally skipped.
- Beta builds make the Android APK only (owner 2026-12-17). Windows builds only on a manual "Build beta" run with
  "Also build Windows" ticked. Stable builds on `main` build both.
- The beta workflow always runs the quick check. It starts the Gradle check job only for app, desktop, shared, scripts, Gradle/configuration, version, or workflow changes.
- Pull requests and non-release branches run quick checks for every change. Changed-code checks are selected by path; Android compile is added for app/shared changes.
- Every push to Riptide-Beta starts "Build beta"; for a docs-only push put `[skip ci]` in the commit message.
- Stable builds on `main` continue to build both platforms and run full checks.

## Typical Gradle task discovery
Use the wrapper and inspect available tasks before choosing a build:
- Android: `./gradlew :app:tasks`
- Desktop: inspect `desktop/settings.gradle.kts`, then use the wrapper/configuration expected by that project to list tasks.
- Tests: identify module/source-set test tasks from Gradle task output before assuming task names.

## Verification expectations
1. Start with static review and focused tests for the changed subsystem.
2. For shared code, validate both Android and desktop consumers where possible.
3. For player changes, test lifecycle transitions, background/foreground, seeking, casting and subtitle behavior as relevant.
4. For torrent/storage changes, test resume, cache cleanup, explicit downloads, seeding and private-tracker behavior as relevant.
5. Report exactly which commands ran and whether they passed, failed, or were not run.

## AI workspace
- Maven Central, Google Maven and the Gradle plugin portal are blocked from the AI workspace, so
  `./gradlew` can't resolve dependencies there. Code is compiled and tested by CI after a push.
- `scripts/check.sh --quick` (no Gradle) works locally; run it before every commit.
- Web pages and APIs (Cinemeta, TheIntroDB, pastes.dev logs) are reachable through the fetch tool; pastes.dev also
  from the shell with curl. `gh` works for CI runs and releases.
- Fork builds take ~20 min (native libtorrent for 4 Android ABIs, Linux, Windows); push the fork first, wait for its
  maven publish, then pin it in Riptide.

## Environment notes
- Windows builds may require a Windows runner or compatible environment.
- Native libtorrent/VLC components can make platform builds environment-sensitive.
- Do not claim local verification from CI configuration alone; inspect actual run results.

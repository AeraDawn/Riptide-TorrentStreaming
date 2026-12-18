# Task Context: Build, Tests and CI

## Start here
- Root and platform Gradle settings/build files.
- `.github/workflows/`
- `scripts/check.sh`
- `scripts/install-hooks.sh`
- `gradle/wrapper/gradle-wrapper.properties`

## Current workflow behavior
- `beta.yml` calls the reusable `build-app.yml`; beta changes are compared against the last successful beta run.
- Beta builds make the Android APK only (owner 2026-12-17); Windows builds on a manual "Build beta" run with "Also build Windows". Stable builds both.
- A quick, no-Gradle check runs on every beta push.
- The Gradle test/lint job is skipped for docs-only changes and runs `scripts/check.sh --ci` for source/build/workflow changes.
- `check.yml` uses the PR base/head diff (or push before/after diff) to run quick checks for all changes, changed-code checks only when relevant, and Android compilation when app/shared sources change.
- Stable builds on `main` remain full builds/checks.

## Inspect for a task
Identify the workflow triggered by the changed paths/branch, JDK and Gradle versions, wrapper used, dependency caches, test/lint selection, native dependencies, artifact publishing and release steps.

## Efficient verification
1. Inspect the relevant script/workflow before execution.
2. Determine the smallest applicable check based on changed files.
3. Run focused tests/static checks first.
4. For shared code, verify both Android and desktop consumers where feasible.
5. Report commands and actual results; distinguish local checks from CI results.
6. Verify docs-only changes skip Gradle, Android-only changes avoid Windows packaging, and shared changes validate both platforms.

## Guardrails
Gradle scripts and repository scripts execute code. Review them before running. Do not alter release/publishing workflows as part of documentation or application tasks without explicit scope and approval.

# Current Task

**Status:** Implemented on a feature branch; awaiting workflow validation in GitHub Actions.

## Active work
Reduce unnecessary CI/build cost by retaining the existing platform-specific beta build selection and avoiding Gradle setup for documentation-only changes.

## Scope
- Keep changes on a short-lived branch based on `Riptide-Beta`.
- Preserve full stable builds on `main`.
- Preserve beta's comparison against the last successful beta build.
- Run lightweight repository checks for all changes, with Gradle tests/lint and platform compilation selected by affected paths.
- Do not merge to `main`; beta-first workflow applies.

## Changes made
- Added a fast `quick` job to the reusable build workflow; it runs `scripts/check.sh --quick` without Java or Gradle setup.
- Added a `checks` output to classify changes that require Gradle-based checks; docs-only beta pushes skip the heavyweight test job.
- Updated the PR/non-release check workflow to compute changed files, always run quick checks, run `scripts/check.sh --ci` only for relevant paths, and compile Android when app/shared sources change.
- Documented the workflow selection rules in the build guide and task context.

## Verification
- Reviewed `scripts/check.sh`, `check.yml`, `beta.yml`, and `build-app.yml` before editing.
- GitHub Actions validation is pending. No build or test result is claimed yet.
- Verify docs-only, Android-only, Windows-only, shared-source, and workflow/configuration changes through representative runs or carefully inspected path-selection logic.

## Session handoff
Branch: `ai/ci-build-batching`, based on the current `Riptide-Beta` head. No application code or dependencies changed. Next: inspect the complete workflow diff, validate YAML and GitHub Actions expressions, then open a PR against `Riptide-Beta`. This change does not alter the beta release trigger or stable release workflow.

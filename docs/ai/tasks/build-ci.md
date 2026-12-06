# Task Context: Build, Tests and CI

## Start here
- Root and platform Gradle settings/build files.
- `.github/workflows/`
- `scripts/check.sh`
- `scripts/install-hooks.sh`
- `gradle/wrapper/gradle-wrapper.properties`

## Inspect for a task
Identify the workflow triggered by the changed paths/branch, JDK and Gradle versions, wrapper used, dependency caches, test/lint selection, native dependencies, artifact publishing and release steps.

## Efficient verification
1. Inspect the relevant script/workflow before execution.
2. Determine the smallest applicable check based on changed files.
3. Run focused tests/static checks first.
4. For shared code, verify both Android and desktop consumers where feasible.
5. Report commands and actual results; distinguish local checks from CI results.

## Guardrails
Gradle scripts and repository scripts execute code. Review them before running. Do not alter release/publishing workflows as part of documentation or application tasks without explicit scope and approval.

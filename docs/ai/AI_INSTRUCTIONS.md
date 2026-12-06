# AI Development Instructions

These instructions apply to AI assistants working in Riptide.

## Core rules
1. Read `docs/ai/AI_INSTRUCTIONS.md` first, then `docs/ai/CURRENT_TASK.md`. Read only relevant sections of `docs/ai/PROJECT_MAP.md`, `docs/ai/ARCHITECTURE.md`, and the matching task context document under `docs/ai/tasks/`.
2. Treat `Riptide-Beta` as the development baseline unless the task explicitly names another branch. Stable releases are maintained separately on `main`.
3. Do not assume the repository's architecture from memory. Verify paths, declarations, call sites, platform source sets, and tests against the current branch before editing.
4. Keep changes scoped to the active task. Do not opportunistically refactor unrelated code, rename files, reformat large files, or change dependencies.
5. Prefer targeted reads: inspect the relevant class/function and its direct callers/callees. Expand the read set only when evidence requires it.
6. Shared source changes can affect both Android and Windows. Check both consumers and platform-specific implementations before changing shared contracts.
7. Preserve existing behavior unless the task explicitly changes it. Pay special attention to torrent privacy, storage lifecycle, playback seeking, resume data, subtitle selection, and platform differences.
8. Never claim a build or test passed unless it was actually run and its result observed. Record commands, platform, and outcomes.
9. Do not execute repository scripts, Gradle tasks, or downloaded binaries without reviewing what they do first. Build scripts can execute arbitrary code.
10. Do not expose credentials, API keys, private tracker details, personal data, or signing material in logs, commits, documentation, or responses.

## Before editing
- Confirm branch and working-tree state.
- Read the active task's acceptance criteria and non-goals.
- Identify the smallest relevant file set.
- Search for declarations and call sites; inspect tests and platform equivalents.
- Note any assumptions or unknowns in the task record before proceeding.

## While editing
- Make the smallest coherent change.
- Avoid broad text replacements in large files unless the exact match and scope are verified.
- Preserve formatting and conventions already used in the surrounding code.
- Add or update focused tests where practical.
- Keep Android-only and desktop-only code in their platform source sets; put code in shared only when it is genuinely platform-independent.
- Do not add dependencies without explaining why they are necessary and checking platform compatibility.

## Before committing
- Review the complete diff, not just the edited lines.
- Check for accidental generated files, secrets, unrelated formatting, and changes to lockfiles or build configuration.
- Run the narrowest relevant checks first, then broader checks when justified. Consult `docs/ai/BUILD_GUIDE.md`.
- Update `docs/ai/CURRENT_TASK.md`, `docs/ai/CHANGELOG_DEV.md`, and `docs/ai/KNOWN_ISSUES.md` when the task changes their status or introduces findings.
- Use a descriptive commit message. Do not commit or push unless the user has authorized that action for the current task.

## Token/context efficiency
- Do not reread the entire repository or large source files by default.
- Use `docs/ai/PROJECT_MAP.md` to locate code, then inspect only relevant ranges.
- Prefer symbol search and bounded line ranges over whole-file reads.
- Reuse verified findings from `docs/ai/ARCHITECTURE.md` and task context maps, but revalidate them if the branch or implementation has changed.
- Keep task context documents concise and factual. Record paths, symbols, dependencies, tests, and caveats—not long source-code excerpts.
- Do not paste large files into prompts when a path, symbol name, focused excerpt, or diff is sufficient.
- If context is becoming large, summarize decisions and current state in `docs/ai/CURRENT_TASK.md` before starting a fresh conversation.

## Task completion report
Summarize: changes made, files touched, checks run and results, remaining risks, documentation updated, and commit/PR references if applicable.


## Branch and release workflow
- Implement and validate new work on `Riptide-Beta` (or a short-lived feature branch based on it) first. Do not commit feature work directly to `main`.
- Keep `main` as the stable/release line. Promote changes from beta to main only after beta implementation, review, and verification are complete and the project owner explicitly approves the promotion.
- For each implementation task, update `docs/ai/TASKS.md` status and `docs/ai/CURRENT_TASK.md` handoff details. Update `docs/ai/KNOWN_ISSUES.md` as findings change, `docs/ai/DECISIONS.md` for durable decisions, and `docs/ai/CHANGELOG_DEV.md` for meaningful completed work.
- Keep `docs/ai/PROJECT_MAP.md`, `docs/ai/ARCHITECTURE.md`, and the relevant `docs/ai/tasks/*.md` context map aligned with verified source changes. Do not update architecture docs based on assumptions.
- Treat documentation maintenance as part of the task's definition of done, not optional cleanup. Review documentation diffs alongside source diffs before committing.

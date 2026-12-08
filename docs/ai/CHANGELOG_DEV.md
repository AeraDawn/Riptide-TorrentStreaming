# Development changelog

What changed on Riptide-Beta, newest first. One line per change; Git has the detail.

## Waiting for the next build
- Fixes in `wip/2026-12-04-anime-history-fixes.patch`: anime 480/720/1080 episodes (A1), anime resume label (A2),
  episode names/pictures filled from the listing (A3/A4), watch history kept after removal (H1), 576p choice + frame-size resolutions (U6; 2K left out).

## 2026-12-08 (docs only)
- AI docs reviewed: wrong paths fixed, owner rules added, task list given statuses, generated `FILE_INDEX.md`
  (`scripts/file-index.sh`), root `CLAUDE.md` pointer, `wip/` for unbuilt patches.

## 2026-12-07
- PR #5: public log link on the Diagnostics screen (Android + Windows), shared with the beta self-test;
  Android diagnostic ZIP with device info and last crash report. Not device-tested.

## 2026-12-06
- PR #4: CI runs only the checks the changed files need; docs-only pushes skip Gradle.
- PR #3: Wi-Fi-only pause no longer undone by stream reads; policy reapplied after service restart;
  user-paused torrents stay paused. Not device-tested.
- PR #1–#2: AI docs added under `docs/ai/`.

## Before the AI docs (latest beta builds)
- Anime episode groups, absolute numbering everywhere, "S2 - 05" read as one episode, anime searched by
  episode number, re-announce when a torrent has no peers, exact index fetching, styled ASS (libass).

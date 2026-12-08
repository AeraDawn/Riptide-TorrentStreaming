# Current task

Updated 2026-12-08. Branch `Riptide-Beta` at 1780830 (PR #5 merged). `main` = 1.7, build 128.

## State
- Nothing is in flight on the branch. PRs #1–#5 are merged into Riptide-Beta (see Recent PRs).
- Code waiting to go into the next build: `wip/2026-12-04-anime-history-fixes.patch`
  (applies cleanly; not compiled yet — CI compiles it on "build"):
  - A1 anime episodes 480/720/1080… parsed (`NameParser`), one-time reparse v3 (`Library.reparseEpisodes`), test added.
  - A2 anime resume + player up-next labels use absolute numbers.
  - A3/A4 episode names/pictures filled in from the listing on the show page (`Library.fillEpisodes`,
    `fillEpisodesFromGuide`; `DetailsScreen` always loads the guide for shows); Cinemeta listing 45 s + retry.
  - H1 `WatchHistory.kt`: watch state kept after torrents are removed, restored on re-add.
  - U6 quality picker 4K/1080/720/576/480 (no 2K, per owner); 1440p and frame sizes ("1920x1080") read in names.
- Next: when the owner says "build", apply the patch, delete it, run `scripts/check.sh --quick`,
  commit once, push, check CI once.

## Latest log (2026-12-06 self-test, beta 5-12-06)
- Self-test passed except casting ("Self-test TV didn't respond").
- Wi-Fi fix (PR #3) confirmed: paused when the owner left Wi-Fi (18:08:54), resumed on return
  (18:09:14), nothing undid the pause. Stutter (P1) still needs its own log.

## Suggested order after that
1. S1 subtitles remembered (cause found), P9 button alignment, P10 tap-to-close — small, both players.
2. U1 settings autosave + Undo, then U2–U5/U7/U8 settings reorganisation as one piece of work.
3. T3–T5 storage (limit cleanup, download totals, pure stream mode).
4. P5/P6/P7 index-first, credits timing, cast skipping.
Waiting on the owner: crash bundle (P4), frame-rate log (P3), logo direction (B1).

## Recent PRs (reviewed 2026-12-08)
- **#1–#2** AI docs + beta-first workflow. Several paths were wrong (NameParser/EpisodeGuide aren't in
  `search/`; `LibraryDb`, `ExternalSubtitles`, `CastManager`, `StreamServer` are per-platform,
  not shared); fixed in PROJECT_MAP and task maps.
- **#3** Wi-Fi-only pause/resume: stream reads resume through `TorrentEngine.resumeStreamIfAllowed`;
  `SeedService` reapplies policy after restart; user-paused torrents stay paused. Looks right.
  Watch: the guard refuses to resume a handle that isn't the current stream's managed handle
  (prepare-ahead / cast next episode / re-added torrent) — could cause a stall (see P8).
- **#4** Change-aware CI: quick check always; Gradle tests only for code/build changes; PR checks
  compile Android when app/shared change. Windows packaging still doesn't wait for tests (as before).
- **#5** Diagnostics: `PublicLogUploader` (in `VerboseLog.kt`) shared by Diagnostics and the beta
  self-test, redacts trackers/keys/hashes/IPs/all URLs; Android ZIP bundle (`DiagnosticBundle.kt`)
  keeps the last crash report. Issues: the ZIP has its own copy of the redaction regexes (D7);
  Windows `createDiagnosticsBundle()` returns null (ZIP is Android-only). Not device-tested.
- Process: these PRs used ~100 one-file commits (seven "Clarify…" commits in #5). Now: one commit per build.

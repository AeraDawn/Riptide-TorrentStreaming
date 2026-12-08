# Current task

Updated 2026-12-08. Branch `Riptide-Beta` at 1780830 (PR #5 merged). `main` = 1.7, build 128.

## State
- Committed on Riptide-Beta, not pushed (pushing = a build; waiting for "build"):
  - A1 anime 480/720/1080 episodes + reparse v3; A2 anime labels; A3/A4 episode names/pictures from the
    listing; H1 `WatchHistory.kt`; U6 quality picker 4K/1080/720/576/480 (no 2K).
  - Diagnostics: share-bundle ZIP removed (`DiagnosticBundle.kt` deleted), upload row lined up with Copy,
    link auto-copied; IPv4 redaction no longer eats the libtorrent version; repeated performance
    warnings logged once per 30 s; bogus SOURCE close time fixed.
- None of it is compiled yet (no Gradle in the AI workspace): the build's CI is the first compile.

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

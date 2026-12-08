# Current task

Updated 2026-12-08. Branch `Riptide-Beta` at e8d681e = Riptide Beta 2-12-08-2026 (beta-73), CI green.
`main` = 1.7, build 128.

## State
- **Unbuilt code is in `docs/ai/wip/groups-1-3.patch`** (groups 1–3). First step of the next chat:
  `git apply docs/ai/wip/groups-1-3.patch`, then keep working on top. At "build": one commit with all
  code, delete the patch file in it. (`FILE_INDEX.md` already lists the patch's new files.)
- Built in beta-73: anime 480/720/1080 episodes + reparse v3, anime labels, episode names/pictures from
  the listing, `WatchHistory`, quality picker without 2K, Diagnostics tidy-up (bundle removed).
  Owner to test on device.
- Next: all remaining tasks, then one build — plan and split in `NEXT_CHAT.md` ("Now").
- Group 1 (Player) done, uncommitted in the working tree, not built: S1, P5, P6, P7, P9, P10, P11, P12
  (details in `TASKS.md`, status "ready"). New files: `SubtitlePicks.kt`, `SubtitlePicksTest.kt`.
  New setting `skipIntro`. Not compiled (no local Gradle): CI checks at "build".
- Group 2 (Subtitles) done, also uncommitted: S3–S7. New: `TorrentSubFiles.kt` (shared),
  `TorrentSubFilesTest.kt`; settings `preferAss`, `subtitleBold`, `subtitleEdgeWidth`, `anime*`.
  Proguard keep rules for Media3 subtitle painter fields.
- Group 3 (Settings) done, also uncommitted: U1 autosave + Undo, U2–U5 submenus (`Sub()`), proxy
  (`WebProxy.kt`, libtorrent `proxy_*`), U7–U9, P13 (`ShowPrefs.kt`, `ui/ShowVideoSettings.kt`), P14
  (`animeSkipIntro`, players' `introMode`). Test: `ShowPrefsTest.kt`. Not compiled: the libtorrent4j
  names `settings_pack.proxy_type_t` / `proxy_*` and vlcj `TrackDescription` are the likeliest CI errors.
- Next: group 4 (Storage/torrents: T1–T5, H2 watch history viewer).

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

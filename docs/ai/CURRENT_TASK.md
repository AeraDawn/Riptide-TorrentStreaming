# Current task

Updated 2026-12-08. Branch `Riptide-Beta` = R5 + A4/A5/U9/U10 build (see below). `main` = 1.7, build 128.
This file is the only handoff: what's in flight and where the next group's code is.

## State
- Groups 1–5 built in one commit (wip patch removed). First CI run failed on Android compile (SkipNext import,
  private `UNNUMBERED`, missing `sub` in FirstRunSetup); fixed and rebuilt. Desktop not yet compiled by CI.
  Watch CI; if it fails, the owner pastes the `e:` lines.
  Likeliest CI errors: libtorrent4j `settings_pack.proxy_type_t` / `proxy_*` names (`Settings.toSettingsPack`), vlcj
  `TrackDescription` (desktop `keepForShow`), moved code in the D6 splits, `isPrivateHash` (return inside `getOrPut`),
  `StorageScreen` destructuring in `itemsIndexed`, desktop `BrandFont` (`androidx.compose.ui.text.platform.Font(identity, bytes, weight)`).
- Owner to test the build: everything "built, test" in `TASKS.md`, plus beta-73 items (A1–A4, H1, U6, D7–D9).
- Beta 57a4393 (compile fixes) pushed; CI was still running at last check.
- W1 player preview: later (owner).

## Waiting on the owner
Crash bundle (P4), frame-rate log (P3). Stutter (P1) needs its own log.

## Built 2026-12-08 (this push), owner to test
- R5: nine shader backgrounds. Code map: shaders `shared/ui/shaders/*.kt` (one object per backdrop,
  source as a string; `PaperShaders.kt` = Mesh Gradient, Storm clouds, Abyss, Tropical); hook
  `shaders/ShaderLayer.kt` (`BackdropShader`, `ShaderCanvas`, `rememberBackdropShader`); platform
  `Platform.runtimeShader` → `app/AgslBackdropShader.kt` (API 33+), `desktop/SkslBackdropShader.kt`;
  scenes `ui/ShaderBackdrops.kt` (`ShaderBackdrop`, called first in `Aurora()`); Canvas skies got
  `shaderOn` to keep particles/flash/clouds. Test `desktop/src/test/.../BackdropShaderTest.kt`.
  Never compiled before CI. If CI fails on shaders, the test names the shader and the SkSL error.
  To check: each look in dark/light, reduced motion (frozen), older phone speed (Aurora heaviest),
  Android 12 falls back. Vaporwave author link still missing in notices (owner has it).
- A4 + A5, U9 + U10 (old wip patch, now applied).

- Later builds the same day (owner to test): R5 fixes (Aero bubbles drawn one by one, bigger, rising;
  Aurora colour via soft curve + jittered steps; Synthwave SPEED 2); A4 regression fix (listing no longer waits
  for Kitsu: `EpisodeGuide.withAnimePictures` after the page shows); watch history rows like library list
  (`WatchHistoryPage.kt`, poster kept in `PlayLog` "p"); R mark = app icon (`RiptideMark` in LaunchIntro.kt,
  `R_OUTLINE` path, positions measured from `ic_launcher_glyph.png`); wordmark gradient over all of RIPTIDE
  (`Wordmark`, Components.kt); BETA orange text; player stats light (`StreamLight.kt`; controllers'
  `light`/`lightTracker` set in the stats poll; `StatsPill(stats, light)` in both PlayerControls; `Stats`
  gained `fileLength`, `indexReady`, `complete`).

## Waiting for "build"
- `docs/ai/wip/search-recheck-kitsu.patch` (apply with `git apply` first; changelog lines already written):
  search after a passed browser check asks only that site (`onlyHost` in `TorrentSearch.search` /
  `EpisodeFinder.find`, `searchSiteAgain` + `extra` in `TorrentSearchScreen.kt`); Kitsu pictures keep partial
  results, 2 min cap, 10 pages at a time, ARTWORK log (`AnimeStills.forShow`/`fetch`). One Piece stopped at
  ep 53 (likely metahub's own pictures; Kitsu never finished in 30 s). Unverified: whether Kitsu has One Piece
  pictures past 53 (Kitsu blocks the AI's fetch) - check the owner's log for "Kitsu episode pictures".
- Last build 4cb4425 (stats light, R mark, wordmark): Android + tests passed; Windows job not checked.

## Next group
1. Fix whatever the owner reports from these builds.
2. **R1 Android: shaders + LUTs** — code. Media3 `effect` (`ExoPlayer.setVideoEffects`, `SingleColorLut`),
   Picture menu (presets + .cube import), per-show setting (P13). Android player: `app/…/PlayerController.kt`,
   `app/…/ui/PlayerControls.kt`; settings model `Settings.kt` (new fields need defaults).
3. **R3 Watch profiles** — code, per `tasks/storage-history.md` "Watch profiles". Watch state is on
   `VideoEntity` (`watched`, `positionMs`, `lastPlayedAt`; Room on Android → prefer a JSON store via
   `SafeFiles`, like `WatchHistory.kt`). Readers: show page, library rows, both players' resume, sync, backup.
   Bigger than it looks; split into its own chat if R1 runs long.

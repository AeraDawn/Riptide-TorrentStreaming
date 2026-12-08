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

## Built 2026-12-08 19:0x, owner to test
- CI fix: build bc05dde failed (`look` setter clashed with `setLook`): renamed `PlayerController.chooseLook`.
- Player More → "Player settings" (Android): `SidePanel.SETTINGS`, `PlayerSettingsPanel` in PlayerControls.kt (playback,
  subtitle look, gestures; reuses Settings controls `Toggle`/`Steps`/`Choice`/`ColorPicker`, saves via `Settings.update`).
  Live: subtitle look re-applied in PlayerUi's AndroidView `update`; rotation via `playerOrientation()` (PlayerActivity.kt);
  skip intro via `PlayerController.changeIntroMode` (not when the show/anime has its own). Desktop: same panel (`PlayerSettingsPanel` in desktop PlayerControls.kt) minus phone gestures, plus
  scroll-wheel volume and "Open videos full screen"; subtitle look shows from the next video (VLC options at start).

## Built 2026-12-08 17:2x (failed CI, fixed in 19:0x), owner to test
- Aero: fewer (half the cells empty), bigger (`uRows` 2.4, r 0.28–0.44), slower (`uSpeed` 0.3, rise 0.05) bubbles in
  `AeroBubblesShader`/`AeroShaderSky`; third ribbon in `AeroSky` (Backdrops.kt); Canvas fallback 4 bigger, slower bubbles.
- R1 Android colour looks (never compiled). Code map: `shared/PictureLooks.kt` (`PictureLook.matrix()` = one RgbMatrix,
  `PictureLooks` presets/ids "OFF"/"VIVID"/…/"LUT:<name>", `CubeLut.parse` (.cube, 65→33 halving), `LutStore` = `dataDir/luts/*.cube`);
  `app/VideoLooks.kt` (effects; HDR passes through: `SdrOnly`, identity matrix); `PlayerController` `look`, `prepareLook`
  (before prepare(); pipeline only set up when a look is on), `setLook` (first look mid-video: stop/prepare/seek), `importLut`,
  `removeLut`, `resizeTo`/`resizeName`, `isHdr`; `keepForShow` saves `look`. UI: More → "Picture · <look>" opens
  `SidePanel.PICTURE` (`PicturePanel` in PlayerControls.kt: size, presets, your LUTs, import, remove). `ShowPrefs.look` ("look"),
  `AppSettings.defaultLook` (Settings → Player "Default colour look", Android only), show page Video settings "Colour look".
  Test `PictureLooksTest`. Likely CI errors: Media3 `RgbMatrix`/`GlEffect` override signatures, `SingleColorLut.createFromCube`.
  Owner to test: each preset, a .cube import (17/33/65), switching mid-video (brief rebuffer the first time), an HDR file, 4K speed.
- Stall investigation (owner, 17:14, Breaking Bad S02E01 MrBurns, self-test right after "Deleted downloaded data"): site said
  800 peers; log: 0 connections and no tracker alert at all for 52 s, while another torrent connected fine. Owner: opening normally plays.
  So it's the delete-then-add race: `addOrFind` now waits 2 s after a removal (was: only while `session.find` saw it,
  which ends at once). Owner to test: self-test on the same episode finds peers. Diagnostics:
  `flag()` now reads the handle (status has no flags(): heartbeat paused/auto were always null, and `holdOthers`' "already
  paused" check never fired); `askAgainIfAlone` logs paused/auto/connects/trackers/inSession/added/lastTracker.
- A4: episode pictures from TVmaze (keyless; `/lookup/shows?imdb=` then `/shows/{id}/episodes`, regular episodes counted
  in season/number order → straight-through number); Kitsu's exact numbers override. `AnimeStills.tvmaze`, `FORMAT` 3.
  Owner log 17:07: Kitsu unreachable (DNS) and only 53 One Piece pictures. TVmaze One Piece: every episode has a picture,
  seasons are years (numbers restart), Toriko crossover (542) is "regular". Owner to test: One Piece art fills in, numbers line up
  (check 541–543 and a recent one).

Built 2026-12-08 14:5x: Wi-Fi-only pause debounced (`SeedService` `offWifiPolls`, `TorrentEngine.networkPaused`
public get); anime picture files before format v2 count as out of date (`AnimeStills` `FORMAT`). Owner to test:
One Piece art fills in (Verbose log on to keep ARTWORK lines); a short Wi-Fi drop no longer pauses torrents.
Full test 14:42: two "Peers found" fails (Night of the Living Dead, Charade) are small swarms, not a bug.

## Next group
1. Fix whatever the owner reports from these builds (R1 never compiled before CI).
2. R1 follow-ups if wanted: custom GLSL effects (sharpen, Anime4K) as `GlEffect`s next to `VideoLooks`.
3. **R3 Watch profiles** — code, per `tasks/storage-history.md` "Watch profiles". Watch state is on
   `VideoEntity` (`watched`, `positionMs`, `lastPlayedAt`; Room on Android → prefer a JSON store via
   `SafeFiles`, like `WatchHistory.kt`). Readers: show page, library rows, both players' resume, sync, backup.
   Bigger than it looks; split into its own chat if R1 runs long.

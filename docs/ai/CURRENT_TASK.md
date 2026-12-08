# Current task

Updated 2026-12-08. Branch `Riptide-Beta` = beta-73 (e8d681e) + docs commits. `main` = 1.7, build 128.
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

## Waiting for "build"
- U9 settings submenu rows (`NavRow`) and U10 Settings regrouping, in the same patch.
- A4 + A5 (anime pictures from Kitsu; crossover specials / shifted packs): `docs/ai/wip/anime-a4-a5.patch`
  (new `AnimeStills.kt`, `AnimeOrder.kt`, `AnimeOrderTest.kt`; edits in `EpisodeGuide`, `Library.fillEpisodes`,
  `DetailsScreen`, `DetailsParts`). A new chat applies the patch with `git apply`.

## Next group (owner approved 2026-12-08)
1. **R5 backgrounds (research first, show options, no code yet).** Replace every generated backdrop in
   `shared/ui/Backdrops.kt` with work by real artists, free to use (credits fine; add to the notices
   file). Show the owner 2–3 options per background with licence + link. Backdrops (all `private fun …Sky(modifier, intensity)`,
   picked by `Aurora()` ~line 539): Vaporwave `VaporSky` 45, Frutiger Aero `AeroSky` 90, Northern lights
   `BorealisSky` 152, Deep sea `AbyssSky` 201, Monsoon `MonsoonSky` 250, Lava lamp `LavaSky` 300,
   Tropical island `TropicalSky` 337, Deep space `GalaxySky` 457, signature glow blobs `GlowBlobs` 559.
   "Work exactly the same" means: any size (phone top band via `backdropArea`, full window on PC), loops
   forever, `intensity`, light/dark/black themes and accent tint, reduced motion/barebones, both apps,
   small APK, and a licence that allows use in a free app (watch NC/ND/SA terms). Candidate kinds to check:
   CC0/CC BY Lottie or Rive animations (scalable, tintable), CC0 shaders (GLSL; Shadertoy is mostly
   CC BY-NC-SA by default), CC0 seamless video loops (not tintable, big). Name the trade-off each time.
2. **R1 Android: shaders + LUTs** — code. Media3 `effect` (`ExoPlayer.setVideoEffects`, `SingleColorLut`),
   Picture menu (presets + .cube import), per-show setting (P13). Android player: `app/…/PlayerController.kt`,
   `app/…/ui/PlayerControls.kt`; settings model `Settings.kt` (new fields need defaults).
3. **R3 Watch profiles** — code, per `tasks/storage-history.md` "Watch profiles". Watch state is on
   `VideoEntity` (`watched`, `positionMs`, `lastPlayedAt`; Room on Android → prefer a JSON store via
   `SafeFiles`, like `WatchHistory.kt`). Readers: show page, library rows, both players' resume, sync, backup.
   Bigger than it looks; split into its own chat if R1 runs long.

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
1. **R5 backgrounds: owner picked all nine (2026-12-08). Next: port them (code, waits for "build").**
   Approach (owner): shaders. Android 13+ = AGSL `RuntimeShader` + `ShaderBrush`; PC = Skia `RuntimeEffect`
   (SkSL); Android 7–12 keep today's Canvas drawing as the fallback. One `.sksl`-style source per backdrop in
   `shared/` (AGSL and SkSL share syntax), uniforms: size, time, intensity, accent colours, ink. Reduced
   motion = time frozen. Light theme: check each looks right. Add every credit to `THIRD_PARTY_NOTICES.md`.
   Backdrops in `shared/ui/Backdrops.kt` (picked by `Aurora()` ~539): `VaporSky` 45, `AeroSky` 90,
   `BorealisSky` 152, `AbyssSky` 201, `MonsoonSky` 250, `LavaSky` 300, `TropicalSky` 337, `GalaxySky` 457, `GlowBlobs` 559.
   Picks (previews were close copies where marked *; get the real code and check its licence header first):
   - Vaporwave: Synthwave canyon, mrange (Shadertoy), CC0 *.
   - Frutiger Aero: Floating Bubbles, PmkExpert (godotshaders.com), MIT *.
   - Northern lights: Aurora Borealis, miskatonicstudio (godotshaders.com), CC0 * (raymarch + noise texture; heavy).
   - Deep sea: Paper Shaders Water + God Rays, Apache 2.0; keep today's drifting particles on top.
   - Monsoon: Rain and Snow with Parallax, Brian Smith (godotshaders.com), MIT * + Paper Warp as storm clouds;
     keep today's flash and ripples; no lightning bolts.
   - Lava lamp: 2d Lava Lamp (godotshaders.com), CC0 *; drop the lamp sprites, keep blobs + glow.
   - Tropical island: sunset sky + striped sun + today's clouds, Paper Water as the sea, island mound, no palms.
   - Deep space: Star Nest, Pablo Andrioli/Kali (Shadertoy), MIT; tinted by accent; cut steps on phones.
   - Glow blobs: Paper Shaders Mesh Gradient, Apache 2.0, accent colours.
   Paper Shaders = npm `@paper-design/shaders` 0.0.84 (GLSL ES 3.0 in `dist/shaders/*.js`, noise texture in
   `get-shader-noise-texture.js`); npm works from the AI workspace. godotshaders.com and shadertoy.com are
   blocked from the workspace: ask the owner to paste those sources (or allow the domains).
   Preview pages (owner's artifacts): Vaporwave, Frutiger Aero, Northern lights, Deep sea, Monsoon, Lava lamp,
   Tropical island, Deep space, Glow blobs ("… backdrop options").
2. **R1 Android: shaders + LUTs** — code. Media3 `effect` (`ExoPlayer.setVideoEffects`, `SingleColorLut`),
   Picture menu (presets + .cube import), per-show setting (P13). Android player: `app/…/PlayerController.kt`,
   `app/…/ui/PlayerControls.kt`; settings model `Settings.kt` (new fields need defaults).
3. **R3 Watch profiles** — code, per `tasks/storage-history.md` "Watch profiles". Watch state is on
   `VideoEntity` (`watched`, `positionMs`, `lastPlayedAt`; Room on Android → prefer a JSON store via
   `SafeFiles`, like `WatchHistory.kt`). Readers: show page, library rows, both players' resume, sync, backup.
   Bigger than it looks; split into its own chat if R1 runs long.

# Current task

Updated 2026-12-08. Branch `Riptide-Beta` = beta-73 (e8d681e) + docs commits. `main` = 1.7, build 128.
This file is the only handoff: what's in flight and where the next group's code is.

## State
- **Unbuilt code: `docs/ai/wip/groups-1-4.patch`.** First step: `git apply docs/ai/wip/groups-1-4.patch`,
  `git add -N` its new files (so `scripts/file-index.sh` and `git diff` see them), then work on top.
  Refresh it with `git diff -- shared app desktop > docs/ai/wip/groups-1-4.patch` (rename for the next group).
  At "build": one commit with all code, delete the patch in it, add `CHANGELOG_DEV.md` lines.
- In the patch (all "ready" in `TASKS.md`): group 1 Player (S1, P5–P7, P9–P12), group 2 Subtitles (S3–S7),
  group 3 Settings (U1–U5, U7–U9, P13, P14), group 4 Storage (T1–T5, H2), plus D6 splits:
  `ui/SettingsSections.kt` → `+ PlayerSettings.kt + NetworkSettings.kt`; `ui/DetailsScreen.kt` → `+ DetailsParts.kt`
  (`edge` is now `detailsEdge`); show/anime/Settings layering in `VideoChoices` (`ShowPrefs.kt`), used by both players.
- Group 4 owner decisions: Keep seeding finishes only the last episode watched per torrent; aggressive seeding =
  share all cached + no ratio/time stop + more upload slots (not on mobile data); source = tracker host + Private/Public;
  pure stream deletes on player close. "Seed private torrents forever" = private never stop (storage limit still applies).
- Not compiled (no local Gradle). Likeliest CI errors: libtorrent4j `settings_pack.proxy_type_t` / `proxy_*`
  names (`Settings.toSettingsPack`), vlcj `TrackDescription` (desktop `keepForShow`), moved code in the splits;
  group 4: `isPrivateHash` (return inside `getOrPut`), `StorageScreen` destructuring in `itemsIndexed`.
- Owner to test beta-73 on device (A1–A4, H1, U6, D7–D9).

## Next: group 5 — Windows (W1, W2), then B2 README, P15 animations
Map (checked 2026-12-08, not investigated):
- W1 "layout previews broken on Windows": previews are `HomeLookPreview` / `PlayerLookPreview` (`ui/Looks.kt` ~230, ~317),
  `SeekBarPreview` (`ui/SeekBars.kt` ~167), `SubtitlePreview` (`ui/SettingsPickers.kt` ~85), shown in `ui/LookSettings.kt`.
  Ask the owner which preview / a screenshot first.
- W2 Cloudflare: `desktop/search/WebRenderer.kt` (hidden Edge/Chrome), passes kept in `shared/search/WebAccess.kt`;
  callers `search/SiteSearch.kt` ~250, ~278 (`runBlocking`). Needs a visible in-app window for the check.
- B2: `README.md` (docs-only). P15: backdrops in `ui/Backdrops.kt` (`Aurora`).

## Waiting on the owner
Crash bundle (P4), frame-rate log (P3), logo direction (B1). Stutter (P1) needs its own log.

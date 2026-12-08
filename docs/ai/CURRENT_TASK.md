# Current task

Updated 2026-12-08. Branch `Riptide-Beta` = beta-73 (e8d681e) + docs commits. `main` = 1.7, build 128.
This file is the only handoff: what's in flight and where the next group's code is.

## State
- **Unbuilt code: `docs/ai/wip/groups-1-3.patch`.** First step: `git apply docs/ai/wip/groups-1-3.patch`,
  `git add -N` its new files (so `scripts/file-index.sh` and `git diff` see them), then work on top.
  At "build": one commit with all code, delete the patch in it, add `CHANGELOG_DEV.md` lines.
- In the patch (all "ready" in `TASKS.md`): group 1 Player (S1, P5–P7, P9–P12), group 2 Subtitles (S3–S7),
  group 3 Settings (U1–U5, U7–U9, P13, P14), plus D6 splits: `ui/SettingsSections.kt` →
  `+ PlayerSettings.kt + NetworkSettings.kt`; `ui/DetailsScreen.kt` → `+ DetailsParts.kt`
  (`edge` is now `detailsEdge`); show/anime/Settings layering in `VideoChoices` (`ShowPrefs.kt`), used by both players.
- Not compiled (no local Gradle). Likeliest CI errors: libtorrent4j `settings_pack.proxy_type_t` / `proxy_*`
  names (`Settings.toSettingsPack`), vlcj `TrackDescription` (desktop `keepForShow`), moved code in the splits.
- Owner to test beta-73 on device (A1–A4, H1, U6, D7–D9).

## Next: group 4 — Storage/torrents (T1–T5, H2)
Map (checked 2026-12-08):
- Storage limit: `TorrentEngine.enforceStorageLimit` (~line 1451) and the check near line 570; `Settings.storageLimitBytes`.
- Explicit downloads: `DownloadPins.kt` (`isPinned`, `pin`, `download`, `cancel`); Storage screen `ui/StorageScreen.kt` (`StorageScreen`, limit at ~line 70).
- Seeding: `SeedService.kt` (app and desktop), `keepSeeding` / `passiveSeeding` used in `TorrentEngine`, `Library`.
- Transfers list: `ui/TransfersPage.kt` (`TransferCard`), data in `Transfers.kt`.
- Watch history (H2): `WatchHistory.kt` keeps only the last state; a play log needs a new JSON store (`SafeFiles`).
- Settings rows: add inside a `Sub(d, …)` in `SettingsSections.kt` (Storage/Library) or `NetworkSettings.kt` (Seeding).
  Settings save by themselves; new fields need defaults in `AppSettings` + `toJson`/`fromJson`.

## Waiting on the owner
Crash bundle (P4), frame-rate log (P3), logo direction (B1). Stutter (P1) needs its own log.

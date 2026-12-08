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
- W1 player preview: later (owner). Then review research R1–R5 with the owner.

## Waiting on the owner
Crash bundle (P4), frame-rate log (P3). Stutter (P1) needs its own log.

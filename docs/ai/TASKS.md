# Tasks

The full list from the owner, with status. Pick work from here; copy the active item into
`CURRENT_TASK.md`. Update the status in the same change that does the work.

Status: **done** (in a beta build) · **built, test** (in beta, owner to check on device) ·
**ready** (committed, waiting for a build) · **cause found** · **partly** (some of it exists) ·
**todo** · **research** (write-up only, no code until approved) · **owner** (waiting on the owner) ·
**waiting for build** (in the working tree / wip patch, not committed).

Last reviewed: 2026-12-09, Riptide-Beta at d4516ed. Older finished items: `TASKS_ARCHIVE.md`.

## Waiting for "build" (2026-12-09)
| # | Item | Status | Notes |
|---|---|---|---|
| L1 | Out of memory resuming with a size-65 LUT | waiting for build | `CubeLut.parse(Reader)` into a `FloatArray`; `LutStore.import(name, bytes)`, `load` streams (`PictureLooks.kt`, `PlayerController.importLut`). Test: resume with a 65 LUT. |
| A6 | One Piece 451–500 card stretched tall | waiting for build | The "Up next" badge beside a long title was squeezed to one letter per line. Owner: remove the badge (the show page's top button covers it). `SeasonCard` (DetailsParts.kt) lost `isUpNext`. |
| A7 | "[SubsPlease] One Piece - 1117" added as the 1999 film "One Piece!" | waiting for build | A lone file counted as a show only with a season number. `NameParser.Parsed.marked` (S01E02, Ep 5, " - 1117", 第5話; not a bare trailing number) → `Library.add` `isShow`. Test `NameParserTest.episodeMarks`. Already-added one: remove and add again (or re-match). |
| C1 | Cast fails "TV didn't respond" / needs a restart (self-test Charade, 02:49:54) | waiting for build | The previous cast's 60 s connect timer was never cancelled once the TV played; a new cast within the minute was failed by it (fired exactly 60 s after the earlier cast began). `CastManager` (Android): `attempt` token, `newAttempt()` on each cast, timer cancelled when state leaves Connecting. Windows has no such timer. |
| B3 | Wordmark: letters as tall as the logo; fold out on app open; shine | waiting for build | `Wordmark` (Components.kt): cap height = logo height (Syncopate cap 1374/2048), both shrink together to fit; dp not sp. Letters unfold from their left edge one by one after `LaunchIntro` (`LaunchIntroState.running`), then a shine sweep; once per run, off with Reduce motion. Also used by first-run setup and the Windows sidebar (bigger there now). |
| U12 | Sleeker motion: fold-outs, no card flips | waiting for build | `Modifier.entrance` (all list cards, settings groups): unfold down from the top edge, 320 ms ease, no tilt/bounce. Page opens: scale-in from the top instead of a sideways slide (MainActivity, desktop Main). |
| P15 | Faster startup: spread the first 1 MB over peers by speed | waiting for build | Fork `requestSpan` (riptide.5): next 64 blocks across pieces, each to the peer with the soonest finish (queued blocks ÷ speed), first 4 to two peers; skips blocks already on order. `TorrentEngine.requestBlocks` uses it (falls back to `requestBlocks`). Log 2026-12-09: 1–2.5 s waits per early piece. |
| P16 | Faster startup: stop waiting 3 s on peers that don't answer uTP | waiting for build | libtorrent tries uTP first and only tries TCP after a 3 s uTP timeout. Fork `raceTcp(afterMs)`: ends unanswered uTP attempts after 0.7 s through libtorrent's own `connect_failed` (peer marked TCP-only, reconnected at once). Called every 300 ms while waiting for metadata or a piece. Log: ~4 s to first peers, 130 connects → 2 peers. |
| R6 | Aero bubbles: cleaner, white outlines, straight up | waiting for build | `AeroBubblesShader` rewritten: each column rises at its own steady speed (no wobble), ~1.5 px anti-aliased white rim, faint tinted body, sharp highlight; `uSpeed` 1. Canvas fallback (Android 12-) same idea. Rendered here (numpy port), not on a phone. |

## Anime and metadata
| # | Item | Status | Notes |
|---|---|---|---|
| A5 | Long anime: crossover specials (One Piece 492, 542, 590) shown as gaps; packs numbered without them | built, test | Anime only. Skipped: an aired episode inside a pack's range (pack ≥10 eps) that the pack lacks shows "Special · not in your pack" and leaves the missing count/find-all (`skipped`/`gaps` in `DetailsScreen`, `MissingEpisodeRow(skipped)`). Shifted packs: `AnimeOrder.kt` compares file names with listing titles (offset 0–5, two files in a row must agree); `Library.fillEpisodes` maps by the shifted number. Packs without titles in file names can't be detected. Test `AnimeOrderTest`. |

## Windows
| # | Item | Status | Notes |
|---|---|---|---|
| W1 | Layout previews broken on Windows | built, test (home) / later (player) | Home: wide (16:10) preview was sized for a phone, so its parts overflowed and pushed the posters out; now 4:3 with heights scaled (`HomeLookPreview`, `k`). Player: cause not found from code; need a screenshot. |

## Player and playback
| # | Item | Status | Notes |
|---|---|---|---|
| P1 | Stutter here and there, even fully downloaded | todo | PR #3 confirmed working: log 2026-12-06 (beta 5-12-06) shows the policy pausing when the owner left Wi-Fi on purpose (18:08:54) and resuming on return (18:09:14), with no stream read undoing it. The stutter cause is still unknown; needs a log of a stutter with Verbose on. Minor: `Platform.onUnmeteredNetwork` treats "no network" as metered. |
| P2 | 4K stutter | todo | Needs a log with Verbose on (decoder, dropped frames). |
| P3 | Frame-rate issues (log promised) | owner | Waiting on the log. |
| P4 | Crash log (SIGABRT returning to app while playing) | owner | Waiting on the crash text shown at next start, or Diagnostics → Upload log. |
| P8 | Private trackers: stalls with 0 peers on well-seeded torrents | todo | Re-announce on zero peers exists. New risk from PR #3: `resumeStreamIfAllowed` only resumes when the handle is the current stream's managed handle. |

## Subtitles
| # | Item | Status | Notes |
|---|---|---|---|
| S2 | Auto-find subtitles | partly | Android: torrent files, then online. Windows: now attaches the torrent's subtitle files (S3); no online search yet. |
| S8 | Subtitle settings moved into player settings | todo | Part of the settings reorganisation. |

## Watch history and profiles
| # | Item | Status | Notes |
|---|---|---|---|
| H3 | Watch profiles (my watch-through vs. a shared one) | research | Write-up only. |

## Settings and UI
| # | Item | Status | Notes |
|---|---|---|---|
| U9 | Submenu buttons in Settings didn't match the other buttons | built, test | `NavRow` (`SettingsControls.kt`) now uses the Settings home card (Night, `aeroGloss(0.4f)`, border, r20), without the coloured icon. |
| U10 | Fewer Settings pages: new "Torrent options" (`TORRENT`, `TorrentSettings` in NetworkSettings.kt) holds Streaming & downloads, Seeding and Torrent search (Network & privacy stays a main page); Library & artwork is a submenu of Appearance; Watch history is its own main button | built, test | `SettingsSection.parent`/`asSub`/`home` (SettingsScreen.kt): old links (`settings:streaming`, `seeding`, `search`, `library`, desktop's Library/Search links) open the submenu on its parent page; the home list highlights the parent. `Sub` nests (open submenu is a path joined by `SUB_SEP`; Back goes up one level), used by Torrent search's submenus. Transfers and Storage stay on the main list. |
| U11 | Search bar in Settings | built, test (2026-12-09) | `SettingsResults` in SettingsScreen.kt over generated `SettingsIndex.kt` (`scripts/settings-index.py`); opens the submenu via `SettingsJump`. |

## Workflow and token use
| # | Item | Status | Notes |
|---|---|---|---|
| D6 | Fewer files and lines overall | partly | Done (in the patch): `SettingsSections.kt` split into 3, `DetailsScreen.kt` into 2, show/anime rules shared (`VideoChoices`). Left: `TorrentEngine.kt` (1475), both `PlayerController.kt`s; merge duplicated app/desktop player code into `shared/` (ExoPlayer vs VLC: only the logic around the player can be shared). One area at a time. |

## Search
| # | Item | Status | Notes |
|---|---|---|---|
| F1 | Better torrent search: filter by year, grab more results, all One Piece episodes in one go | research | Write-up in `tasks/search-network.md` "F1 Search upgrade". Jackett/Prowlarr is already supported (`TorrentSearch.kt`); the gaps are query building and result caps. |

## Research only (write-up, no code)
- R1 Full shader + LUT support — Android **built, test** (2026-12-08). Shader effects (CRT ×2, VHS, film grain, CAS sharpen ×2, Anime4K) **built, test** (2026-12-09). Rebuilt on shader files + import, NTSC effect, 480-line CRTs **built, test** (`app/VideoFx.kt`, More → Picture → Effect). colour presets (one RgbMatrix pass) + .cube LUT import, More → Picture panel, per show + Settings default. See `CURRENT_TASK.md`. Not yet: custom GLSL shaders (sharpen, Anime4K). Windows stays research.
- R2 Frame generation to a preferred frame rate (60 fps) — what it would take.
- R3 Watch profiles (H3) — **approved** (2026-12-08): build per `tasks/storage-history.md` "Watch profiles".
- R4 Suggested free proxies sorted by ping (U2).
- R5 Better background animations (was P15; `ui/Backdrops.kt`) — owner wants **replacements made by real artists, free to use (credits OK)**, with options shown **per background**. Must work exactly like the current ones. Ported 2026-12-08 (built, test): shaders in `shared/ui/shaders/`, wired in `ui/ShaderBackdrops.kt` (Android 13+ AGSL, PC SkSL; older Androids keep the Canvas ones). CI test `BackdropShaderTest` compiles every shader.

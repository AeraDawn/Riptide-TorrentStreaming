# Tasks

The full list from the owner, with status. Pick work from here; copy the active item into
`CURRENT_TASK.md`. Update the status in the same change that does the work.

Status: **done** (in a beta build) · **built, test** (in beta, owner to check on device) ·
**ready** (committed, waiting for a build) · **cause found** · **partly** (some of it exists) ·
**todo** · **research** (write-up only, no code until approved) · **owner** (waiting on the owner).

Last reviewed: 2026-12-09, Riptide-Beta at d4516ed. Older finished items: `TASKS_ARCHIVE.md`.

## Built 2026-12-09 (owner to test)
| # | Item | Status | Notes |
|---|---|---|---|
| L1 | Out of memory resuming with a size-65 LUT | built, test | `CubeLut.parse(Reader)` into a `FloatArray`; `LutStore.import(name, bytes)`, `load` streams (`PictureLooks.kt`, `PlayerController.importLut`). Test: resume with a 65 LUT. |
| A6 | One Piece 451–500 card stretched tall | built, test | The "Up next" badge beside a long title was squeezed to one letter per line. Owner: remove the badge (the show page's top button covers it). `SeasonCard` (DetailsParts.kt) lost `isUpNext`. |
| A7 | "[SubsPlease] One Piece - 1117" added as the 1999 film "One Piece!" | built, test | A lone file counted as a show only with a season number. `NameParser.Parsed.marked` (S01E02, Ep 5, " - 1117", 第5話; not a bare trailing number) → `Library.add` `isShow`. Test `NameParserTest.episodeMarks`. Already-added one: remove and add again (or re-match). |
| C1 | Cast fails "TV didn't respond" / needs a restart (self-test Charade, 02:49:54) | built, test | The previous cast's 60 s connect timer was never cancelled once the TV played; a new cast within the minute was failed by it (fired exactly 60 s after the earlier cast began). `CastManager` (Android): `attempt` token, `newAttempt()` on each cast, timer cancelled when state leaves Connecting. Windows has no such timer. |
| B3 | Wordmark: letters as tall as the logo; fold out on app open; shine | built, test | `Wordmark` (Components.kt): cap height = logo height (Syncopate cap 1374/2048), both shrink together to fit; dp not sp. Letters unfold from their left edge one by one after `LaunchIntro` (`LaunchIntroState.running`), then a shine sweep; once per run, off with Reduce motion. Also used by first-run setup and the Windows sidebar (bigger there now). |
| U12 | Sleeker motion: fold-outs, no card flips | built, test | `Modifier.entrance` (all list cards, settings groups): unfold down from the top edge, 320 ms ease, no tilt/bounce. Page opens: scale-in from the top instead of a sideways slide (MainActivity, desktop Main). |
| P15 | Faster startup: spread the first 1 MB over peers by speed | built, test | Fork `requestSpan` (riptide.5): next 64 blocks across pieces, each to the peer with the soonest finish (queued blocks ÷ speed), first 4 to two peers; skips blocks already on order. `TorrentEngine.requestBlocks` uses it (falls back to `requestBlocks`). Log 2026-12-09: 1–2.5 s waits per early piece. |
| P16 | Faster startup: stop waiting 3 s on peers that don't answer uTP | built, test | libtorrent tries uTP first and only tries TCP after a 3 s uTP timeout. Fork `raceTcp(afterMs)`: ends unanswered uTP attempts after 0.7 s through libtorrent's own `connect_failed` (peer marked TCP-only, reconnected at once). Called every 300 ms while waiting for metadata or a piece. Log: ~4 s to first peers, 130 connects → 2 peers. |
| P17 | Faster startup: MKV index found from the first 16 KB, fetched whole | built, test | Owner log 12-09 08:14 (Breaking Bad): opening took 7 s, index fetch only started 5 s in and missed the 3 s wait. Cause: `hiddenIndexPatch` waited for 256 KB of header (~4 s) and `fetchMkvIndexExactly` then waited ~1.3 s for the Cues 12-byte header. Fix: `MkvCues.hideIndex(file, readable)` (returns `Hidden`, `needMore`), tried at 16/64/256 KB; index in the last 2 MB asked for whole at once. Test `MkvCuesTest`. |
| P18 | Startup freeze: spare pieces took the speed during focus | replaced by P19 | Owner log 12-09 08:14: 3 of 4 LOW "spare" pieces finished while the player sat 10 s on piece 46. Spares removed in P19. |
| P19 | Kick-start (owner design 12-09) | built, test | Header bytes that point to the index → the index's exact bytes (everything else asleep) → play; then only the next 16 MB from the read position wanted (TOP + deadlines), the rest of the file asleep until it's in; again whenever read-ahead < 16 MB (seeks too). `TorrentStream`: `kickIndex`, `hiddenIndexPatch`/`endKickIndex`, `setFocus` (no spares, no whole head/tail when blocks readable, first/last piece included), `kickEnd`/`kickLast`, `readyAhead`, `kickCovered`, `kickIfShort` (awaitData, 1/s), `watchFocus` lifts at 16 MB + asks for the first missing block each second (`TorrentEngine.requestBlocks` now internal), `sleepPieces` (index piece after it arrives), `KICK_AHEAD`, `INDEX_FIRST_WAIT_MS` 10 s. Owner log 08:20 (GoT): 103 KB index took 6.5 s, reload froze 8.6 s, 234 MB wanted. Read-ahead is measured from the player's loader (it reads ahead of playback), so focus stays on while the player's buffer fills. Watch for: focus flapping, seeds dropping (torrent briefly "finished"), first/last piece shared with another wanted file. |
| P20 | Kick-start index step: exact bytes only | built, test | Owner: during the index fetch only the pointer bytes and the index, all else force-slept. All pieces asleep → libtorrent not interested → seeds choke/drop, so the header/index pieces stay wanted (LOW) but fork riptide.6 `setExactOnly` makes libtorrent's picker skip them (`patch/libtorrent-exact-only.patch`, request_blocks.cpp, keyed by info hash); only Riptide's block requests fill them. Riptide: `TorrentStream.markExactOnly` (hiddenIndexPatch start, once indexAt is known), cleared in `endKickIndex`/`release`; `TorrentEngine.setExactOnly`. Header reads still ask 64 blocks (1 MB) ahead per wait. |
| P21 | Kick-start fixes after first test | built, test | Also: CI of 77d8067 failed on `MkvCuesTest` (test wrote an 8-byte EBML size with marker 0x08 instead of 0x01; the app code was fine). Owner log 12-09 09:02 (Breaking Bad S01E06): index here 3 s after opening, but (1) the player then read the 505 KB index for 22.7 s (each tiny read called libtorrent: havePiece, block requests) and (2) focus lifted because "16 MB ahead" was measured from the index read near EOF, so the whole file downloaded; playing at 26 s. Fix: `TorrentStream.awaitData` reads straight from disk inside the index once it's all here (`indexHere`); kick-start measures from `playPosition` (last read outside the index), not `readPosition`; index range = index start to EOF when ≤ 2 MB (player reads tags after Cues). |
| P22 | Kick-start with two readers | built, test | Owner self-test 12-09 09:20 (BB S05E04): open → playing 6.8 s (index 3.9 s), all PASS. But the TV converter reads two spots at once (pieces 143 and 152): each read outside the focus lifted it and set it around the other spot, hundreds of times a second (`awaitData`). Fix: if the focus range was read in the last 1.5 s (`focusReadAt`), `addToFocus` the new spot (TOP + deadlines, focus stays); else move as before. "waiting for piece" / "reading piece … before it's complete" now dedupe over the last two pieces. Left: `watchFocus` lifts when `playPosition`'s 16 MB is in, even if the other reader's isn't (re-focus at most once a second). |
| P23 | Kick-start: whole MKV header with the index | built, test | Owner self-test 12-09 09:21 (One Piece 0051 [Lia], 16 MB pieces): index here 2.5 s after opening, but playing only at 6.3 s: the header is 3.7 MB (subtitle fonts in Attachments) and the kick-start fetched only 256 KB of it, so the player then pulled 3.7 MB from peers (2.7 s). Fix: `MkvCues.hideIndex` now returns `parts` (SeekHead positions before the Cues, Clusters skipped); `MkvCues.elementEnd`; `TorrentStream.HeaderFetch` asks for 12 bytes at each part, then exact bytes up to the last part's end (cap `HEADER_MAX` 32 MB), alongside the index; `headerBytes` widens `markExactOnly`/focus header pieces. Wait loop waits for both (same 10 s cap). Test `MkvCuesTest.headerPartsAndTheirEnd`. Not explained yet: 25 KB index read took 958 ms after it was on disk (0.7 s in Breaking Bad too). |
| P24 | Block requests with two readers | built, test | Owner self-test 12-09 09:46 (GoT S01E04, 32 MB pieces): open → index 2.2 s → playing 5 s, all PASS; "second reader" works. But during the TV conversion `TorrentEngine.requestBlocks` re-asked peers on every read (its once-a-second limit remembered only the last piece+block, two readers alternate): hundreds of "asking peers for the next 64 blocks" lines for pieces 976/1021. Fix: `recentBlockAsks` map (piece+block → time, pruned past 32); log dedupe over the last two pieces. Seen too: seeks to 50%/14% took 7.4 s/8.5 s (32 MB pieces), not looked at; run 1 (S01E03) FAIL "the player was closed" (owner closed it?). |
| P25 | P23 made One Piece slower | built, test | Owner self-test 12-09 09:52 (One Piece 0212): index here 2.9 s after opening, but the wait loop also waited for the 3.6 MB header, which by exact bytes alone took 10 s → 11 s to open (6.3 s before P23). Fix: the loop waits for the index only; `HeaderFetch.ready()` still runs each pass so the header is asked for meanwhile. Idea for later: exact-bytes requests are slow for MBs (no end-game, slow peers hold blocks). |
| P26 | Faster seeks with big pieces | (a), (c) built, test | GoT (32 MB pieces) seeks 7.4/8.5 s vs 2.3-3 s on 16 MB files. Owner chose (a): `PlayerActivity` bufferForPlayback 2.5 s → 1 s (start and after a seek; after a stall still 5 s). Not (b) keyframe seek. (c) block-level kick-start for big pieces: write-up in `tasks/torrent-streaming.md` "P26c"; built 12-09 10:2x: `seekExactPiece`, `seekExactFrom`/`startSeekExact` (from `setFocus` and the read path), `askSeekExact` (also each second in `watchFocus`), cleared on focus lift and `release`; no deadline on that piece (`moveWindow`, read path). Pieces ≥ 8 MB, play position ≥ 1 MB into the piece. Not for second-reader spots. Log line "piece N only from X MB into the file (exact bytes ahead, P26c)". |
| P27 | MP4 index at the end: ask for it with its header | built, test | Owner log 12-09 10:08 (Breaking Bad S03E02): moov header 2.4 s, then 2.3 MB moov 2.7 s, serial. `findMoov`: once past mdat and within `MP4_TAIL_GUESS` (8 MB) of the end, `askFor(at, length)` before waiting for the box header. |
| P28 | Focus moved by the wrong reader | built, test | Owner logs 12-09 10:08/10:12. (a) a read inside a second-reader spot no longer moves the focus (`focusSpots` piece ranges, `inFocusSpot`; was: player waited 2.4 s at the MP4 index, focus moved off the start); waiting on the focus counts as reading it (`focusReadAt` after `awaitPiece`). (b) jumps: `expectSoon` clears `focusReadAt`; `expect` focuses on the player if it already read within 32 MB of the estimate after the jump (`jumpAskedAt`/`lastSeekAt`; was: focus on estimate piece 1540, player at 1520 a "second reader"). (c) a second reader moving on inside its spot isn't re-added (0.5 MB pieces logged it every piece). |
| P29 | Seek focus on the estimate; focus flips with two readers | built, test | Owner GoT log 12-09 12:12 (32 MB pieces). (a) 49% seek: estimate 160 MB off, player's piece 3279 became a "second reader", focus stayed at 3274, no P26c, 6.1 s. Fix: `jumpReadPending` (set in `expectSoon`): the first missing-piece read in `awaitData` within 5 s of a jump moves the focus; `expect` focuses on the player whenever it read after the jump (no 32 MB limit). (b) Cast + converter: "focus lifted" every 0.2 s (pieces 3205/3338), slow reads. `watchFocus` checked `playPosition` (last reader's), so the other spot looked covered. Fix: `focusPos` (set in `setFocus`, moved by reads in the focus range) used for the lift check and the block pump. Still open: 5.2 s stall at 2.3 s on GoT start (0 KB/s, 18 peers). |
| R6 | Aero bubbles: cleaner, white outlines, straight up | built, test | `AeroBubblesShader` rewritten: each column rises at its own steady speed (no wobble), ~1.5 px anti-aliased white rim, faint tinted body, sharp highlight; `uSpeed` 1. Canvas fallback (Android 12-) same idea. Rendered here (numpy port), not on a phone. |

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

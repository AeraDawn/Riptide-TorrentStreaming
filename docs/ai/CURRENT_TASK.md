# Current task

Updated 2026-12-17 10:0x. Branch `Riptide-Beta` = the 2026-12-09 kick-start build (see below). `main` = 1.7, build 128.
Built 12-17 23:4x (fork riptide.10 b4b2a15, maven cac509c pinned): search reason line (few seeders + needs/gives numbers, "too slow to play" red),
A+/A/B blue and C amber, "?" health legend; P56 credits chain (owner 12-17): TheIntroDB's version closest in length -> its other version (asked without
duration_ms, cache key +"|any", also for a missing intro) if it fits -> the show's learned credits length before the end
(credits-tails.json) -> none: "Couldn't find where the credits start" card 50 s before the end in Up Next's place; tap
explains and links to theintrodb.org/tv/<tvdb_id> (TVDB id saved from TheIntroDB's answers; old saved answers fetched once
more for it). No 2-minute guess. Length re-check on >1 s change (was 2 %);
P57 fork riptide.10 (patch/libtorrent-try-again.patch: part file "Try again" no longer stops the torrent; Arcane S01E03 4K
lost all peers for ~60 s, 49.6 s start).
Owner 12-17 23:22: E05 has the same TheIntroDB problem as E04 (check the P56 chain handles it).
Beta CI: Windows no longer builds on push (owner 12-17); run "Build beta" by hand with "Also build Windows" ticked to get it.
Built 12-17 16:4x: P55 next-episode prompt on resume inside credits (phone), search grade above the add button (letters only, shine on SS/S), publish date from Unix seconds.
This file is the only handoff: what's in flight and where the next group's code is.

## Built 2026-12-17 10:0x: P50, P51, P52, P53, P54, P54b, F3 (+ public-only checks, DHT, history)
Fork AeraDawn/Libtorrent4j-block-request 842f818 (riptide.9), maven 200279e pinned in both settings.gradle.kts. Fork riptide.9: requestSpanFast silent-peer
re-ask (~0.6 s) + 32 early blocks per peer cap, `forgetPieces`, `punchHole`, `raceTcp(-1)` = racing over, raced peers back on uTP.
Fork CI passed. Riptide never compiled before CI.
Code map: TorrentStream (pump/crossIntoHeld P50, windowInfo P52, stickyFocus P54, bufferedAheadBytes 2048), TorrentEngine (warmUp P51,
trimForStorage P52, raceTcp end P54, dhtPeerCounts/knownPrivate F3, StreamHistory sampling), Settings (max_failcount 5),
SlowSwarm.kt + PlayerController.checkSlowSwarm + PlayerUi card (P53), SubtitlePicks.match (P54b), search/TorrentHealth.kt,
StreamHistory.kt, EpisodeFinder, TorrentSearchScreen (F3), LibraryScreen/DetailsScreen/NetworkSettings (P51). Never compiled before CI.
Owner to test: Home warm-up then resume GoT (fast, no stall at first piece end); search: grades, dot = checked live, private results
never checked; Arcane remux: slow-swarm card, Buffer first; a file bigger than the storage limit plays ("rolling window", STORAGE lines);
Arcane t3nzin cold start (log "raced peers back on uTP", "kept until it's in (P54)"); pick the second English subtitle: it stays.

Notes from the 12-17 chat:
- P54 index thrash: why focus lifted after ~1 s each time isn't fully pinned (likely `kickCovered`/`readyAhead` at the file's last
  piece, or the run of blocks to the file end counting as covered). `stickyFocus` stops the thrash either way; check the next log.
- F3: `TorrentEngine.dhtPeerCounts` uses libtorrent4j `dhtGetPeers` (blocking, one per hash, run side by side on IO). If it's slow
  or missing, the grades just fall back to scrape/site counts. Results whose source isn't a known public site/indexer (e.g. Internet
  Archive) are never checked live, on purpose.
- P53 buffers on disk; ExoPlayer's LoadControl is unchanged (an "AdaptiveLoadControl" was dropped: RAM can't hold minutes of a remux).
- Owner rule: never DHT or scrape anything private; a private torrent's grade uses only its own site's count + local history.

## Built 2026-12-17 06:5x: P48 fast start (fork riptide.8), P49 stutter log, torrent names in Upload log
Fork AeraDawn/Libtorrent4j-block-request 8c183b5 (riptide.8: `requestSpanFast`, see TASKS P48); Riptide pins its maven 25ab05f in both settings.gradle.kts.
Riptide: `TorrentEngine.requestBlocks` → requestSpanFast (`FAST_SPAN_*`), `VerboseLog.knowTorrent` keeps real names, P49
`PlayerController.logSmoothness` + summary "frames: …". Fork code syntax-checked against libtorrent 24a3adf; Riptide never compiled before CI.
Likely CI errors: `player.videoDecoderCounters`/`ensureUpdated` (UnstableApi), `RiptideExtra.requestSpanFast` if the fork's maven isn't the pinned one.
Owner to test (verbose on): resume a 4K GoT episode: playing well under 8.7 s, log "stuck ones re-asked"; Upload log lists torrent names;
play 4K a few minutes: "PLAYER: smoothness" lines every 10 s and the summary's "frames: … heat up to …"; try the AC-3 track vs TrueHD.
F3 torrent health in search: research, write-up in chat 12-17 (tracker scrape + DHT live counts first), waiting on owner.

## Built 2026-12-17 06:0x: D7 (log split by playback/torrent) and P47 fix 1 (finished by files)
Never compiled before CI. D7: `VerboseLog` `playbackStart`/`playbackEnd` (TorrentStream init/`release`), `play-N.log` +
`torrent-<hash8>.log`, `Playback.summary()`, `sections()` in DiagnosticsScreen upload; test `PlaybackSummaryTest`.
P47: `Transfers.isFinished`/`completion` in both SeedServices; HEARTBEAT `progress=` by files + `kick=`.
Likely CI errors: `writer.submit(Callable…)` generic, internal `Playback` nested in `VerboseLog`, `"%.1f".format(Locale, …)`.
Owner to test: verbose on, play/resume/seek, Upload log: report lists "Playback N" + "Torrent:" pastes with a summary line
("opened → playing … · no stalls"); heartbeat progress steady (not 95% → 10%); Transfers/seeding notification not "seeding" while watching.
Also open: W2 Windows parity fixes (todo), W3/R7 Linux + mpv (research, `tasks/desktop-mpv.md`, waiting on OK); P47 fix 2 if the flips still matter.
Owner log 12-17 05:14 (QDSiriOlsz, P46 build): GoT S03E09 resume, playing 9.9 s after open (header 2.2 s with 0 peers at first), no stall in 2.5 min.

## Built 2026-12-17 04:2x: P46 (owner's kick-start design for every resume/seek) and U12
Owner log 12-15 19:56 (pastes 2J2LUI7Jol, build e73469f, CI passed): resume steps fine (header 1.3 s, index 0.45 s); seek piece
7962 rest (~11 MB) in 6.2 s at ~1.8 MB/s (swarm 3-5 MB/s, warming up), then "wanted again"; owner jumped back 10 s before
playing → 7961 tail, 7962/7963 woke together; ready 4.1 s after the jump, played 1 s, then 8.4 s waiting for 7962's first
21 MB while 7963 filled in parallel (21.9 MB ready when reached). Owner's design (12-15): every resume/seek to a spot not
here: all else asleep; seek piece from the spot to its end at top priority; then pieces to the run-ahead; then normal.
`TorrentStream`: `seekExactFrom` no piece-size (`SEEK_EXACT_MIN_PIECE` gone) or head limit; P42 `recentKicks`/`keepRecent`
removed (`RECENT_KICK_*` gone); `watchFocus` pump every 0.25 s for the whole kick-start, `requestBlocks(…, count)` up to
8 MB (`KICK_ASK`) from the first missing byte (to the seek piece's end while the rest sleeps) so the run-ahead fills in order.
Owner log 12-15 20:47 (pastes 2bmX7M5Rlt, build e73469f, GoT S03E07 resume after delete): during the P45 hold 3 pieces were
wanted, not 1: `keepTail` (last 2 pieces, 8209..8210) stayed TOP in `setFocus` though the MKV index was already here; they
came whole (tail=true 20:47:52) while the seek piece's 13.8 MB took 9.4 s at 6-8 MB/s; stall 10.7 s after 1.8 s of play.
Fix: `keepTail` empty once `indexRange` is ready (`indexDone`).
Owner log 12-17 04:01 (pastes LFMIkxoRVV): fresh start, same `keepTail` cause (8792..8793 came first, 9.7 s stall at 3.3 s).
Owner log 12-17 04:01 (pastes aTWitshJ5S): skip intro → seek piece 8526 exact, 8527 held (P45); torrent fell 13 → 5.6 → 1.8 →
0.6 MB/s with only 8526 wanted; 10.2 s stall. The exact asks (`requestSpan`) went to the 8 fastest peers only (SPAN_PEERS) and
libtorrent's picker skips an exact-only piece, so 8 peers were all it got. Fix: pump passes `KICK_PEERS` = 64 (new `peers`
param of `TorrentEngine.requestBlocks`). If a hold still slows down, next idea: native `request_span` re-asking blocks stuck at
a slow peer (`is_requested` blocks are skipped now), or end the hold when the seek piece's rate falls.
Owner to test: resume and seeks (big and small pieces, start of file): no pause after playing starts.

## Built 2026-12-15 17:2x: P45 (stall 2 s after resume)
Owner log 12-15 15:31 (pastes wHGw2rzy3D, build 97c39a5, 4K GoT, 32 MB pieces): resume steps fine (header, index 301 ms),
playing 8.4 s after open, then stalls (2 s play, 8 s wait, 1.7 s play). Seek piece 7921 by exact bytes (P26c) came at ~1 MB/s
(11 MB in 11 s) while the torrent did 8 MB/s: 7922/7923 (TOP + deadlines) filled every peer's queue first (7922 had 18.8 MB
when reached). Fix in `TorrentStream`: `setFocus` keeps kick pieces after the exact seek piece IGNORE (`heldAfterSeek`);
`watchFocus` pumps every 0.25 s with `requestBlocks(…, count)` (up to 8 MB, `SEEK_HOLD_ASK`) and `wakeHeld(true)` once the seek piece is in from the
play position to its end (owner's design 12-15: resume piece's bytes ahead first, then next pieces TOP up to the run-ahead
point, then focus lifts = normal), or if it stopped growing for 4 s (`SEEK_HOLD_STUCK_MS`). `TorrentEngine.requestBlocks` takes `count`.
Logs: "piece N from the play position first, … asleep until it's in (P45)", "wanted again after N ms (P45)". Applies to every P26c seek, not only resume.
Never compiled before CI. Likely CI errors: `IntRange.EMPTY` in `@Volatile var`, `focusApplied?.let` array write.
Owner to test: resume a 4K GoT mid-episode, no stall after start; seeks still fast.

## Built 2026-12-15 13:2x: P41-P44 resume stalls (+ search hint)
P41 (owner log 12-12 05:29, pastes gQPyqsYjTl): streamed torrent's Transfers progress used wanted pieces; kick-start wants
~16 MB, lift wants the file → 83% → 45% → 3%, Streaming/Seeding flips. `Transfers.list` now uses `wantedFiles(th)` (file
priorities, untouched by focus) for the streamed torrent.
P42 (same log; owner was resuming, no jump): player read 6239 (kicked), then 6232 for a start frame → focus moved, 6239
ignored 13 s, playback stalled ~05:29:58-05:30:15. `TorrentStream.recentKicks`: spots kicked in the last 10 s
(`RECENT_KICK_MS`, max 3) keep their missing pieces TOP when focus moves (deadline 300 ms + 120/piece); log
"kick-start: still wanted from just before: a..b"; only spots starting 1..256 MB ahead of the new one (`RECENT_KICK_AHEAD`, P43).
P43 (owner log 12-15 04:13, pastes V5vsSz52eg, build 7706457): resume GoT S03E05 at 71%: reads header (7290, 2 KB) → index
(7604) → resume spot (7513); the last two were "second readers", focus stayed on 7290..7291, pieces 7290/7514/7604 all ~25 s,
playing at +16 s then stalled 12 s. `TorrentStream.seekTo(pos, reopen)`: Android `TorrentDataSource.open` passes reopen=true
→ first missing read after it moves the focus (jumpReadPending). Desktop/StreamServer unchanged (may have several readers).
P44 (same log; owner: resume must still get header + index, but by exact blocks, then only bytes from the resume spot, then
normal): `revealIndex` before the header/index step (resume, cast) ended kick mode with `prioritizeHead` (whole 50 MB head).
Now: `resumeStart` + `setExactOnly(header ∪ last 1-4 pieces)`; in `setFocus(true)` a spot in those (`resumeEnd(p)`) keeps only
that piece, exact bytes, no `startSeekExact`/recentKicks; first focus elsewhere = resume spot → exact set cleared, usual
kick-start (`startSeekExact` from the spot) → lift → normal. Lift/release while `resumeStart` also clears it. Log "resume: …".
Still open: first piece (6098) had no blocks requested for ~5 s after resume.
BCS held 30 s while GoT started (buffer never reached 16 MB ahead): by design.

## Search hint (same patch)
`LibraryScreen` search row passes `placeholder = "Search"`; `SearchField` hint is one line (ellipsis). Typed text already scrolls (singleLine).

## Built 2026-12-11 04:2x (7706457): F2b compact search page, A8b tab order, defaults (Galaxy, Showcase)
`LibraryScreen` search row = search bar + Filters (`Icons.Rounded.Tune`, `filtersOpen`, coral dot when a filter is set) + menu.
Filters hidden by default: library filters (kind/unwatched/sort/genres) and browse filters (`browseItems(showFilters=)`);
browse results get a caption ("Popular · Drama"); `BrowseState.changed`. Rating chips: "Star rating" (any) then 6+ / 7+ / 8+.
Search page remembers text, filters, browse results and scroll after opening a title: `SearchMemory` object (LibraryScreen.kt end),
used when `mode == SEARCH` (`remembered`); `rememberBrowseState(state, …)`; `SortBy` now internal.
Default theme: Galaxy, dark (`AppSettings.themeMode` "GALAXY", `ThemeState.mode`); only new installs / settings without a theme.
Default home look: Showcase, redefined to the owner's settings (grid, medium, normal, banner on, search/continue/filters/genres off,
recent first, 12 titles); `HomeLook.parse` blank → SHOWCASE (`ui/Looks.kt`).
A8b: show page tabs now "Content · Cast · Related" (`DetailsTab` order/label; films: Cast · Related).

## Built 2026-12-11 04:0x (b1cda0e, CI passed): F1, F2, A8 (+ R5 marked implemented by the owner) CI for 3051e8e passed.
IMDb, TVmaze, AniList and Cinemeta can't be reached from the AI workspace: all JSON shapes untested.
- **F2** `Metadata.suggest` (IMDb typeahead, cache, Cinemeta fallback), `search` both kinds at once (`searchKind`),
  `browse` (Cinemeta `top`/`imdbRating`/`year` catalogues, `BrowseCursor`); `SearchResult.rating/genres`.
  `LibraryScreen`: 150 ms wait, cached answers at once, "In your library" caption; empty box → `browseItems`
  (`ui/BrowseCatalogue.kt`: kind, Popular/Top rated/Newest, 7+/8+, decades, genres, "More").
- **F1** `EpisodeFinder.find`: rounds (`gapQueries`, `groups`, `altTitleQueries`, `idQueries` via `BY_ID`), max 30 searches,
  4 at a time; `Target.imdbId`. `TorrentSearch`: `pages` (Prowlarr offset), `searchById` (Prowlarr `{ImdbId:}` query,
  Jackett Torznab `imdbid` + `torznab()` XML), `prepareFilm`/`claimId`. `TorrentSearchScreen`: film id search, "Only YEAR" chip.
- **A8** `Related.kt` (cast: TVmaze, else Cinemeta `app_extras.cast`/`cast`; actor's shows: TVmaze castcredits; related:
  AniList recommendations → `suggest`, plus Cinemeta popular by shared genres). `ui/DetailsTabs.kt`; `DetailsScreen`
  `tab` + `onOpenTitle` (wired in MainActivity / desktop Main.kt). Films: Related + Cast tabs only.
Likely CI errors: local `suspend fun round` in `find`; `"{ImdbId:$imdbId}"` strings; smart casts on `r.year`/`m.year`;
`LazyGridScope.browseItems` item lambdas; `rememberSaveable` of `DetailsTab`.
Owner to test: Search tab: type "game of" (fast, posters); empty box: browse genres/sorts/decades, More.
Show page: tabs Episodes/Related/Cast; tap an actor → "Also with …"; tap a related title opens its page.
Find missing on One Piece: log "round 2:" lines, more covered; with Prowlarr/Jackett: id results. Film "Find torrents": "Only YEAR" chip.

## Built 2026-12-11 01:xx: P39 (0 peers on new torrents, fork riptide.7), P40 (part file "Try again")
Details/code map in `TASKS.md` P39/P40. Never compiled before CI. Fork commit f69f1b3 (`race_tcp` both ways); Riptide pins riptide.7.
Owner to test: One Piece [Lia] / Downton Abbey packs get peers; if not, look for "uTP left alone for this wait".
Part file: "busy (Try again): carrying on" then "Error of … cleared", peers come back.
Planned (not started): A8 related shows + cast, F2 fast IMDb search (plan in TASKS), H6 AniList sync.

## Built 2026-12-10 01:1x: P36 (reopen after re-add), P37 (keep resume data on part file recovery), P38 (resume: index by exact bytes)
Details/code map in `TASKS.md` P36-P38. Never compiled before CI. Likely CI errors: swig `bitfield`/`int_bitfield_map`/`byte_vector`
use in `TorrentEngine.dropPartFilePieces`. Owner to test: resume a GoT 4K episode: "seek index at byte … (from the header)" and
playing well under 13 s; on a part file failure: "N pieces of the deleted part file dropped", no long check, player reopens itself.
Still needed: a log covering the "Part file of … failed" line (root cause).

## Built 2026-12-10 00:4x: P34b (crash in `revealIndex` on a removed torrent)
`TorrentStream.revealIndex`, details in `TASKS.md` P34.

## Built 2026-12-09 23:4x: P35 (crash in part file recovery)
`TorrentEngine.recoverPartFile`, details in `TASKS.md` P35.

## Built 2026-12-09 22:1x: P34 (stalls after seeks in a resumed MKV)
`TorrentStream.revealIndex`, details in `TASKS.md` P34. Owner to test: resume a 4K MKV mid-file,
seek back 10 s a few times: "kick-start: pieces a..b" lines, no "only the header and index", no finished/downloading flips.
Main release (Riptide-Beta → main, 1.8 build 129) asked 21:43, on hold until P34 tested: no code changes needed (channel gates self-test/BETA).

## State
- CI for 0ef005b (P26c/P27/P28) passed. Owner self-tests 12:04-12:14: all PASS. BB S04E02 50% seek 2.4 s with P26c; GoT 14% seek 2.2 s.

## Built 2026-12-09 18:3x: S9 fonts, S10 full subtitles, P33 part file fix, H4 history removal, H5 no test sittings
Built 2026-12-09 18:3x (details/code map in `TASKS.md` S9/S10/P33/H4/H5). Never compiled before CI.
P33 owner test: GoT S02E05 resume (failed 17:52 with ENOENT): log "Part file of 5c2f80a9 failed: removing it…" once, then plays.
Likely CI errors: `androidx.compose.ui.text.font.Typeface(android Typeface)` / desktop `platform.Font(file)` in `fontFamilyOf`;
`return@vlc` in desktop `preferFullSubtitles`; destructuring `val (best, why) = ... ?: return`.
Owner to test: Settings → Subtitles "Subtitle font": import a .ttf, preview changes, plain subs use it (and bold); remove → phone's font.
A video with "Signs & Songs" + full English: log "Showing subtitles … instead of …: … signs/songs only"; turn "Prefer full subtitles" off → file default.
Still to review: owner's self-test of 4df7abc (P31/P32, below).

## Built 2026-12-09 16:2x: P31 fix (fonts starting in the bytes already read), P32 (kick-start window by file size)
1242b09 CI passed. Owner logs 15:46 (One Piece: font skip never on), 15:51 (GoT S01E04: 6.5 s stall at 3.2 s), 15:55 (Shōgun: clean).
Owner to test: One Piece self-test "fonts (… KB) skipped until playing", plays well under 21 s, "fonts here: N added";
GoT S01E04: no stall at ~3 s, "kick-start: pieces 973..974 (next 49 MB)", no "second reader" for 974.

## Built 2026-12-09 15:4x: P30 (seek focus follow-ups), P31 (MKV fonts skipped before playing), splash gradient
Details/code map in `TASKS.md` P30/P31. Never compiled before CI. Likely CI errors: `LongRange.EMPTY`/`skip.isEmpty()` in
`HeaderFetch`; `'\u0000'` in `MkvCues.readText`. Owner to test: One Piece self-test (verbose): "fonts (… KB) skipped until
playing", playing well under 17 s, later "fonts here: N added", styled subtitles right; GoT: 49% seek P26c at once, 14% seek no
"second reader", no 0.2 s "focus lifted" runs while casting; splash "RIPTIDE" one gradient.
P29 CI passed (de8fc0d); owner logs 15:16-15:21 reviewed (59% jump = self-test cast seek, `SelfTest.kt` 421, not a bug).

## Built 2026-12-09 14:0x: P29 (focus to the player's spot after a jump; no flip with two readers)
`TorrentStream.kt`: `jumpReadPending`, `focusPos`, `expect` readerHere. Details in `TASKS.md` P29. Owner to test: GoT self-test,
49% seek < 4 s with a P26c line, no "second reader" for the player's piece; during cast no "focus lifted" every 0.2 s.
Still open: GoT 5.2 s stall right after start (swarm or 16 MB window vs 32 MB pieces).

- CI: f271cbe (startup/cast/fold-out build) passed. d6dd726, 348b578, 5b74f4b all passed (both apps compile, R1 included).
- Owner testing those builds. W1 player preview: later (owner).

## Built 2026-12-09 10:2x: P26c (seek piece by exact bytes), P27 (MP4 index with its header), P28 (focus readers)
Details/code map in `TASKS.md` P26/P27/P28 (all `TorrentStream.kt`). Never compiled before CI. Likely CI errors: `return` inside
`synchronized` in `startSeekExact`, `return@runCatching` in `addToFocus`. Owner to test (self-test, verbose): Breaking Bad S03E02
opens faster ("MP4 index here" sooner after "found"), 50% seek < 4.7 s with a "P26c" line; GoT (32 MB pieces) seeks; NotLD 49% seek:
focus at the player's piece, not a "second reader" at it, and "second reader" lines once per 16 MB, not per piece.
CI for 10:0x (f2b5b89): passed. Owner logs 10:02/10:08/10:12: all PASS (BB 5.5/9.5 s to play, NotLD 5.0, Charade 7.5).

## Built 2026-12-09 10:0x (f2b5b89, CI passed): P24 (block requests with two readers), P25 (don't wait for the header), P26a (play after 1 s)
P25: `headerAndIndex` wait loop. P26a: `PlayerActivity` bufferForPlayback 1 s. Owner to test: One Piece opens ≤ ~6 s, GoT seeks faster,
no "asking peers" flood during the TV conversion, no stall right after a seek. Seek ideas (P26): (a) player starts after 1 s of video instead of 2.5 s
(`PlayerActivity` `setBufferDurationsMs` 3rd arg), (b) seek to the keyframe before the target (`SeekParameters.PREVIOUS_SYNC`),
(c) block-level kick-start for big pieces (only the bytes ahead, not whole 32 MB pieces).
`TorrentEngine.requestBlocks`: `recentBlockAsks` replaces `lastBlockAsk`/`lastBlockAskAt`. Owner self-test 09:46 of ab5ba45 (GoT S01E04): playing 5 s, all PASS.

## Built 2026-12-09 09:3x (ab5ba45, CI passed?): P22 (two readers thrash the kick-start focus) + P23 (whole MKV header with the index)
P22: TorrentStream `addToFocus`/`focusReadAt`, log dedupe in TorrentStream + TorrentEngine.
P23: `MkvCues.Hidden.parts`/`elementEnd`, `TorrentStream.HeaderFetch`/`headerBytes`/`HEADER_MAX`, test in `MkvCuesTest`.
Likely CI errors: `HeaderFetch` inner class use of `bytesReady`/`askFor`; `MkvCues.Hidden.NONE` default.
Owner to test (P23): One Piece self-test plays ~2.7 s sooner; line "kick-start: header to byte N (… KB more) with the index".
Owner self-test 09:21 One Piece: opened → index 2.5 s → playing 6.3 s.
Owner self-test 09:20 of P21: playing 6.8 s after opening (index 3.9 s), all PASS. Owner to test after build: no flood of
"focus lifted"/"kick-start: pieces" lines during "TV conversion"; one "kick-start: also pieces … (second reader)" line instead.

## Built 2026-12-09 09:1x: P21 kick-start fixes, owner to test (see TASKS.md P21)
Owner to test: playing within ~4 s, no 20 s index read, "kick-start: pieces" stays on until 16 MB from the play position.
Owner test of 77d8067 at 09:02: index in 3 s, then 22.7 s reading the index + focus lifted early → 26 s to play.

## Built 2026-12-09 (kick-start, 77d8067), owner tested 09:02 (see P21)
P17 index pointer from the first 16 KB; P19 kick-start; P20 exact-bytes-only index step (libtorrent4j riptide.6
`setExactOnly`, fork 08c1034; maven 1718213, pinned in both settings.gradle.kts). Code map in `TASKS.md` P19/P20. Never compiled before CI.
Likely CI errors: `RiptideExtra.setExactOnly` signature, `IntRange + IntRange` (List) `.distinct()` in `markExactOnly`.
Owner to test (self-test, verbose): "kick-start: only the header and index", "pieces [..] exact bytes only",
"seek index fetched before playing", "kick-start: pieces a..b (next 16 MB)"; no freeze at 0:02, no "reloading at" line;
seeks; peers stay connected through the index step; season packs (first/last piece shared).

## Waiting on the owner
Crash bundle (P4), frame-rate log (P3). Stutter (P1) needs its own log. F1 search plan: approve or not.

## Built 2026-12-09 (this push), owner to test
L1 LUT memory, A6 range card (Up next badge removed), A7 lone anime episode added as a film, C1 cast connect timer,
B3 wordmark, U12 fold-out motion, R6 Aero bubbles, P15 `requestSpan`, P16 `raceTcp` (details in `TASKS.md`).
libtorrent4j riptide.5 published (fork 043b74b, maven 27280e6, pinned in both settings.gradle.kts).
Never compiled before CI. Likely CI errors: `BoxWithConstraints` `constraints`/`maxWidth` in `Wordmark`; local
`@Composable fun Letters`; `scaleIn(transformOrigin=)` in MainActivity/Main.kt; `RiptideExtra.requestSpan/raceTcp` signatures.
Owner to test: One Piece page (451–500 card), add a lone "[SubsPlease] Show - 1117" file (should be a show), cast twice
within a minute, self-test startup times (first peers, "piece N wait over after"), app open (fold + shine after the intro),
cards fold out, Aero bubbles, LUT 65 resume.

## Built 2026-12-09, owner to test (shader files, NTSC, settings search)
- Effects rebuilt on shader files (owner: CRTs were underwhelming). All effects are files in `app/src/main/assets/shaders`
  (originals: crt-lottes, zfast_crt, Anime4K; own: riptide-ntsc/vhs/grain, cas port). `shared/ShaderFiles.kt` reads mpv
  (//!HOOK, multi-pass, RPN sizes/WHEN, //!PARAM) and libretro single-pass .glsl (#pragma parameter → uniforms with
  PARAMETER_UNIFORM, compiled as #version 100); `//!RIPTIDE lines=N ntsc` line; `ShaderStore` = imported files (like LutStore).
  `app/FxChain.kt` runs the passes (half-float targets when possible; libretro attribs VertexCoord/TexCoord + MVP;
  uniforms set by declared type). `VideoFx.effects` composes: CRT/CRT TV = scale to 480 lines → NTSC encode/decode
  (subcarrier 4 samples/cycle, line+frame phase flip, chroma low-pass, R/B ±2 samples) → libretro CRT drawn at the video's
  on-screen size (OUTPUT = display from `PlayerController.videoEffects`). Lottes: warp 0, hardScan -16, aperture grille.
  New "NTSC" effect = 480 lines + signal only. Anime4K now uses mpv WHEN (×2 only if screen > 1.2× video).
  Import: Picture panel "Import a shader (.glsl, mpv or libretro)…", "Your shaders", Remove. Tests: `ShaderFilesTest`.
  Checked here: all passes compile as GLSL ES (glslang) and render (desktop GL harness, not a phone).
- Settings search: `SettingsHome` search field → `SettingsResults` over `ui/SettingsIndex.kt` (generated by
  `scripts/settings-index.py` from Toggle/Steps/Group/Label/NavRow/Field titles + Sub paths; check.sh warns if stale).
  Tapping opens the page at the submenu via `SettingsJump`. `SearchField` (LibraryScreen) now internal with a placeholder.
  Known gap: Android-only settings also show in the Windows search.

## Built 2026-12-09 (348b578), owner to test (shader effects, timeout fix, app-switch episode fix)
- Player timeout fix: switching apps with a colour look on gave ERROR_CODE_TIMEOUT "Detaching surface timed out".
  `PlayerActivity` `setDetachSurfaceTimeoutMs(6_000)`; `PlayerController.onPlayerError` re-prepares on a timeout (max 3, `timeoutRetries`).
- R1 shader effects (Android). Code map: ids/labels/credits `PictureEffects` in `shared/PictureLooks.kt`; GLSL + Media3 pass in
  `app/VideoFx.kt` (`ShaderFx` GlEffect → `ShaderPass` BaseGlShaderProgram, raw GLES20, uniforms skipped when unused;
  CRTs output 1080 lines with a virtual 360/480-line source). `PlayerController` `effect`, `chooseEffect`, `applyEffects`,
  `videoEffects()` = look + effect. `ShowPrefs.effect` ("fx"), `AppSettings.defaultEffect`; UI: Picture panel "Effect",
  show Video settings "Effect", Settings → Player "Default effect". Credits: THIRD_PARTY_NOTICES "Video effect shaders", Licenses.kt.
  Sources: crt-lottes (public domain), zfast_crt (GPL-2.0+), FidelityFX CAS (MIT); VHS + grain are own code (Shadertoy ones were
  CC BY-NC-SA or unlicensed, so not used). All five compile with glslangValidator (ES 1.00) and were test-rendered.
  Likely CI errors: `BaseGlShaderProgram` ctor/overrides, `androidx.media3.common.util.Size` import.
  Owner to test: each effect, with and without a look, switching mid-video, 4K speed (CRT arcade is heaviest).
- App switch went back to the start of the previous episode: the rebuilt screen used the intent's first episode, not the one
  after Next. `PlayerActivity.onSaveInstanceState` saves `PlayerController.openedHash/openedIndex` (now public get); onCreate reads it first.
  Later: Windows effects (VLC has no custom shaders).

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

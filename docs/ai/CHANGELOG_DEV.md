# Development changelog

What changed on Riptide-Beta, newest first. One line per change; Git has the detail.

## 2026-12-17
- Credits: when TheIntroDB's closest version can't be right, its other version, then the show's usual credits length; else a
  "Couldn't find where the credits start" card 50 s before the end, linking to the show on TheIntroDB (P56).
- A part file "Try again" no longer stops the torrent and drops its peers (fork riptide.10, P57).
- Search: "?" legend for health grades; A+/A/B blue, C amber; reason line says few seeders and needs/gives speed, "too slow to play" in red.
- Next-episode prompt shows when a phone playback resumes inside the credits (P55); verbose log shows the saved credits time.
- Search: grade sits above the add button as letters only (SS/S gold with a passing shine); Unix-second publish dates show as dates.
- Beta CI: Windows only when "Build beta" is run by hand with "Also build Windows".
- 4K resume no longer stalls at the end of the first big piece: the next piece is asked for before playback reaches it (P50).
- Warm-up: Home/Library/Details connect the swarm before Play is pressed (P51).
- Files bigger than the storage limit play: rolling window frees played parts, keeps header and index (P52).
- Slow swarm card: when the video needs more than the swarm sends, offers "Buffer first" (P53, Android).
- Big swarms start faster: racing ends and raced peers go back to uTP; focus no longer thrashes on the index (P54).
- Second subtitle track with the same name stays picked (P54b).
- Search: health grade per result (SS..F), live DHT/scrape counts for public results only, local stream history (F3).
- libtorrent4j riptide.9: silent-peer re-ask in requestSpanFast, forgetPieces, punchHole, raceTcp(-1).
- Faster start: blocks at the play position stuck at slow or snubbed peers are asked again from faster ones; the first 256 KB
  from 2-3 peers (libtorrent4j riptide.8 `requestSpanFast`, P48).
- Stutter log: a "smoothness" line every 10 s while playing (frames dropped/skipped, decoder lead, audio underruns, heat,
  screen and video frame rates) and a frames/heat part in the playback summary (P49, Android).
- Upload log names each torrent (the heartbeat no longer blanks it).
- Released to main as 1.8 (build 129): Android only (Windows build is beta-only now), no tests or self-test on main;
  README rewritten.
- Verbose log: a file per playback (with a summary: time to play, jump waits, stalls) and per torrent, each its own paste
  in Upload log (D7).
- The streamed torrent counts as finished by its files, not by the kick-start's pieces: seeding clock and ratio start at
  real completion; heartbeat progress by files + `kick=` (P47 fix 1).
- Kick-start for every resume/seek to a spot not here: the spot's piece from the spot on, then the run-ahead in read order,
  then normal; asks over all peers; end pieces asleep once the index is here; P42 recent spots dropped (P46).
- Pausing during the credits' up-next countdown stops and dismisses it, phone and casting (U12).

## 2026-12-15
- Resume/seek in big pieces: only the bytes ahead in the seek piece first, then the next pieces up to the run-ahead, then
  normal (P45): the pieces after it no longer starve it (stall 2 s after a resume).
- Resume: header and index by their exact bytes, then only the bytes from the resume spot, then normal downloading (P44);
  the player's reopen moves the focus (P43); a spot just ahead stays wanted when the player looks back briefly (P42).
- Transfers: the watched torrent's progress and label no longer jump as focus comes and goes (P41).
- Search box hint: "Search".

## 2026-12-11
- Search page: just a search bar with a Filters button (dot when filters are set); remembers text, filters and scroll after
  opening a title; rating chips "Star rating / 6+ / 7+ / 8+". Show page tabs: Content · Cast · Related.
- Defaults: dark Galaxy theme; Showcase home layout (banner, poster grid, fewer rows).
- Search page: fast IMDb search as you type, library matches first; empty box browses the catalogue by genre, sort, decade, rating (F2).
- Finding episodes: extra rounds for what's still missing, other titles, release groups, Prowlarr paging, IMDb id search;
  film searches by id with an "Only YEAR" chip (F1).
- Show page: Episodes / Related / Cast tabs; tap an actor for their other shows (A8).
- New torrents no longer stuck at 0 peers: the TCP race waits 2 s (was 0.7 s), stops after 6 s with no peers, and a raced peer
  whose TCP try fails goes back to uTP (libtorrent4j riptide.7) (P39).
- A part file "Try again" error no longer stops the torrent for good: the error is cleared and it carries on, peers kept (P40).

## 2026-12-10
- Player reopens the video when its torrent is re-added under it (P36); part file recovery keeps the resume data, no full recheck (P37);
  resuming an MKV fetches just the seek index's bytes, found from the header (P38).
- No player crash ("invalid torrent handle") opening a video whose torrent was just removed (P34b).

## 2026-12-09 — kick-start beta
- No more native crash when a part file fails: its recovery used a freed handle (P35).
- Seeks in a resumed MKV no longer stall: kick-start left its header/index mode when the index was revealed early (P34).
- Subtitles: import your own font (.ttf/.otf) for plain subtitles, also given to ASS ones (S9); forced/Signs/Songs tracks
  give way to full ones, "Full"/"Dialogue" first, setting "Prefer full subtitles" (S10). A broken part file no longer stops
  a torrent (ENOENT on play, GoT S02E05); cleanup deletes it and waits for libtorrent (P33). Watch history: remove one
  sitting or a title (H4); self-test runs aren't recorded (H5).
- 4K starts don't run dry: the read-ahead kept wanted scales with the file (16-64 MB); moving to the next piece keeps the
  focus (P32). MKV font skip now also works when the fonts start right after the first header bytes (P31).
- MKV fonts no longer hold up the start: skipped, fetched once playing, then given to the subtitles (P31). Seek fixes for
  32 MB pieces: exact bytes from any spot, the player isn't a "second reader" after a jump, no focus flip while casting (P30).
  Splash screen: the gradient spans the whole name.
- After a jump the player's real spot gets the focus even when the estimate is far off (P29, GoT 49% seek 6.1 s); with two
  readers (cast + converter) focus no longer flips every 0.2 s (P29).
- Seeks in big pieces fetch only the bytes ahead of the play position first (P26c); an MP4 index at the end is asked for
  whole as soon as its place is known (P27); focus no longer moved by the wrong reader or left on the old spot after a jump (P28).
- Play (and resume after a seek) once 1 s is buffered, not 2.5 s (P26a); playing no longer waits for the whole MKV header (P25,
  it made One Piece take 11 s); block requests asked once a second per spot, so two readers don't flood peers (P24).
- Kick-start: the whole MKV header (fonts can make it MBs) comes in with the index, as exact bytes (P23); a second
  reader (TV converter) is added to the focus instead of moving it back and forth on every read, log lines deduped (P22).
- Kick-start fixes (P21): index reads go straight to disk once it's all here (was 22.7 s); the 16 MB is measured from
  the play position, not index reads (focus had lifted early); `MkvCuesTest` fixed (CI failure).
- Kick-start (P19): an MKV's header pointer and index come in first, as exact bytes only (libtorrent4j riptide.6
  `setExactOnly`), everything else asleep; play once the index is here (10 s max); then only the next 16 MB is wanted
  until it's in, again whenever read-ahead drops below 16 MB (seeks too). Spare pieces and whole head pieces gone.
- MKV index pointer read from the first 16 KB instead of 256 KB (P17).

## 2026-12-09 — startup, cast, One Piece fixes, fold-outs
- libtorrent4j riptide.5: `requestSpan` (next 1 MB spread over peers by expected finish) and `raceTcp` (uTP attempts
  with no answer after 0.7 s switch to TCP) used while waiting on a piece or metadata (P15, P16).
- Cast: an earlier cast's 60 s connect timer no longer fails the next cast (C1).
- Lone "[Group] Show - 1117" files are shows, not films (A7); range cards lost the Up next badge (A6).
- LUT import/load streamed into a FloatArray (L1, out of memory with size-65 LUTs).
- Wordmark as tall as the logo, folds out after the intro with a shine (B3); fold-out entrances and page opens (U12);
  Aero bubbles crisp, white-rimmed, rising straight up (R6).

## 2026-12-09 — next beta (shader files, NTSC, settings search)
- Effects are shader files (`app/src/main/assets/shaders`), read by `ShaderFiles.kt` (mpv //!HOOK and libretro .glsl)
  and run by `FxChain.kt`; import your own in the Picture panel. CRTs: 480 lines, drawn at screen size (visible
  scanlines), NTSC composite stage with colour fringing, no curvature. New NTSC effect. Anime4K ×2 by mpv's rule.
- Settings search bar (generated index `SettingsIndex.kt`, `scripts/settings-index.py`).

## 2026-12-09 — next beta (R1 shader effects)
- R1 Android shader effects, More → Picture → Effect (per show + Settings default): CRT arcade (crt-lottes, PD),
  CRT TV (zfast_crt, GPL-2.0+), VHS and film grain (own), Sharpen ×2 (AMD CAS, MIT), Anime4K Restore S + Upscale x2 S
  (MIT; ES 3 half-float passes, ×2 only ≤ 720p). `VideoFx.kt`, `Anime4KEffect.kt`, generated `Anime4KShaders.kt`.
- Switching apps with a colour look on: "Detaching surface timed out" error. Longer detach timeout + re-prepare on timeout.
- Switching apps after Next episode reopened the previous episode from 0:00: saved state now names the playing episode.

## 2026-12-08 — next beta (R5 backgrounds, A4, A5, U9, U10)
- Player More → "Player settings" (both apps): playback, subtitle look, gestures/controls, saved like Settings.
  Android applies subtitle look and rotation live; Windows' subtitle look shows from the next video.
- CI fix: `setLook` clashed with the `look` property's setter (now `chooseLook`).
- R1 Android colour looks: presets (one colour-matrix pass) and .cube LUT import, More → Picture panel (size + colour),
  per show and a Settings default; HDR video passes through untouched (`PictureLooks.kt`, `VideoLooks.kt`).
- Anime episode pictures from TVmaze (whole show in one request, by IMDb id); Kitsu's exact numbers override. Kitsu
  had 53 for One Piece and was unreachable on the owner's phone.
- Self-test stall after "Deleted downloaded data": the torrent was added back while libtorrent was still removing it
  and sat dead (0 connections, no tracker message). `addOrFind` waits 2 s after a removal. Torrent flags in logs read
  from the handle (were always null), which also fixes `holdOthers` restarting torrents you had stopped.
- Aero background: fewer, bigger, slower bubbles and a third wave.
- Cast converted: a subtitle file shown on the phone (loaded or the self-test's) burned the video's first track
  (log: "Traditional · zh") instead; `HlsTranscoder.pickSubtitles` now matches the external file first.
- Playing again right after "Delete downloaded data" failed (ENOENT, partfile write "Try again"): the folder delete
  and libtorrent's own late delete hit the re-added torrent. Now the app deletes the folder itself and `addOrFind`
  waits for it (`deletingDirs`); `clearDownloads` marks torrents as removing too.
- Stats light: green only when the download rate beats what playback needs; dropped the seek-index step
  (`WAIT_INDEX`) and unknown length no longer counts any trickle as enough.
- Search: a passed browser check searches just that site again and adds its results (it restarted the whole
  search, asking every site again). `onlyHost` in `TorrentSearch.search` / `EpisodeFinder.find`; screen keeps `extra`.
- A4: Kitsu pictures stopped at metahub's (One Piece 1-53): the 30 s cap threw away everything fetched. Now
  2 min, 10 pages at a time, partial results kept and saved as out of date (fetched again next visit); logged as ARTWORK.
- R mark (Home, opening animation) now matches the app icon exactly: R from the font's outline (`R_OUTLINE` in
  LaunchIntro.kt) and the wave at the icon's measured positions (within edge pixels of `ic_launcher_glyph.png`).
- Home wordmark: gradient across all of RIPTIDE ("RIP" was white).
- Player stats light (both apps, `StreamLight.kt`): red solid = no peers (stalled), red blink = finding peers,
  yellow blink = too slow, orange = too slow and no new peers for 45 s, green blink = fast enough but seek index
  not here, green = fine, blue = whole file, blue blink = whole file and uploading. Needed rate = file size /
  duration +10%, rate averaged over 5 s. `Stats` gained `fileLength`, `indexReady`, `complete` (read-only).
- Watch history: each title looks like its library list row (poster, year, type, genres); the poster is kept
  with each sitting (`PlayLog` "p") so removed titles keep theirs (sittings from before this have none).
- Logo: in-app R mark (Home, opening animation) gets the launcher icon's wave; BETA is orange text in the
  name's font, no badge.
- A4 regression: anime pages showed seasons (no straight-through numbers) for up to 30 s+ while Kitsu pictures
  loaded; the listing now shows at once, pictures follow (`EpisodeGuide.withAnimePictures`).
- R5 fixes after first test: Aero bubbles drawn one by one (no straight cuts), bigger, all moving and rising;
  Northern lights keep their colour (no clipping to white) with no hard gaps; Synthwave 5x slower.
- R5: all nine backgrounds as shaders on Android 13+ (AGSL) and PC (SkSL); Canvas ones stay on Android 7–12
  and if a shader won't compile. Cheaper versions on phones (fewer steps). Credits in `THIRD_PARTY_NOTICES.md`.
- A4 anime episode pictures from Kitsu; A5 crossover specials / shifted packs; U9 submenu rows; U10 Settings regrouping.

- A4: anime episode pictures fetch in the background from when the show is in the library (Library.init watches
  the anime list → `AnimeStills.ensure`) until every Kitsu page came: 3 pages at a time, each tried 3 times, saved
  after each batch, retried later (1 min … 30 min) if Kitsu is unreachable or pages fail. Pages that failed used to
  be dropped and the rest saved as complete for 3 days (likely why One Piece stopped). Open show page redraws via
  `AnimeStills.changed`.
- A4: picture files saved before this (format v2) count as out of date, so One Piece's old "complete" file (pages
  refused, kept 3 days) is fetched again; ARTWORK line when a fetch starts.
- Wi-Fi only: a 5 s Wi-Fi blip paused every torrent; the playing one lost all peers and stalled 22 s (full test
  14:43:21). `SeedService` now pauses only after 3 polls (~10-15 s) off Wi-Fi, resumes at once; reads
  `TorrentEngine.networkPaused` (now public get) so a recreated service doesn't resume on mobile data.
## 2026-12-08 — next beta after beta-73 (groups 1–5)
- Player (S1, P5–P7, P9–P12), Subtitles (S3–S7), Settings (U1–U5, U7–U9, P13, P14), Storage (T1–T5, H2).
- Windows: Cloudflare check window no longer fails at once (W2); Home look preview fits (W1, player preview later).
- Logo: Syncopate Bold everywhere, R centred, all launcher/TV/Windows icons redrawn; Windows window icon was an old "TS" icon (B1).
- Splits (D6): `PlayerSettings.kt`, `NetworkSettings.kt`, `DetailsParts.kt`, `ShowPrefs.kt`. Not compiled before CI.

## 2026-12-08 — Riptide Beta 2-12-08-2026 (beta-73)
- Anime 480/720/1080 episodes (A1), anime resume label (A2), episode names/pictures filled from the listing
  (A3/A4), watch history kept after removal (H1), 576p choice + frame-size resolutions (U6; no 2K).
- Diagnostics: ZIP bundle removed; upload button lined up, link copied automatically; version number no
  longer redacted as an IP; repeated performance warnings throttled; bogus SOURCE close time fixed.

## 2026-12-08 (docs only, before beta-73)
- AI docs reviewed: wrong paths fixed, owner rules added, task list given statuses, generated `FILE_INDEX.md`
  (`scripts/file-index.sh`), root `CLAUDE.md` pointer, `wip/` for unbuilt patches.

## 2026-12-07
- PR #5: public log link on the Diagnostics screen (Android + Windows), shared with the beta self-test;
  Android diagnostic ZIP with device info and last crash report. Not device-tested.

## 2026-12-06
- PR #4: CI runs only the checks the changed files need; docs-only pushes skip Gradle.
- PR #3: Wi-Fi-only pause no longer undone by stream reads; policy reapplied after service restart;
  user-paused torrents stay paused. Not device-tested.
- PR #1–#2: AI docs added under `docs/ai/`.

## Before the AI docs (latest beta builds)
- Anime episode groups, absolute numbering everywhere, "S2 - 05" read as one episode, anime searched by
  episode number, re-announce when a torrent has no peers, exact index fetching, styled ASS (libass).

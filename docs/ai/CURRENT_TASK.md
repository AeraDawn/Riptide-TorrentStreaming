# Current task


## Built 12-18: P66 + U13, owner to test
Never compiled; CI checks it. P66 in `TorrentStream.kt` (`setFocus` keepTail, `prioritizeTail`, pump `wakeHeld`, `HOLD_WAKE_AHEAD`) and `TorrentEngine.kt` (heartbeat `useful/gotPayload/dup/failed`); U13 in `Settings.kt` `legacy()`. Details in `TASKS.md`.
Owner to test: GoT 4K resume (log: no whole piece 9448-type tail piece, "pieces ... wanted again" well before the piece ends, no stall at the piece end); fresh install is Galaxy; read `dup=` / `useful=` in the next 4K log.
Self-test on this build (racsiWklOK, GoT S2E1 4K): all 17 PASS, row added to `selftest-metrics.csv`. Index fetched as exact 243 KB only, no whole tail piece; dup about 12% of payload (25% in the first 5 s), failed 0. The heartbeat `useful=` is only the payload rate (includes dups): rename it and add `gotPayload-dup` next build.
Owner next: resume test (GoT S04E01 4K, resume from the middle, verbose log on) to prove the hold fix: look for "wanted again" well before the seek piece ends and no stall at its end. Not yet done: H7 two-device test.
Updated 2026-12-18 08:4x. Branch `Riptide-Beta` = the 2026-12-09 kick-start build (see below). `main` = 1.7, build 128.

## Built 12-18 09:1x: P61 + P62 + trace fix, owner to test
All in `TorrentStream.kt` (+ `IndexTrace.start`). Never compiled; CI checks it.
- P61: `startedUp` flag; pump asks `KICK_ASK` (8 MB) until the first kick-start is in, then by rate (P60).
- P62: `expect()` check + focus toggle under `focusLock` (race made the double kick-start); P50 `crossIntoHeld`
  only once >= 1 MB is readable from the play position.
- `IndexTrace.start` traces from the first missing byte (`TorrentStream.traceReady`); all here → one line.
Owner to test: self-test twice; Night open→playing should be back near 2-3 s, seeks near Beta 4 (6.0/4.0 s); the
50% jump log should have no "lifted and needed again at once" and no "P50" line before the seek piece reads.
Logs used: Beta 4 1JuTsAU9bC, Beta 9 tf2H6bGfKu, now gFcevgkMMe (api.pastes.dev).

## Built 12-18 07:2x (P58, P59, P60), P60 confirmed
- P58 slow-swarm card only after a 60 s stall: `PlayerController.checkSlowSwarm` (`slowStallSince`, `SLOW_CARD_AFTER_STALL_MS`).
- P59 only the playing episode downloads until it's all in; block asks clamped to the file; header asleep while the index
  comes in (and through a resume); `IndexTrace` block trace in the playback log. Details in `TASKS.md` P59. High-risk
  areas (TorrentEngine/TorrentStream priorities): check the first logs closely ("index:", "trace", "is all in" lines).
- P60 seek regression (self-test 12-18: 47 s / 34 s, was ~2 s): pump asks ~2 s of download rate ahead, not 8 MB.

## Built 12-18 12:4x: P63-P65 (fast path by default) + H7 Drive sync of everything personal
First compile in CI. How it works and limits: `TASKS.md` H7. Owner to test: two devices on one Drive: favourite, watch an episode partway, mark one watched, set a show's speed, pick a subtitle, remove a history entry; Sync now on both; all should match (log "updated N …"). Files: Start: `sync/SyncManager.kt` (`run`, Drive branch), `app/sync/Drive.kt`, `WatchHistory.kt`, `Favorites.kt`, `ShowPrefs.kt`, `SubtitlePicks.kt`, `DownloadPins.kt`.

## Latest: Beta 12-12-17-2026 (498ecc2, 12-17 23:5x), fork riptide.10 (b4b2a15, maven cac509c pinned)
All built, owner to test. Details per task in `TASKS.md` (P55, P56, P57, F3b).
- P56 credits chain + "Couldn't find where the credits start" card; P55 resume inside credits; P57 fork "Try again" fix.
- F3b search: grade placement/colours/shine, "?" legend, reason line, red "too slow to play", dates.
- Beta CI: Windows no longer builds on push (owner 12-17); run "Build beta" by hand with "Also build Windows" ticked.
Owner to test: Arcane E04/E05 countdown (log "Credits: ... another version's" or "... show's other episodes"; else the card,
tap: link to theintrodb.org/tv/371028); search "?" legend and colours; a 4K start without a peer drop.
Open from 12-17: why the part file write gave EAGAIN (after its deletion at 18:53); offline TheIntroDB also shows the card.

## Self-test metrics (new process, owner 12-18)
`docs/ai/selftest-metrics.csv`, filled by `scripts/selftest-metrics.py` from each self-test log (see `AI_INSTRUCTIONS.md`).
Rows so far: the 12-18 bisect (Beta 4, Beta 9, Beta 2), a run spoiled by a tracker blocker (58MMRoRuqh), and m2uOacl6Ye
(Beta 2 again), Z3xTpAPavu (Beta 3, first P61/P62 run).
Findings (12-18 11:1x): use `open_ready_s` / `seek1_ready_s` / `seek2_ready_s` (from log lines), not the summary's step times.
Night open→ready tracks how warm the swarm is: find 13.6 s → ready 2.4 s (Beta 4), 8.0 → 3.3, 7.0 → 6.1, 2.8 → 9.1 (Beta 2), 3.1 → 6.0 (Beta 3).
Owner: not the swarm (old builds played smooth). Right: download rate after start is capped since P60 (P64, see `TASKS.md`).
P62 works (no double kick-start, no early P50). Seeks still 2-4 s vs Beta 4's 1.2; one cause found and fixed (P63, in 1-2 seeks of every run).

This file is the only handoff: what's in flight and where the next group's code is.

## Built 2026-12-17 10:0x (Beta 9): P50, P51, P52, P53, P54, P54b, F3 (+ public-only checks, DHT, history)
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

Older build notes (2026-12-08 to 12-17 06:5x): `archive/current-task-2026-12-08-to-12-17.md`.

## Next group
1. The owner's logs from Beta 12-12-17-2026 (P55-P57, F3b) and the next build (P58).
2. Start-up on a fresh add: TCP racing connects all time out for the first ~6 s (GoT 4K 12-18, see P58 notes in `TASKS.md`).
3. Open: W2 Windows parity, W3/R7 Linux + mpv, R8 server + web UI (research), P53 on desktop, "Find a smaller version",
   part file EAGAIN root cause, R3 watch profiles (`tasks/storage-history.md`).
4. Main release (Riptide-Beta → main, 1.8) was asked 12-09 and put on hold; ask the owner before doing it.

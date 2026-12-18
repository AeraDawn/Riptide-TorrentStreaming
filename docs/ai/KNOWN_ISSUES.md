# Known issues

Open problems only. IDs match `TASKS.md`. "Cause" is proven only when it says so; otherwise it's the best
lead. Fixed-and-built items live in `TASKS.md` / `TASKS_ARCHIVE.md`; the old list is in
`archive/known-issues-2026-12-09.md`.

| ID | Problem | Evidence | Cause / lead | Status |
|---|---|---|---|---|
| P61 | Start-up slower since P60: Night open→playing 6.3 s (Beta 4: 2.0 s, Beta 9: 3.4 s) | Self-tests 12-18: Beta 4 (1JuTsAU9bC), Beta 9 (tf2H6bGfKu), Beta 2-12-18 (gFcevgkMMe) | Lead (strong): P60 asks ~2 s of rate ahead; at start the rate is ~0 so only 1 MB in order (was 8 MB); pieces after the wake come 0.6-1.5 s apart (Beta 9: 0.2-0.3 s) | Open, fix proposed |
| P62 | Seeks slower since the Beta 9 batch: Night 6.0→7.0 s, Charade 4.0→6.5 s | Same self-tests (Beta 9 = now) | Lead: P54 re-runs the seek kick-start ("lifted and needed again at once"); P50 wakes the next piece at TOP ~0.2 s in, competing with the seek piece; riptide.9 32-block cap possible | Open, fix proposed |
| P60 | Seeks 20-47 s in the self-test 12-18 07:12 | Beta 2-12-18 self-test: seeks 7.5/6.5 s | Fixed by P60 (built 12-18); start-up side effect is P61 | Confirmed |
| P58 | Long start when a torrent is added at play (GoT 4K 22 s) | Log 12-18 05:13 (nRFecJv7pX) | Proven: 0 peers for 9 s, TCP racing connects all time out and uTP waits until 6 s. Lead: MKV index (~17 blocks) read at a trickle for 11.6 s, cause not visible in the log | Open (card part written) |
| P57 | Part file write fails with "Try again" | Log 12-17 20:11 (x605h7S6M6) | Followed a deleted part file (18:53, "No such file"); EAGAIN cause unknown | Effect fixed in fork riptide.10 (built 12-17); root cause open |
| P56 | TheIntroDB credits time doesn't fit some files | Arcane S01E04/E05 4K, 12-17 | Proven: TheIntroDB's 38:50 entry says 38:55 (past its end); the 40:42 entry fits | Fallback chain built 12-17, owner to test |
| P54 | MKV index focus lifted after ~1 s and needed again | Logs 12-17 | Lead: `kickCovered`/`readyAhead` at the file's last piece | `stickyFocus` built 12-17; cause not pinned |
| P1 | Stutter on fully downloaded episodes | Logs; 2026-12-06 self-test | Not found | Needs a stutter log (P49 smoothness lines help) |
| P3 | Frame-rate problems | — | — | Waiting on a log |
| P4 | SIGABRT when returning to the app during playback | Partial native trace | — | Waiting on a log |
| P8 | Private trackers: 0 peers on well-seeded torrents | Owner report | Re-announce exists; resume guard suspected | Open |
| P9 | Play buttons misaligned with the row below | Screenshot | Proven: play button wider than its column | Open |
| P11 | Wave seek bar draws the bar behind the wave | Owner report | — | Open |
| U7 | Dropdown opens on the wrong side | Screenshot | — | Open |
| W1 | Windows player layout preview broken | Owner report | Needs a screenshot | Windows on hold (beta builds Android only since 12-17) |

When investigating: note steps, platform/version, the log link, and the proven cause before fixing.

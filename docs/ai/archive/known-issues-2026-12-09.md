# Known issues as of 2026-12-09 (archived 2026-12-18)

Most of these were fixed and built since; see `TASKS_ARCHIVE.md`.


Reported problems and what's known about each. IDs match `TASKS.md`. "Cause" is proven only when
it says so; otherwise it's the best lead. Mark fixed only after the owner confirms on a build.

| ID | Problem | Evidence | Cause / lead | Status |
|---|---|---|---|---|
| A1 | Anime episodes 480, 720, 1080… never playable (greyed out) | Owner report, One Piece screenshot (480 greyed) | Proven: `NameParser` rejected 360–2160 as episode numbers | Fixed in beta-73, owner to test |
| A2 | Anime resume button shows S/E | Owner report | Proven: `v.label` instead of `EpisodeGuide.label` | Fixed in beta-73, owner to test |
| A3 | Episode names/pictures missing until re-match | GoT screenshot (file names, one backdrop) | Proven: only written at match/add; a failed listing fetch is silent | Fixed in beta-73, owner to test |
| A4 | Long anime: one picture repeated for every episode | One Piece screenshot | Proven: metahub's stock picture for episodes it lacks | Kitsu pictures built; Kitsu had 53 for One Piece and was unreachable: TVmaze added (built, test) |
| W1 | Windows layout previews broken | Owner report | Home preview overflowed its wide canvas; player unknown | Home fix in patch; player needs screenshot |
| W2 | Cloudflare check fails on Windows | Owner report | Check window kept DevTools attached to the page; Turnstile fails | Fix in patch |
| P1 | Stutter on fully downloaded episodes | Logs; 2026-12-06 self-test log (pastes.dev kwTIx41NnO) | PR #3 confirmed: Wi-Fi-only pause/resume behaves (the 20 s pause at 18:08:54 was the owner leaving Wi-Fi). Stutter cause not found yet | Needs a stutter log |
| P2 | 4K stutter | Owner report | — | Needs log |
| P3 | Frame-rate problems | Log promised | — | Waiting on owner |
| P4 | SIGABRT when returning to the app during playback | Partial native trace | — | Waiting on a log (Diagnostics → Upload log, or the crash text) |
| P6 | GoT S01E03 up-next prompt too early after time in background | Owner report | Lead: `Credits.startMs` (earliest TheIntroDB segment, accepts > half duration) with a stale duration | Open |
| P7 | Casting skips an episode | Owner report | Lead: next episode started twice (credits + end) | Open |
| P8 | Private trackers: 0 peers on well-seeded torrents | Owner report | Re-announce exists; PR #3 resume guard is a new suspect | Open |
| P9 | Play buttons misaligned with the row below | Screenshot | Proven from screenshot: play button wider than its column | Open |
| P11 | Wave seek bar draws the bar behind the wave | Owner report | — | Open |
| S1 | Subtitle choice lost after app switch / player exit | Owner report | Lead: track override lost on every media reload; nothing saved per video | Open |
| T3 | Content queued for download nobody chose; over-limit not deleted | Screenshot | Proven: watched episodes kept downloading; pinned torrents' cache never cleared | Fixed (unbuilt) |
| U7 | Dropdown opens on the wrong side | Screenshot | — | Open |
| U9 | Tomatometer / Metacritic misaligned with OMDb key | Screenshot | — | Open |
| C1 | Cast fails "TV didn't respond" or needs a restart | Self-test log 2026-12-09 (Charade, 02:49:54); owner's own use | Proven: the previous cast's 60 s connect timer fired on the next cast (exactly 60 s after the first began) | Fix built 2026-12-09, owner to test |
| A7 | Lone anime episode file added as a film ("One Piece!" 1999) | Screenshot 2026-12-09 | Proven: one-file torrents counted as shows only with a season number | Fix built 2026-12-09, owner to test |

When investigating: note steps, platform/version, the log link, and the proven cause before fixing.

# Tasks

The full list from the owner, with status. Pick work from here; copy the active item into
`CURRENT_TASK.md`. Update the status in the same change that does the work.

Status: **done** (in a beta build) · **built, test** (in beta, owner to check on device) ·
**ready** (committed, waiting for a build) · **cause found** · **partly** (some of it exists) ·
**todo** · **research** (write-up only, no code until approved) · **owner** (waiting on the owner).

Last reviewed: 2026-12-08, Riptide-Beta at e8d681e (beta-73).

## Anime and metadata
| # | Item | Status | Notes |
|---|---|---|---|
| A1 | Anime episodes numbered like a resolution (One Piece 480, 720, 1080) always greyed out | built, test | `NameParser` refused 360–2160 as episode numbers. Patch accepts them (a resolution always has its "p"), reruns the one-time reparse (v3) so existing files get their numbers. Test in `NameParserTest`. |
| A2 | Anime resume button shows S/E | built, test | `DetailsScreen` used `v.label`; patch uses `EpisodeGuide.label`. Same fix in both players' up-next card. |
| A3 | Episode names and pictures missing until re-match (GoT screenshot: file names + show backdrop) | built, test | Names/pictures were only written at match time; a failed or slow listing left them blank for good. Patch: show page always loads the listing and fills in what's missing; Cinemeta listing gets 45 s + a retry. |
| A4 | Anime episode previews don't work, even after re-match | built, test / cause found | Same cause as A3 for long anime (One Piece listing ≈1.3 MB timed out at 20 s). Separate: long anime show one repeated picture (One Piece screenshot) — Cinemeta's metahub thumbnails; not fixed. Option: per-episode pictures from another metadata source for anime. |

## Windows
| # | Item | Status | Notes |
|---|---|---|---|
| W1 | Layout previews broken on Windows | todo | Not investigated yet. |
| W2 | Cloudflare check fails on Windows; do it in an in-app browser | todo | `search/WebAccess.kt` holds Cloudflare passes; Windows needs an embedded browser (e.g. JCEF/WebView2) to get them. |

## Player and playback
| # | Item | Status | Notes |
|---|---|---|---|
| P1 | Stutter here and there, even fully downloaded | todo | PR #3 confirmed working: log 2026-12-06 (beta 5-12-06) shows the policy pausing when the owner left Wi-Fi on purpose (18:08:54) and resuming on return (18:09:14), with no stream read undoing it. The stutter cause is still unknown; needs a log of a stutter with Verbose on. Minor: `Platform.onUnmeteredNetwork` treats "no network" as metered. |
| P2 | 4K stutter | todo | Needs a log with Verbose on (decoder, dropped frames). |
| P3 | Frame-rate issues (log promised) | owner | Waiting on the log. |
| P4 | Crash log (SIGABRT returning to app while playing) | owner | Waiting on the crash text shown at next start, or Diagnostics → Upload log. |
| P5 | Force-fetch the index blocks first (reload stutters casting) | todo | Startup already fetches the MKV Cues by exact range (`TorrentStream`); the reload is `seekWithIndex` when the index wasn't revealed yet. Fetch + reveal before first play instead of on first seek. |
| P6 | GoT S01E03: credits prompt too early, after the player sat in the background | cause found (likely) | `Credits.startMs` takes the earliest TheIntroDB credits segment and accepts anything past half the duration; the duration used may be stale (`knownDurationMs`, or the TV's while casting). Check log for "Credits start at". |
| P7 | Casting skips the next episode (plays the one after) | todo | Suspect a double advance: credits reached → watched + cast up-next, then end of video advances again. Check `startCastUpNext` and the end-of-video path. |
| P8 | Private trackers: stalls with 0 peers on well-seeded torrents | todo | Re-announce on zero peers exists. New risk from PR #3: `resumeStreamIfAllowed` only resumes when the handle is the current stream's managed handle. |
| P9 | Play buttons don't line up with the row below when beside the seek bar | cause found | Screenshot: the big play button is wider than the slot of the button under it, so forward-10 sits right of "more". Give each top button the same slot width as the row below. Both `PlayerControls.kt`. |
| P10 | Tap the video to close an open player menu | todo | Both players. |
| P11 | Wave seek bar: the played part should be only the wave, no bar behind | todo | `ui/SeekBars.kt`. |
| P12 | Skip opening option | todo | `Credits.kt` already asks TheIntroDB, which also has intro times. |
| P13 | Custom video settings per show (player + show menu) | todo | |
| P14 | Anime-only player/subtitle settings in a player-settings submenu | todo | |
| P15 | Better background animations | todo | Longer term. |

## Subtitles
| # | Item | Status | Notes |
|---|---|---|---|
| S1 | Chosen subtitles forgotten after switching apps / leaving the player | cause found (likely) | The choice is a `TrackSelectionOverride` tied to the current track groups; every `setMediaSource` (index reload, bad-read reload, adding subs) makes new groups and the choice drops. Nothing is saved per video. Fix: save the choice per video (language + label + external/embedded) and reapply on `onTracksChanged`. Both players. |
| S2 | Auto-find subtitles | partly | Android: `autoFindSubtitles` uses the torrent's subtitle files, then online, when the video has none in your language. Windows: check. |
| S3 | Torrent has subtitle files → select and turn them on | partly | Only happens when no embedded track matches your language. |
| S4 | Subtitle preferences: prefer ASS, use supplied fonts | todo | libass already respects file fonts. |
| S5 | Respect bold/italic | todo | Check the non-libass (SRT) path. |
| S6 | Better edge settings (thickness etc.) | todo | `subtitleEdge` / `subtitleEdgeColor` exist; no thickness. |
| S7 | Different language/subtitle options for anime | todo | Ties in with P14. |
| S8 | Subtitle settings moved into player settings | todo | Part of the settings reorganisation. |

## Watch history and profiles
| # | Item | Status | Notes |
|---|---|---|---|
| H1 | Keep watched marks and stop points when all torrents for a title are removed | built, test | New `WatchHistory.kt` (JSON file): saved on every removal, put back when the episode/film is added again; missing-episode rows show "Watched" / "Stopped at". |
| H2 | Watch history viewer (shows → episodes → dates, from/to times) | todo | Needs a play log (start/stop positions per session); H1 only keeps the last state. |
| H3 | Watch profiles (my watch-through vs. a shared one) | research | Write-up only. |

## Torrents and storage
| # | Item | Status | Notes |
|---|---|---|---|
| T1 | Aggressive seeding setting | todo | `keepSeeding`, `passiveSeeding` exist. |
| T2 | Show each torrent's source in Transfers; option to permanently seed only private-tracker torrents | todo | `ui/TransfersPage.kt`. |
| T3 | Storage maximum: anything over the max that isn't downloaded should be deleted; things queued for download that nobody chose (screenshot) | todo | `storageLimitGb` in Settings; cleanup in `TorrentStore`. |
| T4 | Storage screen: separate total for explicit downloads vs. viewing cache; list to view/remove downloads | todo | `ui/StorageScreen.kt`, `DownloadPins.kt`. |
| T5 | Pure stream mode (no storage, delete after viewing, private-tracker warning, off by default) | todo | |

## Settings and UI
| # | Item | Status | Notes |
|---|---|---|---|
| U1 | Settings save at once; Save button becomes Undo | todo | Settings use a draft + Save flow now. |
| U2 | Network settings in submenus; proxy options | todo / research | Proxy settings: todo. Suggested free proxies by ping: research (security/privacy risk). |
| U3 | Appearance settings in submenus | todo | |
| U4 | Finding-torrents settings in submenus | todo | |
| U5 | Player settings in submenus, subtitles moved in, anime submenu | todo | |
| U6 | Preferred quality range | built, test | 2K dropped by the owner (misunderstanding). Choices 4K, 1080p, 720p, 576p, 480p (576p new). Release names with "1440p"/"2K" or a frame size ("1920x1080") are now read for scoring. |
| U7 | Dropdowns open on the same side as their option (screenshot) | todo | Dropdown in `ui/SettingsControls.kt` (settings) / `ui/Selection.kt`. |
| U8 | Long setting descriptions: 2 lines, tap the left side to expand | todo | `ui/SettingsControls.kt`. |
| U9 | Tomatometer / Metacritic misaligned with an OMDb key (screenshot) | todo | Badges are `ui/Posters.kt` (rating badges), used on the title page. |

## Branding and docs
| # | Item | Status | Notes |
|---|---|---|---|
| B1 | Title and icon in Syncopate Bold; better logo | owner | Font chosen (Syncopate, Google Fonts, OFL). Owner to supply logo direction. |
| B2 | Rewrite README: lead with fast starts and the modified libtorrent4j, then the must-haves | todo | |

## Workflow and token use
| # | Item | Status | Notes |
|---|---|---|---|
| D1 | AI docs in `docs/ai/` | done | PR #1–#2; reviewed and corrected 2026-12-08. |
| D2b | Wi-Fi-only fix (PR #3) | done | Confirmed by the 2026-12-06 log. |
| D2 | Change-aware CI (docs-only pushes skip Gradle) | built, test | PR #4. Check the next docs-only push skips the build. |
| D3 | Public log link (Diagnostics) | built, test | PR #5; ZIP bundle removed by the owner (upload is easier). Button row lined up with Copy; the link copies itself. |
| D4 | File index so files aren't opened to find code | done | `FILE_INDEX.md` from `scripts/file-index.sh`. |
| D5 | Fewer, bigger commits | done (rule) | PRs #1–#5 used ~100 one-file commits; now one commit per build. |
| D6 | Fewer files and lines overall | todo | Merge duplicated app/desktop code into `shared/`; split `DetailsScreen.kt`, `TorrentEngine.kt`, `PlayerController.kt`. One area at a time. |
| D7 | Redaction eats "libtorrent 2.1.0.0" as an IP | built, test | Fixed in `PublicLogUploader`; the duplicate rules went with the ZIP. |
| D8 | `SOURCE: close … in 1796598488345ms` | built, test | Not logged when the source was never opened. |
| D9 | "performance warning: max outstanding…" fills Diagnostics twice a second (finished torrent) | built, test | Same warning logged at most every 30 s. The setting it complains about is already tuned for streaming (`Settings.kt`). |

## Research only (write-up, no code)
- R1 Full shader + LUT support — how it would work per player (ExoPlayer GL effects / VLC), cost.
- R2 Frame generation to a preferred frame rate (60 fps) — what it would take.
- R3 Watch profiles (H3).
- R4 Suggested free proxies sorted by ping (U2).

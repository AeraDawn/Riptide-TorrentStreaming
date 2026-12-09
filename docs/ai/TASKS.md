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
| A4 | Anime episode previews don't work, even after re-match | done | Timeout part fixed earlier (A3). Repeated grey picture: metahub serves one stock picture for episodes it lacks (most of One Piece). Fix: `AnimeStills.kt` gets anime episode pictures from Kitsu (no key; title+year match, TV first; ~60 pages for One Piece, 6 at a time, 30 s cap), kept in `anime-stills/<imdb>.json` for 3 days. `EpisodeGuide.forMedia` uses them by straight-through number; the page's stale check writes them to videos. Kitsu had only 53 One Piece pictures and was unreachable on the owner's phone (17:07): TVmaze added as the main source (built, test). Fixed 2026-12-08: the Kitsu fetch held up the listing (page fell back to seasons); now pictures load after the listing (`EpisodeGuide.withAnimePictures`). Owner confirmed working 2026-12-08 19:09. |
| A5 | Long anime: crossover specials (One Piece 492, 542, 590) shown as gaps; packs numbered without them | built, test | Anime only. Skipped: an aired episode inside a pack's range (pack ≥10 eps) that the pack lacks shows "Special · not in your pack" and leaves the missing count/find-all (`skipped`/`gaps` in `DetailsScreen`, `MissingEpisodeRow(skipped)`). Shifted packs: `AnimeOrder.kt` compares file names with listing titles (offset 0–5, two files in a row must agree); `Library.fillEpisodes` maps by the shifted number. Packs without titles in file names can't be detected. Test `AnimeOrderTest`. |

## Windows
| # | Item | Status | Notes |
|---|---|---|---|
| W1 | Layout previews broken on Windows | built, test (home) / later (player) | Home: wide (16:10) preview was sized for a phone, so its parts overflowed and pushed the posters out; now 4:3 with heights scaled (`HomeLookPreview`, `k`). Player: cause not found from code; need a screenshot. |
| W2 | Cloudflare check fails at once on Windows | built, test | Owner: no embedded browser. Cause: `CheckBrowser` (desktop `ui/PlatformUi.kt`) attached DevTools to the page every 0.8 s and never detached; Turnstile fails when it sees that. Now watches tab title + `cf_clearance` from the browser side (`Cdp.pages`, `BotCheck.isCheckTitle`), attaches only to confirm, then `Cdp.detach`. |

## Player and playback
| # | Item | Status | Notes |
|---|---|---|---|
| P1 | Stutter here and there, even fully downloaded | todo | PR #3 confirmed working: log 2026-12-06 (beta 5-12-06) shows the policy pausing when the owner left Wi-Fi on purpose (18:08:54) and resuming on return (18:09:14), with no stream read undoing it. The stutter cause is still unknown; needs a log of a stutter with Verbose on. Minor: `Platform.onUnmeteredNetwork` treats "no network" as metered. |
| P2 | 4K stutter | todo | Needs a log with Verbose on (decoder, dropped frames). |
| P3 | Frame-rate issues (log promised) | owner | Waiting on the log. |
| P4 | Crash log (SIGABRT returning to app while playing) | owner | Waiting on the crash text shown at next start, or Diagnostics → Upload log. |
| P5 | Force-fetch the index blocks first (reload stutters casting) | built, test | `TorrentStream.hiddenIndexPatch`: once the header shows where the Cues are, their exact bytes are fetched at once and the first read waits up to 3 s (`INDEX_FIRST_WAIT_MS`); if they arrive the player gets the real index from the start (no reload on seek/cast). Otherwise as before. Watch startup time in the log. |
| P6 | GoT S01E03: credits prompt too early, after the player sat in the background | built, test | `Credits.creditsPlausible`: credits must be in the last 15 % (8 min for short videos), not just past half. Android re-asks when the video length changes by >2 % (stale length), and ignores positions past the end. Log line now `TheIntroDB: credits start at …, intro …`. |
| P7 | Casting skips the next episode (plays the one after) | built, test | Cause: right after `castNext`, the TV still reports the last episode's position (past its credits); with `video`/`next` already the new episode's, that marked it watched and counted down again. Fix: `open()` clears `video`/`next` at once; credits only count after a position before them was seen (`seenBeforeCredits`). |
| P8 | Private trackers: stalls with 0 peers on well-seeded torrents | todo | Re-announce on zero peers exists. New risk from PR #3: `resumeStreamIfAllowed` only resumes when the handle is the current stream's managed handle. |
| P9 | Play buttons don't line up with the row below when beside the seek bar | built, test | `ButtonSlot` (48 dp) + `ButtonSlotGap` in `ui/Buttons.kt`; top row (back/play/forward) and icon row (subtitles/aspect/more) use them. Both apps. Pill buttons unchanged. |
| P10 | Tap the video to close an open player menu | built, test | Android tap now closes the side panel first (Windows already did). The More dropdown already closes on an outside tap. |
| P11 | Wave seek bar: the played part should be only the wave, no bar behind | built, test | `SeekBars.kt`: track/pieces/buffered start after the wave (`background(from = x + t)`). |
| P12 | Skip opening option | built, test | `Credits.introMs` (TheIntroDB intro segment, new cache `introdb-cache.json`). Setting `skipIntro` OFF/BUTTON/AUTO (Settings → Player). `SkipIntroButton` bottom-right during the intro; AUTO skips once per video. Both apps (not while casting). |
| P13 | Custom video settings per show (player + show menu) | built, test | `ShowPrefs.kt` (`show-prefs.json`, keyed by IMDb/TMDB id): speed, picture, subtitles on/off + language, audio language, skip intro. Player More → "Keep these for this show"; show page menu → "Video settings…" (`ShowVideoSettings.kt`). Both players. |
| P14 | Anime-only player/subtitle settings in a player-settings submenu | built, test | Player → Anime: subtitles, languages, new `animeSkipIntro`. Players use `introMode` (show → anime → Settings). |

## Subtitles
| # | Item | Status | Notes |
|---|---|---|---|
| S1 | Chosen subtitles forgotten after switching apps / leaving the player | built, test | New `SubtitlePicks.kt` (JSON, last 500 videos): pick saved on select/off; Android reapplies on `onTracksChanged`, Windows after each VLC (re)open. Test `SubtitlePicksTest`. |
| S2 | Auto-find subtitles | partly | Android: torrent files, then online. Windows: now attaches the torrent's subtitle files (S3); no online search yet. |
| S3 | Torrent has subtitle files → select and turn them on | built, test | Shared `TorrentSubFiles` (moved from Android `ExternalSubtitles`). Once per video (pref `torrent-tried:`), the torrent's files are attached; shown when subtitles are on, you haven't picked one, and the video has none in your language (Android also: Prefer styled and only the file is ASS). Windows attaches them as VLC slaves after each (re)open. Respects "subtitles off". |
| S4 | Subtitle preferences: prefer ASS, use supplied fonts | built, test | Setting `preferAss` (default on). Android: switches to an ASS track in the same language (`preferAssTrack`), ASS torrent files first; torrent fonts (.ttf/.otf/.ttc, ≤80 MB) fetched and added to libass after every reload (`AssSupport.addFont`, `onMediaItemTransition`). Windows: ASS torrent files first; VLC fonts from the torrent not done. |
| S5 | Respect bold/italic | built, test | Cause on Windows: `--freetype-bold` made all text bold. Now setting `subtitleBold` (off). Android already kept spans (`setApplyEmbeddedStyles`); `subtitleBold` uses a bold typeface. Without libass, Media3 still drops inline ASS tags like `{\i1}`. |
| S6 | Better edge settings (thickness etc.) | built, test | Setting `subtitleEdgeWidth` (Thin…Extra heavy). Windows: VLC outline thickness / shadow distance. Android: Media3 `SubtitlePainter` widths set by reflection (`SubtitleStyle.setEdgeWidth`, keep rules in proguard-rules.pro); falls back to normal if Media3 changes. |
| S7 | Different language/subtitle options for anime | built, test | Settings `animeSubtitles` (Same/On/Off), `animeSubtitleLanguage`, `animeAudioLanguage`; `AppSettings.languagesFor(anime)` used per video by both players (Settings → Subtitles → Anime). Test `TorrentSubFilesTest`. |
| S8 | Subtitle settings moved into player settings | todo | Part of the settings reorganisation. |

## Watch history and profiles
| # | Item | Status | Notes |
|---|---|---|---|
| H1 | Keep watched marks and stop points when all torrents for a title are removed | built, test | New `WatchHistory.kt` (JSON file): saved on every removal, put back when the episode/film is added again; missing-episode rows show "Watched" / "Stopped at". |
| H2 | Watch history viewer (shows → episodes → dates, from/to times) | built, test | `PlayLog.kt` (`play-log.json`, fed by `Library.saveProgress`, sittings merged within 10 min); viewer `ui/WatchHistoryPage.kt` in Settings → Library → Watch history. |
| H3 | Watch profiles (my watch-through vs. a shared one) | research | Write-up only. |

## Torrents and storage
| # | Item | Status | Notes |
|---|---|---|---|
| T1 | Aggressive seeding setting | built, test | `aggressiveSeeding`: shares all cached (`AppSettings.sharesCache`), no ratio/time stop, 60 unchoke slots, no upload cap (`toSettingsPack`). |
| T2 | Show each torrent's source in Transfers; option to permanently seed only private-tracker torrents | built, test | Tracker host + Private/Public (`TorrentEngine.sourceOf`, `isPrivateHash`). `seedPrivateForever`: private torrents never stop/delete (SeedService, both). |
| T3 | Storage maximum: anything over the max that isn't downloaded should be deleted; things queued for download that nobody chose (screenshot) | built, test | Cause: every opened episode kept downloading (LOW in `startStream`, DEFAULT in `restoreSaved`/`prepareFile`/`downloadFiles`). Now `backgroundWanted`: pins + last episode (`TorrentStore.lastFile`, Keep seeding). Limit trims non-pinned files of pinned torrents (`dropFiles`). |
| T4 | Storage screen: separate total for explicit downloads vs. viewing cache; list to view/remove downloads | built, test | Totals + "Your downloads" list; remove = `TorrentEngine.removeDownload`. |
| T5 | Pure stream mode (no storage, delete after viewing, private-tracker warning, off by default) | built, test | `pureStream` (Settings → Storage). `TorrentEngine.afterViewing` on player close (both); no restore/prepare/warm-up/sharing; private kept with `seedPrivateForever`. |

## Settings and UI
| # | Item | Status | Notes |
|---|---|---|---|
| U1 | Settings save at once; Save button becomes Undo | built, test | `SettingsPage`: each change saves 0.6 s later (sliders/typing aren't applied every step), and on leaving. Undo puts back only the keys this page changed. New OMDb key refreshes titles once, on leaving. "Save your changes?" dialog gone. |
| U2 | Network settings in submenus; proxy options | built, test / research | Submenus via `Sub()` (`SettingsSections.kt`). Proxy: SOCKS5/HTTP, host, port, login; peers through it (default on); optional web requests (`WebProxy.kt`, ProxySelector, LAN/loopback direct). libtorrent `proxy_*` in `toSettingsPack`. Per device, not synced. Free-proxy list: research (R4). |
| U3 | Appearance settings in submenus | built, test | Theme & colours, Text & shapes, Motion & effects, Home screen, Library pages. |
| U4 | Finding-torrents settings in submenus | built, test | Sites, Jackett / Prowlarr, Results. |
| U5 | Player settings in submenus, subtitles moved in, anime submenu | built, test | Playback, Controls, Player look, Subtitles, Audio, Anime, Casting, Performance. "Subtitles & audio" left the home list; old links (`settings:subtitles`) open Player → Subtitles. |
| U6 | Preferred quality range | built, test | 2K dropped by the owner (misunderstanding). Choices 4K, 1080p, 720p, 576p, 480p (576p new). Release names with "1440p"/"2K" or a frame size ("1920x1080") are now read for scoring. |
| U7 | Dropdowns open on the same side as their option (screenshot) | built, test | `Dropdown` anchors the menu at the row's bottom-right. |
| U8 | Long setting descriptions: 2 lines, tap the left side to expand | built, test | `Description()` in `SettingsControls.kt`, used by `Toggle` and `Hint`. Short ones still toggle the switch. |
| U9 | Submenu buttons in Settings didn't match the other buttons | built, test | `NavRow` (`SettingsControls.kt`) now uses the Settings home card (Night, `aeroGloss(0.4f)`, border, r20), without the coloured icon. |
| U10 | Fewer Settings pages: new "Torrent options" (`TORRENT`, `TorrentSettings` in NetworkSettings.kt) holds Streaming & downloads, Seeding and Torrent search (Network & privacy stays a main page); Library & artwork is a submenu of Appearance; Watch history is its own main button | built, test | `SettingsSection.parent`/`asSub`/`home` (SettingsScreen.kt): old links (`settings:streaming`, `seeding`, `search`, `library`, desktop's Library/Search links) open the submenu on its parent page; the home list highlights the parent. `Sub` nests (open submenu is a path joined by `SUB_SEP`; Back goes up one level), used by Torrent search's submenus. Transfers and Storage stay on the main list. |
| U9 | Tomatometer / Metacritic misaligned with an OMDb key (screenshot) | built, test | Badges had different heights (emoji, score box). Fixed 36 dp height. |
| U11 | Search bar in Settings | built, test (2026-12-09) | `SettingsResults` in SettingsScreen.kt over generated `SettingsIndex.kt` (`scripts/settings-index.py`); opens the submenu via `SettingsJump`. |

## Branding and docs
| # | Item | Status | Notes |
|---|---|---|---|
| B1 | Title and icon in Syncopate Bold; better logo | built, test | Owner picked: all caps RIPTIDE, R in exact centre, old wave under it. Font Apache-2.0 (`res/font/syncopate_bold.ttf`, desktop `fonts/Syncopate-Bold.ttf`), `BrandFont` in each `ui/PlatformUi.kt`; used by `Wordmark`, `RiptideMark`, launch name. All launcher/TV/Windows/README images redrawn (beta via `scripts/make_beta_icons.py`). Also fixed: Windows window icon (`resources/icon.png`) was an old "TS" icon. |
| B2 | Rewrite README: lead with fast starts and the modified libtorrent4j, then the must-haves | done | Pushed (docs-only). |

## Workflow and token use
| # | Item | Status | Notes |
|---|---|---|---|
| D1 | AI docs in `docs/ai/` | done | PR #1–#2; reviewed and corrected 2026-12-08. |
| D2b | Wi-Fi-only fix (PR #3) | done | Confirmed by the 2026-12-06 log. |
| D2 | Change-aware CI (docs-only pushes skip Gradle) | built, test | PR #4. Check the next docs-only push skips the build. |
| D3 | Public log link (Diagnostics) | built, test | PR #5; ZIP bundle removed by the owner (upload is easier). Button row lined up with Copy; the link copies itself. |
| D4 | File index so files aren't opened to find code | done | `FILE_INDEX.md` from `scripts/file-index.sh`. |
| D5 | Fewer, bigger commits | done (rule) | PRs #1–#5 used ~100 one-file commits; now one commit per build. |
| D6 | Fewer files and lines overall | partly | Done (in the patch): `SettingsSections.kt` split into 3, `DetailsScreen.kt` into 2, show/anime rules shared (`VideoChoices`). Left: `TorrentEngine.kt` (1475), both `PlayerController.kt`s; merge duplicated app/desktop player code into `shared/` (ExoPlayer vs VLC: only the logic around the player can be shared). One area at a time. |
| D7 | Redaction eats "libtorrent 2.1.0.0" as an IP | built, test | Fixed in `PublicLogUploader`; the duplicate rules went with the ZIP. |
| D8 | `SOURCE: close … in 1796598488345ms` | built, test | Not logged when the source was never opened. |
| D9 | "performance warning: max outstanding…" fills Diagnostics twice a second (finished torrent) | built, test | Same warning logged at most every 30 s. The setting it complains about is already tuned for streaming (`Settings.kt`). |

## Research only (write-up, no code)
- R1 Full shader + LUT support — Android **built, test** (2026-12-08). Shader effects (CRT ×2, VHS, film grain, CAS sharpen ×2, Anime4K) **built, test** (2026-12-09). Rebuilt on shader files + import, NTSC effect, 480-line CRTs **built, test** (`app/VideoFx.kt`, More → Picture → Effect). colour presets (one RgbMatrix pass) + .cube LUT import, More → Picture panel, per show + Settings default. See `CURRENT_TASK.md`. Not yet: custom GLSL shaders (sharpen, Anime4K). Windows stays research.
- R2 Frame generation to a preferred frame rate (60 fps) — what it would take.
- R3 Watch profiles (H3) — **approved** (2026-12-08): build per `tasks/storage-history.md` "Watch profiles".
- R4 Suggested free proxies sorted by ping (U2).
- R5 Better background animations (was P15; `ui/Backdrops.kt`) — owner wants **replacements made by real artists, free to use (credits OK)**, with options shown **per background**. Must work exactly like the current ones. Ported 2026-12-08 (built, test): shaders in `shared/ui/shaders/`, wired in `ui/ShaderBackdrops.kt` (Android 13+ AGSL, PC SkSL; older Androids keep the Canvas ones). CI test `BackdropShaderTest` compiles every shader.

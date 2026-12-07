# Development Task Tracker

This is the master roadmap. Keep individual implementation sessions focused by copying one task and its acceptance criteria into `docs/ai/CURRENT_TASK.md`. Status values: `planned`, `in progress`, `blocked`, `done`, `deferred`. No task is marked done until verified.

## Bugs and fixes

### Anime and metadata
- [ ] Fix anime episode previews, including previews after rematching.
- [ ] Fix anime title matching/filtering: resolution-related information appears to be filtered incorrectly.
- [ ] Fix episode names and preview images that fail to load reliably; rematching currently appears to correct them. Screenshot reference exists.
- [ ] Fix anime resume UI incorrectly showing season/episode information.

### Windows
- [ ] Fix layout previews on Windows.
- [ ] Fix Cloudflare verification on Windows by completing the check in an in-app browser.

### Player and interface
- [ ] Investigate intermittent playback stutter, including fully downloaded episodes; network throughput is not the likely cause. Candidate Wi-Fi-only pause/resume race fix proposed in PR; verify on-device before marking resolved.
- [ ] Investigate 4K playback stutter.
- [ ] Investigate SIGABRT native crash when returning to Riptide during active playback; collect a diagnostic bundle from the affected device.
- [ ] Investigate playback framerate issues using the supplied log.
- [ ] Preserve subtitle selection/settings when switching apps and across player exits/re-entry.
- [ ] Investigate incorrect credits/next-episode detection (reported on Game of Thrones S01E03), especially after the player remains backgrounded; screenshot reference exists.
- [ ] Align play buttons with controls below when rendered beside the seek bar; screenshot reference exists.
- [ ] Correct dropdown direction so it opens on the same side as its associated option; screenshot reference exists.
- [ ] Correct Tomatometer and Metacritic score alignment when enabled with an OMDb key; screenshot reference exists.
- [ ] Correct wave seek-bar rendering: the played section behind the playhead should show only the wave, not the underlying bar.

## Player features

### Playback
- [ ] Add an option to skip opening sequences.
- [ ] Prioritise torrent index blocks so the file index is available before playback/read operations need it; avoid reloads that cause casting stutter.
- [ ] Investigate and plan full shader support.
- [ ] Investigate LUT configuration/support.
- [ ] Allow custom video settings per show, accessible from the player and show context menu.
- [ ] Add anime-only conditional player/subtitle settings in a dedicated player-settings submenu.

### Subtitles
- [ ] Automatically find subtitles and select/enable available torrent-embedded subtitles.
- [ ] Add subtitle preferences: prefer ASS, use supplied custom fonts, and preserve bold/italic styling.
- [ ] Improve subtitle edge controls, including thickness.
- [ ] Add additional anime language and subtitle options.
- [ ] Move subtitle settings into player settings.
- [ ] Persist subtitle selection and settings across player sessions and app switching.

### Player interface
- [ ] Close open player menus by tapping the video, without requiring the menu X.
- [ ] Make long setting descriptions expandable by tapping the left side; collapsed text should be limited to two lines.

## Watch history and profiles
- [ ] Preserve watch history and stopped playback seek points after all torrents for a title are removed.
- [ ] Add a watch-history viewer: show list expands to episode entries with watch date/time and episode start/end playback timestamps.
- [ ] Research multiple watch-through profiles with independent watched episodes and last-closed-episode seek points (e.g. solo viewing vs shared viewing). Suggest UI and implementation options; do not implement without approval.

## Torrent management and storage
- [ ] Add an aggressive seeding setting.
- [ ] Show torrent source/tracker in transfers.
- [ ] Add an option to permanently seed only torrents from private trackers.
- [ ] Revise maximum storage behavior: automatically delete not-yet-downloaded/unpinned content when over the configured limit; investigate why content is queued for download when nothing is explicitly marked for download. Screenshot reference exists.
- [ ] Show separate storage totals for explicitly downloaded torrents and viewing cache.
- [ ] Add a downloaded-content manager for browsing and removing explicitly downloaded torrents.
- [ ] Add opt-in Pure Stream Mode: disable storage options, stream on the fly, automatically delete leftover viewing data after playback, warn about private-tracker implications, and remain off by default.

## Settings and navigation
- [ ] Reorganise Network settings into submenus; add proxy configuration and investigate suggested free proxies sorted by device ping, with setup instructions.
- [ ] Reorganise Appearance settings into submenus.
- [ ] Reorganise torrent discovery/search settings into submenus.
- [ ] Reorganise Player settings into submenus, including subtitle settings and anime-specific settings.
- [ ] Replace the Save button with automatic persistence and an Undo/Revert action that restores the prior values.

## Visual design and branding
- [ ] Investigate better background animations (longer-term).
- [ ] Replace the app name font and improve the logo; visual direction will be supplied by the project owner.

## Documentation and development workflow
- [ ] Add one-tap diagnostic bundle export with app/device/version metadata, recent player/torrent events, verbose logs and retained crash reports; redact tracker URLs, passkeys, API tokens, torrent hashes and IP addresses. Android implementation is in beta and requires device validation.
- [ ] Rewrite README to foreground differentiators: fast stream startup, modified libtorrent4j branch, and core torrent-streaming capabilities.
- [ ] Improve AI-assisted development/commit workflow to reduce repeated context loading and token use.
- [ ] Maintain source-file maps and task-specific context documents; prefer reading only files relevant to the active task.
- [ ] Review build process for unnecessary file scanning and reduce build time where safely possible. Change-aware CI batching is implemented in `ai/ci-build-batching`; verify workflow behavior before marking complete.
- [ ] Reduce redundant files/code only where a measured maintenance benefit exists.

## Research only — approval required before implementation
- [ ] Full shader/LUT support: explain architecture, options, platform compatibility, performance costs and implementation scope. No changes until approved.
- [ ] Temporal frame generation: assess feasibility of reaching a preferred frame rate, including 60 FPS; explain technical requirements, compatibility and performance costs. No implementation or commits.
- [ ] Multiple watch profiles: provide UI and data-model proposals only.
- [ ] Proxy suggestions: assess free-proxy discovery, latency measurement, reliability, security and operational risks.

## External evidence / references to attach
- Screenshots: anime episode metadata/previews; player control alignment; dropdown direction; storage settings/queue behavior; score alignment; Game of Thrones S01E03 credits prompt.
- Playback/framerate log: to be supplied.
- Crash log: to be supplied.
- Logo/font direction: to be supplied.

## Status
All items above are newly captured from the supplied roadmap and have not yet been revalidated against current application behavior. Keep status unchecked until investigated or implemented.

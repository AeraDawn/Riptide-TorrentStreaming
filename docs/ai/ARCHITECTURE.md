# How things work

Flows that span several files. Where to find each file: `PROJECT_MAP.md`.

## Play a video
1. `TorrentEngine` adds/finds the torrent (resume data, saved DHT, remembered peers).
2. `TorrentStream` opens the file: it fetches the MP4 moov or MKV Cues by exact byte range first,
   sets piece deadlines ahead of the read point, and uses the forked libtorrent4j `requestBlocks` /
   `requestRange` to get exact blocks, so reads can start before a whole piece arrives (~4 s starts).
3. Android: ExoPlayer reads through `TorrentDataSource`. Windows: VLC reads from a local stream server.
4. An MKV whose index isn't revealed yet: the first seek waits for the index, then reloads the media
   (`seekWithIndex`). A read that later fails its piece check also reloads. Every reload rebuilds the
   track groups (this is what loses a chosen subtitle, see S1).
5. `Credits.startMs` (TheIntroDB) gives the credits time; reaching it marks the episode watched and
   shows/starts the next one. `PrepareAhead` can warm the next episode.

## Add a torrent → episodes with names
1. `Library.add` parses each file with `NameParser` (title, season, episode; anime "- 87" style).
2. It's matched to Cinemeta (`Metadata`); anime titles via AniList. Shows get `fetchEpisodes`, which
   maps anime absolute numbers onto seasons and writes episode name, summary and picture into the DB.
3. The show page reads names/pictures from the DB; `EpisodeGuide` gives the full list (missing episodes,
   anime absolute labels). If the listing fetch failed at match time, names stay blank — the wip patch
   fills them from the guide when the page opens.
4. `READER_VERSION`/`reparseEpisodes` re-reads old file names once when parsing improves.

## Anime numbering
Stored as season + episode (because metadata has seasons); shown, searched and matched by absolute
number via `EpisodeGuide.label` and `EpisodeFinder`. Anything that prints an episode label must use
`EpisodeGuide.label(video, media)`, never `video.label`.

## Search
`TorrentSearch` runs the user's sites (`SiteSearch`: Cardigann community definitions, Jackett/Prowlarr,
user-added) and parses results (`ResultParser`). `EpisodeFinder` builds queries for missing episodes,
decides packs vs singles and `plan()`s picks, scored by `ReleaseInfo.quality` and seeders.
Cloudflare passes come from an in-app browser on Android (`WebAccess`); Windows has none yet.

## Settings
One `AppSettings` model in `Settings.kt`, saved as JSON / platform prefs; every field has a default so
old settings load. The settings screen edits a draft and saves on Save (to become autosave + Undo).

## Storage
Viewing cache and user-chosen downloads (`DownloadPins`) share the torrent store; `storageLimitGb`
bounds it. Watch state lives on library videos; when torrents are removed it's lost — the wip patch adds
`WatchHistory` (JSON) to keep and restore it.

## Diagnostics
`VerboseLog` writes full + split logs (app/peers/torrent). `PublicLogUploader` uploads them redacted to
pastes.dev (fallbacks paste.rs, dpaste.com). Android also builds a redacted ZIP with the last crash report.

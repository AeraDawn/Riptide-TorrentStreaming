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
5. `Credits.startMs` (TheIntroDB) gives the credits time: the version closest to the file's length, else its
   other version if that fits, else the show's usual credits length; with none, a "Couldn't find where the
   credits start" card links to TheIntroDB. Reaching the credits marks the episode watched and shows/starts
   the next one. `PrepareAhead` can warm the next episode; `TorrentEngine.warmUp` connects a swarm from
   Home/Library/Details before Play.
6. If the swarm can't keep up and playback has been stuck for 60 s, the slow-swarm card offers "Buffer
   first" (`SlowSwarm`, Android only). Files over the storage limit play with a rolling window.

## Add a torrent → episodes with names
1. `Library.add` parses each file with `NameParser` (title, season, episode; anime "- 87" style).
2. It's matched to Cinemeta (`Metadata`); anime titles via AniList. Shows get `fetchEpisodes`, which
   maps anime absolute numbers onto seasons and writes episode name, summary and picture into the DB.
3. The show page reads names/pictures from the DB; `EpisodeGuide` gives the full list (missing episodes,
   anime absolute labels). If the listing fetch failed at match time, the page fills names from the guide.
4. `READER_VERSION`/`reparseEpisodes` re-reads old file names once when parsing improves.

## Anime numbering
Stored as season + episode (because metadata has seasons); shown, searched and matched by absolute
number via `EpisodeGuide.label` and `EpisodeFinder`. Anything that prints an episode label must use
`EpisodeGuide.label(video, media)`, never `video.label`.

## Search
`TorrentSearch` runs the user's sites (`SiteSearch`: Cardigann community definitions, Jackett/Prowlarr,
user-added) and parses results (`ResultParser`). `EpisodeFinder` builds queries for missing episodes,
decides packs vs singles and `plan()`s picks, scored by `ReleaseInfo.quality` and health
(`TorrentHealth`: seeders, speed needed vs given, live DHT/scrape for public results only, past speed).
Cloudflare passes come from an in-app browser on Android (`WebAccess`).

## Settings
One `AppSettings` model in `Settings.kt`, saved as JSON / platform prefs; every field has a default so
old settings load. The settings screen edits a draft and saves on Save (to become autosave + Undo).

## Storage
Viewing cache and user-chosen downloads (`DownloadPins`) share the torrent store; `storageLimitGb`
bounds it (files bigger than it stream with a rolling window). Watch state lives on library videos and is
kept in `WatchHistory` (JSON) when torrents are removed.

## Diagnostics
`VerboseLog` writes full + split logs (app/peers/torrent). `PublicLogUploader` uploads them redacted to
pastes.dev (fallbacks paste.rs, dpaste.com) from Diagnostics and the beta self-test; the link is copied.

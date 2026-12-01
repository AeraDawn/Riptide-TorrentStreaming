<p align="center">
  <img src="docs/icon.png" alt="Riptide icon" width="112">
  &nbsp;&nbsp;
  <img src="docs/logo.png" alt="Riptide" height="96">
</p>

<p align="center"><b>Stream torrents like a library, on Android, Android TV and Windows.</b></p>

> [!NOTE]
> **All of the code in this project was written by Claude, Anthropic's AI model.** The project
> owner directed the work, tested the builds and reported issues; Claude wrote and revised the
> code, build scripts and this README.

---

## Contents

- [Download](#download)
- [Features](#features)
- [Private trackers](#private-trackers)
- [How streaming works](#how-streaming-works)
- [Building](#building)
- [Versions and releases](#versions-and-releases)
- [Services it uses](#services-it-uses)
- [Known limits](#known-limits)

## Download

Every push builds a release automatically. Get the latest from the
[Releases page](../../releases/latest):

| File | For |
|---|---|
| `Riptide.apk` | Android phones, tablets and Android TV / Google TV (Android 7.0 or newer) |
| `Riptide-Setup.msi` | Windows installer |
| `Riptide-Windows-portable.zip` | Windows, no install needed |

## Features

**Streaming**
- Plays a video while it downloads: the pieces needed next are fetched first, and skipping
  moves the download to where you jumped.
- Starts where you left off, and gets the next episode ready near the end of the current one.
- Adds a seek index on the fly to MKV files that lack one, so skipping works in them too.

**Library**
- Torrents become shows and films with posters, summaries, episode lists, ratings and trailers,
  identified automatically from file names.
- Watched marks and resume points; a whole season can be marked at once.
- Episodes in several torrents show once, and duplicates can be removed (keeping season packs and
  watched copies).
- Reaching the end credits marks a video as watched (credit times from TheIntroDB).

**Player**
- Audio and subtitle tracks, speeds, fit/zoom, gestures for brightness, volume and seeking.
- Seek bar styles (Classic, Wave, Shimmer, Neon, Dots) and an opening animation.
- "Playing next episode in 5" countdown when the credits start (configurable).
- Subtitles: fully configurable colours, edges and background; full subtitles found online
  automatically when a video only has forced ones (OpenSubtitles, Podnapisi); subtitle files
  from the torrent or from your device.

**Casting**
- Chromecast and AirPlay. Videos a TV can't play are converted on the phone as they play, with
  subtitles burned in.
- The phone fades to a battery-friendly black screen while casting (time, progress and battery
  shown).
- The next-episode countdown and watched marks work while casting too.

**Torrent search**
- Searches the sites you add, with no Jackett or Prowlarr needed (both still supported).
- Sets a site up automatically from its address, with diagnostics when it can't.
- Reads results from almost any layout, seeders and leechers included; works with `.torrent`
  downloads (with your cookie) as well as magnets; filters to video only.

**Downloads and transfers**
- Download an episode, a season, a show or a film to keep; kept downloads can be exempt from the
  storage limit.
- Settings → Transfers lists everything downloading or seeding, live: speeds, totals, ratio,
  peers, pause and delete.
- Seeding to a ratio or time target, a storage limit that clears the least recently watched
  first, and lifetime totals.

**Sync**
- Watched state and resume points through Trakt, Simkl or Google Drive.
- The library's torrents through Google Drive, so they appear on every device.

**Look and feel**
- Many themes (Aero night is the default) with animated backgrounds you can mix and match:
  Glow, Aero sky, Retro grid, Northern lights, Deep sea, Rain, Lava lamp.
- On Android the app icon follows the theme's colours. Opaque buttons are on by default.
- A desktop layout on Windows.

## Private trackers

- **Private flag respected:** private torrents never use DHT, PEX or local peer discovery, and
  the app never adds trackers to them. Peers come only from the torrent's own trackers.
- **Tracker host list:** torrents announcing to hosts you list (for example `iptorrents.com`) get
  the same treatment even without the private flag. **Private-only mode** applies it to everything.
- **Passkeys stay private:** announce URLs are never shown in full, and passkeys are removed from
  the diagnostics log.
- **Cookies for search:** log in inside the app to get a site's cookie, or paste one (the app
  explains how).
- **Client identity:** the app identifies itself honestly as libtorrent. Check your tracker's
  allowed-client list; spoofing another client is usually against tracker rules.
- Use the tracker's `.torrent` file; private magnet links usually can't fetch metadata.

## How streaming works

| Part | What it does |
|---|---|
| `TorrentEngine` | One libtorrent session (libtorrent4j). Adds torrents with only the wanted files, applies private-tracker rules, seeding and the storage limit. |
| `TorrentStream` | Maps file positions to torrent pieces. Fetches the start and end of the file first (where containers keep their index), then keeps a read-ahead window of piece deadlines just ahead of playback. |
| `TorrentDataSource` | A Media3 `DataSource` that reads the partly downloaded file, waiting for pieces as needed. Serves the added MKV seek index when one is built. |
| `PlayerController` | ExoPlayer with the FFmpeg audio decoder for formats phones can't play (AC-3, E-AC-3, DTS, TrueHD). |
| `HlsTranscoder` | For casting: converts to H.264/AAC HLS on the phone as it plays, staying 1–3 minutes ahead of the TV. |
| `SeedService` | Foreground service that keeps downloads and seeding going in the background. |

On Windows the same engine runs with VLC (bundled) as the player and converter.

## Building

**Android**
1. Open the project in Android Studio (Ladybug or newer) and let Gradle sync.
2. `./gradlew assembleDebug`, or run it on a device.

**Windows**
1. JDK 17, then `./gradlew -p desktop packageMsi createDistributable`.
2. VLC 3.0.x goes in `desktop/resources/windows/vlc` (`libvlc.dll`, `libvlccore.dll` and `plugins`); the CI downloads it.

**CI** (`.github/workflows/build.yml`) builds the APK (signed with the repository's keystore secrets)
and the Windows installer and zip, then publishes a release. A newer push cancels older builds
still running, and only the 10 newest releases are kept.

## Versions and releases

Versions read `MAJOR.MINOR.BUILD`, for example `1.5.84`:
- `MAJOR.MINOR` comes from the [`VERSION`](VERSION) file: raise it for bigger releases.
- `BUILD` is the CI run number, so every build is unique and newer ones are always higher.

The version is shown at the bottom of the launch screen.

## Services it uses

| Service | For | Account needed |
|---|---|---|
| Cinemeta (Stremio) | Posters, details, episode lists | No |
| OMDb | Rotten Tomatoes scores | Free key (optional) |
| TheIntroDB | When the end credits start | No |
| OpenSubtitles (via Stremio's add-on), Podnapisi | Subtitles | No |
| OpenSubtitles API | More subtitles, matching by file hash | Free key (optional) |
| Trakt, Simkl, Google Drive | Sync | Your account |

## Known limits

- Video codec support depends on the device's hardware decoders (most phones handle H.264 and
  HEVC; some can't play 10-bit HEVC or AV1).
- Android 15 limits background downloading and seeding to about 6 hours a day.
- Credit times are only known for titles in TheIntroDB; elsewhere a video counts as watched near
  its end.
- There's no iOS or macOS version.

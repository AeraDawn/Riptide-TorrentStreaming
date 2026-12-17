<p align="center">
  <img src="docs/icon.png" alt="Riptide icon" width="112">
  &nbsp;&nbsp;
  <img src="docs/logo.png" alt="Riptide" height="96">
</p>

<p align="center"><b>Press play on a torrent and it starts in seconds.</b><br>
A torrent streaming app for Android and Android TV.</p>

> [!NOTE]
> **All of the code in this project was written by Claude, Anthropic's AI model.** The project
> owner directed the work, tested the builds and reported issues; Claude wrote and revised the
> code, build scripts and this README.

**Download:** [latest release](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases/latest) (`Riptide.apk`).
Install it on a phone, tablet or Android TV. Updates are offered inside the app.

## Fast starts and seeks

A well-seeded torrent usually starts playing in **about 4 seconds**. Seeks and resumes land just as fast.

Most torrent streamers wait for whole pieces (4–32 MB each) before the player gets a byte.
Riptide asks peers for only the exact bytes the player needs next:

- **A modified libtorrent4j.** [Libtorrent4j-block-request](https://github.com/AeraDawn/Libtorrent4j-block-request)
  adds native calls to libtorrent to request single 16 KB blocks or an exact byte range, and to keep
  chosen pieces for those requests only. Standard libtorrent only lets an app prioritise whole pieces.
- **Header and index first.** A video's header and seek index (often at the end of the file) are fetched
  as exact byte ranges, so the player can start and seek without waiting for whole pieces.
- **Kick-start on every start, resume and seek.** Everything else waits while the bytes from the play
  position to the end of that piece come in from all peers. Then the next pieces up to the read-ahead
  point, then normal downloading.
- **Read-ahead that follows you.** The bytes just ahead of the play position always come first.

It's ordinary BitTorrent on the wire: no client spoofing, and private-tracker rules are respected.

## What it does

- **Built-in player:** plays while downloading, with wide audio support (AC-3, E-AC-3, DTS, TrueHD),
  gestures, and a player settings panel.
- **Picture:** colour looks and your own `.cube` LUTs, plus video effects (CRT, NTSC, VHS, film grain,
  sharpen, Anime4K upscaling). Import your own mpv or libretro `.glsl` shaders.
- **Library:** torrents are sorted into shows, anime and films with posters, episode pictures, watched
  state and resume points. Show pages have Content, Cast and Related tabs.
- **Search and browse:** quick title search with posters, and browsing by genre, rating, decade, popular
  or newest.
- **Next episode:** marks episodes watched at the end credits and counts down to the next one.
- **Torrent search:** searches the sites and private trackers you add, with no Jackett or Prowlarr needed
  (both are supported if you use them). Sites come from the community list of Prowlarr definitions, or
  you add your own. Finds missing episodes of long shows in one go and can filter by year.
- **Subtitles:** embedded, from the torrent, from a file, or searched online. Picks full subtitles over
  signs-and-songs tracks, and you can use your own subtitle font.
- **Casting:** Chromecast and AirPlay. Files the TV can't play are converted on the fly, with subtitles burned in.
- **Private trackers:** respects the private flag, hides passkeys, seeds to a ratio or time target.
- **Downloads and storage:** keep episodes, seasons or films offline, with a storage limit and seeding rules.
- **Sync and backup:** library and settings through Google Drive; watch history through Trakt, Simkl or
  Drive; or export everything to a file.
- **Looks:** themes (Galaxy by default), home-screen and player layouts, animated backgrounds, and a
  search bar in Settings.

## Stable and beta

- **Stable** (`main` branch): "Riptide x.y" releases, Android only. Built without tests or the self-test.
- **Beta** (`Riptide-Beta` branch): the newest changes, as **Pre-release** "Riptide Beta N-MM-DD-YYYY" on the
  [releases page](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases). The beta installs alongside
  the stable app, shows a **B** on its icon, and updates only to newer betas. The Windows app
  (`.msi` or portable `.zip`) is available from beta releases only.

## Building

```bash
./gradlew assembleDebug        # Android (JDK 17)
```

Each push to `main` makes a stable release. Versions are `MAJOR.MINOR`, counted from [`VERSION`](VERSION).

## Use responsibly

Riptide is a general-purpose BitTorrent client. It comes with no content and no torrent sites
besides the Internet Archive. You're responsible for what you download and share, and for
following the rules of any tracker you use.

## License

Riptide is free and open-source software, licensed under the
[GNU General Public License v3.0](LICENSE). It will stay free and open source.

## Third-party software

| Component | Licence |
|---|---|
| [libtorrent](https://libtorrent.org) | BSD-3-Clause |
| [libtorrent4j](https://github.com/aldenml/libtorrent4j), via [Libtorrent4j-block-request](https://github.com/AeraDawn/Libtorrent4j-block-request) | MIT |
| [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media) | Apache-2.0 |
| [Jellyfin Media3 FFmpeg decoder](https://github.com/jellyfin/jellyfin-androidx-media) (with [FFmpeg](https://ffmpeg.org)) | GPL-3.0 |
| Video effect shaders: crt-lottes, zfast_crt, FidelityFX CAS, Anime4K | Public domain, GPL-2.0-or-later, MIT, MIT |
| Jetpack Compose, Kotlin, Coil, Syncopate font | Apache-2.0 |
| Google Play services (Cast, Sign-In) | Proprietary; see the notice |

Full list (background shaders, the Windows beta's VLC and vlcj), online services used, and the Google
Play services notice: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

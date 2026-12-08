<p align="center">
  <img src="docs/icon.png" alt="Riptide icon" width="112">
  &nbsp;&nbsp;
  <img src="docs/logo.png" alt="Riptide" height="96">
</p>

<p align="center"><b>Press play on a torrent and it starts in seconds.</b><br>
A torrent streaming app for Android, Android TV and Windows.</p>

> [!NOTE]
> **All of the code in this project was written by Claude, Anthropic's AI model.** The project
> owner directed the work, tested the builds and reported issues; Claude wrote and revised the
> code, build scripts and this README.

Downloads: [latest release](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases/latest) (`.apk` for Android, `.msi` or portable `.zip` for Windows).

## Fast starts

A well-seeded torrent usually starts playing in **about 4 seconds**, and seeking lands just as fast.

Most torrent streamers wait for whole pieces (often 4–16 MB each) before the player gets a byte.
Riptide asks peers for only the exact bytes the player needs next:

- **A modified libtorrent4j.** [Libtorrent4j-block-request](https://github.com/AeraDawn/Libtorrent4j-block-request)
  adds two native calls to libtorrent: request single 16 KB blocks, and request an exact byte range.
  Standard libtorrent only lets an app prioritise whole pieces.
- **Exact-range index fetch.** A video's seek index (often at the end of the file) is fetched as an exact
  byte range instead of whole pieces, so playback doesn't wait on it and seeking works soon after.
- **Read-ahead that follows you.** The bytes just ahead of the play position are fetched first; seeking
  moves that window.

It's ordinary BitTorrent on the wire: no client spoofing, and private-tracker rules are respected.

## The essentials

- **Built-in player:** plays while downloading, with wide audio support (AC-3, DTS, TrueHD) and subtitles.
- **Library:** torrents are sorted into shows and films with posters, episode lists, watched state and resume points.
- **Next episode:** marks episodes watched at the end credits and counts down to the next one.
- **Torrent search:** searches the sites and private trackers you add, with no Jackett or Prowlarr to install.
  Sites come from the community list of Prowlarr definitions, or you add your own.
- **Subtitles:** embedded, from the torrent, from a file, or searched online.
- **Casting:** Chromecast and AirPlay. Files the TV can't play are converted on the fly, with subtitles burned in.
- **Private trackers:** respects the private flag, hides passkeys, seeds to a ratio or time target.
- **Downloads and storage:** keep episodes, seasons or films offline, with a storage limit and seeding rules.
- **Sync and backup:** library and settings through Google Drive; watch history through Trakt, Simkl or Drive;
  or export everything to a file.
- **Looks:** themes, player and home-screen layouts, and optional animated backgrounds.

## Beta

The newest changes appear on the [releases page](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases)
first, as **Pre-release** "Riptide Beta N" (`Riptide-Beta.apk`, `Riptide-Beta-Setup.msi`). The beta installs
alongside the stable app, shows a **B** on its icon, and updates only to newer betas.

## Building

```bash
./gradlew assembleDebug                               # Android
./gradlew -p desktop packageMsi createDistributable   # Windows (JDK 17; VLC in desktop/resources/windows/vlc)
```

Each push builds a release. Versions are `MAJOR.MINOR.BUILD`, with `MAJOR.MINOR` set in [`VERSION`](VERSION).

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
| [VLC / libVLC](https://www.videolan.org/vlc/) (Windows player and converter) | LGPL-2.1-or-later; plugins GPL-2.0-or-later |
| [vlcj](https://github.com/caprica/vlcj) | GPL-3.0 |
| [libtorrent](https://libtorrent.org) | BSD-3-Clause |
| [libtorrent4j](https://github.com/aldenml/libtorrent4j), via [Libtorrent4j-block-request](https://github.com/AeraDawn/Libtorrent4j-block-request) | MIT |
| [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media) | Apache-2.0 |
| [Jellyfin Media3 FFmpeg decoder](https://github.com/jellyfin/jellyfin-androidx-media) (with [FFmpeg](https://ffmpeg.org)) | GPL-3.0 |
| Jetpack Compose, Compose Multiplatform, Kotlin, Coil, JmDNS, Syncopate font | Apache-2.0 |
| Google Play services (Cast, Sign-In) | Proprietary; see the notice |

Full list, online services used, and the Google Play services notice:
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The Windows release includes VLC's licence
files.

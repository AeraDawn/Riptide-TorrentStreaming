<p align="center">
  <img src="docs/icon.png" alt="Riptide icon" width="112">
  &nbsp;&nbsp;
  <img src="docs/logo.png" alt="Riptide" height="96">
</p>

<p align="center">A torrent streaming app for Android, Android TV and Windows.</p>

> [!NOTE]
> **All of the code in this project was written by Claude, Anthropic's AI model.** The project
> owner directed the work, tested the builds and reported issues; Claude wrote and revised the
> code, build scripts and this README.

Downloads: [latest release](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases/latest) (`.apk` for Android, `.msi` or portable `.zip` for Windows).

Beta: the newest changes, before they reach the stable app, are on the
[releases page](https://github.com/AeraDawn/Riptide-TorrentStreaming/releases) as **Pre-release** "Riptide Beta N"
(`Riptide-Beta.apk`, `Riptide-Beta-Setup.msi`). The beta installs alongside the stable app, shows a **B** on its
icon, and updates only to newer betas.

## Features

- **Library:** torrents are organised into shows and films with posters, episode lists, watched state and resume points.
- **Torrent search:** searches sites and private trackers you add yourself, no Jackett or Prowlarr needed.
- **Google Drive sync:** library torrents and settings are stored in your Drive, so everything carries over to other devices.
- **Watch sync:** Trakt, Simkl or Google Drive.
- **Backup:** export the library, settings and watch history to a file, and restore it anywhere.
- **Built-in player:** plays while downloading, with seeking, wide audio format support (AC-3, DTS, TrueHD) and subtitles.
- **Subtitles:** embedded, from the torrent, from a file, or searched online.
- **Casting:** Chromecast and AirPlay; files the TV can't play are converted on the fly, with subtitles burned in.
- **Next episode:** marks episodes watched at the end credits and counts down to the next one.
- **Private trackers:** respects the private flag, hides passkeys, seeds to a ratio or time target.
- **Downloads:** keep episodes, seasons or films offline; Transfers shows everything downloading or seeding.
- **Themes:** several, with optional animated backgrounds.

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
| [libtorrent4j](https://github.com/aldenml/libtorrent4j) | MIT |
| [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media) | Apache-2.0 |
| [Jellyfin Media3 FFmpeg decoder](https://github.com/jellyfin/jellyfin-androidx-media) (with [FFmpeg](https://ffmpeg.org)) | GPL-3.0 |
| Jetpack Compose, Compose Multiplatform, Kotlin, Coil, JmDNS | Apache-2.0 |
| Google Play services (Cast, Sign-In) | Proprietary; see the notice |

Full list, online services used, and the Google Play services notice:
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The Windows release includes VLC's licence
files.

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

Downloads: [latest release](../../releases/latest) (`.apk` for Android, `.msi` or portable `.zip` for Windows).

## Features

- **Library:** torrents are organised into shows and films with posters, episode lists, watched state and resume points.
- **Torrent search:** searches sites and private trackers you add yourself, no Jackett or Prowlarr needed.
- **Google Drive sync:** library torrents are stored in your Drive, so the library carries over to other devices.
- **Watch sync:** Trakt, Simkl or Google Drive.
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

Uses libtorrent, Media3/ExoPlayer, VLC (Windows), Cinemeta, TheIntroDB, OpenSubtitles and Podnapisi.

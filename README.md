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

<p align="center">
  <a href="../../releases/latest"><b>⬇ Download the latest release</b></a>
  &nbsp;·&nbsp; Android (.apk) &nbsp;·&nbsp; Windows (.msi / portable .zip)
</p>

---

## Why Riptide

### 📚 A real library, not a file list
Add a torrent and it becomes a show or a film: posters, episodes, ratings, trailers, watched
marks and "continue watching". Duplicates fold into one.

### 🔎 Search your own sources
Add any torrent site or private tracker and search them all from the app. **No Jackett, no
Prowlarr**: set-up is automatic, with cookies for logged-in sites.

### ☁️ Your library on every device
Library torrents sync to **your Google Drive**. Install Riptide on a new phone or PC and
everything is there. Watched state syncs through Trakt, Simkl or Drive.

### ▶️ Built-in player that plays as it downloads
Starts in seconds, skips anywhere, and plays nearly every format, including AC-3, DTS and
TrueHD audio. Subtitles found online automatically.

### 📺 Casts to almost any TV
Chromecast and AirPlay. If a TV can't play a file, **the phone converts it live**, subtitles
burned in.

### ⏭️ Binge-ready
Picks up where you left off, marks episodes watched when the credits roll, and counts down to
the next one, on the phone or the TV.

---

## Also

- **Private-tracker friendly:** respects the private flag, keeps passkeys hidden, seeds to your ratio.
- **Downloads and seeding:** keep episodes or whole seasons offline; a live Transfers screen shows everything.
- **Themes:** lots of them, with animated backgrounds; the app icon follows your theme.

## Build it

```bash
./gradlew assembleDebug                               # Android
./gradlew -p desktop packageMsi createDistributable   # Windows (JDK 17, VLC in desktop/resources/windows/vlc)
```

Every push builds and publishes a release (versions are `MAJOR.MINOR.BUILD`; set
`MAJOR.MINOR` in [`VERSION`](VERSION)).

<sub>Uses libtorrent, Media3/ExoPlayer, VLC (Windows), Cinemeta, TheIntroDB, OpenSubtitles and Podnapisi.</sub>

# TorrentStream (Android)

Stream video/audio from torrents while they download. Built on libtorrent (via libtorrent4j) and Media3/ExoPlayer, UI in Jetpack Compose. Android 7.0+.

## Build
1. Open this folder in Android Studio (Ladybug or newer), let Gradle sync.
2. Run on a device, or `./gradlew assembleDebug` → `app/build/outputs/apk/debug/`.

## How streaming works
- `TorrentEngine` runs one libtorrent session. Only the file you choose is downloaded (other files are set to "ignore"), in sequential order.
- `TorrentStream` maps byte positions in the file to torrent pieces. When a read lands in a new piece, the next ~16 MB get piece deadlines, so peers send those first. The first and last pieces are requested up front because MP4/MKV keep their index there.
- `TorrentDataSource` is a Media3 `DataSource` that reads straight from the partly downloaded file and waits until a needed piece has arrived. When you seek, the readahead window moves to the new spot.

## Private trackers (IPTorrents etc.)
- **Private flag respected:** for torrents marked `private`, libtorrent never uses DHT, PEX or Local Peer Discovery, and the app never adds trackers. Peers come only from the torrent's own announce URLs, which carry your passkey.
- **Tracker host list** (Settings): torrents announcing to any listed host (e.g. `iptorrents.com`) also get DISABLE_DHT/LSD/PEX, even if the private flag is missing.
- **Private-only mode:** turns DHT and LSD off for the whole session and restricts every torrent.
- **Seeding/ratio:** with "Keep seeding" on (the default), a foreground service finishes downloading the chosen file and keeps seeding until it hits your ratio target or seed-time target. Torrents and upload totals are saved, so seeding picks up again after a restart. Note that Android 15 limits this kind of background service to about 6 hours a day.
- **Connectable:** set a fixed listen port, then turn on UPnP or forward that port on your router.
- **Encryption:** prefer / require / off.
- **Client whitelists:** the app identifies itself honestly as libtorrent. Many private trackers only allow approved clients, so check your tracker's list before using it. Spoofing an approved client's ID is usually a bannable offence, so the app doesn't offer it.
- Use the `.torrent` file from the tracker; private-tracker magnet links usually can't fetch metadata.
- The UI shows only tracker hostnames, never full announce URLs, so your passkey isn't shown on screen.

## Known limits
- Codec support depends on the device (for example, HEVC, AC-3/DTS audio or some AVI files may not play). Adding Media3's FFmpeg extension would fix the audio cases.
- No subtitles picker, multi-torrent manager UI, or download-to-keep option yet.
- Files are stored in the app's external files dir (`Android/data/com.example.torrentstream/files/downloads`). "Clear downloads" deletes all of them.

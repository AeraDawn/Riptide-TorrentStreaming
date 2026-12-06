# Task Context: Playback

## Start here
- Android: `app/src/main/java/io/github/aeradawn/riptide/PlayerController.kt`, `TorrentDataSource.kt`
- Windows: `desktop/src/main/kotlin/io/github/aeradawn/riptide/PlayerController.kt`, `player/Vlc.kt`
- Shared controls/UI: inspect shared player UI and control components by symbol search.

## Related areas
- Torrent stream: shared `TorrentStream.kt`, `TorrentEngine.kt`
- Subtitles: platform `SubtitleSearch.kt` and shared `ExternalSubtitles.kt` (verify current ownership)
- Casting: shared `CastManager.kt`, `StreamServer.kt`
- Settings: shared `Settings.kt`

## Inspect for a task
Trace the behavior from UI event to player API and torrent data source. Identify Android and desktop equivalents; inspect lifecycle callbacks and state persistence where relevant.

## Regression checklist
- Start, pause, resume, seek and end playback.
- Background/foreground and app switching.
- Casting and local serving.
- Episode transitions and credits detection.
- Subtitle selection and persistence.
- High-resolution playback and frame pacing.
- Player cleanup without losing required history or resume state.

## Guardrails
Do not assume Media3 and VLC expose identical capabilities. Keep platform integrations separate unless a narrow shared abstraction is justified. Avoid broad edits to large player controllers.

# Task Context: Subtitles

## Start here
- Android subtitle search/selection: `app/src/main/java/io/github/aeradawn/riptide/SubtitleSearch.kt`
- Android subtitle files: `app/src/main/java/io/github/aeradawn/riptide/ExternalSubtitles.kt`; libass: `app/.../AssSupport.kt`; Windows: VLC in `desktop/.../PlayerController.kt`
- Player controllers: Android and desktop `PlayerController.kt`
- Settings model: shared `Settings.kt`

## Inspect for a task
Trace embedded subtitle discovery, external subtitle search, track selection, renderer/player configuration, settings persistence and player lifecycle. Confirm which parts are platform-specific.

## Regression checklist
- Embedded torrent subtitles are detected and selected when appropriate.
- Manual track selection remains available.
- Selection/settings persist after app switching and player exit/re-entry.
- ASS styling, bold/italic and supplied fonts behave as intended.
- Subtitle edge/outline settings work.
- Anime language preferences do not unintentionally affect non-anime playback.
- Android and Windows behavior is tested separately.

## Guardrails
Do not assume subtitle format/rendering support is identical between Media3 and VLC. Avoid storing transient player track IDs as durable preferences unless the implementation maps them safely across sessions.

## Findings (2026-12-04)
- Android selection is `TrackSelectionOverride(group.mediaTrackGroup, index)` in
  `PlayerController.select`. Every `player.setMediaSource` (`seekWithIndex`, bad-read reload,
  `addSubtitles`) creates new track groups, so the override no longer matches and ExoPlayer falls back
  to its default pick. Nothing records the choice per video (only added subtitle *files* are saved,
  `ExternalSubtitles.save`). `onStop` only pauses, so the loss on app switch is most likely a reload
  happening around it. Fix idea: save {embedded/external, language, label, off} per hash:index and
  reapply in `onTracksChanged`; same for VLC on Windows.
- Auto subtitles already exist on Android (`autoFindSubtitles`: torrent files first, then online) but only
  when the video has no full track in the preferred language.

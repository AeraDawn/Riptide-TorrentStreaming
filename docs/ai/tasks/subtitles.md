# Task Context: Subtitles

## Start here
- Android subtitle search/selection: `app/src/main/java/io/github/aeradawn/riptide/SubtitleSearch.kt`
- Shared external subtitle handling: `shared/src/main/kotlin/io/github/aeradawn/riptide/ExternalSubtitles.kt`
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

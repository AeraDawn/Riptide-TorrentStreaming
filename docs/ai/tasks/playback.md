# Task Context: Playback

## Start here
- Android: `app/src/main/java/io/github/aeradawn/riptide/PlayerController.kt`, `TorrentDataSource.kt`
- Windows: `desktop/src/main/kotlin/io/github/aeradawn/riptide/PlayerController.kt`, `player/Vlc.kt`
- Shared controls/UI: inspect shared player UI and control components by symbol search.

## Related areas
- Torrent stream: shared `TorrentStream.kt`, `TorrentEngine.kt`
- Subtitles: Android `SubtitleSearch.kt`, `ExternalSubtitles.kt`, `AssSupport.kt`
- Casting: `cast/CastManager.kt`, `cast/StreamServer.kt` in each app; Android `transcode/`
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

## Findings (2026-12-08)
- Credits (P6): `Credits.startMs` asks TheIntroDB with the current duration, takes the earliest credits
  segment, and accepts any time past half the duration (`plausible`). Duration comes from
  `durationNow()` (player, TV while casting, or last known), which can be stale.
- Cast skipping (P7): check whether reaching credits (`checkCredits` → `startCastUpNext`) and the end of
  the video both advance to the next episode.
- Button alignment (P9, screenshot): top row rewind/play/forward vs. bottom row subtitles/aspect/more —
  the play button is wider, pushing forward-10 out of line. Fixed-width slots for both rows.

## Research notes (no code until approved)
- **Shaders / LUTs (R1).** Android: Media3 `effect` module (`ExoPlayer.setVideoEffects`) runs GLSL
  shaders and has `SingleColorLut` for .cube LUTs; costs a GPU pass per frame and can't be used with the
  hardware video overlay path, so 4K on weak phones may drop frames. Anime upscalers (Anime4K) are GLSL
  and could be ported as effects. Windows: VLC has no user shader hook; options are libplacebo via
  mpv (switching player) or VLC video filters (limited). Plan: Android first, a "Picture" menu with
  presets + LUT file import, per-show setting (P13).
- **Frame generation (R2).** Real-time motion interpolation (like SVP/RIFE) needs optical flow per
  frame. On phones: only possible as a GPU shader with simple block-matching, at 1080p max, high battery
  cost, artifacts on anime line art. Some phones do it in hardware (MEMC) for their own players only.
  Windows: practical route is mpv + SVP or VapourSynth RIFE (needs a decent GPU). Recommendation: not
  worth it on Android; maybe later as an optional Windows feature if the player moves to mpv.

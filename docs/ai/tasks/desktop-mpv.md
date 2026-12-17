# W3: Linux desktop build, then mpv as the desktop player (research)

Status: research, write-up only, no code until the owner approves. Written 2026-12-17.

## Why
- Windows lags Android on the player: no Picture panel (looks, LUTs, effects, shaders), no subtitle font,
  no online subtitles, no credits countdown (parity check 2026-12-17, W2 in `TASKS.md`).
- VLC (vlcj 4.7.3) hands frames to the CPU (`CallbackVideoSurface`, RV32 → Compose bitmap in desktop
  `PlayerController` ~192-240): no GPU shaders possible, a full-frame copy per 4K frame.
- mpv does what's missing: `--glsl-shaders` (our files are already mpv `//!HOOK`, `shared/ShaderFiles.kt`),
  `--lut` (.cube), `--sub-font`, libass ASS with a real on/off, HDR tone-mapping, better seeking.
  App is GPL-3, so a GPL libmpv build is fine.
- A Linux build lets the AI run the desktop app itself: the workspace has Xvfb, Mesa GL and ffmpeg.
  Maven is blocked there, so CI builds a Linux portable zip and the AI downloads it with `gh` (GitHub works).

## Video output choice (mpv)
1. mpv software render API → same CPU copy as today. No shaders/LUT/HDR. Not worth it alone.
2. **mpv `--wid` into a native child window (GPU, everything works); player controls in a transparent
   undecorated window on top** (Compose can't draw over a native window). Recommended. Care: focus, resize,
   full screen, moving the window, DPI.
3. mpv OpenGL render API into a texture Compose shows. Cleanest, but skiko uses Direct3D on Windows and
   doesn't expose its GL context. Fragile; not recommended.
Wayland can't embed by `--wid`: Linux build runs under X11/XWayland.

## Steps (each its own build)
1. **Linux desktop build in CI**, still VLC. Linux versions of the Windows-only parts: `NativeLibs` (.so;
   `libtorrent4j-linux` already used by CI tests), `Dpapi` (keyring or user-only file), `Platform` (folders),
   `search/Cdp` (Chrome/Chromium on Linux), `Updater` (off or zip), `player/Vlc` (system VLC), packaging in
   `desktop/build.gradle.kts` + `.github/workflows/beta.yml`. AI tests: app starts, every screen, parity
   screenshots, local video plays.
2. **mpv player**, one code path for both systems (only the window handle differs): small JNA binding to
   libmpv's C API (~20 calls: create, set_option, command, get/set_property, observe_property, wait_event,
   stream_cb). Feed mpv straight from the torrent with `mpv_stream_cb_add_ro` (like Android's
   `TorrentDataSource`) instead of `StreamServer` HTTP; the exact-range index fetch and kick-start logic stay
   in `TorrentStream`. Keep startup ~4 s. Rewrite desktop `PlayerController` (838 lines) and `ui/PlayerUi`
   around it; controls window. VLC stays as a fallback setting. Tested on Linux here first.
3. **Windows switch-over** (owner tests on the PC): libmpv DLL bundled (~30-100 MB),
   new `Riptide-update-mpv.zip` next to the VLC one; VLC fallback kept for 1-2 builds.
4. **Parity:** Picture panel (looks via `--lut`/matrix, imported LUTs, effects/shaders via `--glsl-shaders`),
   subtitle font, styled ASS toggle, then credits countdown and online subtitles (both mostly shared logic).
5. **Casting** converts with VLC today (`cast/VlcConverter`): stays on VLC at first; later ffmpeg, then VLC goes.

## Risks
- Several builds of work; the desktop player is mostly rewritten.
- The two-window overlay is the riskiest part and behaves differently on Windows and X11: Windows needs
  the owner's testing.
- Torrent streaming can't be tested from the AI workspace (peers, Prowlarr/Jackett, metadata sites blocked):
  only UI and local-file playback there.
- Bigger download while both VLC and mpv ship.
- A third platform to keep working (Linux).

# Third-party notices

Riptide is licensed under the GNU General Public License v3.0 (see [LICENSE](LICENSE)). It
includes or links to the software below, each under its own licence. Licence texts are available
at the links given; the full GPL-3.0 text is in [LICENSE](LICENSE).

## Bundled software

| Component | Used for | Licence | Source |
|---|---|---|---|
| libtorrent | Torrent engine | BSD-3-Clause | https://github.com/arvidn/libtorrent |
| libtorrent4j | Java bindings for libtorrent | MIT | https://github.com/aldenml/libtorrent4j |
| AndroidX Media3 (ExoPlayer) | Video player (Android) | Apache-2.0 | https://github.com/androidx/media |
| Jellyfin Media3 FFmpeg decoder | AC-3, E-AC-3, DTS, TrueHD audio (Android) | GPL-3.0 | https://github.com/jellyfin/jellyfin-androidx-media |
| FFmpeg (in the decoder above) | Audio decoding | GPL-3.0 as built by Jellyfin | https://ffmpeg.org |
| VLC media player / libVLC 3.0 | Player and converter (Windows) | LGPL-2.1-or-later (libVLC); plugins GPL-2.0-or-later or LGPL | https://code.videolan.org/videolan/vlc |
| vlcj | Java bindings for libVLC (Windows) | GPL-3.0 | https://github.com/caprica/vlcj |
| Jetpack Compose and other AndroidX libraries | User interface (Android) | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Compose Multiplatform | User interface (Windows) | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform |
| Kotlin standard library, kotlinx.coroutines | Language runtime | Apache-2.0 | https://github.com/JetBrains/kotlin |
| Coil | Image loading | Apache-2.0 | https://github.com/coil-kt/coil |
| JmDNS | Finding TVs on the network (Windows) | Apache-2.0 | https://github.com/jmdns/jmdns |
| Syncopate Bold (font, by Astigmatic) | The app's name and logo | Apache-2.0 | https://fonts.google.com/specimen/Syncopate |
| JNA | Native access (Windows) | Apache-2.0 or LGPL-2.1 | https://github.com/java-native-access/jna |
| JSON-java | JSON (Windows) | Public domain | https://github.com/stleary/JSON-java |
| Google Play services (Cast framework, Sign-In) | Chromecast and Google Drive (Android) | Proprietary, Android Software Development Kit terms | https://developers.google.com/android/guides/overview |

### Background shaders

The animated backgrounds on Android 13+ and Windows are ported from these shaders (code in
`shared/…/ui/shaders/`; each file says what was changed).

| Background | Shader, author | Licence | Source |
|---|---|---|---|
| Vaporwave | "another synthwave sunset thing", stduhpf | No licence stated; the author allows commercial use as long as it isn't sold as someone else's work (comment on the shader page, 2026-07-20). Credited here as stduhpf's work. | https://www.shadertoy.com (search the title) |
| Frutiger Aero | Floating Bubbles, PmkExpert | MIT | https://godotshaders.com/shader/floating-bubbles/ |
| Northern lights | Aurora Borealis, miskatonicstudio | CC0 (godotshaders.com default) | https://godotshaders.com/shader/aurora-borealis/ |
| Monsoon (rain) | Rain and Snow with Parallax Effect, Brian Smith (steampunkdemon) | MIT | https://godotshaders.com/shader/rain-and-snow-with-parallax-scrolling-effect/ |
| Monsoon (clouds), Deep sea, Tropical island (sea), Glow blobs | Paper Shaders: Warp, Water, God Rays, Mesh Gradient | Apache-2.0 | https://github.com/paper-design/shaders |
| Deep space | Star Nest, Pablo Roman Andrioli (Kali) | MIT | https://www.shadertoy.com/view/XlfGRj |
| Lava lamp | Own code, after the idea of 2d Lava Lamp by Dan3008 | CC0 (idea only) | https://godotshaders.com/shader/2d-lava-lamp/ |

### Video effect shaders

The player's effects on Android (More → Picture → Effect) use these shaders. They are files in
`app/src/main/assets/shaders/`, kept as their authors wrote them with their licence headers (CAS was ported
to that format); Riptide sets parameters at run time. VHS tape, Film grain and NTSC are Riptide's own.

| Effect | Shader, author | Licence | Source |
|---|---|---|---|
| CRT · arcade | crt-lottes, Timothy Lottes | Public domain | https://github.com/libretro/glsl-shaders (crt/shaders/crt-lottes.glsl) |
| CRT · TV | zfast_crt, Greg Hogan (SoltanGris42) | GPL-2.0-or-later (used under GPL-3.0) | https://github.com/libretro/glsl-shaders (crt/shaders/zfast_crt.glsl) |
| Sharpen, Sharpen more | FidelityFX CAS, AMD (ported to `cas.glsl`) | MIT (below) | https://github.com/GPUOpen-Effects/FidelityFX-CAS |
| Anime4K | Anime4K Restore CNN (S) and Upscale CNN x2 (S), bloc97 | MIT (licence text at the top of each file) | https://github.com/bloc97/Anime4K |

FidelityFX CAS licence:

```
Copyright (c) 2020 Advanced Micro Devices, Inc. All rights reserved.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.  IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

The Windows release ships VLC's own `COPYING.txt` and notices in its `vlc` folder. VLC's source
code is available from VideoLAN at the address above (version 3.0.21 is the one bundled).

### Google Play services

Chromecast support and Google Drive sign-in on Android use Google Play services, which are not
open source. As the copyright holder of Riptide's own code, the project grants this additional
permission under section 7 of the GPL-3.0:

> If you modify this program, or any covered work, by linking or combining it with Google Play
> services (or a modified version of them), containing parts covered by the terms of the Android
> Software Development Kit License, the licensors of this program grant you additional permission
> to convey the resulting work.

This permission covers Riptide's own code only.

## Online services

Riptide talks to these services at the user's request. None of them is affiliated with Riptide.

| Service | Used for | Notes |
|---|---|---|
| Cinemeta (Stremio) | Posters, details, episode lists | Public add-on API run by Stremio |
| OpenSubtitles add-on (Stremio) | Subtitles without an account | Public add-on API run by Stremio |
| OpenSubtitles API | Subtitles with the user's own free key | https://www.opensubtitles.com |
| Podnapisi | Subtitles | https://www.podnapisi.net |
| TheIntroDB | When the end credits start | https://theintrodb.org |
| OMDb | Rotten Tomatoes scores, with the user's own key | https://www.omdbapi.com |
| Trakt, Simkl, Google Drive | Sync, with the user's own accounts | |

Stremio's add-on servers and Podnapisi's search are public but not official APIs for other apps,
so they may change or stop working.

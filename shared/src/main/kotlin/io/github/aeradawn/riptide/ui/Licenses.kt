package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/** Third-party software in the app, with licences (kept in step with THIRD_PARTY_NOTICES.md). */
private val components = listOf(
    Triple("libtorrent", "BSD-3-Clause", "Torrent engine · libtorrent.org"),
    Triple("libtorrent4j", "MIT", "Java bindings for libtorrent"),
    Triple("AndroidX Media3 (ExoPlayer)", "Apache-2.0", "Video player (Android)"),
    Triple("Jellyfin Media3 FFmpeg decoder", "GPL-3.0", "AC-3, DTS, TrueHD audio · uses FFmpeg"),
    Triple("FFmpeg", "GPL-3.0 (as built by Jellyfin)", "ffmpeg.org"),
    Triple("VLC / libVLC", "LGPL-2.1+ (plugins: GPL-2.0+)", "Player and converter (Windows) · videolan.org"),
    Triple("vlcj", "GPL-3.0", "Java bindings for VLC (Windows)"),
    Triple("Jetpack Compose, AndroidX", "Apache-2.0", "User interface (Android)"),
    Triple("Compose Multiplatform", "Apache-2.0", "User interface (Windows)"),
    Triple("Kotlin, kotlinx.coroutines", "Apache-2.0", ""),
    Triple("Coil", "Apache-2.0", "Image loading"),
    Triple("JmDNS", "Apache-2.0", "Finding TVs on the network (Windows)"),
    Triple("JNA", "Apache-2.0 / LGPL-2.1", "Native access (Windows)"),
    Triple("JSON-java (org.json)", "Public domain", ""),
    Triple("crt-lottes (Timothy Lottes)", "Public domain", "CRT · arcade effect (Android)"),
    Triple("zfast_crt (Greg Hogan)", "GPL-2.0-or-later", "CRT · TV effect (Android)"),
    Triple("FidelityFX CAS (AMD)", "MIT", "Sharpen effects (Android)"),
    Triple("Anime4K (bloc97)", "MIT", "Anime4K effect (Android)"),
    Triple("Google Play services (Cast, Sign-In)", "Proprietary (Android SDK terms)", "Chromecast and Google Drive on Android; see the licence note"),
)

/** Settings → Advanced → About & licences. */
@Composable
fun LicensesInfo() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Riptide ${AppVersion.name}".trim(),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "Free and open-source software under the GNU General Public License v3.0. All of its code was written by Claude, Anthropic's AI model. Source code: github.com/AeraDawn/Riptide-TorrentStreaming",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
        Text("Includes", style = MaterialTheme.typography.labelLarge, color = Palette.Coral)
        components.forEach { (name, licence, what) ->
            Column {
                Text(name, style = MaterialTheme.typography.bodyMedium)
                Text(listOf(licence, what).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
            }
        }
        Text(
            "Full licence texts: LICENSE and THIRD_PARTY_NOTICES.md in the source code. VLC's licence is also included with the Windows app.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
    }
}

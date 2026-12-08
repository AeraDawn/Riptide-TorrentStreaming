package io.github.aeradawn.riptide

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.ui.SubtitleView
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.AssHandlerConfig
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType

/**
 * ASS/SSA subtitles drawn by libass (libass-android), as their files ask: fonts (including
 * those attached to an MKV), sizes, colours, positions, signs, karaoke. Media3 alone shows
 * their text only. One per player:
 *  - the phone's player draws them over the video, animated ([forPlayer]);
 *  - the TV converter gets each one as a picture to burn in ([forConverter]).
 * Riptide's own subtitle settings (size, colour, background) stay for plain-text formats.
 */
@OptIn(UnstableApi::class)
class AssSupport private constructor(type: AssRenderType) {
    private val handler = AssHandler(type, AssHandlerConfig(maxRenderPixels = 1920 * 1080))
    private val parsers = AssSubtitleParserFactory(handler)

    /** The player's renderers, plus the one that times ASS subtitles. */
    fun renderers(base: RenderersFactory): RenderersFactory = base.withAssSupport(handler)

    /** Extractors whose MKV reader hands ASS tracks and attached fonts to libass. */
    fun extractors(): ExtractorsFactory = DefaultExtractorsFactory().withAssMkvSupport(parsers, handler)

    /** For subtitle files outside the video (.ass from the torrent or the phone). */
    val subtitleParsers: AssSubtitleParserFactory get() = parsers

    fun attach(player: ExoPlayer) = handler.init(player)

    /**
     * A font for ASS subtitles (S4: fonts that come as files with the torrent; an MKV's own are
     * added by its reader). libass forgets them whenever the player's media changes, so the
     * controller adds them again after each reload.
     */
    fun addFont(name: String, data: ByteArray) = handler.addFont(name, data)

    /** Draws over the video in the player's subtitle view (the overlay types). */
    fun attach(view: SubtitleView) = view.withAssSupport(handler)

    fun release() { runCatching { handler.release() } }

    companion object {
        /** Settings → Subtitles: off falls back to Media3's text-only ASS. */
        val enabled: Boolean get() = Settings.current.styledAss

        /** Drawn on its own thread with OpenGL, over the video. */
        fun forPlayer() = AssSupport(AssRenderType.OVERLAY_OPEN_GL)

        /** Each subtitle as a picture (cue), for burning into converted video. */
        fun forConverter() = AssSupport(AssRenderType.CUES)
    }
}

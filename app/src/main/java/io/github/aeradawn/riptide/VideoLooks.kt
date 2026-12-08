package io.github.aeradawn.riptide

import android.content.Context
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SingleColorLut

/**
 * R1: a colour look ([PictureLooks]) as Media3 video effects, for `ExoPlayer.setVideoEffects`.
 * HDR video passes through untouched: Media3's LUT (and most colour effects) can't take HDR
 * input and would stop playback, and SDR presets would look wrong on it anyway.
 */
@UnstableApi
internal object VideoLooks {
    /** Effects for [id]; null when its LUT file is gone or no longer reads. */
    fun effects(id: String): List<Effect>? {
        if (id == PictureLooks.OFF) return emptyList()
        PictureLooks.preset(id)?.let { look ->
            val m = look.matrix()
            // One matrix, one GPU pass.
            return listOf(object : RgbMatrix {
                override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = if (useHdr) PictureLook.IDENTITY else m
            })
        }
        val lut = PictureLooks.lutName(id)?.let { LutStore.load(it) } ?: return null
        val n = lut.size
        // Media3 wants cube[red][green][blue] = ARGB.
        val cube = Array(n) { r -> Array(n) { g -> IntArray(n) { b -> lut.at(r, g, b) } } }
        return listOf(SdrOnly(SingleColorLut.createFromCube(cube)))
    }

    /** [e] on SDR video; on HDR an identity pass instead (Media3's LUT throws on HDR input). */
    private class SdrOnly(private val e: GlEffect) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
            if (useHdr) RgbAdjustment.Builder().build().toGlShaderProgram(context, true)
            else e.toGlShaderProgram(context, false)
    }
}

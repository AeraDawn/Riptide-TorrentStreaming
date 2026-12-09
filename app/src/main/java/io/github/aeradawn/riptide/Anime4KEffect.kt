package io.github.aeradawn.riptide

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLES30
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.RgbAdjustment

/**
 * Anime4K (bloc97, MIT) as one Media3 effect: Restore CNN (S) at the video's size, then Upscale
 * CNN x2 (S) when the video is 720p or lower. The passes are mpv shaders turned into GLSL ES 3.00 by
 * scripts/anime4k-port.py ([Anime4KShaders]); here they run in order, each into its own half-float
 * texture (the network's values go below 0 and above 1), the last one into Media3's output.
 * Needs OpenGL ES 3 with half-float render targets; without them the video plays unchanged.
 */
@UnstableApi
internal class Anime4KEffect : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (useHdr) return RgbAdjustment.Builder().build().toGlShaderProgram(context, true)
        val why = unsupported()
        if (why != null) {
            VideoFx.problem = why
            TorrentEngine.note("PLAYER", "Anime4K off: $why")
            return RgbAdjustment.Builder().build().toGlShaderProgram(context, false)
        }
        return Anime4KProgram()
    }

    private fun unsupported(): String? {
        val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
        if (!version.startsWith("OpenGL ES ") || version.removePrefix("OpenGL ES ").take(1).toIntOrNull()?.let { it >= 3 } != true)
            return "Anime4K needs OpenGL ES 3; this phone's player has $version."
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
        if ("GL_EXT_color_buffer_half_float" !in ext && "GL_EXT_color_buffer_float" !in ext && !version.startsWith("OpenGL ES 3.2"))
            return "Anime4K needs half-float render targets, which this phone's GPU doesn't offer."
        return null
    }
}

@UnstableApi
private class Anime4KProgram : BaseGlShaderProgram(false, 1) {
    private class Prog(val pass: Anime4KShaders.Pass, val id: Int, val aPos: Int, val samplers: IntArray, val pts: IntArray)
    private class Tex(val id: Int, val w: Int, val h: Int)
    private class Target(val tex: Int, val fbo: Int)

    private val restore = Anime4KShaders.RESTORE_S.map(::build)
    private val upscale = Anime4KShaders.UPSCALE_S.map(::build)
    private var chain: List<Prog> = restore
    private var sizes: List<Pair<Int, Int>> = emptyList()
    private val targets = ArrayList<Target>()
    private var inW = 1
    private var inH = 1

    init { VideoFx.problem = null }

    private fun build(p: Anime4KShaders.Pass): Prog {
        val id = VideoFx.link(VERTEX, p.fragment)
        return Prog(
            p, id, GLES20.glGetAttribLocation(id, "aFramePosition"),
            IntArray(p.binds.size) { GLES20.glGetUniformLocation(id, p.binds[it]) },
            IntArray(p.binds.size) { GLES20.glGetUniformLocation(id, p.binds[it] + "_pt") },
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inW = inputWidth; inH = inputHeight
        chain = if (inputHeight <= 720) restore + upscale else restore
        // Each pass's size follows the texture it names: MAIN starts as the input.
        val known = HashMap<String, Pair<Int, Int>>().apply { put("MAIN", inputWidth to inputHeight) }
        sizes = chain.map { pr ->
            val (w, h) = known.getValue(pr.pass.sizeFrom)
            (w * pr.pass.scale to h * pr.pass.scale).also { known[pr.pass.save] = it }
        }
        freeTargets()
        for (i in 0 until chain.size - 1) targets += target(sizes[i].first, sizes[i].second)
        return Size(sizes.last().first, sizes.last().second)
    }

    /** A half-float texture with its own framebuffer. */
    private fun target(w: Int, h: Int): Target {
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        // Linear: the upscaler's last pass reads MAIN between texels (the convolutions read texel centres).
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val f = IntArray(1); GLES20.glGenFramebuffers(1, f, 0)
        val prev = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prev, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t[0], 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prev[0])
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glDeleteFramebuffers(1, f, 0); GLES20.glDeleteTextures(1, t, 0)
            throw VideoFrameProcessingException("Anime4K: half-float framebuffer not supported ($status)")
        }
        return Target(t[0], f[0])
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        // Media3 has bound its output; the passes before the last draw elsewhere, so come back to it.
        val out = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, out, 0)
        val textures = HashMap<String, Tex>().apply { put("MAIN", Tex(inputTexId, inW, inH)) }
        for ((i, pr) in chain.withIndex()) {
            val (w, h) = sizes[i]
            val last = i == chain.lastIndex
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, if (last) out[0] else targets[i].fbo)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(pr.id)
            pr.pass.binds.forEachIndexed { k, name ->
                val t = textures.getValue(name)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + k)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t.id)
                if (pr.samplers[k] >= 0) GLES20.glUniform1i(pr.samplers[k], k)
                if (pr.pts[k] >= 0) GLES20.glUniform2f(pr.pts[k], 1f / t.w, 1f / t.h)
            }
            GLES20.glEnableVertexAttribArray(pr.aPos)
            GLES20.glVertexAttribPointer(pr.aPos, 4, GLES20.GL_FLOAT, false, 0, VideoFx.QUAD)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(pr.aPos)
            if (!last) textures[pr.pass.save] = Tex(targets[i].tex, w, h)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) throw VideoFrameProcessingException("Anime4K GL error $err", presentationTimeUs)
    }

    private fun freeTargets() {
        for (t in targets) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(t.fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(t.tex), 0)
        }
        targets.clear()
    }

    override fun release() {
        super.release()
        freeTargets()
        (restore + upscale).forEach { GLES20.glDeleteProgram(it.id) }
    }

    private companion object {
        const val VERTEX = """#version 300 es
in vec4 aFramePosition;
out vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""
    }
}

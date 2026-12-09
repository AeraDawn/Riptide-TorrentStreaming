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
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs [ShaderPass]es (mpv or libretro, see ShaderFiles.kt) as one Media3 video effect. Each pass
 * draws into its own texture (half-float when the GPU can, so values below 0 and above 1 survive),
 * the last one into Media3's output. If the shaders can't run here (no OpenGL ES 3 for mpv passes,
 * a compile error in an imported file), the video plays unchanged and [VideoFx.problem] says why.
 * [display] is the screen size; "OUTPUT" in the size expressions is the video fitted into it.
 */
@UnstableApi
internal class FxChainEffect(private val passes: List<ShaderPass>, private val display: Pair<Int, Int>) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (useHdr) return RgbAdjustment.Builder().build().toGlShaderProgram(context, true)
        return try {
            FxChainProgram(passes, display).also { VideoFx.problem = null }
        } catch (e: Exception) {
            val why = e.message ?: e.toString()
            VideoFx.problem = "The effect didn't start: ${why.take(300)}"
            TorrentEngine.note("PLAYER", "Effect off: $why")
            RgbAdjustment.Builder().build().toGlShaderProgram(context, false)
        }
    }
}

@UnstableApi
private class FxChainProgram(passes: List<ShaderPass>, private val display: Pair<Int, Int>) : BaseGlShaderProgram(false, 1) {
    private class Uniform(val loc: Int, val type: Int)
    private class Prog(val pass: ShaderPass, val id: Int, val uniforms: Map<String, Uniform>, val attribs: Map<String, Int>)
    private class Tex(val id: Int, val w: Int, val h: Int)
    private class Target(val tex: Int, val fbo: Int)

    private val es3: Boolean
    private val halfFloat: Boolean
    private val progs: List<Prog>
    private var active: List<Int> = emptyList()
    private var sizes: List<Pair<Int, Int>> = emptyList()
    private val targets = ArrayList<Target>()
    private var inW = 1
    private var inH = 1
    private var outputSize = 1 to 1
    private var frame = 0

    init {
        val version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
        es3 = Regex("""OpenGL ES (\d)""").find(version)?.groupValues?.get(1)?.toIntOrNull()?.let { it >= 3 } == true
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
        halfFloat = es3 && ("GL_EXT_color_buffer_half_float" in ext || "GL_EXT_color_buffer_float" in ext || version.startsWith("OpenGL ES 3.2"))
        if (!es3 && passes.any { !it.libretro }) throw IllegalStateException("this phone's video pipeline has $version; the effect needs OpenGL ES 3.")
        progs = passes.map(::build)
    }

    private fun build(p: ShaderPass): Prog {
        val id = VideoFx.link(p.vertex, p.fragment, p.desc)
        val uniforms = HashMap<String, Uniform>()
        val count = IntArray(1); GLES20.glGetProgramiv(id, GLES20.GL_ACTIVE_UNIFORMS, count, 0)
        val len = IntArray(1); val size = IntArray(1); val type = IntArray(1); val name = ByteArray(256)
        for (i in 0 until count[0]) {
            GLES20.glGetActiveUniform(id, i, name.size, len, 0, size, 0, type, 0, name, 0)
            val n = String(name, 0, len[0]).substringBefore('[')
            uniforms[n] = Uniform(GLES20.glGetUniformLocation(id, n), type[0])
        }
        val attribs = listOf("aFramePosition", "VertexCoord", "TexCoord", "COLOR").associateWith { GLES20.glGetAttribLocation(id, it) }
        return Prog(p, id, uniforms, attribs)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inW = inputWidth; inH = inputHeight
        // The video's size on screen: fitted into the display, kept even.
        val (dw, dh) = display
        val aspect = inputWidth.toFloat() / inputHeight.coerceAtLeast(1)
        outputSize = if (dw.toFloat() / dh > aspect) ((dh * aspect).toInt() and 1.inv()) to dh else dw to ((dw / aspect).toInt() and 1.inv())
        val known = HashMap<String, Pair<Int, Int>>().apply { put("MAIN", inputWidth to inputHeight) }
        val vars = ShaderFiles.Vars { n ->
            when (n) {
                "OUTPUT.w" -> outputSize.first.toFloat(); "OUTPUT.h" -> outputSize.second.toFloat()
                else -> {
                    val tex = n.substringBefore('.').let { if (it == "HOOKED") "MAIN" else it }
                    known[tex]?.let { if (n.endsWith(".w")) it.first.toFloat() else if (n.endsWith(".h")) it.second.toFloat() else null }
                }
            }
        }
        val act = ArrayList<Int>(); val sz = ArrayList<Pair<Int, Int>>()
        progs.forEachIndexed { i, pr ->
            if (pr.pass.whenExpr != null && ShaderFiles.rpn(pr.pass.whenExpr, vars) == 0f) return@forEachIndexed
            val w = ShaderFiles.rpn(pr.pass.width, vars).toInt().coerceIn(1, 8192)
            val h = ShaderFiles.rpn(pr.pass.height, vars).toInt().coerceIn(1, 8192)
            act += i; sz += w to h
            known[pr.pass.save] = w to h
        }
        if (act.isEmpty()) throw VideoFrameProcessingException("Effect: no pass runs for this video")
        active = act; sizes = sz
        freeTargets()
        for (k in 0 until act.size - 1) targets += target(sz[k].first, sz[k].second)
        return Size(sz.last().first, sz.last().second)
    }

    private fun target(w: Int, h: Int): Target {
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        if (halfFloat) GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, w, h, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        else GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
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
            throw VideoFrameProcessingException("Effect: framebuffer not supported ($status)")
        }
        return Target(t[0], f[0])
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* not ours */ }
        // Media3 has bound its output; the passes before the last draw elsewhere, so come back to it.
        val out = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, out, 0)
        val textures = HashMap<String, Tex>().apply { put("MAIN", Tex(inputTexId, inW, inH)) }
        val seconds = ((presentationTimeUs / 1000) % 600_000) / 1000f
        for ((k, i) in active.withIndex()) {
            val pr = progs[i]
            val (w, h) = sizes[k]
            val last = k == active.lastIndex
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, if (last) out[0] else targets[k].fbo)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(pr.id)
            val bound = pr.pass.binds.map { textures[if (it == "HOOKED") "MAIN" else it] ?: throw VideoFrameProcessingException("Effect: '$it' isn't made by an earlier pass") }
            bound.forEachIndexed { unit, t ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t.id)
            }
            if (pr.pass.libretro) {
                val t = bound[0]
                pr.set("Texture", intArrayOf(0))
                pr.set("TextureSize", floatArrayOf(t.w.toFloat(), t.h.toFloat()))
                pr.set("InputSize", floatArrayOf(t.w.toFloat(), t.h.toFloat()))
                pr.set("OutputSize", floatArrayOf(w.toFloat(), h.toFloat()))
                pr.set("FrameCount", intArrayOf(frame))
                pr.set("FrameDirection", intArrayOf(1))
                pr.set("MVPMatrix", MVP)
                pr.pass.params.forEach { (n, v) -> pr.set(n, floatArrayOf(v)) }
            } else {
                pr.pass.binds.forEachIndexed { unit, n ->
                    pr.set(n, intArrayOf(unit))
                    pr.set(n + "_pt", floatArrayOf(1f / bound[unit].w, 1f / bound[unit].h))
                }
                pr.set("out_size", floatArrayOf(w.toFloat(), h.toFloat()))
                pr.set("input_size", floatArrayOf(inW.toFloat(), inH.toFloat()))
                pr.set("target_size", floatArrayOf(outputSize.first.toFloat(), outputSize.second.toFloat()))
                pr.set("frame", intArrayOf(frame))
                pr.set("random", floatArrayOf(Math.random().toFloat()))
                pr.set("time", floatArrayOf(seconds))
            }
            pr.attrib("aFramePosition", CLIP_QUAD)
            pr.attrib("VertexCoord", UNIT_QUAD)
            pr.attrib("TexCoord", UNIT_QUAD)
            pr.attribs["COLOR"]?.takeIf { it >= 0 }?.let { GLES20.glVertexAttrib4f(it, 1f, 1f, 1f, 1f) }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            pr.attribs.values.filter { it >= 0 }.forEach { GLES20.glDisableVertexAttribArray(it) }
            if (!last) textures[pr.pass.save] = Tex(targets[k].tex, w, h)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        frame++
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) throw VideoFrameProcessingException("Effect GL error $err", presentationTimeUs)
    }

    /** Sets a uniform the program uses, by its declared type (shaders declare FrameCount as int or float). */
    private fun Prog.set(name: String, ints: IntArray) = set(name, FloatArray(ints.size) { ints[it].toFloat() }, ints)

    private fun Prog.set(name: String, v: FloatArray, ints: IntArray? = null) {
        val u = uniforms[name] ?: return
        if (u.loc < 0) return
        when (u.type) {
            GLES20.GL_FLOAT -> GLES20.glUniform1f(u.loc, v[0])
            GLES20.GL_FLOAT_VEC2 -> if (v.size >= 2) GLES20.glUniform2f(u.loc, v[0], v[1])
            GLES20.GL_FLOAT_MAT4 -> if (v.size == 16) GLES20.glUniformMatrix4fv(u.loc, 1, false, v, 0)
            GLES20.GL_INT, GLES20.GL_BOOL, GLES20.GL_SAMPLER_2D -> GLES20.glUniform1i(u.loc, ints?.get(0) ?: v[0].toInt())
            GLES20.GL_INT_VEC2 -> if (v.size >= 2) GLES20.glUniform2i(u.loc, v[0].toInt(), v[1].toInt())
        }
    }

    private fun Prog.attrib(name: String, data: java.nio.FloatBuffer) {
        val loc = attribs[name] ?: return
        if (loc < 0) return
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, 4, GLES20.GL_FLOAT, false, 0, data)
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
        progs.forEach { GLES20.glDeleteProgram(it.id) }
    }

    private companion object {
        fun quad(vararg v: Float) = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }
        /** Full frame in clip space (mpv passes), and 0..1 (libretro's VertexCoord/TexCoord with MVP). */
        val CLIP_QUAD = quad(-1f, -1f, 0f, 1f, 1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)
        val UNIT_QUAD = quad(0f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)
        /** Maps 0..1 to clip space, column-major. */
        val MVP = floatArrayOf(2f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, -1f, 0f, 1f)
    }
}

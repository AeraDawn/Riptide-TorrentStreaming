package io.github.aeradawn.riptide

import android.content.res.AssetManager
import android.opengl.GLES20
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.UnstableApi

/**
 * Shader effects ([PictureEffects]) as Media3 video effects, run after the colour look. Every effect
 * is shader files (app/src/main/assets/shaders, or imported via [ShaderStore]) run by [FxChainEffect].
 * Built-in retro looks scale the video to 480 lines, pass it through the NTSC signal shader, then
 * draw a CRT at the screen's size so each line shows. HDR video passes through untouched.
 */
@UnstableApi
internal object VideoFx {
    /** Why the chosen effect isn't running (shown in the Picture panel), or null. */
    var problem by mutableStateOf<String?>(null)

    /** Set by the player: assets for the built-in shader files, and the screen size (landscape). */
    var assets: AssetManager? = null
    var display: Pair<Int, Int> = 1920 to 1080

    private fun asset(name: String): String =
        assets?.open("shaders/$name")?.use { String(it.readBytes()) } ?: error("shader $name missing")

    private fun file(name: String, overrides: Map<String, Float> = emptyMap(), defines: Map<String, String> = emptyMap()) =
        ShaderFiles.parse(asset(name), overrides, defines)

    /** Scaled to its lines (0 = as is), the NTSC signal if asked, then the file's own passes. */
    private fun feed(f: ShaderFile, ntscToo: Boolean = f.ntsc): List<ShaderPass> = buildList {
        if (f.lines > 0) add(ShaderFiles.downscale(f.lines))
        if (ntscToo) addAll(file("riptide-ntsc.glsl").passes)
        addAll(f.passes)
    }

    fun effects(id: String): List<Effect> {
        problem = null
        val passes: List<ShaderPass> = try {
            when (id) {
                PictureEffects.OFF -> return emptyList()
                // No curvature, stronger scanlines; drawn at screen size so each of the 480 lines shows.
                "CRT" -> feed(file("crt-lottes.glsl", mapOf(
                    "warpX" to 0f, "warpY" to 0f, "hardScan" to -16f, "brightBoost" to 1.4f,
                    // Aperture grille: vertical stripes don't break up the scanlines like the dot masks do.
                    "shadowMask" to 2f, "maskDark" to 0.7f, "maskLight" to 1.3f,
                )), true)
                "CRT_TV" -> feed(file("zfast_crt.glsl", mapOf("LOWLUMSCAN" to 9f, "HILUMSCAN" to 12f, "BLURSCALEX" to 0.3f, "BRIGHTBOOST" to 1.35f)), true)
                "NTSC" -> feed(ShaderFile(emptyList(), 480, true))
                "VHS" -> file("riptide-vhs.glsl").passes
                "GRAIN" -> file("riptide-grain.glsl").passes
                "SHARPEN" -> file("cas.glsl", defines = mapOf("SHARPNESS" to "0.4")).passes
                "SHARPEN_MORE" -> file("cas.glsl", defines = mapOf("SHARPNESS" to "1.0")).passes
                "ANIME4K" -> file("Anime4K_Restore_CNN_S.glsl").passes + file("Anime4K_Upscale_CNN_x2_S.glsl").passes
                else -> {
                    val name = PictureEffects.shaderName(id) ?: return emptyList()
                    feed(ShaderFiles.parse(ShaderStore.load(name) ?: throw IllegalArgumentException("The shader file $name is gone.")))
                }
            }
        } catch (e: Exception) {
            problem = e.message ?: "That shader couldn't be read."
            TorrentEngine.note("PLAYER", "Effect $id: ${e.message}")
            return emptyList()
        }
        return listOf(FxChainEffect(passes, display))
    }

    private fun compile(type: Int, source: String, what: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, source)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw VideoFrameProcessingException("$what didn't compile: ${log.trim()}")
        }
        return s
    }

    fun link(vertex: String, fragment: String, what: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vertex, what)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fragment, what)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw VideoFrameProcessingException("$what didn't link: ${log.trim()}")
        }
        return p
    }
}

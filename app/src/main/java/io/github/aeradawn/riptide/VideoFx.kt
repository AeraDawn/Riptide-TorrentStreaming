package io.github.aeradawn.riptide

import android.content.Context
import android.opengl.GLES20
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.media3.common.Effect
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
 * Shader effects ([PictureEffects]) as Media3 video effects, run after the colour look.
 * One GPU pass each. HDR video passes through untouched, like the looks.
 * Ported shaders keep their licences (GPL v3 compatible); credits are in [PictureEffects].
 */
@UnstableApi
internal object VideoFx {
    /** Why the chosen effect isn't running on this phone (shown in the Picture panel), or null. */
    var problem by androidx.compose.runtime.mutableStateOf<String?>(null)

    fun effects(id: String): List<Effect> = when (id) {
        // CRTs draw at 1080 lines whatever the video: the mask needs real pixels, and 4K would be too slow.
        "CRT" -> listOf(ShaderFx(CRT_LOTTES, outHeight = 1080, sourceLines = 360f))
        "CRT_TV" -> listOf(ShaderFx(CRT_ZFAST, outHeight = 1080, sourceLines = 480f))
        "VHS" -> listOf(ShaderFx(VHS))
        "GRAIN" -> listOf(ShaderFx(GRAIN))
        "SHARPEN" -> listOf(ShaderFx(CAS, peak = casPeak(0.4f)))
        "SHARPEN_MORE" -> listOf(ShaderFx(CAS, peak = casPeak(1f)))
        "ANIME4K" -> listOf(Anime4KEffect())
        else -> emptyList()
    }

    /** CasSetup's sharpness → filter weight. */
    private fun casPeak(sharpness: Float) = -1f / (8f + (5f - 8f) * sharpness.coerceIn(0f, 1f))

    private class ShaderFx(
        val fragment: String,
        val outHeight: Int? = null,
        val sourceLines: Float = 0f,
        val peak: Float = 0f,
    ) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
            if (useHdr) RgbAdjustment.Builder().build().toGlShaderProgram(context, true) else ShaderPass(this)
    }

    /** One full-frame pass. Uniforms a shader doesn't use are skipped (location -1). */
    private class ShaderPass(private val fx: ShaderFx) : BaseGlShaderProgram(false, 1) {
        private val program = link(VERTEX, fx.fragment)
        private val aPos = GLES20.glGetAttribLocation(program, "aFramePosition")
        private val uTex = GLES20.glGetUniformLocation(program, "uTexSampler")
        private val uTexel = GLES20.glGetUniformLocation(program, "uTexelSize")
        private val uSource = GLES20.glGetUniformLocation(program, "uSourceSize")
        private val uOutput = GLES20.glGetUniformLocation(program, "uOutputSize")
        private val uTime = GLES20.glGetUniformLocation(program, "uTime")
        private val uPeak = GLES20.glGetUniformLocation(program, "uPeak")
        private var inW = 1; private var inH = 1; private var outW = 1; private var outH = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            inW = inputWidth; inH = inputHeight
            val h = fx.outHeight ?: inputHeight
            outH = h
            // Keep the shape; even width for encoders and surfaces.
            outW = ((inputWidth.toLong() * h / inputHeight.coerceAtLeast(1)).toInt() + 1) and 1.inv()
            return Size(outW, outH)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexId)
            GLES20.glUniform1i(uTex, 0)
            if (uTexel >= 0) GLES20.glUniform2f(uTexel, 1f / inW, 1f / inH)
            if (uSource >= 0) GLES20.glUniform2f(uSource, fx.sourceLines * inW / inH, fx.sourceLines)
            if (uOutput >= 0) GLES20.glUniform2f(uOutput, outW.toFloat(), outH.toFloat())
            // Seconds, wrapped so mediump floats on the GPU keep their precision.
            if (uTime >= 0) GLES20.glUniform1f(uTime, ((presentationTimeUs / 1000) % 600_000) / 1000f)
            if (uPeak >= 0) GLES20.glUniform1f(uPeak, fx.peak)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 4, GLES20.GL_FLOAT, false, 0, QUAD)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            val err = GLES20.glGetError()
            if (err != GLES20.GL_NO_ERROR) throw VideoFrameProcessingException("Shader effect GL error $err", presentationTimeUs)
        }

        override fun release() {
            super.release()
            GLES20.glDeleteProgram(program)
        }
    }

    internal fun compile(type: Int, source: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, source)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw VideoFrameProcessingException("Shader effect didn't compile: $log")
        }
        return s
    }

    internal fun link(vertex: String, fragment: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vertex)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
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
            throw VideoFrameProcessingException("Shader effect didn't link: $log")
        }
        return p
    }

    /** Full-frame triangle strip, as Media3's own passes draw it. */
    internal val QUAD = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)); position(0)
    }

    private const val VERTEX = """#version 100
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

    private const val HEAD = """#version 100
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
varying vec2 vTexCoord;
"""

    /*
     * crt-lottes: "PUBLIC DOMAIN CRT STYLED SCAN-LINE SHADER by Timothy Lottes", from libretro
     * glsl-shaders (crt/shaders/crt-lottes.glsl). Ported to GLSL ES 1.00: the source is a virtual
     * 360-line picture (uSourceSize), gamma 2.0 instead of sRGB curves and shape 2 folded into the
     * Gaussian (both cheaper), brightness raised for video. Mask: stretched VGA (shadowMask 3).
     */
    private const val CRT_LOTTES = HEAD + """
uniform vec2 uSourceSize;
#define hardScan -8.0
#define hardPix -3.0
#define warpX 0.031
#define warpY 0.041
#define maskDark 0.5
#define maskLight 1.5
#define brightBoost 1.25
#define hardBloomPix -1.5
#define hardBloomScan -2.0
#define bloomAmount 0.15

vec3 Fetch(vec2 pos, vec2 off) {
  pos = (floor(pos * uSourceSize + off) + vec2(0.5)) / uSourceSize;
  vec3 c = brightBoost * texture2D(uTexSampler, pos).rgb;
  return c * c;
}
vec2 Dist(vec2 pos) {
  pos = pos * uSourceSize;
  return -((pos - floor(pos)) - vec2(0.5));
}
float Gaus(float pos, float scale) { return exp2(scale * pos * pos); }

vec3 Horz3(vec2 pos, float off) {
  vec3 b = Fetch(pos, vec2(-1.0, off));
  vec3 c = Fetch(pos, vec2( 0.0, off));
  vec3 d = Fetch(pos, vec2( 1.0, off));
  float dst = Dist(pos).x;
  float wb = Gaus(dst - 1.0, hardPix);
  float wc = Gaus(dst, hardPix);
  float wd = Gaus(dst + 1.0, hardPix);
  return (b * wb + c * wc + d * wd) / (wb + wc + wd);
}
vec3 Horz5(vec2 pos, float off) {
  vec3 a = Fetch(pos, vec2(-2.0, off));
  vec3 b = Fetch(pos, vec2(-1.0, off));
  vec3 c = Fetch(pos, vec2( 0.0, off));
  vec3 d = Fetch(pos, vec2( 1.0, off));
  vec3 e = Fetch(pos, vec2( 2.0, off));
  float dst = Dist(pos).x;
  float wa = Gaus(dst - 2.0, hardPix);
  float wb = Gaus(dst - 1.0, hardPix);
  float wc = Gaus(dst, hardPix);
  float wd = Gaus(dst + 1.0, hardPix);
  float we = Gaus(dst + 2.0, hardPix);
  return (a * wa + b * wb + c * wc + d * wd + e * we) / (wa + wb + wc + wd + we);
}
vec3 Horz7(vec2 pos, float off) {
  vec3 a = Fetch(pos, vec2(-3.0, off));
  vec3 b = Fetch(pos, vec2(-2.0, off));
  vec3 c = Fetch(pos, vec2(-1.0, off));
  vec3 d = Fetch(pos, vec2( 0.0, off));
  vec3 e = Fetch(pos, vec2( 1.0, off));
  vec3 f = Fetch(pos, vec2( 2.0, off));
  vec3 g = Fetch(pos, vec2( 3.0, off));
  float dst = Dist(pos).x;
  float wa = Gaus(dst - 3.0, hardBloomPix);
  float wb = Gaus(dst - 2.0, hardBloomPix);
  float wc = Gaus(dst - 1.0, hardBloomPix);
  float wd = Gaus(dst, hardBloomPix);
  float we = Gaus(dst + 1.0, hardBloomPix);
  float wf = Gaus(dst + 2.0, hardBloomPix);
  float wg = Gaus(dst + 3.0, hardBloomPix);
  return (a * wa + b * wb + c * wc + d * wd + e * we + f * wf + g * wg) / (wa + wb + wc + wd + we + wf + wg);
}
float Scan(vec2 pos, float off) { return Gaus(Dist(pos).y + off, hardScan); }
float BloomScan(vec2 pos, float off) { return Gaus(Dist(pos).y + off, hardBloomScan); }

vec3 Tri(vec2 pos) {
  return Horz3(pos, -1.0) * Scan(pos, -1.0) + Horz5(pos, 0.0) * Scan(pos, 0.0) + Horz3(pos, 1.0) * Scan(pos, 1.0);
}
vec3 Bloom(vec2 pos) {
  return Horz5(pos, -2.0) * BloomScan(pos, -2.0) + Horz7(pos, -1.0) * BloomScan(pos, -1.0)
    + Horz7(pos, 0.0) * BloomScan(pos, 0.0) + Horz7(pos, 1.0) * BloomScan(pos, 1.0)
    + Horz5(pos, 2.0) * BloomScan(pos, 2.0);
}
vec2 Warp(vec2 pos) {
  pos = pos * 2.0 - 1.0;
  pos *= vec2(1.0 + (pos.y * pos.y) * warpX, 1.0 + (pos.x * pos.x) * warpY);
  return pos * 0.5 + 0.5;
}
vec3 Mask(vec2 pos) {
  vec3 mask = vec3(maskDark);
  pos.x += pos.y * 3.0;
  pos.x = fract(pos.x * 0.166666666);
  if (pos.x < 0.333) mask.r = maskLight;
  else if (pos.x < 0.666) mask.g = maskLight;
  else mask.b = maskLight;
  return mask;
}
void main() {
  vec2 pos = Warp(vTexCoord);
  vec3 c = Tri(pos) + Bloom(pos) * bloomAmount;
  c *= Mask(gl_FragCoord.xy * 1.000001);
  if (pos.x < 0.0 || pos.x > 1.0 || pos.y < 0.0 || pos.y > 1.0) c = vec3(0.0);
  gl_FragColor = vec4(clamp(sqrt(c), 0.0, 1.0), 1.0);
}
"""

    /*
     * zfast_crt_standard. Copyright (C) 2017 Greg Hogan (SoltanGris42). This program is free
     * software; you can redistribute it and/or modify it under the terms of the GNU General Public
     * License as published by the Free Software Foundation; either version 2 of the License, or
     * (at your option) any later version. From libretro glsl-shaders (crt/shaders/zfast_crt.glsl),
     * ported to GLSL ES 1.00 with FINEMASK on and a virtual 480-line source.
     */
    private const val CRT_ZFAST = HEAD + """
uniform vec2 uSourceSize;
uniform vec2 uOutputSize;
#define BLURSCALEX 0.45
#define LOWLUMSCAN 5.0
#define HILUMSCAN 10.0
#define BRIGHTBOOST 1.25
#define MASK_DARK 0.25
#define MASK_FADE 0.8
void main() {
  float maskFade = 0.3333 * MASK_FADE;
  vec2 p = vTexCoord * uSourceSize;
  vec2 i = floor(p) + 0.50;
  vec2 f = p - i;
  p = (i + 4.0 * f * f * f) / uSourceSize;
  p.x = mix(p.x, vTexCoord.x, BLURSCALEX);
  float Y = f.y * f.y;
  float YY = Y * Y;
  float whichmask = floor(vTexCoord.x * uOutputSize.x) * -0.5;
  float mask = 1.0 + float(fract(whichmask) < 0.5) * -MASK_DARK;
  vec3 colour = texture2D(uTexSampler, p).rgb;
  float scanLineWeight = (BRIGHTBOOST - LOWLUMSCAN * (Y - 2.05 * YY));
  float scanLineWeightB = 1.0 - HILUMSCAN * (YY - 2.8 * YY * Y);
  gl_FragColor = vec4(colour * mix(scanLineWeight * mask, scanLineWeightB, dot(colour, vec3(maskFade))), 1.0);
}
"""

    /*
     * FidelityFX CAS (contrast adaptive sharpening), no-scaling path. Copyright (c) 2020 Advanced
     * Micro Devices, Inc. MIT licence (see licence notices). Ported from ffx_cas.h CasFilter:
     * soft min/max of the cross, amount from the distance to clipping, one weight (green) for all.
     */
    private const val CAS = HEAD + """
uniform vec2 uTexelSize;
uniform float uPeak;
void main() {
  vec2 t = uTexelSize;
  vec3 b = texture2D(uTexSampler, vTexCoord + vec2(0.0, -t.y)).rgb;
  vec3 d = texture2D(uTexSampler, vTexCoord + vec2(-t.x, 0.0)).rgb;
  vec3 e = texture2D(uTexSampler, vTexCoord).rgb;
  vec3 f = texture2D(uTexSampler, vTexCoord + vec2(t.x, 0.0)).rgb;
  vec3 h = texture2D(uTexSampler, vTexCoord + vec2(0.0, t.y)).rgb;
  vec3 mn = min(min(min(d, e), min(f, b)), h);
  vec3 mx = max(max(max(d, e), max(f, b)), h);
  vec3 amp = sqrt(clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0));
  float w = amp.g * uPeak;
  gl_FragColor = vec4(clamp((b * w + d * w + f * w + h * w + e) / (1.0 + 4.0 * w), 0.0, 1.0), 1.0);
}
"""

    /** Riptide's own (GPL v3): animated grain, strongest in the mid tones, like film. */
    private const val GRAIN = HEAD + """
uniform float uTime;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
  vec3 c = texture2D(uTexSampler, vTexCoord).rgb;
  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
  vec2 seed = gl_FragCoord.xy + fract(uTime * vec2(7.13, 3.71)) * 300.0;
  // Two uniform samples make a softer, film-like spread.
  float n = hash(seed) + hash(seed * 1.37 + 17.0) - 1.0;
  float k = 0.07 * (0.35 + 0.65 * (1.0 - (2.0 * l - 1.0) * (2.0 * l - 1.0)));
  gl_FragColor = vec4(clamp(c + n * k, 0.0, 1.0), 1.0);
}
"""

    /**
     * Riptide's own (GPL v3): VHS tape. Soft luma, smeared colour that lags to the right, line
     * jitter, head-switching wobble along the bottom edge, noise, and a tracking band that rolls
     * down now and then.
     */
    private const val VHS = HEAD + """
uniform float uTime;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec3 toYiq(vec3 c) {
  return vec3(dot(c, vec3(0.299, 0.587, 0.114)), dot(c, vec3(0.596, -0.274, -0.322)), dot(c, vec3(0.211, -0.523, 0.312)));
}
vec3 toRgb(vec3 y) {
  return vec3(y.x + 0.956 * y.y + 0.621 * y.z, y.x - 0.272 * y.y - 0.647 * y.z, y.x - 1.106 * y.y + 1.703 * y.z);
}
void main() {
  vec2 uv = vTexCoord;
  float frame = floor(uTime * 30.0);
  float line = floor(uv.y * 480.0);
  uv.x += (hash(vec2(line, frame)) - 0.5) * 0.0015;
  // Head switching: the bottom few lines bend and shake.
  float bottom = smoothstep(0.03, 0.0, uv.y);
  uv.x += bottom * (0.015 + 0.01 * sin(uv.y * 300.0 + uTime * 15.0));
  float dx = 1.0 / 400.0;
  vec3 l = 0.25 * texture2D(uTexSampler, uv - vec2(dx, 0.0)).rgb + 0.5 * texture2D(uTexSampler, uv).rgb
    + 0.25 * texture2D(uTexSampler, uv + vec2(dx, 0.0)).rgb;
  vec3 ch = vec3(0.0);
  for (int k = 0; k < 5; k++) ch += texture2D(uTexSampler, uv + vec2((float(k) - 0.5) * 2.0 * dx, 0.0)).rgb;
  vec3 yiq = vec3(toYiq(l).x, toYiq(ch / 5.0).yz * 0.85);
  vec3 c = toRgb(yiq);
  c += (hash(gl_FragCoord.xy + frame) - 0.5) * 0.06;
  // Tracking band: every 25 s, a noisy band rolls down for about 4 s.
  float phase = fract(uTime / 25.0);
  if (phase < 0.16) {
    float y = 1.0 - phase / 0.16;
    float band = smoothstep(0.04, 0.0, abs(uv.y - y));
    c = mix(c, vec3(hash(gl_FragCoord.xy * 0.7 + frame)), band * 0.55);
  }
  c = mix(c, vec3(bottom * hash(vec2(gl_FragCoord.y, frame))), bottom * 0.5);
  // Tape lifts the blacks and dims the whites a little.
  gl_FragColor = vec4(clamp(c * 0.92 + 0.04, 0.0, 1.0), 1.0);
}
"""
}

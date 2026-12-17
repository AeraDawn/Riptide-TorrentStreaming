package io.github.aeradawn.riptide.ui.shaders

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.github.aeradawn.riptide.Platform
import io.github.aeradawn.riptide.ui.ThemeState

/**
 * A runtime shader for the animated backgrounds: AGSL on Android 13+, Skia SkSL on PC
 * (see each platform's `Platform.runtimeShader`). Older Androids get null and keep the Canvas drawing.
 */
interface BackdropShader {
    /** Sets a float / float2 / float3 / float4 uniform; unknown names are ignored. */
    fun set(name: String, vararg v: Float)

    /** A brush with the current uniforms (call after [set], each frame). */
    fun brush(): Brush
}

fun BackdropShader.color(name: String, c: Color) = set(name, c.red, c.green, c.blue)

/** Shaders are compiled once per source and kept: compiling is slow, and the source never changes. */
private val compiled = HashMap<String, BackdropShader?>()

/** The compiled shader for [source], or null where shaders aren't available or it won't compile. */
@Composable
fun rememberBackdropShader(source: String): BackdropShader? =
    remember(source) { compiled.getOrPut(source) { Platform.runtimeShader(source) } }

/** True on a PC: the heavier shaders take more steps there. */
val shaderHighQuality: Boolean get() = Platform.isDesktop

/**
 * Draws [shader] over the whole area. Time runs from [frozenAt] seconds, and stays there with
 * reduced motion on. Sets iResolution, iTime and uIntensity; [uniforms] sets the rest.
 */
@Composable
fun ShaderCanvas(
    shader: BackdropShader,
    modifier: Modifier,
    intensity: Float,
    frozenAt: Float = 12f,
    uniforms: BackdropShader.(DrawScope) -> Unit = {},
) {
    val time = remember { mutableFloatStateOf(frozenAt) }
    if (!ThemeState.reduceMotion) {
        LaunchedEffect(Unit) {
            val base = time.floatValue
            val start = withFrameNanos { it }
            while (true) withFrameNanos { time.floatValue = base + (it - start) / 1e9f }
        }
    }
    // Opaque scenes are softened on the light look, like the Canvas backgrounds.
    val alpha = if (ThemeState.isLight) 0.75f else 1f
    Canvas(modifier) {
        // Read the time here, while drawing, so only the canvas redraws each frame.
        shader.set("iResolution", size.width, size.height)
        shader.set("iTime", time.floatValue)
        shader.set("uIntensity", intensity.coerceIn(0f, 1f))
        shader.uniforms(this)
        drawRect(shader.brush(), alpha = alpha)
    }
}

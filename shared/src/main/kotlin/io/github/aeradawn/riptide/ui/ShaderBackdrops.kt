package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.github.aeradawn.riptide.ui.shaders.AbyssShader
import io.github.aeradawn.riptide.ui.shaders.AeroBubblesShader
import io.github.aeradawn.riptide.ui.shaders.AuroraShader
import io.github.aeradawn.riptide.ui.shaders.LavaShader
import io.github.aeradawn.riptide.ui.shaders.MeshGradientShader
import io.github.aeradawn.riptide.ui.shaders.RainShader
import io.github.aeradawn.riptide.ui.shaders.ShaderCanvas
import io.github.aeradawn.riptide.ui.shaders.StarNestShader
import io.github.aeradawn.riptide.ui.shaders.StormCloudShader
import io.github.aeradawn.riptide.ui.shaders.TropicalShader
import io.github.aeradawn.riptide.ui.shaders.VaporwaveShader
import io.github.aeradawn.riptide.ui.shaders.color
import io.github.aeradawn.riptide.ui.shaders.rememberBackdropShader
import io.github.aeradawn.riptide.ui.shaders.shaderHighQuality

// Shader versions of the animated backgrounds (R5), used on Android 13+ and on PC. Each one
// returns false where shaders aren't available, and Aurora() then draws the Canvas version.
// Some keep parts of the Canvas version on top (particles, flash, clouds): that function is
// called with shaderOn = true and skips what the shader draws.

private fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t.coerceIn(0f, 1f))

/** The fade into the theme's base colour at the bottom, so text below stays readable. */
@Composable
private fun InkFade(from: Float) {
    Canvas(Modifier.fillParent()) {
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink), startY = size.height * from, endY = size.height))
    }
}

/** Each layer fills the backdrop's box. */
private fun Modifier.fillParent() = fillMaxSize()

/** Draws [backdrop] with shaders; false if it can't (the caller draws the Canvas one). */
@Composable
internal fun ShaderBackdrop(backdrop: Backdrop, modifier: Modifier, intensity: Float): Boolean = when (backdrop) {
    Backdrop.VAPOR -> VaporShaderSky(modifier, intensity)
    Backdrop.AERO -> AeroShaderSky(modifier, intensity)
    Backdrop.BOREALIS -> BorealisShaderSky(modifier, intensity)
    Backdrop.ABYSS -> AbyssShaderSky(modifier, intensity)
    Backdrop.MONSOON -> MonsoonShaderSky(modifier, intensity)
    Backdrop.LAVA -> LavaShaderSky(modifier, intensity)
    Backdrop.TROPICAL -> TropicalShaderSky(modifier, intensity)
    Backdrop.GALAXY -> GalaxyShaderSky(modifier, intensity)
    Backdrop.AURORA -> MeshShaderSky(modifier, intensity)
    else -> false
}

@Composable
private fun VaporShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(VaporwaveShader.source(if (shaderHighQuality) VaporwaveShader.STEPS_PC else VaporwaveShader.STEPS_PHONE)) ?: return false
    val sky = mix(Palette.Violet, Color.Black, 0.55f)
    val haze = mix(Palette.Coral, Palette.Violet, 0.4f)
    val glow = mix(Palette.Violet, Palette.Coral, 0.25f)
    val sun = Palette.Amber
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity) {
            color("uSky", sky); color("uHaze", haze); color("uGlow", glow); color("uSun", sun)
        }
        InkFade(0.55f)
    }
    return true
}

@Composable
private fun AeroShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(AeroBubblesShader.SOURCE) ?: return false
    val a = Palette.Sky
    val b = Palette.Mint
    val c = mix(Palette.Sky, Color.White, 0.6f)
    Box(modifier) {
        AeroSky(Modifier.fillParent(), intensity, shaderOn = true)
        ShaderCanvas(sh, Modifier.fillParent(), intensity * 0.8f) {
            set("uRows", 2.4f); set("uSpeed", 1f) // big bubbles (the original had 10 rows), one screen in ~11–20 s
            color("uColA", a); color("uColB", b); color("uColC", c)
        }
        InkFade(0.45f)
    }
    return true
}

@Composable
private fun BorealisShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(AuroraShader.source(if (shaderHighQuality) AuroraShader.STEPS_PC else AuroraShader.STEPS_PHONE)) ?: return false
    val low = Palette.Mint
    val top = Palette.Violet
    Box(modifier) {
        BorealisSky(Modifier.fillParent(), intensity, shaderOn = true)
        ShaderCanvas(sh, Modifier.fillParent(), intensity, frozenAt = 40f) {
            color("uColor", low); color("uColTop", top)
        }
        InkFade(0.4f)
    }
    return true
}

@Composable
private fun AbyssShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(AbyssShader.SOURCE) ?: return false
    val surface = mix(Palette.Sky, Palette.Ink, 0.45f)
    val deep = mix(surface, Palette.Ink, 0.6f)
    val hi = mix(Palette.Sky, Color.White, 0.45f)
    val r1 = mix(Palette.Mint, Color.White, 0.4f)
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity) {
            color("uSurface", surface); color("uDeep", deep); color("uHighlight", hi)
            color("uRay0", hi); color("uRay1", r1); color("uRay2", Color.White)
        }
        AbyssSky(Modifier.fillParent(), intensity, shaderOn = true) // drifting particles
        InkFade(0.45f)
    }
    return true
}

@Composable
private fun MonsoonShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val clouds = rememberBackdropShader(StormCloudShader.SOURCE) ?: return false
    val rain = rememberBackdropShader(RainShader.SOURCE) ?: return false
    val cloud = mix(Palette.Haze, Palette.Sky, 0.15f)
    val dark = mix(cloud, Palette.Ink, 0.6f)
    val light = mix(cloud, Color.White, 0.25f)
    val drop = mix(Palette.Sky, Palette.Text, 0.5f)
    Box(modifier) {
        ShaderCanvas(clouds, Modifier.fillParent(), intensity) {
            set("uDp", it.density); color("uC0", dark); color("uC1", cloud); color("uC2", light)
        }
        ShaderCanvas(rain, Modifier.fillParent(), intensity * 0.45f) {
            set("uAmount", it.size.width / (5f * it.density)); color("uColor", drop)
        }
        MonsoonSky(Modifier.fillParent(), intensity, shaderOn = true) // flash and ripples
        InkFade(0.5f)
    }
    return true
}

@Composable
private fun LavaShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(LavaShader.SOURCE) ?: return false
    val bgTop = mix(Palette.Violet, Palette.Ink, 0.7f)
    val bgBottom = mix(Palette.Coral, Palette.Ink, 0.6f)
    val blobTop = Palette.Coral
    val blobBottom = mix(Palette.Amber, Color.White, 0.2f)
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity) {
            color("uBgTop", bgTop); color("uBgBottom", bgBottom); color("uBlobTop", blobTop); color("uBlobBottom", blobBottom)
        }
        InkFade(0.55f)
    }
    return true
}

@Composable
private fun TropicalShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(TropicalShader.SOURCE) ?: return false
    // Same colours as the Canvas version, with a sunset low sky.
    val day = Palette.Ink.luminance() > 0.5f
    val skyTop = if (day) mix(Palette.Sky, Color.White, 0.15f) else mix(Color(0xFF050B24), Palette.Ink, 0.3f)
    val skyLow = if (day) mix(Palette.Amber, Palette.Coral, 0.35f) else mix(Palette.Coral, Palette.Ink, 0.55f)
    val sea = if (day) mix(Palette.Sky, Palette.Mint, 0.35f) else mix(Palette.Sky, Palette.Ink, 0.55f)
    val sun = if (day) Palette.Amber else mix(Palette.Amber, Palette.Coral, 0.3f)
    val land = if (day) mix(Palette.Mint, Color.Black, 0.35f) else mix(Palette.Mint, Palette.Ink, 0.7f)
    val sand = if (day) mix(Palette.Amber, Color.White, 0.45f) else mix(Palette.Amber, Palette.Ink, 0.6f)
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity) {
            color("uSkyTop", skyTop); color("uSkyLow", skyLow); color("uSun", sun)
            color("uSea", sea); color("uSeaDeep", mix(sea, Palette.Ink, 0.5f)); color("uLand", land); color("uSand", sand)
        }
        TropicalSky(Modifier.fillParent(), intensity, shaderOn = true) // clouds
        InkFade(0.55f)
    }
    return true
}

@Composable
private fun GalaxyShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(StarNestShader.source(if (shaderHighQuality) StarNestShader.VOLSTEPS_PC else StarNestShader.VOLSTEPS_PHONE)) ?: return false
    val tint = Palette.Violet
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity) { color("uTint", tint); set("uTintAmount", 0.35f) }
        InkFade(0.55f)
    }
    return true
}

@Composable
private fun MeshShaderSky(modifier: Modifier, intensity: Float): Boolean {
    val sh = rememberBackdropShader(MeshGradientShader.SOURCE) ?: return false
    val glow = if (ThemeState.isLight) 0.55f else 1f
    Box(modifier) {
        ShaderCanvas(sh, Modifier.fillParent(), intensity * glow) {
            color("uC0", Palette.Coral); color("uC1", Palette.Violet); color("uC2", Palette.Mint); color("uC3", Palette.Ink)
        }
        InkFade(0.35f)
    }
    return true
}

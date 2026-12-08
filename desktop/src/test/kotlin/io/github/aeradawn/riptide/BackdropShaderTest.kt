package io.github.aeradawn.riptide

import io.github.aeradawn.riptide.ui.shaders.AbyssShader
import io.github.aeradawn.riptide.ui.shaders.AeroBubblesShader
import io.github.aeradawn.riptide.ui.shaders.AuroraShader
import io.github.aeradawn.riptide.ui.shaders.LavaShader
import io.github.aeradawn.riptide.ui.shaders.MeshGradientShader
import io.github.aeradawn.riptide.ui.shaders.RainShader
import io.github.aeradawn.riptide.ui.shaders.StarNestShader
import io.github.aeradawn.riptide.ui.shaders.StormCloudShader
import io.github.aeradawn.riptide.ui.shaders.TropicalShader
import io.github.aeradawn.riptide.ui.shaders.VaporwaveShader
import org.jetbrains.skia.RuntimeEffect
import kotlin.test.Test
import kotlin.test.fail

/**
 * Every backdrop shader compiles as Skia SkSL (the PC path; AGSL on Android is the same language).
 * A shader that fails at run time only falls back to the Canvas drawing, so this is where it shows.
 */
class BackdropShaderTest {
    private val sources = mapOf(
        "Vaporwave phone" to VaporwaveShader.source(VaporwaveShader.STEPS_PHONE),
        "Vaporwave PC" to VaporwaveShader.source(VaporwaveShader.STEPS_PC),
        "Aero bubbles" to AeroBubblesShader.SOURCE,
        "Aurora" to AuroraShader.source(AuroraShader.STEPS_PHONE),
        "Rain" to RainShader.SOURCE,
        "Star Nest" to StarNestShader.source(StarNestShader.VOLSTEPS_PHONE),
        "Lava" to LavaShader.SOURCE,
        "Mesh gradient" to MeshGradientShader.SOURCE,
        "Storm clouds" to StormCloudShader.SOURCE,
        "Abyss" to AbyssShader.SOURCE,
        "Tropical" to TropicalShader.SOURCE,
    )

    @Test
    fun allCompile() {
        // No Skia native library on this machine: nothing to check here.
        try { org.jetbrains.skia.impl.Library.staticLoad() } catch (e: Throwable) { println("Skia not available: $e"); return }
        val errors = sources.mapNotNull { (name, src) ->
            runCatching { RuntimeEffect.makeForShader(src) }.exceptionOrNull()?.let { "$name: ${it.message}" }
        }
        if (errors.isNotEmpty()) fail("Backdrop shaders that don't compile:\n" + errors.joinToString("\n"))
    }
}

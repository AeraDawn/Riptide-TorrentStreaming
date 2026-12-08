package io.github.aeradawn.riptide

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import io.github.aeradawn.riptide.ui.shaders.BackdropShader
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** An animated background shader on the PC (Skia SkSL). A new Skia shader is made each frame. */
class SkslBackdropShader(source: String) : BackdropShader {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(source))

    override fun set(name: String, vararg v: Float) {
        runCatching {
            when (v.size) {
                1 -> builder.uniform(name, v[0])
                2 -> builder.uniform(name, v[0], v[1])
                3 -> builder.uniform(name, v[0], v[1], v[2])
                4 -> builder.uniform(name, v[0], v[1], v[2], v[3])
            }
        }
    }

    override fun brush(): Brush = ShaderBrush(builder.makeShader())
}

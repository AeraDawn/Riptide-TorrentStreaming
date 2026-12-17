package io.github.aeradawn.riptide

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import io.github.aeradawn.riptide.ui.shaders.BackdropShader

/** An animated background shader on Android 13+ (AGSL). Uniforms are changed in place each frame. */
@RequiresApi(33)
class AgslBackdropShader(source: String) : BackdropShader {
    private val shader = RuntimeShader(source)
    private val brush = ShaderBrush(shader)

    override fun set(name: String, vararg v: Float) {
        // Throws for a name the compiler dropped (unused); that's fine to ignore.
        runCatching {
            when (v.size) {
                1 -> shader.setFloatUniform(name, v[0])
                2 -> shader.setFloatUniform(name, v[0], v[1])
                3 -> shader.setFloatUniform(name, v[0], v[1], v[2])
                4 -> shader.setFloatUniform(name, v[0], v[1], v[2], v[3])
            }
        }
    }

    override fun brush(): Brush = brush
}

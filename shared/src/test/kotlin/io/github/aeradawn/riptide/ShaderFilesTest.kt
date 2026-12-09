package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ShaderFilesTest {
    private val mpv = """// licence text
//!PARAM STRENGTH
//!TYPE float
0.5

//!DESC first
//!HOOK MAIN
//!BIND HOOKED
//!SAVE feat
vec4 hook() { return HOOKED_tex(HOOKED_pos) * STRENGTH; }

//!DESC second
//!HOOK MAIN
//!BIND HOOKED
//!BIND feat
//!WIDTH feat.w 2 *
//!HEIGHT feat.h 2 *
//!WHEN OUTPUT.w MAIN.w / 1.200 >
vec4 hook() { return feat_texOff(vec2(1.0, 0.0)); }
"""

    private val libretro = """#version 130
#pragma parameter hardScan "hardScan" -8.0 -20.0 0.0 1.0
#if defined(VERTEX)
void main() {}
#elif defined(FRAGMENT)
void main() {}
#endif
"""

    @Test fun mpvPasses() {
        val f = ShaderFiles.parse(mpv)
        assertEquals(0, f.lines)
        assertEquals(2, f.passes.size)
        val (a, b) = f.passes
        assertEquals("feat", a.save); assertEquals(listOf("HOOKED"), a.binds); assertEquals("MAIN.w", a.width)
        assertEquals("MAIN", b.save); assertEquals(listOf("HOOKED", "feat"), b.binds); assertEquals("feat.w 2 *", b.width)
        assertTrue("#define STRENGTH 0.5" in a.fragment)
        assertTrue(a.fragment.startsWith("#version 300 es"))
        assertTrue("#define feat_texOff(o)" in b.fragment)
    }

    @Test fun definesWinOverParams() {
        val f = ShaderFiles.parse(mpv, defines = mapOf("STRENGTH" to "1.0"))
        assertTrue("#define STRENGTH 1.0" in f.passes[0].fragment)
        assertTrue("#define STRENGTH 0.5" !in f.passes[0].fragment)
    }

    @Test fun libretroPass() {
        val f = ShaderFiles.parse(libretro, overrides = mapOf("hardScan" to -12f))
        assertEquals(480, f.lines)
        val p = f.passes.single()
        assertTrue(p.libretro)
        assertEquals(-12f, p.params["hardScan"])
        assertTrue(p.vertex.startsWith("#version 100\n#define VERTEX"))
        assertTrue("#version 130" !in p.fragment)
        assertEquals("OUTPUT.w", p.width)
    }

    @Test fun riptideLine() {
        val f = ShaderFiles.parse("//!RIPTIDE lines=240 ntsc\n$libretro")
        assertEquals(240, f.lines); assertTrue(f.ntsc)
        assertEquals(0, ShaderFiles.parse("//!RIPTIDE lines=0\n$libretro").lines)
    }

    @Test fun rpn() {
        val v = ShaderFiles.Vars { mapOf("MAIN.w" to 1280f, "MAIN.h" to 720f, "OUTPUT.w" to 2400f)[it] }
        assertEquals(853f, ShaderFiles.rpn("MAIN.w 480 * MAIN.h /", v), 1f)
        assertEquals(1f, ShaderFiles.rpn("OUTPUT.w MAIN.w / 1.200 >", v))
        assertEquals(0f, ShaderFiles.rpn("OUTPUT.w MAIN.w / 1.200 > !", v))
        assertFailsWith<IllegalArgumentException> { ShaderFiles.rpn("NOPE.w 2 *", v) }
    }

    @Test fun downscalePass() {
        val p = ShaderFiles.downscale(480)
        assertEquals("480", p.height); assertEquals("MAIN", p.save)
    }

    @Test fun rejectsOthers() {
        assertFailsWith<IllegalArgumentException> { ShaderFiles.parse("#version 450\n#pragma stage vertex") }
        assertFailsWith<IllegalArgumentException> { ShaderFiles.parse("shaders = 2\nshader0 = a.glsl") }
        assertFailsWith<IllegalArgumentException> { ShaderFiles.parse("void main() {}") }
        assertFailsWith<IllegalArgumentException> { ShaderFiles.parse("//!TEXTURE lut\n//!SIZE 2 2\n00\n//!HOOK MAIN\n//!BIND HOOKED\nvec4 hook(){return vec4(0.0);}") }
    }

    @Test fun shaderIds() {
        assertEquals("Mine", PictureEffects.shaderName(PictureEffects.shaderId("Mine")))
        assertEquals("Mine", PictureEffects.label(PictureEffects.shaderId("Mine")))
        assertEquals("NTSC", PictureEffects.label("NTSC"))
    }
}

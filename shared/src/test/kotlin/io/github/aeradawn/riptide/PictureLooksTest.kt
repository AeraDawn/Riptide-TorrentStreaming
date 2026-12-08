package io.github.aeradawn.riptide

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PictureLooksTest {
    private fun apply(m: FloatArray, r: Float, g: Float, b: Float) =
        FloatArray(3) { row -> m[row] * r + m[4 + row] * g + m[8 + row] * b + m[12 + row] }

    @Test fun originalIsIdentity() = assertContentEquals(PictureLook.IDENTITY, PictureLooks.preset("OFF")!!.matrix())

    @Test fun monoMakesGrey() {
        val out = apply(PictureLook("x", "x", saturation = 0f).matrix(), 1f, 0f, 0f)
        assertEquals(out[0], out[1], 1e-5f); assertEquals(out[1], out[2], 1e-5f)
        assertEquals(0.2126f, out[0], 1e-4f)
    }

    @Test fun contrastKeepsMidGrey() {
        val out = apply(PictureLook("x", "x", contrast = 1.3f).matrix(), 0.5f, 0.5f, 0.5f)
        out.forEach { assertEquals(0.5f, it, 1e-5f) }
    }

    @Test fun lutIds() {
        assertEquals("My look", PictureLooks.lutName(PictureLooks.lutId("My look")))
        assertEquals("Vivid", PictureLooks.label("VIVID"))
    }

    private fun identityCube(n: Int) = buildString {
        append("TITLE \"t\"\nLUT_3D_SIZE $n\n")
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n)
            append("${r / (n - 1f)} ${g / (n - 1f)} ${b / (n - 1f)}\n")
    }

    @Test fun parsesRedFastest() {
        val lut = CubeLut.parse(identityCube(2))
        assertEquals(2, lut.size)
        assertEquals(0xFFFF0000.toInt(), lut.at(1, 0, 0))
        assertEquals(0xFF0000FF.toInt(), lut.at(0, 0, 1))
    }

    @Test fun bigLutIsHalved() {
        val lut = CubeLut.parse(identityCube(65))
        assertEquals(33, lut.size)
        assertEquals(0xFFFFFFFF.toInt(), lut.at(32, 32, 32))
    }

    @Test fun badFilesSayWhy() {
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_1D_SIZE 4\n0 0 0") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\n0 0 0") }
        assertTrue(runCatching { CubeLut.parse("hello") }.exceptionOrNull() is IllegalArgumentException)
    }
}

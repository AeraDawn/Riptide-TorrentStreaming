package io.github.aeradawn.riptide

import java.io.File

/**
 * R1: colour looks for the Android player. A look is a preset (one colour matrix, so one GPU pass)
 * or an imported .cube LUT. Ids: "OFF", a preset id, or "LUT:<name>". The platform turns these
 * into effects (`app/VideoLooks.kt`); this file has no player code so it can be tested.
 */
data class PictureLook(
    val id: String,
    val label: String,
    val red: Float = 1f,
    val green: Float = 1f,
    val blue: Float = 1f,
    /** 1 = as is, 0 = black and white. */
    val saturation: Float = 1f,
    /** 1 = as is; scales around mid grey. */
    val contrast: Float = 1f,
    /** Added to every channel (-1..1). */
    val brightness: Float = 0f,
) {
    /**
     * One 4x4 colour matrix (column-major, as OpenGL wants) applying, in order: channel scale,
     * saturation, contrast, brightness.
     */
    fun matrix(): FloatArray {
        val scale = diag(red, green, blue)
        // Luma-keeping saturation (BT.709 weights): mix each colour with its grey.
        val lr = 0.2126f; val lg = 0.7152f; val lb = 0.0722f
        val s = saturation
        val sat = floatArrayOf(
            lr * (1 - s) + s, lr * (1 - s), lr * (1 - s), 0f,
            lg * (1 - s), lg * (1 - s) + s, lg * (1 - s), 0f,
            lb * (1 - s), lb * (1 - s), lb * (1 - s) + s, 0f,
            0f, 0f, 0f, 1f,
        )
        val c = contrast
        val off = 0.5f * (1 - c) + brightness
        val con = floatArrayOf(
            c, 0f, 0f, 0f,
            0f, c, 0f, 0f,
            0f, 0f, c, 0f,
            off, off, off, 1f,
        )
        return mul(con, mul(sat, scale))
    }

    companion object {
        val IDENTITY = diag(1f, 1f, 1f)

        private fun diag(r: Float, g: Float, b: Float) = floatArrayOf(
            r, 0f, 0f, 0f,
            0f, g, 0f, 0f,
            0f, 0f, b, 0f,
            0f, 0f, 0f, 1f,
        )

        /** a × b, both column-major. */
        internal fun mul(a: FloatArray, b: FloatArray): FloatArray {
            val o = FloatArray(16)
            for (col in 0 until 4) for (row in 0 until 4) {
                var v = 0f
                for (k in 0 until 4) v += a[k * 4 + row] * b[col * 4 + k]
                o[col * 4 + row] = v
            }
            return o
        }
    }
}

object PictureLooks {
    const val OFF = "OFF"
    private const val LUT = "LUT:"

    val PRESETS = listOf(
        PictureLook(OFF, "Original"),
        PictureLook("VIVID", "Vivid", saturation = 1.3f, contrast = 1.1f),
        PictureLook("CINEMA", "Cinema", red = 1.04f, blue = 0.93f, saturation = 0.9f, contrast = 1.12f, brightness = -0.02f),
        PictureLook("ANIME", "Anime pop", saturation = 1.2f, contrast = 1.06f),
        PictureLook("WARM", "Warm", red = 1.06f, green = 1.01f, blue = 0.9f),
        PictureLook("COOL", "Cool", red = 0.92f, green = 0.99f, blue = 1.07f),
        PictureLook("LIFT", "Brighter shadows", contrast = 0.92f, brightness = 0.06f),
        PictureLook("MONO", "Black & white", saturation = 0f, contrast = 1.08f),
    )

    fun preset(id: String): PictureLook? = PRESETS.firstOrNull { it.id == id }
    fun lutId(name: String) = LUT + name
    fun lutName(id: String): String? = id.takeIf { it.startsWith(LUT) }?.removePrefix(LUT)
    fun label(id: String): String = preset(id)?.label ?: lutName(id) ?: "Original"
}

/**
 * Shader effects that run after the colour look (Android, `app/VideoFx.kt` + `app/FxChain.kt`; the
 * shader files are in `app/src/main/assets/shaders`). [credit] is shown in the Picture panel and the
 * licence notices; ported shaders keep their authors' terms. Imported shaders: "SHADER:<name>".
 */
data class PictureEffect(val id: String, val label: String, val credit: String? = null, val heavy: Boolean = false, val note: String? = null)

object PictureEffects {
    const val OFF = "OFF"
    private const val SHADER = "SHADER:"
    private const val RETRO = "Scaled to 480 lines with NTSC colour bleed, dot crawl and colour fringing."

    val ALL = listOf(
        PictureEffect(OFF, "None"),
        PictureEffect("CRT", "CRT · arcade", "crt-lottes by Timothy Lottes (public domain)", heavy = true, note = "$RETRO Shadow mask and glow."),
        PictureEffect("CRT_TV", "CRT · TV", "zfast_crt by Greg Hogan (GPL v2 or later)", note = "$RETRO Light aperture mask."),
        PictureEffect("NTSC", "NTSC", note = "$RETRO No tube: the signal only."),
        PictureEffect("VHS", "VHS tape"),
        PictureEffect("GRAIN", "Film grain"),
        PictureEffect("SHARPEN", "Sharpen", "FidelityFX CAS by AMD (MIT)"),
        PictureEffect("SHARPEN_MORE", "Sharpen more", "FidelityFX CAS by AMD (MIT)"),
        PictureEffect("ANIME4K", "Anime4K", "Anime4K CNN S by bloc97 (MIT)", heavy = true,
            note = "For anime: restores line art, and upscales ×2 when the video is much smaller than the screen."),
    )

    fun get(id: String): PictureEffect? = ALL.firstOrNull { it.id == id }
    fun shaderId(name: String) = SHADER + name
    fun shaderName(id: String): String? = id.takeIf { it.startsWith(SHADER) }?.removePrefix(SHADER)
    fun label(id: String): String = get(id)?.label ?: shaderName(id) ?: "None"
}

/** A parsed 3D LUT:[argb] in .cube order (red changes fastest, then green, then blue). */
class CubeLut(val size: Int, val argb: IntArray) {
    fun at(r: Int, g: Int, b: Int) = argb[r + size * (g + size * b)]

    companion object {
        /** Largest size sent to the GPU (it's stored as an N × N² picture; 65² is past many phones' limit). */
        const val MAX_SIZE = 64

        /** Parses a .cube file. Throws IllegalArgumentException with a message for the user. */
        fun parse(text: String): CubeLut = parse(text.reader())

        /**
         * Reads line by line into plain arrays: a size-65 LUT is 824k numbers, and boxing them
         * (plus the whole file as one string) ran the app out of memory on resume (2026-12-09).
         */
        fun parse(reader: java.io.Reader): CubeLut {
            var size = 0
            var values: FloatArray? = null
            var count = 0
            reader.buffered().useLines { lines ->
                for (raw in lines) {
                    val line = raw.substringBefore('#').trim()
                    if (line.isEmpty()) continue
                    if (line[0].isLetter()) {
                        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
                        when (parts[0].uppercase()) {
                            "LUT_1D_SIZE" -> throw IllegalArgumentException("1D LUTs aren't supported, only 3D ones.")
                            "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 2..256 }
                                ?: throw IllegalArgumentException("The LUT size isn't valid.")
                            "DOMAIN_MIN" -> require(parts.drop(1).all { it.toFloatOrNull() == 0f }) { "Only LUTs for the usual 0–1 range are supported." }
                            "DOMAIN_MAX" -> require(parts.drop(1).all { it.toFloatOrNull() == 1f }) { "Only LUTs for the usual 0–1 range are supported." }
                            // TITLE and other keywords some tools write (LUT_3D_INPUT_RANGE…) are skipped.
                        }
                        continue
                    }
                    require(size > 0) { "This file has no LUT_3D_SIZE line before its colours; is it a .cube LUT?" }
                    val v = values ?: FloatArray(size * size * size * 3).also { values = it }
                    val t = java.util.StringTokenizer(line)
                    require(t.countTokens() == 3) { "This doesn't look like a .cube LUT." }
                    require(count + 3 <= v.size) { "The file has more colours than a size $size LUT." }
                    repeat(3) { v[count++] = t.nextToken().toFloatOrNull() ?: throw IllegalArgumentException("This doesn't look like a .cube LUT.") }
                }
            }
            require(size > 0) { "This file has no LUT_3D_SIZE line; is it a .cube LUT?" }
            val v = values
            require(v != null && count == v.size) { "The file has ${count / 3} colours; a size $size LUT needs ${size * size * size}." }
            val argb = IntArray(size * size * size) { i ->
                fun ch(k: Int) = (v[i * 3 + k].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                (0xFF shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
            }
            var lut = CubeLut(size, argb)
            // 65 → 33 (every other point keeps the corners exact).
            while (lut.size > MAX_SIZE) {
                require((lut.size - 1) % 2 == 0) { "This LUT is too big (size ${lut.size}); use one of size $MAX_SIZE or less." }
                lut = lut.half()
            }
            return lut
        }
    }

    private fun half(): CubeLut {
        val n = (size + 1) / 2
        return CubeLut(n, IntArray(n * n * n) { i -> at(2 * (i % n), 2 * (i / n % n), 2 * (i / (n * n))) })
    }
}

/** Imported LUTs, kept as .cube files in the app's data folder. */
object LutStore {
    internal var dir: () -> File = { File(Platform.dataDir, "luts") }
    private val cache = HashMap<String, CubeLut>()

    fun names(): List<String> =
        dir().listFiles { f -> f.isFile && f.name.endsWith(".cube") }?.map { it.name.removeSuffix(".cube") }?.sortedBy { it.lowercase() }.orEmpty()

    /** Checks and saves a LUT; returns its name. Throws IllegalArgumentException when it isn't usable. */
    fun import(fileName: String, bytes: ByteArray): String {
        val lut = CubeLut.parse(bytes.inputStream().reader())
        val name = fileName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").trim().take(40).ifBlank { "LUT" }
        val f = File(dir().apply { mkdirs() }, "$name.cube")
        SafeFiles.write(f, bytes)
        synchronized(cache) { cache[name] = lut }
        return name
    }

    /** Null when the file is gone or no longer parses. */
    fun load(name: String): CubeLut? {
        synchronized(cache) { cache[name] }?.let { return it }
        val f = File(dir(), "$name.cube").takeIf { it.isFile } ?: return null
        val lut = runCatching { f.reader().use { CubeLut.parse(it) } }.getOrNull() ?: return null
        synchronized(cache) { cache[name] = lut }
        return lut
    }

    fun remove(name: String) {
        synchronized(cache) { cache.remove(name) }
        File(dir(), "$name.cube").delete()
    }
}


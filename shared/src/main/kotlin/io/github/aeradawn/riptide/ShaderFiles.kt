package io.github.aeradawn.riptide

import java.io.File

/**
 * Video effect shaders as files (R1). Two common formats are read, so shaders can be added on the fly:
 *  - mpv user shaders ("//!HOOK MAIN" blocks; Anime4K and most mpv shaders): one or more passes, each
 *    reading named textures and saving one; sizes and "//!WHEN" are mpv's RPN expressions.
 *  - libretro single-pass GLSL (RetroArch glsl-shaders: one file with VERTEX and FRAGMENT parts,
 *    "#pragma parameter" settings). These are made for low-res games, so the video is first scaled to
 *    480 lines; the pass then draws at the screen's size.
 * A "//!RIPTIDE lines=N ntsc" line changes that: lines=0 keeps the video's size, ntsc adds the
 * composite-signal stage (riptide-ntsc.glsl). The GPU side is app/FxChain.kt.
 */
data class ShaderPass(
    val libretro: Boolean,
    val desc: String,
    val vertex: String,
    val fragment: String,
    /** Textures read, by name. MAIN (also HOOKED) is the picture so far. */
    val binds: List<String>,
    /** The name this pass's output is saved under; the last pass's output is the result. */
    val save: String,
    /** RPN expressions; names: <texture>.w/.h, MAIN, OUTPUT (the video's size on screen). */
    val width: String,
    val height: String,
    val whenExpr: String? = null,
    /** libretro "#pragma parameter" values (overrides applied). */
    val params: Map<String, Float> = emptyMap(),
)

/** A parsed file: its passes and how the video is fed to it. */
data class ShaderFile(val passes: List<ShaderPass>, val lines: Int, val ntsc: Boolean)

object ShaderFiles {
    /** Throws IllegalArgumentException with a message for the person when the file can't be used. */
    fun parse(text: String, overrides: Map<String, Float> = emptyMap(), defines: Map<String, String> = emptyMap()): ShaderFile {
        val src = text.replace("\r\n", "\n")
        val directive = src.lines().firstOrNull { it.trim().startsWith("//!RIPTIDE") }?.trim()?.removePrefix("//!RIPTIDE").orEmpty()
        val opts = directive.split(' ', '\t').filter { it.isNotBlank() }
        val lines = opts.firstOrNull { it.startsWith("lines=") }?.removePrefix("lines=")?.toIntOrNull()
        val ntsc = "ntsc" in opts
        val body = src.lines().filterNot { it.trim().startsWith("//!RIPTIDE") }.joinToString("\n")
        return when {
            "//!HOOK" in body -> ShaderFile(parseMpv(body, defines), (lines ?: 0).coerceIn(0, 2160), ntsc)
            Regex("""defined\s*\(?\s*VERTEX""").containsMatchIn(body) || "#ifdef VERTEX" in body ->
                ShaderFile(listOf(parseLibretro(body, overrides)), (lines ?: 480).coerceIn(0, 2160), ntsc)
            "#version 450" in body || "#pragma stage" in body ->
                throw IllegalArgumentException("That's a Vulkan .slang shader. Use the .glsl version (libretro glsl-shaders) instead.")
            body.trimStart().startsWith("shaders") || Regex("""(?m)^\s*shader0\s*=""").containsMatchIn(body) ->
                throw IllegalArgumentException("That's a preset (.glslp). Import the .glsl shader file itself.")
            else -> throw IllegalArgumentException("This doesn't look like an mpv (//!HOOK) or libretro (.glsl) shader.")
        }
    }

    // ---- mpv ----

    private const val MPV_HEAD = """#version 300 es
precision highp float;
precision highp int;
in vec2 vTexCoord;
out vec4 riptideColor;
uniform vec2 out_size;
uniform vec2 input_size;
uniform vec2 target_size;
uniform int frame;
uniform float random;
uniform float time;
"""

    const val MPV_VERTEX = """#version 300 es
in vec4 aFramePosition;
out vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""

    private fun parseMpv(text: String, defines: Map<String, String>): List<ShaderPass> {
        // A "//!" line after code starts the next block.
        val blocks = mutableListOf<MutableList<String>>()
        var inBody = true
        for (line in text.lines()) {
            val header = line.startsWith("//!")
            if (header && inBody) blocks += mutableListOf<String>()
            if (blocks.isEmpty()) continue // licence and comments before the first block
            blocks.last() += line
            inBody = !header
        }
        val params = StringBuilder()
        defines.forEach { (k, v) -> params.append("#define $k $v\n") }
        val passes = mutableListOf<ShaderPass>()
        for (b in blocks) {
            val head = b.takeWhile { it.startsWith("//!") }.associate { l ->
                val k = l.removePrefix("//!").substringBefore(' ').uppercase()
                k to l.removePrefix("//!").substringAfter(' ', "").trim()
            }
            val code = b.dropWhile { it.startsWith("//!") }
            when {
                "PARAM" in head -> {
                    val name = head.getValue("PARAM")
                    val value = code.firstOrNull { it.isNotBlank() }?.trim() ?: continue
                    if (name !in defines) params.append("#define $name $value\n")
                }
                "TEXTURE" in head -> throw IllegalArgumentException("This shader has its own textures (//!TEXTURE), which aren't supported.")
                "BUFFER" in head || "COMPUTE" in head -> throw IllegalArgumentException("Compute shaders aren't supported.")
                "HOOK" in head -> {
                    val binds = b.filter { it.startsWith("//!BIND ") }.map { it.substringAfter(' ').trim() }
                    if (binds.isEmpty()) throw IllegalArgumentException("A pass reads no texture (no //!BIND).")
                    val sb = StringBuilder(MPV_HEAD).append(params)
                    for (n in binds) {
                        sb.append("uniform sampler2D $n;\nuniform vec2 ${n}_pt;\n")
                        sb.append("#define ${n}_pos vTexCoord\n#define ${n}_size (1.0 / ${n}_pt)\n#define ${n}_mul 1.0\n")
                        sb.append("#define ${n}_raw $n\n#define ${n}_rot mat2(1.0)\n#define ${n}_off vec2(0.0)\n")
                        sb.append("#define ${n}_tex(p) texture($n, p)\n#define ${n}_texOff(o) texture($n, vTexCoord + (o) * ${n}_pt)\n")
                    }
                    code.forEach { sb.append(it).append('\n') }
                    sb.append("void main() { riptideColor = hook(); }\n")
                    passes += ShaderPass(
                        libretro = false,
                        desc = head["DESC"] ?: "pass ${passes.size + 1}",
                        vertex = MPV_VERTEX,
                        fragment = sb.toString(),
                        binds = binds,
                        save = head["SAVE"]?.takeIf { it != "HOOKED" } ?: "MAIN",
                        width = head["WIDTH"] ?: "MAIN.w",
                        height = head["HEIGHT"] ?: "MAIN.h",
                        whenExpr = head["WHEN"],
                    )
                }
            }
        }
        if (passes.isEmpty()) throw IllegalArgumentException("No passes found (//!HOOK).")
        return passes
    }

    // ---- libretro ----

    private fun parseLibretro(text: String, overrides: Map<String, Float>): ShaderPass {
        val params = LinkedHashMap<String, Float>()
        Regex("""(?m)^\s*#pragma\s+parameter\s+(\w+)\s+"[^"]*"\s+(-?[\d.eE+-]+)""").findAll(text).forEach {
            it.groupValues[2].toFloatOrNull()?.let { v -> params[it.groupValues[1]] = v }
        }
        overrides.forEach { (k, v) -> params[k] = v }
        // GLES wants #version first: drop theirs, use 100 (libretro's GLSL is written to run on GLES2).
        val rest = text.lines().filterNot { it.trim().startsWith("#version") }.joinToString("\n")
        fun stage(name: String) = "#version 100\n#define $name\n#define PARAMETER_UNIFORM\n$rest\n"
        return ShaderPass(true, "libretro", stage("VERTEX"), stage("FRAGMENT"), listOf("MAIN"), "MAIN", "OUTPUT.w", "OUTPUT.h", null, params)
    }

    /**
     * The first pass for low-res shaders: the video scaled to [lines] lines, averaged over each
     * output pixel's area (so 1080p or 4K doesn't shimmer), keeping its shape.
     */
    fun downscale(lines: Int): ShaderPass = parseMpv(
        """//!DESC Riptide scale to $lines lines
//!HOOK MAIN
//!BIND HOOKED
//!SAVE MAIN
//!WIDTH HOOKED.w $lines * HOOKED.h /
//!HEIGHT $lines
vec4 hook() {
  vec2 foot = HOOKED_size / out_size;
  vec4 sum = vec4(0.0);
  for (int j = 0; j < 4; j++)
    for (int i = 0; i < 4; i++)
      sum += HOOKED_tex(HOOKED_pos + ((vec2(float(i), float(j)) + 0.5) / 4.0 - 0.5) * foot * HOOKED_pt);
  return sum / 16.0;
}
""", emptyMap(),
    ).single()

    /** Name and values for RPN names: "<texture>.w" etc. */
    fun interface Vars { fun get(name: String): Float? }

    /** mpv's size/condition expressions: numbers, names, + - * / > < = ! (and "%"). */
    fun rpn(expr: String, vars: Vars): Float {
        val st = ArrayDeque<Float>()
        for (t in expr.trim().split(Regex("\\s+"))) {
            val n = t.toFloatOrNull()
            when {
                n != null -> st.addLast(n)
                t == "!" -> st.addLast(if (st.removeLast() == 0f) 1f else 0f)
                t.length == 1 && t in "+-*/><=%" -> {
                    require(st.size >= 2) { "Bad expression: $expr" }
                    val b = st.removeLast(); val a = st.removeLast()
                    st.addLast(when (t) {
                        "+" -> a + b; "-" -> a - b; "*" -> a * b; "/" -> a / b; "%" -> a % b
                        ">" -> if (a > b) 1f else 0f; "<" -> if (a < b) 1f else 0f
                        else -> if (a == b) 1f else 0f
                    })
                }
                else -> st.addLast(vars.get(t) ?: throw IllegalArgumentException("Unknown size '$t' in: $expr"))
            }
        }
        require(st.size == 1) { "Bad expression: $expr" }
        return st.last()
    }
}

/** Imported shader files (Android), like [LutStore]. Ids: [PictureEffects.shaderId]. */
object ShaderStore {
    internal var dir: () -> File = { File(Platform.dataDir, "shaders") }

    fun names(): List<String> =
        dir().listFiles { f -> f.isFile && f.name.endsWith(".glsl") }?.map { it.name.removeSuffix(".glsl") }?.sortedBy { it.lowercase() }.orEmpty()

    /** Checks and saves a shader; returns its name. Throws IllegalArgumentException when it can't be used. */
    fun import(fileName: String, text: String): String {
        ShaderFiles.parse(text)
        val name = fileName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").trim().take(40).ifBlank { "Shader" }
        SafeFiles.write(File(dir().apply { mkdirs() }, "$name.glsl"), text)
        return name
    }

    fun load(name: String): String? = File(dir(), "$name.glsl").takeIf { it.isFile }?.readText()

    fun remove(name: String) { File(dir(), "$name.glsl").delete() }
}

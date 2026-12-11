package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * App theme state. Deliberately independent of the system's light/dark setting.
 * [forceDark] can force a dark look (unused by the player now: it follows the theme).
 */
object ThemeState {
    /** Colour theme (see [Themes]). */
    var mode by mutableStateOf("GALAXY")
    /** LIGHT, DARK or BLACK: every theme comes in all three. */
    var brightness by mutableStateOf("DARK")
    /** Barebones: no animations, and only the plain theme in light / dark / black. */
    var barebones by mutableStateOf(false)
    var accent by mutableStateOf("SUNSET")
    /** Hue (0–360) of the "Custom" accent. */
    var customHue by mutableIntStateOf(200)
    var reduceMotion by mutableStateOf(false)
    var aurora by mutableStateOf(true)
    /** Background effect strength: 0.4 subtle … 1.6 bold. */
    var glow by mutableFloatStateOf(1f)
    /** DEFAULT, SERIF, MONO or ROUNDED. */
    var font by mutableStateOf("DEFAULT")
    /** Text size multiplier (0.9–1.3). */
    var textScale by mutableFloatStateOf(1f)
    /** Corner roundness multiplier: 0 square … 1.6 extra round. */
    var corners by mutableFloatStateOf(1f)
    /** Text weight of headings: BOLD (default) or LIGHT. */
    var headings by mutableStateOf("BOLD")
    var forceDark by mutableStateOf(false)
    /** "Opaque buttons" setting: buttons, chips and search bars get solid backgrounds. */
    var opaqueButtons by mutableStateOf(true)
    /** Search bars are solid when asked, and always in Vaporwave (its busy backdrop hurts legibility). */
    val opaqueSearch: Boolean get() = opaqueButtons || isVapor

    val preset: ThemePreset get() = when {
        forceDark -> resolveTheme("DEFAULT", "DARK")
        barebones -> resolveTheme("DEFAULT", brightness)
        else -> resolveTheme(mode, brightness)
    }
    val isLight: Boolean get() = preset.light
    val isAero: Boolean get() = preset.backdrop == Backdrop.AERO
    val isVapor: Boolean get() = preset.backdrop == Backdrop.VAPOR
    /** Chosen background animation ("AUTO" = the theme's own). */
    var background by mutableStateOf("AUTO")
    /** The background actually drawn. */
    val backdrop: Backdrop get() = when {
        barebones -> Backdrop.NONE
        // Black: pixels off — except Tropical island and Galaxy, whose black looks keep their night skies.
        background == "AUTO" -> if (brightness == "BLACK" && preset.backdrop != Backdrop.TROPICAL && preset.backdrop != Backdrop.GALAXY) Backdrop.NONE else preset.backdrop
        else -> runCatching { Backdrop.valueOf(background) }.getOrDefault(preset.backdrop)
    }
    val isBlack: Boolean get() = brightness == "BLACK"
}

/** Corner radius scaled by the "Corners" setting. */
fun r(base: Int): Dp = (base * ThemeState.corners).dp

enum class Backdrop { AURORA, AERO, VAPOR, BOREALIS, ABYSS, MONSOON, LAVA, TROPICAL, GALAXY, NONE }

/**
 * A complete colour theme. [accent1]/[accent2] null = use the chosen accent colour.
 */
class ThemePreset(
    val name: String,
    val light: Boolean,
    val ink: Long, val night: Long, val dusk: Long, val haze: Long,
    val text: Long, val textDim: Long, val textFaint: Long,
    val accent1: Long? = null, val accent2: Long? = null,
    val mint: Long? = null, val amber: Long? = null, val sky: Long? = null,
    val backdrop: Backdrop = Backdrop.AURORA,
    /** Gradient for buttons and highlights, when the theme has its own. */
    val brand: List<Long>? = null,
)

/** The hand-made palettes the themes are built from (each in its native light or dark). */
private val RawPresets: Map<String, ThemePreset> = linkedMapOf(
    "DARK" to ThemePreset("Dark", false, 0xFF09090F, 0xFF14141F, 0xFF1D1D2C, 0xFF2E2E43, 0xFFFFFFFF, 0xFFC9C8DC, 0xFF9A99B3),
    "BLACK" to ThemePreset("OLED black", false, 0xFF000000, 0xFF000000, 0xFF000000, 0xFF262626, 0xFFFFFFFF, 0xFFBDBDBD, 0xFF8A8A8A, backdrop = Backdrop.NONE),
    "LIGHT" to ThemePreset("Light", true, 0xFFF5F3FA, 0xFFFFFFFF, 0xFFECE9F5, 0xFFD9D5E6, 0xFF14121E, 0xFF4E4A63, 0xFF6E6A85),
    "MIDNIGHT" to ThemePreset("Midnight blue", false, 0xFF070B1A, 0xFF101833, 0xFF172245, 0xFF26345F, 0xFFFFFFFF, 0xFFC3CCEA, 0xFF8E9AC0),
    "NORD" to ThemePreset("Nord", false, 0xFF2E3440, 0xFF3B4252, 0xFF434C5E, 0xFF4C566A, 0xFFECEFF4, 0xFFD8DEE9, 0xFFA3ABBA,
        0xFF88C0D0, 0xFF81A1C1, mint = 0xFFA3BE8C, amber = 0xFFEBCB8B, sky = 0xFF8FBCBB),
    "DRACULA" to ThemePreset("Dracula", false, 0xFF1E1F29, 0xFF282A36, 0xFF343746, 0xFF44475A, 0xFFF8F8F2, 0xFFD6D6E6, 0xFF9EA2C2,
        0xFFFF79C6, 0xFFBD93F9, mint = 0xFF50FA7B, amber = 0xFFF1FA8C, sky = 0xFF8BE9FD),
    "CATPPUCCIN" to ThemePreset("Catppuccin", false, 0xFF181825, 0xFF1E1E2E, 0xFF313244, 0xFF45475A, 0xFFCDD6F4, 0xFFBAC2DE, 0xFF9399B2,
        0xFFF5C2E7, 0xFFCBA6F7, mint = 0xFFA6E3A1, amber = 0xFFF9E2AF, sky = 0xFF89DCEB),
    "ROSEPINE" to ThemePreset("Rosé Pine", false, 0xFF191724, 0xFF1F1D2E, 0xFF26233A, 0xFF403D52, 0xFFE0DEF4, 0xFFC4C0DE, 0xFF908CAA,
        0xFFEBBCBA, 0xFFC4A7E7, mint = 0xFF9CCFD8, amber = 0xFFF6C177, sky = 0xFF31748F),
    "GRUVBOX" to ThemePreset("Gruvbox", false, 0xFF1D2021, 0xFF282828, 0xFF32302F, 0xFF504945, 0xFFFBF1C7, 0xFFEBDBB2, 0xFFA89984,
        0xFFFE8019, 0xFFFABD2F, mint = 0xFFB8BB26, amber = 0xFFFABD2F, sky = 0xFF83A598),
    "FOREST" to ThemePreset("Forest night", false, 0xFF0B1410, 0xFF13201A, 0xFF1A2B23, 0xFF2A4136, 0xFFF1FFF6, 0xFFC5DCCD, 0xFF8FAA99,
        0xFF5BD69A, 0xFFB5E36B, sky = 0xFF6FD3C4),
    "CYBERPUNK" to ThemePreset("Cyberpunk", false, 0xFF0A0A0F, 0xFF121218, 0xFF1A1A24, 0xFF2D2D3D, 0xFFF5F5F5, 0xFFCFCFE0, 0xFF9A9AB0,
        0xFFFCEE0A, 0xFF00F0FF, mint = 0xFF00FF9F, amber = 0xFFFCEE0A, sky = 0xFF00F0FF, brand = listOf(0xFFFCEE0A, 0xFFFF2A6D, 0xFF00F0FF)),
    "VAPOR" to ThemePreset("Vaporwave", false, 0xFF14082B, 0xFF221040, 0xFF2C1552, 0xFF4A2A7A, 0xFFFFFFFF, 0xFFE2C6FF, 0xFFB394DB,
        0xFFFF71CE, 0xFF01CDFE, mint = 0xFF05FFA1, amber = 0xFFFFFB96, sky = 0xFF01CDFE, backdrop = Backdrop.VAPOR,
        brand = listOf(0xFFFF71CE, 0xFFB967FF, 0xFF01CDFE)),
    "BOREALIS" to ThemePreset("Northern lights", false, 0xFF050B14, 0xFF0C1624, 0xFF13213A, 0xFF22344F, 0xFFF2FAFF, 0xFFC6D6E8, 0xFF8EA3BE,
        0xFF4DFFB4, 0xFFA27BFF, mint = 0xFF4DFFB4, amber = 0xFFFFD36E, sky = 0xFF5FD8FF, backdrop = Backdrop.BOREALIS,
        brand = listOf(0xFF4DFFB4, 0xFF3FD8FF, 0xFFA27BFF)),
    "ABYSS" to ThemePreset("Deep sea", false, 0xFF021018, 0xFF06202E, 0xFF0A2C3E, 0xFF14455C, 0xFFEFFCFF, 0xFFBFDDE6, 0xFF86AAB8,
        0xFF2EE6D6, 0xFF3A8DFF, mint = 0xFF5CF2B0, amber = 0xFFFFD27A, sky = 0xFF6FD8FF, backdrop = Backdrop.ABYSS,
        brand = listOf(0xFF2EE6D6, 0xFF1FB5E8, 0xFF3A8DFF)),
    "MONSOON" to ThemePreset("Monsoon", false, 0xFF0D1117, 0xFF161C24, 0xFF1E2630, 0xFF2E3946, 0xFFF1F5FA, 0xFFC5CFDC, 0xFF8D99A8,
        0xFF7FB8FF, 0xFF9AA8FF, mint = 0xFF6EE7B7, amber = 0xFFFFD166, sky = 0xFF7FB8FF, backdrop = Backdrop.MONSOON,
        brand = listOf(0xFF7FB8FF, 0xFF5B8DEF, 0xFF9AA8FF)),
    "LAVA" to ThemePreset("Lava lamp", false, 0xFF160A12, 0xFF22101C, 0xFF2E1525, 0xFF4A2238, 0xFFFFF3F7, 0xFFE9C6D4, 0xFFB78FA2,
        0xFFFF6B35, 0xFFFF2E88, mint = 0xFF7CF29C, amber = 0xFFFFB13B, sky = 0xFF6FC8FF, backdrop = Backdrop.LAVA,
        brand = listOf(0xFFFFB13B, 0xFFFF6B35, 0xFFFF2E88)),
    "TROPICAL" to ThemePreset("Tropical island", false, 0xFF04161C, 0xFF0A2129, 0xFF0F2D36, 0xFF1D4A55, 0xFFF2FFFC, 0xFFBFE3DD, 0xFF86ADA8,
        0xFFFF8A65, 0xFF2EE6C9, mint = 0xFF5BE39A, amber = 0xFFFFC857, sky = 0xFF4FD6F2, backdrop = Backdrop.TROPICAL,
        brand = listOf(0xFFFFC857, 0xFFFF8A65, 0xFF2EE6C9)),
    "TROPICAL_DAY" to ThemePreset("Tropical island", true, 0xFFE9FBF8, 0xFFFFFFFF, 0xFFF0FBF7, 0xFFBFE9E2, 0xFF083A3A, 0xFF2D5E5A, 0xFF4E7A75,
        0xFFE85D3C, 0xFF00A6A6, mint = 0xFF2BB673, amber = 0xFFFFB020, sky = 0xFF2FB8DA, backdrop = Backdrop.TROPICAL,
        brand = listOf(0xFFFFB020, 0xFFFF7A59, 0xFF00A6A6)),
    "GALAXY" to ThemePreset("Galaxy", false, 0xFF05040F, 0xFF0D0B1F, 0xFF15122E, 0xFF2A2550, 0xFFF4F2FF, 0xFFCAC4EE, 0xFF948DC0,
        0xFFB46BFF, 0xFF4FC3FF, mint = 0xFF6EF2C0, amber = 0xFFFFD36B, sky = 0xFF6FA8FF, backdrop = Backdrop.GALAXY,
        brand = listOf(0xFFFF6BD5, 0xFFB46BFF, 0xFF4FC3FF)),
    "AERO_DARK" to ThemePreset("Aero night", false, 0xFF061726, 0xD90E2A40, 0xFF12324C, 0xFF2A5577, 0xFFF0FAFF, 0xFFC0DCF0, 0xFF88A9C4,
        0xFF39B6FF, 0xFF5BD66A, mint = 0xFF7ED957, amber = 0xFFFFD45C, sky = 0xFF6FD0FF, backdrop = Backdrop.AERO,
        brand = listOf(0xFF39B6FF, 0xFF0A78C8, 0xFF1E9E3E, 0xFF7ED957)),
    "AERO" to ThemePreset("Frutiger Aero", true, 0xFFE4F4FF, 0xD9FFFFFF, 0xFFF1FAFF, 0xFFB9DCF2, 0xFF0A2440, 0xFF2C5372, 0xFF4F7391,
        0xFF0A78C8, 0xFF1E9E3E, backdrop = Backdrop.AERO, brand = listOf(0xFF39B6FF, 0xFF0A78C8, 0xFF1E9E3E, 0xFF7ED957)),
    "SOLARIZED" to ThemePreset("Solarized light", true, 0xFFFDF6E3, 0xFFFFFBEF, 0xFFEEE8D5, 0xFFDDD6C1, 0xFF073642, 0xFF4F646B, 0xFF6F7F85,
        0xFFCB4B16, 0xFF268BD2, mint = 0xFF859900, amber = 0xFFB58900, sky = 0xFF2AA198),
    "SEPIA" to ThemePreset("Sepia paper", true, 0xFFF4ECD8, 0xFFFBF5E6, 0xFFEADFC4, 0xFFD8C9A6, 0xFF3B2F1E, 0xFF5E4C33, 0xFF7D6A4E,
        0xFF9C4A1A, 0xFF6B4E9B),
    "SAKURA" to ThemePreset("Sakura", true, 0xFFFFF4F7, 0xFFFFFFFF, 0xFFFDE7EE, 0xFFF4CCD9, 0xFF3A1D29, 0xFF6B4250, 0xFF8E6573,
        0xFFD6336C, 0xFF9C36B5),
)

/**
 * Themes as offered in Settings. Each has a light, a dark and a black (OLED) look: the ones
 * not hand-made are derived from the theme's own colours.
 */
private class ThemeDef(val name: String, val dark: ThemePreset?, val light: ThemePreset?, val black: ThemePreset? = null)

private val ThemeDefs: Map<String, ThemeDef> = linkedMapOf<String, ThemeDef>().apply {
    put("DEFAULT", ThemeDef("Classic", RawPresets["DARK"], RawPresets["LIGHT"], RawPresets["BLACK"]))
    put("AERO", ThemeDef("Frutiger Aero", RawPresets["AERO_DARK"], RawPresets["AERO"]))
    put("TROPICAL", ThemeDef("Tropical island", RawPresets["TROPICAL"], RawPresets["TROPICAL_DAY"]))
    for ((k, p) in RawPresets) {
        if (k in setOf("DARK", "LIGHT", "BLACK", "AERO", "AERO_DARK", "TROPICAL", "TROPICAL_DAY")) continue
        put(k, ThemeDef(p.name.removeSuffix(" light").removeSuffix(" night").removeSuffix(" blue"), if (p.light) null else p, if (p.light) p else null))
    }
}

private val resolved = java.util.concurrent.ConcurrentHashMap<String, ThemePreset>()

/** The palette for theme [key] in [brightness] (LIGHT, DARK or BLACK). */
fun resolveTheme(key: String, brightness: String): ThemePreset = resolved.getOrPut("$key/$brightness") {
    val d = ThemeDefs[key] ?: ThemeDefs.getValue("DEFAULT")
    val dark = d.dark ?: deriveDark(d.light!!)
    when (brightness) {
        "LIGHT" -> d.light ?: deriveLight(dark)
        "BLACK" -> d.black ?: deriveBlack(dark)
        else -> dark
    }.let { p -> ThemePreset(d.name, p.light, p.ink, p.night, p.dusk, p.haze, p.text, p.textDim, p.textFaint, p.accent1, p.accent2, p.mint, p.amber, p.sky, p.backdrop, p.brand) }
}

/** An animation length, or 0 in barebones mode (no animations at all). */
fun motionMs(ms: Int): Int = if (ThemeState.barebones) 0 else ms

/** Every theme in the current brightness, in picker order. */
val Presets: Map<String, ThemePreset> get() = ThemeDefs.keys.associateWith { resolveTheme(it, ThemeState.brightness) }

/** Old theme keys (from before light/dark/black were separate) → (theme, brightness). */
fun migrateTheme(old: String): Pair<String, String>? = when (old) {
    "DARK" -> "DEFAULT" to "DARK"
    "LIGHT" -> "DEFAULT" to "LIGHT"
    "BLACK" -> "DEFAULT" to "BLACK"
    "AERO_DARK" -> "AERO" to "DARK"
    "AERO", "SOLARIZED", "SEPIA", "SAKURA" -> old to "LIGHT"
    else -> null
}

// ---- Deriving the looks a theme wasn't designed with ----

private fun hueOf(argb: Long): Float {
    val r = (argb shr 16 and 255) / 255f; val g = (argb shr 8 and 255) / 255f; val b = (argb and 255) / 255f
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val dd = max - min
    if (dd == 0f) return 240f
    val h = when (max) { r -> 60 * (((g - b) / dd) % 6); g -> 60 * ((b - r) / dd + 2); else -> 60 * ((r - g) / dd + 4) }
    return if (h < 0) h + 360 else h
}
private fun lum(argb: Long): Float {
    val r = (argb shr 16 and 255) / 255f; val g = (argb shr 8 and 255) / 255f; val b = (argb and 255) / 255f
    return 0.2126f * r + 0.7152f * g + 0.0722f * b
}
private fun hsvL(h: Float, s: Float, v: Float): Long = Color.hsv(((h % 360) + 360) % 360, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)).toArgbLong()
private fun Color.toArgbLong(): Long = (0xFF000000L) or ((red * 255).toLong() shl 16) or ((green * 255).toLong() shl 8) or (blue * 255).toLong()
private fun mixL(a: Long, b: Long, t: Float): Long = lerp(Color(a or 0xFF000000), Color(b or 0xFF000000), t).toArgbLong()
private fun ThemePreset.themeHue(): Float = hueOf(brand?.firstOrNull() ?: accent1 ?: haze)
private fun ThemePreset.saturated(): Float = if (accent1 == null && brand == null) 0.18f else 0.4f

/** Accents readable on a light background: darken the bright ones. */
private fun forLight(c: Long?): Long? = c?.let { if (lum(it) > 0.45f) mixL(it, 0xFF000000, ((lum(it) - 0.45f) * 1.2f).coerceIn(0.15f, 0.5f)) else it }
/** Accents readable on a dark background: lighten the deep ones. */
private fun forDark(c: Long?): Long? = c?.let { if (lum(it) < 0.35f) mixL(it, 0xFFFFFFFF, ((0.35f - lum(it)) * 1.4f).coerceIn(0.15f, 0.45f)) else it }

private fun deriveLight(p: ThemePreset): ThemePreset {
    val h = p.themeHue(); val s = p.saturated()
    return ThemePreset(p.name, true,
        ink = hsvL(h, s * 0.18f, 0.97f), night = hsvL(h, s * 0.06f, 1f), dusk = hsvL(h, s * 0.25f, 0.93f), haze = hsvL(h, s * 0.45f, 0.84f),
        text = hsvL(h, 0.55f, 0.13f), textDim = hsvL(h, 0.35f, 0.33f), textFaint = hsvL(h, 0.22f, 0.47f),
        accent1 = forLight(p.accent1), accent2 = forLight(p.accent2), mint = forLight(p.mint), amber = forLight(p.amber), sky = forLight(p.sky),
        backdrop = p.backdrop, brand = p.brand?.map { forLight(it)!! })
}

private fun deriveDark(p: ThemePreset): ThemePreset {
    val h = p.themeHue(); val s = p.saturated()
    return ThemePreset(p.name, false,
        ink = hsvL(h, s * 1.1f, 0.07f), night = hsvL(h, s, 0.11f), dusk = hsvL(h, s * 0.9f, 0.15f), haze = hsvL(h, s * 0.75f, 0.26f),
        text = hsvL(h, 0.05f, 0.99f), textDim = hsvL(h, 0.14f, 0.84f), textFaint = hsvL(h, 0.14f, 0.64f),
        accent1 = forDark(p.accent1), accent2 = forDark(p.accent2), mint = forDark(p.mint), amber = forDark(p.amber), sky = forDark(p.sky),
        backdrop = p.backdrop, brand = p.brand?.map { forDark(it)!! })
}

/** True black for OLED screens: the theme's dark look with its background switched off. */
private fun deriveBlack(p: ThemePreset): ThemePreset = ThemePreset(p.name, false,
    ink = 0xFF000000, night = mixL(0xFF000000, p.night, 0.45f), dusk = mixL(0xFF000000, p.dusk, 0.55f), haze = mixL(0xFF000000, p.haze, 0.8f),
    text = p.text, textDim = p.textDim, textFaint = p.textFaint,
    accent1 = p.accent1, accent2 = p.accent2, mint = p.mint, amber = p.amber, sky = p.sky, backdrop = p.backdrop, brand = p.brand)

/** Accent pairs: (primary, secondary) for dark themes and darker versions for light. */
private class Accent(val dark1: Long, val dark2: Long, val light1: Long, val light2: Long)

private val accents = linkedMapOf(
    "SUNSET" to Accent(0xFFFF5C7A, 0xFF8B5CFF, 0xFFE0315A, 0xFF6A3DE8),
    "OCEAN" to Accent(0xFF3FA9F5, 0xFF5B5BF0, 0xFF1170C4, 0xFF3D3DD1),
    "FOREST" to Accent(0xFF2DD4A3, 0xFF1B9AAA, 0xFF0B8A63, 0xFF0F6F7C),
    "EMBER" to Accent(0xFFFF8A3D, 0xFFE8364E, 0xFFC4520A, 0xFFC21F38),
    "ORCHID" to Accent(0xFFF25FC0, 0xFF9B5DE5, 0xFFC21C8E, 0xFF7536C9),
    "GOLD" to Accent(0xFFFFC93C, 0xFFFF7A3D, 0xFFB07A00, 0xFFC4520A),
    "LIME" to Accent(0xFFB6F23D, 0xFF2DD4A3, 0xFF5E8C00, 0xFF0B8A63),
    "CRIMSON" to Accent(0xFFFF3B5C, 0xFFB3122E, 0xFFC8102E, 0xFF8A0F24),
    "AQUA" to Accent(0xFF2BE4F0, 0xFF3F7CF5, 0xFF0A8A96, 0xFF1F55C4),
    "LAVENDER" to Accent(0xFFC7A6FF, 0xFFFF9ECF, 0xFF7A4FD1, 0xFFC2407F),
    "MONO" to Accent(0xFFE6E6EE, 0xFF9C9CB0, 0xFF2E2E3A, 0xFF5A5A6E),
)

private fun hsv(h: Float, s: Float, v: Float) = Color.hsv(((h % 360f) + 360f) % 360f, s, v)

/** Names and preview colours for the accent picker ("CUSTOM" uses [ThemeState.customHue]). */
val AccentChoices: List<Triple<String, Color, Color>>
    get() = accents.map { (k, a) -> Triple(k, Color(a.dark1), Color(a.dark2)) } +
        Triple("CUSTOM", hsv(ThemeState.customHue.toFloat(), 0.65f, 1f), hsv(ThemeState.customHue + 40f, 0.7f, 0.95f))

/**
 * Colours. Neutrals come from the theme; accents come from the theme (if it has its own)
 * or the chosen accent, darkened on light themes so small text stays readable.
 */
object Palette {
    private val p get() = ThemeState.preset
    private val l get() = p.light
    private val a get() = accents[ThemeState.accent] ?: accents.getValue("SUNSET")
    private val custom get() = ThemeState.accent == "CUSTOM"

    val Ink get() = Color(p.ink)     // background
    val Night get() = Color(p.night) // cards
    val Dusk get() = Color(p.dusk)   // raised / menus
    val Haze get() = Color(p.haze)   // borders, tracks
    val Text get() = Color(p.text)
    val TextDim get() = Color(p.textDim)
    val TextFaint get() = Color(p.textFaint)

    val Coral get() = p.accent1?.let { Color(it) } ?: when {   // primary accent
        custom -> hsv(ThemeState.customHue.toFloat(), 0.65f, if (l) 0.72f else 1f)
        else -> Color(if (l) a.light1 else a.dark1)
    }
    val Violet get() = p.accent2?.let { Color(it) } ?: when {  // secondary accent
        custom -> hsv(ThemeState.customHue + 40f, 0.7f, if (l) 0.65f else 0.95f)
        else -> Color(if (l) a.light2 else a.dark2)
    }
    val Mint get() = p.mint?.let { Color(it) } ?: if (l) Color(0xFF0E9F63) else Color(0xFF3DDC97)
    val Amber get() = p.amber?.let { Color(it) } ?: if (l) Color(0xFFA86400) else Color(0xFFFFC857)
    val Sky get() = p.sky?.let { Color(it) } ?: if (l) Color(0xFF1279A8) else Color(0xFF4CC9F0)

    /** Fully opaque surface for pop-ups and sheets (cards can be see-through in some themes). */
    val Sheet get() = androidx.compose.ui.graphics.lerp(Ink, Color(p.night).copy(alpha = 1f), Color(p.night).alpha)

    /**
     * Background of buttons, chips and fields: a faint see-through tint, or (with "Opaque
     * buttons" on) a solid surface with the same contrast, so busy backgrounds don't show through.
     */
    fun glass(alpha: Float): Color =
        if (ThemeState.opaqueButtons) androidx.compose.ui.graphics.lerp(Sheet, Text, (alpha * 1.3f).coerceAtMost(0.3f)) else Text.copy(alpha = alpha)

    /** For scrims and badges drawn over artwork: the same in every theme. */
    val Scrim = Color(0xFF09090F)
}

val BrandGradient: Brush get() = ThemeState.preset.brand?.let { b -> Brush.linearGradient(b.map { Color(it) }) }
    ?: Brush.linearGradient(listOf(Palette.Coral, Palette.Violet))
val BrandGradientH: Brush get() = ThemeState.preset.brand?.let { b -> Brush.horizontalGradient(b.map { Color(it) }) }
    ?: Brush.horizontalGradient(listOf(Palette.Coral, Palette.Violet))

private fun scheme() = if (ThemeState.isLight) lightColorScheme(
    primary = Palette.Coral, onPrimary = Color.White,
    primaryContainer = lerp(Palette.Coral, Color.White, 0.8f), onPrimaryContainer = lerp(Palette.Coral, Color.Black, 0.6f),
    secondary = Palette.Violet, onSecondary = Color.White,
    secondaryContainer = lerp(Palette.Violet, Color.White, 0.8f), onSecondaryContainer = lerp(Palette.Violet, Color.Black, 0.6f),
    tertiary = Palette.Mint,
    background = Palette.Ink, onBackground = Palette.Text,
    surface = Palette.Ink, onSurface = Palette.Text,
    surfaceVariant = Palette.Dusk, onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Palette.Night, surfaceContainerLow = Palette.Night, surfaceContainer = Palette.Night,
    surfaceContainerHigh = Palette.Dusk, surfaceContainerHighest = Palette.Haze,
    outline = Palette.Haze, outlineVariant = Palette.Dusk,
    error = Color(0xFFC62828),
) else darkColorScheme(
    primary = Palette.Coral, onPrimary = Color.White,
    primaryContainer = lerp(Palette.Coral, Palette.Ink, 0.75f), onPrimaryContainer = Palette.Coral,
    secondary = Palette.Violet, onSecondary = Color.White,
    secondaryContainer = lerp(Palette.Violet, Palette.Ink, 0.75f), onSecondaryContainer = lerp(Palette.Violet, Color.White, 0.6f),
    tertiary = Palette.Mint,
    background = Palette.Ink, onBackground = Palette.Text,
    surface = Palette.Ink, onSurface = Palette.Text,
    surfaceVariant = Palette.Dusk, onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Palette.Ink, surfaceContainerLow = Palette.Night, surfaceContainer = Palette.Night,
    surfaceContainerHigh = Palette.Dusk, surfaceContainerHighest = Palette.Haze,
    outline = Palette.Haze, outlineVariant = lerp(Palette.Haze, Palette.Ink, 0.5f),
    error = Color(0xFFFF6B6B),
)

private fun fontFamily(): FontFamily = when (ThemeState.font) {
    "SERIF" -> FontFamily.Serif
    "MONO" -> FontFamily.Monospace
    "ROUNDED" -> FontFamily.SansSerif
    else -> FontFamily.Default
}

private fun typography(): Typography {
    val base = Typography()
    val f = fontFamily()
    val light = ThemeState.headings == "LIGHT"
    fun h(w: FontWeight) = if (light) FontWeight.Light else w
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = f),
        displayMedium = base.displayMedium.copy(fontFamily = f),
        displaySmall = base.displaySmall.copy(fontFamily = f, fontWeight = h(FontWeight.Black), letterSpacing = (-1).sp),
        headlineLarge = base.headlineLarge.copy(fontFamily = f, fontWeight = h(FontWeight.Black), letterSpacing = (-0.8).sp),
        headlineMedium = base.headlineMedium.copy(fontFamily = f, fontWeight = h(FontWeight.ExtraBold), letterSpacing = (-0.6).sp),
        headlineSmall = base.headlineSmall.copy(fontFamily = f, fontWeight = h(FontWeight.ExtraBold), letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontFamily = f, fontWeight = h(FontWeight.Bold), letterSpacing = (-0.2).sp),
        titleMedium = base.titleMedium.copy(fontFamily = f, fontWeight = FontWeight.Bold),
        titleSmall = base.titleSmall.copy(fontFamily = f, fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontFamily = f, fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontFamily = f, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp),
        labelSmall = base.labelSmall.copy(fontFamily = f, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
        bodyLarge = base.bodyLarge.copy(fontFamily = f, lineHeight = 24.sp),
        bodyMedium = base.bodyMedium.copy(fontFamily = f, lineHeight = 21.sp),
        bodySmall = base.bodySmall.copy(fontFamily = f),
    )
}

private fun shapes() = Shapes(
    extraSmall = RoundedCornerShape(r(8)),
    small = RoundedCornerShape(r(12)),
    medium = RoundedCornerShape(r(18)),
    large = RoundedCornerShape(r(24)),
    extraLarge = RoundedCornerShape(r(32)),
)

/** Section caption style: small caps, wide tracking. */
val CaptionStyle get() = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, fontFamily = fontFamily())

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * ThemeState.textScale)) {
        MaterialTheme(colorScheme = scheme(), typography = typography(), shapes = shapes()) {
            // Plain Text/Icon outside a Surface would otherwise default to black.
            CompositionLocalProvider(LocalContentColor provides Palette.Text, content = content)
        }
    }
}

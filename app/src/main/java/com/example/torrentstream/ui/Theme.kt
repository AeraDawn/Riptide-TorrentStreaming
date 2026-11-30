package com.example.torrentstream.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * App theme state. Deliberately independent of the phone's light/dark setting.
 * [forceDark] is set while the player is open: video always plays on dark.
 */
object ThemeState {
    var mode by mutableStateOf("DARK")
    var accent by mutableStateOf("SUNSET")
    var reduceMotion by mutableStateOf(false)
    var aurora by mutableStateOf(true)
    var forceDark by mutableStateOf(false)
    /** Light themes: plain Light and Frutiger Aero (dark text on bright, glassy surfaces). */
    val isLight: Boolean get() = (mode == "LIGHT" || mode == "AERO") && !forceDark
    /** Frutiger Aero: sky blues, grass greens, glossy glass and bubbles. */
    val isAero: Boolean get() = mode == "AERO" && !forceDark
    /** Vaporwave: deep purple, neon pink and cyan, a retro sun over a grid. */
    val isVapor: Boolean get() = mode == "VAPOR" && !forceDark
    val isBlack: Boolean get() = mode == "BLACK" && !forceDark
}

/** Accent pairs: (primary, secondary) for dark themes and darker versions for light. */
private class Accent(val dark1: Long, val dark2: Long, val light1: Long, val light2: Long)

private val accents = mapOf(
    "SUNSET" to Accent(0xFFFF5C7A, 0xFF8B5CFF, 0xFFE0315A, 0xFF6A3DE8),
    "OCEAN" to Accent(0xFF3FA9F5, 0xFF5B5BF0, 0xFF1170C4, 0xFF3D3DD1),
    "FOREST" to Accent(0xFF2DD4A3, 0xFF1B9AAA, 0xFF0B8A63, 0xFF0F6F7C),
    "EMBER" to Accent(0xFFFF8A3D, 0xFFE8364E, 0xFFC4520A, 0xFFC21F38),
    "ORCHID" to Accent(0xFFF25FC0, 0xFF9B5DE5, 0xFFC21C8E, 0xFF7536C9),
)

/** Names and preview colours for the accent picker. */
val AccentChoices: List<Triple<String, Color, Color>> =
    accents.map { (k, a) -> Triple(k, Color(a.dark1), Color(a.dark2)) }

/**
 * Colours. Neutrals swap between light, dark and pure black; accents follow the chosen
 * accent and darken in light mode so small text in them stays readable on white.
 */
object Palette {
    private val l get() = ThemeState.isLight
    private val b get() = ThemeState.isBlack
    private val x get() = ThemeState.isAero
    private val v get() = ThemeState.isVapor
    private val a get() = accents[ThemeState.accent] ?: accents.getValue("SUNSET")

    // OLED black: true black everywhere; cards and menus are told apart by thin outlines.
    val Ink get() = when { x -> Color(0xFFE4F4FF); v -> Color(0xFF14082B); l -> Color(0xFFF5F3FA); b -> Color(0xFF000000); else -> Color(0xFF09090F) }   // background
    val Night get() = when { x -> Color(0xD9FFFFFF); v -> Color(0xFF221040); l -> Color(0xFFFFFFFF); b -> Color(0xFF000000); else -> Color(0xFF14141F) } // cards (glass in Aero)
    val Dusk get() = when { x -> Color(0xFFF1FAFF); v -> Color(0xFF2C1552); l -> Color(0xFFECE9F5); b -> Color(0xFF000000); else -> Color(0xFF1D1D2C) }  // raised / menus
    val Haze get() = when { x -> Color(0xFFB9DCF2); v -> Color(0xFF4A2A7A); l -> Color(0xFFD9D5E6); b -> Color(0xFF262626); else -> Color(0xFF2E2E43) }  // borders, tracks
    val Text get() = when { x -> Color(0xFF0A2440); l -> Color(0xFF14121E); else -> Color(0xFFFFFFFF) }
    val TextDim get() = when { x -> Color(0xFF2C5372); v -> Color(0xFFE2C6FF); l -> Color(0xFF4E4A63); b -> Color(0xFFBDBDBD); else -> Color(0xFFC9C8DC) }
    val TextFaint get() = when { x -> Color(0xFF4F7391); v -> Color(0xFFB394DB); l -> Color(0xFF6E6A85); b -> Color(0xFF8A8A8A); else -> Color(0xFF9A99B3) }

    // Aero has its own fixed accents: aqua blue and grass green.
    // Vaporwave has its own fixed accents too: hot pink and cyan.
    val Coral get() = when { x -> Color(0xFF0A78C8); v -> Color(0xFFFF71CE); else -> Color(if (l) a.light1 else a.dark1) }   // primary accent
    val Violet get() = when { x -> Color(0xFF1E9E3E); v -> Color(0xFF01CDFE); else -> Color(if (l) a.light2 else a.dark2) }  // secondary accent
    val Mint get() = when { v -> Color(0xFF05FFA1); l -> Color(0xFF0E9F63); else -> Color(0xFF3DDC97) }
    val Amber get() = when { v -> Color(0xFFFFFB96); l -> Color(0xFFA86400); else -> Color(0xFFFFC857) }
    val Sky get() = when { v -> Color(0xFF01CDFE); l -> Color(0xFF1279A8); else -> Color(0xFF4CC9F0) }

    /** For scrims and badges drawn over artwork: the same in every theme. */
    val Scrim = Color(0xFF09090F)
}

val BrandGradient get() = when {
    ThemeState.isAero -> Brush.linearGradient(listOf(Color(0xFF39B6FF), Color(0xFF0A78C8), Color(0xFF1E9E3E), Color(0xFF7ED957)))
    ThemeState.isVapor -> Brush.linearGradient(listOf(Color(0xFFFF71CE), Color(0xFFB967FF), Color(0xFF01CDFE)))
    else -> Brush.linearGradient(listOf(Palette.Coral, Palette.Violet))
}
val BrandGradientH get() = when {
    ThemeState.isAero -> Brush.horizontalGradient(listOf(Color(0xFF1A9BEA), Color(0xFF16A9A0), Color(0xFF2DB04B)))
    ThemeState.isVapor -> Brush.horizontalGradient(listOf(Color(0xFFFF71CE), Color(0xFFB967FF), Color(0xFF01CDFE)))
    else -> Brush.horizontalGradient(listOf(Palette.Coral, Palette.Violet))
}

private fun scheme() = if (ThemeState.isLight) lightColorScheme(
    primary = Palette.Coral, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD9E0), onPrimaryContainer = Color(0xFF5C0A20),
    secondary = Palette.Violet, onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6DDFF), onSecondaryContainer = Color(0xFF22105C),
    tertiary = Palette.Mint,
    background = Palette.Ink, onBackground = Palette.Text,
    surface = Palette.Ink, onSurface = Palette.Text,
    surfaceVariant = Palette.Dusk, onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Palette.Night, surfaceContainer = Palette.Night,
    surfaceContainerHigh = Palette.Dusk, surfaceContainerHighest = Palette.Haze,
    outline = Palette.Haze, outlineVariant = Palette.Dusk,
    error = Color(0xFFC62828),
) else darkColorScheme(
    primary = Palette.Coral, onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1622), onPrimaryContainer = Palette.Coral,
    secondary = Palette.Violet, onSecondary = Color.White,
    secondaryContainer = Color(0xFF261A47), onSecondaryContainer = Color(0xFFD9CCFF),
    tertiary = Palette.Mint,
    background = Palette.Ink, onBackground = Palette.Text,
    surface = Palette.Ink, onSurface = Palette.Text,
    surfaceVariant = Palette.Dusk, onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Palette.Ink, surfaceContainerLow = Palette.Night, surfaceContainer = Palette.Night,
    surfaceContainerHigh = Palette.Dusk, surfaceContainerHighest = Palette.Haze,
    outline = Palette.Haze, outlineVariant = Color(0xFF22222F),
    error = Color(0xFFFF6B6B),
)

private val base = Typography()
private val typography = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Black, letterSpacing = (-1).sp),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.8).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp),
    labelSmall = base.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
    bodyLarge = base.bodyLarge.copy(lineHeight = 24.sp),
    bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Section caption style: small caps, wide tracking. */
val CaptionStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme(), typography = typography, shapes = shapes) {
        // Plain Text/Icon outside a Surface would otherwise default to black.
        CompositionLocalProvider(LocalContentColor provides Palette.Text, content = content)
    }
}

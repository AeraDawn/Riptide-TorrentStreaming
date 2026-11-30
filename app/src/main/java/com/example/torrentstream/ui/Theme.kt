package com.example.torrentstream.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val Ink = Color(0xFF09090F)
    val Night = Color(0xFF12121C)
    val Dusk = Color(0xFF1B1B29)
    val Haze = Color(0xFF2A2A3D)
    val Coral = Color(0xFFFF5C7A)
    val Violet = Color(0xFF8B5CFF)
    val Mint = Color(0xFF3DDC97)
    val Amber = Color(0xFFFFC857)
    val Sky = Color(0xFF4CC9F0)
    val Text = Color(0xFFF4F3FF)
    val TextDim = Color(0xFFA3A2BD)
    val TextFaint = Color(0xFF6E6D88)
}

val BrandGradient = Brush.linearGradient(listOf(Palette.Coral, Palette.Violet))
val BrandGradientH = Brush.horizontalGradient(listOf(Palette.Coral, Palette.Violet))

private val colors = darkColorScheme(
    primary = Palette.Coral,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1622),
    onPrimaryContainer = Palette.Coral,
    secondary = Palette.Violet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF261A47),
    onSecondaryContainer = Color(0xFFD9CCFF),
    tertiary = Palette.Mint,
    background = Palette.Ink,
    onBackground = Palette.Text,
    surface = Palette.Ink,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Dusk,
    onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Palette.Ink,
    surfaceContainerLow = Palette.Night,
    surfaceContainer = Palette.Night,
    surfaceContainerHigh = Palette.Dusk,
    surfaceContainerHighest = Palette.Haze,
    outline = Palette.Haze,
    outlineVariant = Color(0xFF22222F),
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
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}

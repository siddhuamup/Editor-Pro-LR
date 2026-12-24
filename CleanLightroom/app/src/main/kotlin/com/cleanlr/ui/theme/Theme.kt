package com.cleanlr.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private fun buildDarkColorScheme() = darkColorScheme(
    primary = AppThemeState.current.active,
    secondary = AppThemeState.current.active,
    primaryContainer = AppThemeState.current.primary,
    onPrimaryContainer = SpectrumTextPrimary,
    background = SpectrumCanvas,
    surface = SpectrumSurface,
    surfaceVariant = Color(0xFF222226),
    surfaceContainerLowest = Color(0xFF0E0E10),
    surfaceContainerLow = Color(0xFF141416),
    surfaceContainer = Color(0xFF18181A),
    surfaceContainerHigh = Color(0xFF1E1E21),
    surfaceContainerHighest = Color(0xFF252529),
    outline = Color(0xFF3A3A3F),
    outlineVariant = Color(0xFF2B2B2F),
    onPrimary = SpectrumTextPrimary,
    onSecondary = SpectrumTextPrimary,
    onBackground = SpectrumTextPrimary,
    onSurface = SpectrumTextPrimary,
    onSurfaceVariant = SpectrumTextSecondary
)

private val SpectrumShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

@Composable
fun CleanLightroomTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = buildDarkColorScheme(),
        shapes = SpectrumShapes,
        typography = Typography,
        content = content
    )
}

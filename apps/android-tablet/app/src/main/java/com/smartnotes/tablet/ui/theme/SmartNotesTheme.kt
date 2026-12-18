package com.smartnotes.tablet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DeepCharcoalBg = Color(0xFF0D0E12)
val GlassSurfaceDark = Color(0xCC181A22)
val ElectricViolet = Color(0xFF8B5CF6)
val SlateTextLight = Color(0xFFF8FAFC)
val SlateMuted = Color(0xFF94A3B8)

private val DarkPalette = darkColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    background = DeepCharcoalBg,
    onBackground = SlateTextLight,
    surface = Color(0xFF161821),
    onSurface = SlateTextLight,
    surfaceVariant = Color(0xFF222533),
    onSurfaceVariant = SlateMuted,
)

private val LightPalette = lightColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
)

@Composable
fun SmartNotesTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkPalette else LightPalette,
        content = content,
    )
}

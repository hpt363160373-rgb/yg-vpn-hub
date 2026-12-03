package com.yg.vpnhub.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

private val Accent = Color(0xFF5B6CFF)
private val Violet = Color(0xFF8B5CF6)
private val Mint = Color(0xFF00C389)

val HeroBrush = Brush.linearGradient(listOf(Accent, Violet))

val CardDark = Color(0xFF161A24)
val CardLight = Color(0xFFFFFFFF)

private val Dark = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Mint,
    onSecondary = Color.White,
    background = Color(0xFF0A0C11),
    onBackground = Color(0xFFE9ECF3),
    surface = CardDark,
    onSurface = Color(0xFFE9ECF3),
    surfaceVariant = Color(0xFF1E2430),
    onSurfaceVariant = Color(0xFF98A2B3),
    outline = Color(0xFF2A3140),
    error = Color(0xFFFF6B6B),
)

private val Light = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Mint,
    onSecondary = Color.White,
    background = Color(0xFFF5F6FA),
    onBackground = Color(0xFF101522),
    surface = CardLight,
    onSurface = Color(0xFF101522),
    surfaceVariant = Color(0xFFEDEFF6),
    onSurfaceVariant = Color(0xFF6B7280),
    outline = Color(0xFFDCE0EA),
    error = Color(0xFFE5484D),
)

@Composable
fun YgTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

package com.hrism.stayalive.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = Color(0xFF006D3B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF97F7B5),
    onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF506353),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3E8D5),
    onSecondaryContainer = Color(0xFF0E1F12),
    tertiary = Color(0xFF3B6470),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBFE9F6),
    onTertiaryContainer = Color(0xFF001F27),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5FBF5),
    onBackground = Color(0xFF171D18),
    surface = Color(0xFFF5FBF5),
    onSurface = Color(0xFF171D18),
    surfaceVariant = Color(0xFFDCE5DA),
    onSurfaceVariant = Color(0xFF404942),
    surfaceTint = Color(0xFF006D3B),
    outline = Color(0xFF707971),
    outlineVariant = Color(0xFFC0C9BF),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2C322C),
    inverseOnSurface = Color(0xFFECF2E9),
    inversePrimary = Color(0xFF7BDB98),
    surfaceDim = Color(0xFFD5DBD4),
    surfaceBright = Color(0xFFF5FBF5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF5EE),
    surfaceContainer = Color(0xFFE9EFE8),
    surfaceContainerHigh = Color(0xFFE3EAE3),
    surfaceContainerHighest = Color(0xFFDDE4DD),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7BDB98),
    onPrimary = Color(0xFF00391D),
    primaryContainer = Color(0xFF00522B),
    onPrimaryContainer = Color(0xFF97F7B5),
    secondary = Color(0xFFB7CCB9),
    onSecondary = Color(0xFF233428),
    secondaryContainer = Color(0xFF394B3D),
    onSecondaryContainer = Color(0xFFD3E8D5),
    tertiary = Color(0xFFA3CDD9),
    onTertiary = Color(0xFF003640),
    tertiaryContainer = Color(0xFF214C57),
    onTertiaryContainer = Color(0xFFBFE9F6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1510),
    onBackground = Color(0xFFDEE5DC),
    surface = Color(0xFF0F1510),
    onSurface = Color(0xFFDEE5DC),
    surfaceVariant = Color(0xFF404942),
    onSurfaceVariant = Color(0xFFC0C9BF),
    surfaceTint = Color(0xFF7BDB98),
    outline = Color(0xFF8A9389),
    outlineVariant = Color(0xFF404942),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFDEE5DC),
    inverseOnSurface = Color(0xFF2C322C),
    inversePrimary = Color(0xFF006D3B),
    surfaceDim = Color(0xFF0F1510),
    surfaceBright = Color(0xFF353B35),
    surfaceContainerLowest = Color(0xFF0A0F0B),
    surfaceContainerLow = Color(0xFF171D18),
    surfaceContainer = Color(0xFF1B211C),
    surfaceContainerHigh = Color(0xFF252B26),
    surfaceContainerHighest = Color(0xFF303631),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun StayAliveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        content = content,
    )
}

/**
 * 常驻绿框使用单独的绿，不依赖主题强调色，浅色/深色背景上都清晰可见。
 */
@Composable
fun keepAliveGreen(darkTheme: Boolean = isSystemInDarkTheme()): Color =
    if (darkTheme) Color(0xFF8FE3A6) else Color(0xFF0A873E)

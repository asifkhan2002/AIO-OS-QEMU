package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = CyanOnPrimary,
    primaryContainer = CyanPrimaryContainer,
    onPrimaryContainer = CyanPrimary,
    secondary = TealSecondary,
    onSecondary = CyanOnPrimary,
    background = ObsidianBg,
    onBackground = SlateText,
    surface = GraphiteSurface,
    onSurface = SlateText,
    surfaceVariant = ElevatedPanel,
    onSurfaceVariant = MutedText,
    outline = SteelBorder,
    error = StatusError,
    errorContainer = StatusErrorBgDark,
    onErrorContainer = StatusError
)

private val LightColorScheme = lightColorScheme(
    primary = DeepTealPrimary,
    onPrimary = CrispWhite,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = DeepTealPrimary,
    secondary = DeepTealPrimary,
    onSecondary = CrispWhite,
    background = PaperBg,
    onBackground = DarkInk,
    surface = CrispWhite,
    onSurface = DarkInk,
    surfaceVariant = LightPanel,
    onSurfaceVariant = SecondaryInk,
    outline = LightBorder,
    error = StatusError,
    errorContainer = StatusErrorBgLight,
    onErrorContainer = StatusError
)

val AioOsShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun AioOsTheme(
    themeMode: String = "dark",
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = AioOsShapes,
        content = content
    )
}

package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.data.local.AppThemeMode

private val AfterLifeLightColorScheme = lightColorScheme(
    primary = CharcoalInk,
    onPrimary = AlabasterSurface,
    primaryContainer = MistSurface,
    onPrimaryContainer = CharcoalInk,
    secondary = CharcoalElevated,
    onSecondary = AlabasterSurface,
    secondaryContainer = MistSurfaceHigh,
    onSecondaryContainer = CharcoalInk,
    tertiary = SignalVermilionLight,
    onTertiary = AlabasterSurface,
    tertiaryContainer = SignalVermilionContainerLight,
    onTertiaryContainer = SignalVermilionLight,
    background = AlabasterCanvas,
    onBackground = CharcoalInk,
    surface = AlabasterSurface,
    onSurface = CharcoalInk,
    surfaceVariant = MistSurface,
    onSurfaceVariant = SlateSecondary,
    surfaceContainerLowest = AlabasterSurface,
    surfaceContainerLow = MistSurfaceLow,
    surfaceContainer = MistSurface,
    surfaceContainerHigh = MistSurfaceHigh,
    surfaceContainerHighest = MistSurfaceHighest,
    outline = HairlineOutlineStrong,
    outlineVariant = HairlineOutline,
    error = MinimalCoralError,
    onError = AlabasterSurface,
    errorContainer = MinimalCoralContainer,
    onErrorContainer = MinimalCoralError
)

private val AfterLifeDarkColorScheme = darkColorScheme(
    primary = AlabasterInk,
    onPrimary = ObsidianCanvas,
    primaryContainer = ObsidianSurfaceContainer,
    onPrimaryContainer = AlabasterInk,
    secondary = AlabasterInkMuted,
    onSecondary = ObsidianCanvas,
    secondaryContainer = ObsidianSurfaceHigh,
    onSecondaryContainer = AlabasterInk,
    tertiary = SignalVermilionDark,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = SignalVermilionContainerDark,
    onTertiaryContainer = SignalVermilionDark,
    background = ObsidianCanvas,
    onBackground = AlabasterInk,
    surface = ObsidianSurface,
    onSurface = AlabasterInk,
    surfaceVariant = ObsidianSurfaceContainer,
    onSurfaceVariant = ObsidianSlateSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutlineStrong,
    outlineVariant = ObsidianOutline,
    error = DarkCoralError,
    onError = ObsidianCanvas,
    errorContainer = DarkCoralContainer,
    onErrorContainer = DarkCoralError
)

private val AfterLifeAmoledColorScheme = darkColorScheme(
    primary = AlabasterInk,
    onPrimary = AmoledCanvas,
    primaryContainer = AmoledSurfaceContainer,
    onPrimaryContainer = AlabasterInk,
    secondary = AlabasterInkMuted,
    onSecondary = AmoledCanvas,
    secondaryContainer = AmoledSurfaceHigh,
    onSecondaryContainer = AlabasterInk,
    tertiary = SignalVermilionDark,
    onTertiary = AmoledCanvas,
    tertiaryContainer = SignalVermilionContainerDark,
    onTertiaryContainer = SignalVermilionDark,
    background = AmoledCanvas,
    onBackground = AlabasterInk,
    surface = AmoledSurface,
    onSurface = AlabasterInk,
    surfaceVariant = AmoledSurfaceContainer,
    onSurfaceVariant = ObsidianSlateSecondary,
    surfaceContainerLowest = AmoledCanvas,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurfaceContainer,
    surfaceContainerHigh = AmoledSurfaceHigh,
    surfaceContainerHighest = AmoledSurfaceHighest,
    outline = AmoledOutlineStrong,
    outlineVariant = AmoledOutline,
    error = DarkCoralError,
    onError = AmoledCanvas,
    errorContainer = DarkCoralContainer,
    onErrorContainer = DarkCoralError
)

val AfterLifeShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AfterLifeTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.LIGHT -> AfterLifeLightColorScheme
        AppThemeMode.DARK -> AfterLifeDarkColorScheme
        AppThemeMode.AMOLED -> AfterLifeAmoledColorScheme
        AppThemeMode.SYSTEM -> if (isSystemInDarkTheme()) AfterLifeDarkColorScheme else AfterLifeLightColorScheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AfterLifeTypography,
        shapes = AfterLifeShapes,
        content = content
    )
}

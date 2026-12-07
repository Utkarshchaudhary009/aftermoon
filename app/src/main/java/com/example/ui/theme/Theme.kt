package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AfterLifeLightColorScheme = lightColorScheme(
    primary = CharcoalInk,
    onPrimary = AlabasterCanvas,
    primaryContainer = MistSurface,
    onPrimaryContainer = CharcoalInk,
    secondary = CharcoalElevated,
    onSecondary = AlabasterCanvas,
    secondaryContainer = MistSurfaceHigh,
    onSecondaryContainer = CharcoalInk,
    tertiary = SlateSecondary,
    onTertiary = AlabasterCanvas,
    background = AlabasterCanvas,
    onBackground = CharcoalInk,
    surface = AlabasterSurface,
    onSurface = CharcoalInk,
    surfaceVariant = MistSurface,
    onSurfaceVariant = SlateSecondary,
    surfaceContainerLowest = AlabasterCanvas,
    surfaceContainerLow = MistSurfaceLow,
    surfaceContainer = MistSurface,
    surfaceContainerHigh = MistSurfaceHigh,
    surfaceContainerHighest = MistSurfaceHighest,
    outline = HairlineOutlineStrong,
    outlineVariant = HairlineOutline,
    error = MinimalCoralError,
    onError = AlabasterCanvas,
    errorContainer = MinimalCoralContainer,
    onErrorContainer = MinimalCoralError
)

val PulseDeckShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun PulseDeckTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AfterLifeLightColorScheme,
        typography = PulseDeckTypography,
        shapes = PulseDeckShapes,
        content = content
    )
}

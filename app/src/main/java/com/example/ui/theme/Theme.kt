package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.example.data.local.AppThemeMode
import com.example.data.local.CustomThemePreset
import com.example.data.local.ThemeBaseCanvas
import kotlin.math.max
import kotlin.math.min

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

/**
 * Computes WCAG 2.1 contrast ratio between two colors (1.0 .. 21.0).
 */
fun contrastRatio(foreground: Color, background: Color): Float {
    val l1 = foreground.luminance()
    val l2 = background.luminance()
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return ((lighter + 0.05f) / (darker + 0.05f)).coerceIn(1f, 21f)
}

/**
 * Picks high-contrast ink (light or dark) guaranteed to remain legible over [background].
 */
fun bestInkFor(background: Color): Color {
    val darkContrast = contrastRatio(CharcoalInk, background)
    val lightContrast = contrastRatio(AlabasterSurface, background)
    return if (lightContrast >= darkContrast) AlabasterSurface else CharcoalInk
}

fun contrastRatingLabel(ratio: Float): String = when {
    ratio >= 7.0f -> "AAA"
    ratio >= 4.5f -> "AA"
    ratio >= 3.0f -> "AA Large"
    else -> "Auto-Ink"
}

/**
 * Deterministically synthesizes a complete, WCAG-safe Material 3 [ColorScheme]
 * from a user's [CustomThemePreset] (base canvas + accent color + surface tint strength).
 */
fun buildCustomColorScheme(preset: CustomThemePreset): ColorScheme {
    val rawAccent = Color(preset.accentArgb.toInt()).copy(alpha = 1f)
    val tint = preset.surfaceTintStrength.coerceIn(0f, 1f)

    return if (preset.baseCanvas.isDark) {
        val baseBg = when (preset.baseCanvas) {
            ThemeBaseCanvas.AMOLED -> AmoledCanvas
            ThemeBaseCanvas.MIDNIGHT_SLATE -> MidnightSlateCanvas
            else -> ObsidianCanvas
        }
        val baseSurface = when (preset.baseCanvas) {
            ThemeBaseCanvas.AMOLED -> AmoledSurface
            ThemeBaseCanvas.MIDNIGHT_SLATE -> MidnightSlateSurface
            else -> ObsidianSurface
        }
        val baseContainer = when (preset.baseCanvas) {
            ThemeBaseCanvas.AMOLED -> AmoledSurfaceContainer
            ThemeBaseCanvas.MIDNIGHT_SLATE -> MidnightSlateContainer
            else -> ObsidianSurfaceContainer
        }
        val ink = if (preset.baseCanvas == ThemeBaseCanvas.MIDNIGHT_SLATE) MidnightSlateInk else AlabasterInk
        val secondaryInk = if (preset.baseCanvas == ThemeBaseCanvas.MIDNIGHT_SLATE) MidnightSlateSecondary else ObsidianSlateSecondary

        // Lift very dark accent colors slightly on dark canvases so they never disappear into surfaces
        val accent = if (rawAccent.luminance() < 0.14f) {
            lerp(rawAccent, Color.White, 0.36f)
        } else {
            rawAccent
        }
        val onAccent = bestInkFor(accent)

        val bg = if (preset.baseCanvas == ThemeBaseCanvas.AMOLED) {
            AmoledCanvas
        } else {
            lerp(baseBg, accent, tint * 0.10f)
        }
        val surface = lerp(baseSurface, accent, tint * 0.12f)
        val surfaceLow = lerp(baseSurface, baseContainer, 0.45f).let { lerp(it, accent, tint * 0.14f) }
        val surfaceContainer = lerp(baseContainer, accent, tint * 0.17f)
        val surfaceHigh = lerp(surfaceContainer, ink, 0.06f).let { lerp(it, accent, tint * 0.12f) }
        val surfaceHighest = lerp(surfaceHigh, ink, 0.08f)

        val primaryContainer = lerp(surfaceContainer, accent, 0.28f + tint * 0.18f)
        val onPrimaryContainer = bestInkFor(primaryContainer)
        val secondary = lerp(accent, ink, 0.35f)
        val secondaryContainer = lerp(surfaceContainer, secondary, 0.22f)
        val outline = lerp(surfaceHighest, ink, 0.16f)
        val outlineVariant = lerp(surfaceContainer, ink, 0.10f)

        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = bestInkFor(secondary),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = bestInkFor(secondaryContainer),
            tertiary = accent,
            onTertiary = onAccent,
            tertiaryContainer = primaryContainer,
            onTertiaryContainer = onPrimaryContainer,
            background = bg,
            onBackground = ink,
            surface = surface,
            onSurface = ink,
            surfaceVariant = surfaceContainer,
            onSurfaceVariant = secondaryInk,
            surfaceContainerLowest = bg,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            error = DarkCoralError,
            onError = ObsidianCanvas,
            errorContainer = DarkCoralContainer,
            onErrorContainer = DarkCoralError
        )
    } else {
        val baseBg = if (preset.baseCanvas == ThemeBaseCanvas.WARM_PAPER) WarmPaperCanvas else AlabasterCanvas
        val baseSurface = if (preset.baseCanvas == ThemeBaseCanvas.WARM_PAPER) WarmPaperSurface else AlabasterSurface
        val baseContainer = if (preset.baseCanvas == ThemeBaseCanvas.WARM_PAPER) WarmPaperContainer else MistSurface
        val ink = if (preset.baseCanvas == ThemeBaseCanvas.WARM_PAPER) WarmPaperInk else CharcoalInk
        val secondaryInk = if (preset.baseCanvas == ThemeBaseCanvas.WARM_PAPER) WarmPaperSecondary else SlateSecondary

        // Deepen overly bright pastel accents on light canvases so buttons & text icons remain crisp
        val accent = if (rawAccent.luminance() > 0.62f) {
            lerp(rawAccent, CharcoalInk, 0.38f)
        } else {
            rawAccent
        }
        val onAccent = bestInkFor(accent)

        val bg = lerp(baseBg, accent, tint * 0.08f)
        val surface = lerp(baseSurface, accent, tint * 0.05f)
        val surfaceLow = lerp(baseSurface, baseContainer, 0.45f).let { lerp(it, accent, tint * 0.09f) }
        val surfaceContainer = lerp(baseContainer, accent, tint * 0.13f)
        val surfaceHigh = lerp(surfaceContainer, ink, 0.04f).let { lerp(it, accent, tint * 0.10f) }
        val surfaceHighest = lerp(surfaceHigh, ink, 0.05f)

        val primaryContainer = lerp(surface, accent, 0.16f + tint * 0.14f)
        val onPrimaryContainer = bestInkFor(primaryContainer)
        val secondary = lerp(accent, ink, 0.28f)
        val secondaryContainer = lerp(surfaceContainer, secondary, 0.14f)
        val outline = lerp(surfaceHighest, ink, 0.22f)
        val outlineVariant = lerp(surfaceContainer, ink, 0.12f)

        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = bestInkFor(secondary),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = bestInkFor(secondaryContainer),
            tertiary = accent,
            onTertiary = onAccent,
            tertiaryContainer = primaryContainer,
            onTertiaryContainer = onPrimaryContainer,
            background = bg,
            onBackground = ink,
            surface = surface,
            onSurface = ink,
            surfaceVariant = surfaceContainer,
            onSurfaceVariant = secondaryInk,
            surfaceContainerLowest = surface,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outline = outline,
            outlineVariant = outlineVariant,
            error = MinimalCoralError,
            onError = AlabasterSurface,
            errorContainer = MinimalCoralContainer,
            onErrorContainer = MinimalCoralError
        )
    }
}

@Composable
fun AfterLifeTheme(
    themeMode: AppThemeMode = AppThemeMode.LIGHT,
    activeCustomTheme: CustomThemePreset? = null,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val colorScheme = remember(themeMode, activeCustomTheme, systemDark) {
        if (activeCustomTheme != null) {
            buildCustomColorScheme(activeCustomTheme)
        } else {
            when (themeMode) {
                AppThemeMode.LIGHT -> AfterLifeLightColorScheme
                AppThemeMode.DARK -> AfterLifeDarkColorScheme
                AppThemeMode.AMOLED -> AfterLifeAmoledColorScheme
                AppThemeMode.SYSTEM -> if (systemDark) AfterLifeDarkColorScheme else AfterLifeLightColorScheme
            }
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AfterLifeTypography,
        shapes = AfterLifeShapes,
        content = content
    )
}

package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Accents from the logo (Color.kt): coral, orchid and gold. On these light tones the content is
// dark (white on the coral was 2.2:1), so a switched-on switch has a dark knob, as Android's own.
private val ObsidianDarkColorScheme = darkColorScheme(
    primary = FlareCoral,
    onPrimary = Color(0xFF2B0E08),
    primaryContainer = Color(0xFF3D1A14),
    onPrimaryContainer = Color(0xFFFFDAD2),
    secondary = FlareOrchid,
    onSecondary = Color(0xFF2A0A33),
    secondaryContainer = Color(0xFF3A1A42),
    onSecondaryContainer = Color(0xFFF6D9FF),
    tertiary = FlareGold,
    onTertiary = Color(0xFF2B1E00),
    tertiaryContainer = Color(0xFF3D2E0A),
    onTertiaryContainer = Color(0xFFFFEFC9),
    background = ObsidianBg,
    onBackground = ObsidianTextPrimary,
    surface = ObsidianSurface,
    onSurface = ObsidianTextPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = ObsidianTextSecondary,
    // Neutral greys for sheets, menus, bars and dialogs (Material's defaults are tinted), and a
    // white tint so raised surfaces get lighter grey rather than coral.
    surfaceTint = Color.White,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceElevated,
    surfaceContainerHigh = ObsidianSurfaceBright,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianSurfaceHighest,
    error = CrimsonError,
    onError = Color.White
)

/**
 * The dark theme: pure black (the owner's choice, 2026-12-21; there is no separate "pure black"
 * switch any more), so OLED screens switch the background pixels off. Chips are 10% white over
 * black (#1A1A1A), as YouTube's see-through greys are on its pages, which shield.js turns black
 * too; raised surfaces keep YouTube's dark greys.
 */
private val PureBlackDarkColorScheme = ObsidianDarkColorScheme.copy(
    background = AmoledBg,
    surface = AmoledSurface,
    surfaceVariant = AmoledSurfaceElevated,
    surfaceContainerLowest = AmoledBg,
    surfaceContainerLow = Color(0xFF0D0D0D)
)

private val DaylightLightColorScheme = lightColorScheme(
    primary = FlareCoralDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD2),
    onPrimaryContainer = Color(0xFF3E0A02),
    secondary = FlareOrchidDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF6D9FF),
    onSecondaryContainer = Color(0xFF33093F),
    tertiary = FlareGoldDeep,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEFC9),
    onTertiaryContainer = Color(0xFF3A2800),
    background = DaylightBg,
    onBackground = DaylightTextPrimary,
    surface = DaylightSurface,
    onSurface = DaylightTextPrimary,
    surfaceVariant = DaylightSurfaceVariant,
    onSurfaceVariant = DaylightTextSecondary,
    // Neutral greys as in the dark scheme (Material's defaults are tinted), and no coral tint
    // on raised surfaces (top bars, sheets, the bar under the video were pink).
    surfaceTint = Color.White,
    surfaceContainerLowest = DaylightBg,
    surfaceContainerLow = DaylightSurfaceLow,
    surfaceContainer = DaylightSurfaceElevated,
    surfaceContainerHigh = DaylightSurfaceBright,
    surfaceContainerHighest = DaylightSurfaceHighest,
    outline = DaylightOutline,
    outlineVariant = DaylightSurfaceHighest,
    error = CrimsonError,
    onError = Color.White
)

/**
 * Whether the app is dark now: the theme setting ([com.example.data.ThemeMode]), or for "Match
 * device" the phone's own setting (followed live).
 */
@Composable
fun isAppInDarkTheme(themeMode: String): Boolean = when (themeMode) {
    com.example.data.ThemeMode.LIGHT -> false
    com.example.data.ThemeMode.DARK -> true
    else -> isSystemInDarkTheme()
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) PureBlackDarkColorScheme else DaylightLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

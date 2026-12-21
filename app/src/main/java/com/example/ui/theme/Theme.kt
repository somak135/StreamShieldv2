package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ObsidianDarkColorScheme = darkColorScheme(
    primary = ShieldCoral,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3B1814),
    onPrimaryContainer = Color(0xFFFFDAD4),
    secondary = CyberCyan,
    onSecondary = Color(0xFF002024),
    secondaryContainer = Color(0xFF003B42),
    onSecondaryContainer = Color(0xFFA6F7FF),
    tertiary = EmeraldSafe,
    onTertiary = Color(0xFF002114),
    tertiaryContainer = Color(0xFF083D29),
    onTertiaryContainer = Color(0xFFA7F3D0),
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
    primary = ShieldCoralDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD4),
    onPrimaryContainer = Color(0xFF3E0500),
    secondary = CyberCyanDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC4F9FF),
    onSecondaryContainer = Color(0xFF001F24),
    tertiary = EmeraldSafe,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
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

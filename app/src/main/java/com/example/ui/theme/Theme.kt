package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Monochrome (Color.kt; the owner's choice of 26 Dec 2026): no accent colour. Primary and
// tertiary are the text colour with the background colour on them (a switch that is on is a white
// track with a black knob, a filled button white with black text), secondary a grey, and every
// container and inverse colour a neutral grey, so nothing Material draws by itself (focused text
// fields, sliders, snackbars, checkboxes) brings in a colour. None of them equals a container
// colour: Material picks content colours by exact colour (AGENTS.md "Theme colours must not
// collide"; SettingsPagesTest checks it).
private val ObsidianDarkColorScheme = darkColorScheme(
    primary = AccentOnBlack,
    onPrimary = Color(0xFF0F0F0F),
    primaryContainer = Color(0xFF363636),
    onPrimaryContainer = Color(0xFFF1F1F1),
    inversePrimary = Color(0xFF0F0F0F),
    secondary = Color(0xFFC7C7C7),
    onSecondary = Color(0xFF0F0F0F),
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = Color(0xFFF1F1F1),
    tertiary = AccentOnBlack,
    onTertiary = Color(0xFF0F0F0F),
    tertiaryContainer = Color(0xFF363636),
    onTertiaryContainer = Color(0xFFF1F1F1),
    inverseSurface = Color(0xFFE3E3E3),
    inverseOnSurface = Color(0xFF0F0F0F),
    surfaceBright = ObsidianSurfaceBright,
    surfaceDim = AmoledBg,
    background = ObsidianBg,
    onBackground = ObsidianTextPrimary,
    surface = ObsidianSurface,
    onSurface = ObsidianTextPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = ObsidianTextSecondary,
    // Neutral greys for sheets, menus, bars and dialogs (Material's defaults are tinted), and a
    // white tint so raised surfaces get lighter grey rather than a colour.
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
    primary = AccentOnCream,
    onPrimary = DaylightBg,
    primaryContainer = Color(0xFFDCDAD5),
    onPrimaryContainer = Color(0xFF0F0F0F),
    inversePrimary = Color(0xFFF1F1F1),
    secondary = Color(0xFF4A4A4A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E1DC),
    onSecondaryContainer = Color(0xFF0F0F0F),
    tertiary = AccentOnCream,
    onTertiary = DaylightBg,
    tertiaryContainer = Color(0xFFDCDAD5),
    onTertiaryContainer = Color(0xFF0F0F0F),
    inverseSurface = Color(0xFF303030),
    inverseOnSurface = Color(0xFFF1F1F1),
    surfaceBright = DaylightBg,
    surfaceDim = DaylightSurfaceHighest,
    background = DaylightBg,
    onBackground = DaylightTextPrimary,
    surface = DaylightSurface,
    onSurface = DaylightTextPrimary,
    surfaceVariant = DaylightSurfaceVariant,
    onSurfaceVariant = DaylightTextSecondary,
    // Neutral greys as in the dark scheme (Material's defaults are tinted), and no tint on raised
    // surfaces (top bars, sheets, the bar under the video were pink once).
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

package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// The logo's colours ("Sonic Flow, Solar Flare", the owner's logo since 2026-12-21), gold to
// orchid along its gradient. They replace the first logo's signal coral, cyan and green.
val FlareGold = Color(0xFFFFDA8C)
val FlarePeach = Color(0xFFFFB276)
val FlareCoral = Color(0xFFFF886F)
val FlarePink = Color(0xFFF16C9E)
val FlareOrchid = Color(0xFFD77BE6)

// The same five deepened for the light theme, where the logo's light tones fade on the cream:
// each about 4.5:1 against it, so they also work as text.
val FlareGoldDeep = Color(0xFFA26B12)
val FlarePeachDeep = Color(0xFFB45A1E)
val FlareCoralDeep = Color(0xFFC8473A)
val FlarePinkDeep = Color(0xFFC03A70)
val FlareOrchidDeep = Color(0xFF9B4DB5)

/** The logo's colours for the theme in use: its own on dark, deepened on the light cream. */
object Flare {
    private val dark: Boolean
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gold: Color @Composable @ReadOnlyComposable get() = if (dark) FlareGold else FlareGoldDeep
    val peach: Color @Composable @ReadOnlyComposable get() = if (dark) FlarePeach else FlarePeachDeep
    val coral: Color @Composable @ReadOnlyComposable get() = if (dark) FlareCoral else FlareCoralDeep
    val pink: Color @Composable @ReadOnlyComposable get() = if (dark) FlarePink else FlarePinkDeep
    val orchid: Color @Composable @ReadOnlyComposable get() = if (dark) FlareOrchid else FlareOrchidDeep
}

/** The app's accent (switches, links, progress, highlights): the logo's coral for the theme. */
val BrandAccent: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary

val EmeraldSafe = Color(0xFF10B981)
val AmberWarning = Color(0xFFF59E0B)
val CrimsonError = Color(0xFFEF4444)

// Dark palette (the default): the YouTube app's neutral dark greys (2026-12-21), which are also
// what YouTube's own pages use inside the app, so native screens and web pages meet without a seam.
val ObsidianBg = Color(0xFF0F0F0F)
val ObsidianSurface = Color(0xFF0F0F0F)
val ObsidianSurfaceLow = Color(0xFF181818)
// Chips and other variant surfaces (YouTube's chip grey). Must differ from every container
// colour: Material picks a surface's text colour by matching its exact colour, and a container
// equal to this one would get grey (onSurfaceVariant) text.
val ObsidianSurfaceVariant = Color(0xFF272727)
val ObsidianSurfaceElevated = Color(0xFF212121)
val ObsidianSurfaceBright = Color(0xFF282828)
val ObsidianSurfaceHighest = Color(0xFF303030)
val ObsidianOutline = Color(0xFF3F3F3F)
val ObsidianTextPrimary = Color(0xFFF1F1F1)
val ObsidianTextSecondary = Color(0xFFAAAAAA)

// Pure AMOLED Black Palette (neutral greys above black)
val AmoledBg = Color(0xFF000000)
val AmoledSurface = Color(0xFF000000)
val AmoledSurfaceElevated = Color(0xFF1A1A1A)

// Light theme: a very faint cream (the owner's choice, 2026-12-21) instead of YouTube's pure
// white. The greys are the cream darkened as YouTube darkens white (5% black for chips, 10% for
// dividers...), so YouTube's own pages, which shield.js turns cream as well and whose greys are
// see-through black, match. Text as in the YouTube app (#0F0F0F, #606060).
val DaylightBg = Color(0xFFFCFAF4)
val DaylightSurface = Color(0xFFFCFAF4)
/** Chips and other filled controls (5% black on the cream). */
val DaylightSurfaceVariant = Color(0xFFEFEEE8)
val DaylightSurfaceLow = Color(0xFFF7F5EF)
val DaylightSurfaceElevated = Color(0xFFF1EFE9)
val DaylightSurfaceBright = Color(0xFFEAE8E3)
val DaylightSurfaceHighest = Color(0xFFE3E1DC)
val DaylightOutline = Color(0xFFCAC8C3)
val DaylightTextPrimary = Color(0xFF0F0F0F)
val DaylightTextSecondary = Color(0xFF606060)

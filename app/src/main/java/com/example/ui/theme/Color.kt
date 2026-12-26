package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// The app's one accent ("One coral", the owner's choice, 26 Dec 2026): the logo's own middle
// colour made a little richer, solid, for switches, links, active values and progress. Icons and
// titles are plain text colour, as in the YouTube app; the logo keeps its gradient and is the only
// gradient left. On black #FF7458 is 7.9:1 (dark text on it, 6.8:1); on the cream the deeper
// #C63E2F is 4.9:1 (white on it, 5.1:1).
val CoralDark = Color(0xFFFF7458)
val CoralLight = Color(0xFFC63E2F)

// Settings in the dark theme: cards a little above black (no shadow, which cannot show on black).
// Distinct from every scheme colour Material matches content colours by (surfaceVariant #1A1A1A).
val SettingsCardDark = Color(0xFF141414)
// Unselected choice chips inside such a card (the black scheme's #1A1A1A barely shows on it).
val SettingsChipDark = Color(0xFF262626)

// Switches that are off: a track and an outline with at least 3:1 against the card (Material's
// #3F3F3F was 2:1 on black, the cream's #CAC8C3 1.6:1).
val SwitchOffTrackDark = Color(0xFF1F1F1F)
val SwitchOffOutlineDark = Color(0xFF757575)
val SwitchOffTrackLight = Color(0xFFEFEEE8)
val SwitchOffOutlineLight = Color(0xFF7A7873)

/** The app's accent (switches, links, progress, highlights): the coral for the theme ([CoralDark], [CoralLight]). */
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

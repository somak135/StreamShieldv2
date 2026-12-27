package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// Monochrome (the owner's choice, 26 Dec 2026, after a day of "one coral"): the app has no accent
// colour. What the accent marked (switches that are on, progress, sliders, filled buttons, selected
// chips, the top-tab underline) is the plain text colour: near-white on black, near-black on the
// cream, with the background colour on it. The logo and the pictures (thumbnails, covers) are the
// only colour left; error, warning and success keep theirs. #F1F1F1 is YouTube's dark-theme text,
// #0F0F0F its light-theme text; neither equals a container colour of its scheme (Material picks
// content colours by exact colour), and the text drawn on each reads at 17:1 or more.
val AccentOnBlack = Color(0xFFF1F1F1)
val AccentOnCream = Color(0xFF0F0F0F)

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

/**
 * Where the accent used to be (switches that are on, progress, sliders, highlights): the theme's
 * primary, which is the plain text colour now ([AccentOnBlack], [AccentOnCream]). Text drawn on it
 * uses `onPrimary` (the background colour). Something that showed a state only by this colour
 * needs another cue now (weight, a check, the inverted chip).
 */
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

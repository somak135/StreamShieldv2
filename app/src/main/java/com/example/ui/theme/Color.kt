package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// StreamShield Brand Accents (Brave-inspired Signal Coral & Cyber Cyan)
val ShieldCoral = Color(0xFFFF5436)
val ShieldCoralDark = Color(0xFFD9381E)

val CyberCyan = Color(0xFF00E5FF)
val CyberCyanDark = Color(0xFF00B2CC)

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
val AmoledSurfaceElevated = Color(0xFF161616)

// Clean Daylight Palette (Light Mode Option)
val DaylightBg = Color(0xFFF7F8FC)
val DaylightSurface = Color(0xFFFFFFFF)
val DaylightSurfaceElevated = Color(0xFFEEF1F8)
val DaylightOutline = Color(0xFFD5DCEB)
val DaylightTextPrimary = Color(0xFF0F1420)
val DaylightTextSecondary = Color(0xFF4F5B73)

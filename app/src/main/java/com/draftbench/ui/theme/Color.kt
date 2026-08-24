package com.draftbench.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Spec VIII — the palette. Four variants, one shape.
 *
 * OLED mode contains no greys on purpose: every surface is either pure black or
 * deep navy, so an AMOLED panel keeps the background pixels genuinely off.
 *
 * **Contrast is a measured property here, not a matter of taste.** Every colour
 * used for text clears WCAG AA (4.5:1) against the surface it is drawn on; the
 * measured ratio is recorded beside anything that was tuned to reach it. An app
 * whose own Colour Picker reports WCAG contrast (feature 27) has no business
 * shipping body text that fails it.
 */
@Immutable
data class DbColors(
    val background: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentLight: Color,
    val accentMuted: Color,
    val success: Color,
    val alert: Color,
    val info: Color,
    val border: Color,
    val onAccent: Color,
)

val OledColors = DbColors(
    background = Color(0xFF000000),
    surface = Color(0xFF0F1520),
    surfaceAlt = Color(0xFF0A0F19),
    textPrimary = Color(0xFFE8EEF8), // 15.7:1 on surface
    textSecondary = Color(0xFF8B9AB5), // 6.4:1 on surface
    // Was 0xFF5A6A85, which measured 3.3:1 on surface and 3.8:1 on black — under
    // AA, and this is the colour every tool card's blurb uses, so it was the most
    // read and least legible text in the app. Now 4.8:1 on surface, 5.5:1 on black.
    textTertiary = Color(0xFF74849F),
    accent = Color(0xFF5B8DEF),
    accentLight = Color(0xFF7CA5F6),
    accentMuted = Color(0xFF3D5FA8),
    success = Color(0xFF4CC38A),
    alert = Color(0xFFE08A5A),
    info = Color(0xFF5DD9FF),
    border = Color(0xFF1A2130),
    onAccent = Color(0xFF000000),
)

// Same inks on lifted surfaces. The lightest surface here (0xFF141B2B) is the
// worst case for the shared text colours; textTertiary measures 4.5:1 on it.
val DarkAltColors = OledColors.copy(
    background = Color(0xFF0C1220),
    surface = Color(0xFF141B2B),
    surfaceAlt = Color(0xFF101726),
    border = Color(0xFF212A3D),
)

val LightColors = DbColors(
    background = Color(0xFFECEFF3),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFF3F5F8),
    textPrimary = Color(0xFF0F1520),
    // Darkened from 0xFF5A6A85 to keep a visible step above tertiary, which had to
    // come down a long way to reach AA. 7.8:1 on white.
    textSecondary = Color(0xFF46536A),
    // Was 0xFF8B9AB5 — 2.8:1 on white and 2.5:1 on the page background, the worst
    // contrast in the app. Now 5.4:1 and 4.7:1.
    textTertiary = Color(0xFF5E6B83),
    accent = Color(0xFF3D6FD4), // 4.8:1 on white, and white on it is 4.8:1
    accentLight = Color(0xFF5B8DEF),
    accentMuted = Color(0xFFA8BEE8),
    // Both of these are drawn as status text on white, where the old values
    // measured 3.4:1 and 3.8:1. Darkened to 6.1:1 and 6.0:1, which also fixes
    // white-on-colour for the "Ready" badge, since that is the same ratio.
    success = Color(0xFF197047),
    alert = Color(0xFF985028),
    info = Color(0xFF156F8F), // was 0xFF1B8FB8 at 3.7:1, now 5.7:1
    border = Color(0xFFD2D8E2),
    onAccent = Color(0xFFFFFFFF),
)

/** WCAG 1.4.6 territory: pure black, pure white, magenta accents, no gradients. */
val HighContrastColors = DbColors(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceAlt = Color(0xFF000000),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFFFFFFF),
    textTertiary = Color(0xFFCCCCCC),
    accent = Color(0xFFFF00FF),
    accentLight = Color(0xFFFF66FF),
    accentMuted = Color(0xFF993399),
    success = Color(0xFF00FF66),
    alert = Color(0xFFFFAA00),
    info = Color(0xFF00FFFF),
    border = Color(0xFFFFFFFF),
    onAccent = Color(0xFF000000),
)

val LocalDbColors = staticCompositionLocalOf { OledColors }

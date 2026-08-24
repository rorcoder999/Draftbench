package com.draftbench.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.isSpecified

enum class DbTheme(val label: String, val description: String) {
    OLED("OLED", "Pure black. Recommended on AMOLED screens."),
    DARK("Dark", "Slightly warmer, less aggressive contrast."),
    LIGHT("Light", "For daylight and printed-page work."),
    HIGH_CONTRAST("High contrast", "Maximum legibility. Larger, bolder, no gradients."),
}

fun DbTheme.colors(): DbColors = when (this) {
    DbTheme.OLED -> OledColors
    DbTheme.DARK -> DarkAltColors
    DbTheme.LIGHT -> LightColors
    DbTheme.HIGH_CONTRAST -> HighContrastColors
}

private fun typography(scale: Float, bold: Boolean) = Typography().let { base ->
    fun TextStyle.s() = copy(
        fontSize = fontSize * scale,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
        fontWeight = if (bold) FontWeight.SemiBold else fontWeight,
    )
    base.copy(
        displaySmall = base.displaySmall.s(),
        headlineMedium = base.headlineMedium.s(),
        headlineSmall = base.headlineSmall.s(),
        titleLarge = base.titleLarge.s(),
        titleMedium = base.titleMedium.s(),
        titleSmall = base.titleSmall.s(),
        bodyLarge = base.bodyLarge.s(),
        bodyMedium = base.bodyMedium.s(),
        bodySmall = base.bodySmall.s(),
        labelLarge = base.labelLarge.s(),
        labelMedium = base.labelMedium.s(),
        labelSmall = base.labelSmall.s(),
    )
}

@Composable
fun DraftbenchTheme(
    theme: DbTheme = if (isSystemInDarkTheme()) DbTheme.OLED else DbTheme.OLED,
    textScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val c = theme.colors()

    // Material components read the ColorScheme, so map our palette onto it rather
    // than letting Material pick its own greys.
    val scheme = if (theme == DbTheme.LIGHT) {
        lightColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            background = c.background,
            onBackground = c.textPrimary,
            surface = c.surface,
            onSurface = c.textPrimary,
            surfaceVariant = c.surfaceAlt,
            onSurfaceVariant = c.textSecondary,
            outline = c.border,
            error = c.alert,
        )
    } else {
        darkColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            background = c.background,
            onBackground = c.textPrimary,
            surface = c.surface,
            onSurface = c.textPrimary,
            surfaceVariant = c.surfaceAlt,
            onSurfaceVariant = c.textSecondary,
            outline = c.border,
            error = c.alert,
        )
    }

    CompositionLocalProvider(LocalDbColors provides c) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typography(textScale, theme == DbTheme.HIGH_CONTRAST),
            content = content,
        )
    }
}

/** Shorthand so screens read `db.accent` instead of a CompositionLocal lookup. */
val db: DbColors
    @Composable get() = LocalDbColors.current

package com.campus.charcoal.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class CharcoalExtendedColors(
    val incomingBubble: Color,
    val incomingBubbleBorder: Color,
    val outgoingBubble: Color,
    val outgoingBubbleBorder: Color,
    val divider: Color,
    val textMuted: Color,
    val accent: Color,
    val statusConnected: Color,
    val statusRelayed: Color,
    val statusSearching: Color,
    val statusOffline: Color,
    val composerBackground: Color,
    val isDark: Boolean
)

private val DarkExtendedColors = CharcoalExtendedColors(
    incomingBubble = CharcoalSurfaceHigh,
    incomingBubbleBorder = CharcoalOutline,
    outgoingBubble = EmeraldBubbleDark,
    outgoingBubbleBorder = EmeraldBubbleDarkBorder,
    divider = CharcoalOutline,
    textMuted = CharcoalTextMuted,
    accent = EmeraldAccent,
    statusConnected = StatusConnected,
    statusRelayed = StatusRelayed,
    statusSearching = StatusSearching,
    statusOffline = StatusOffline,
    composerBackground = CharcoalSurface,
    isDark = true
)

private val LightExtendedColors = CharcoalExtendedColors(
    incomingBubble = LightSurface,
    incomingBubbleBorder = LightOutline,
    outgoingBubble = EmeraldBubbleLight,
    outgoingBubbleBorder = EmeraldBubbleLightBorder,
    divider = LightOutline,
    textMuted = LightTextMuted,
    accent = EmeraldAccentLight,
    statusConnected = EmeraldAccentLight,
    statusRelayed = Color(0xFFB58024),
    statusSearching = Color(0xFF2E7FB2),
    statusOffline = Color(0xFF818B8E),
    composerBackground = LightSurface,
    isDark = false
)

val LocalCharcoalColors = staticCompositionLocalOf { DarkExtendedColors }

private val CharcoalDarkScheme = darkColorScheme(
    primary = EmeraldAccent,
    onPrimary = EmeraldOnAccent,
    primaryContainer = EmeraldBubbleDark,
    onPrimaryContainer = CharcoalTextPrimary,
    secondary = CharcoalTextSecondary,
    onSecondary = CharcoalBackground,
    secondaryContainer = CharcoalSurfaceHigh,
    onSecondaryContainer = CharcoalTextPrimary,
    background = CharcoalBackground,
    onBackground = CharcoalTextPrimary,
    surface = CharcoalSurface,
    onSurface = CharcoalTextPrimary,
    surfaceVariant = CharcoalSurfaceHigh,
    onSurfaceVariant = CharcoalTextSecondary,
    outline = CharcoalOutline,
    outlineVariant = CharcoalOutlineStrong,
    error = StatusError,
    onError = Color.White
)

private val CharcoalLightScheme = lightColorScheme(
    primary = EmeraldAccentLight,
    onPrimary = LightOnAccent,
    primaryContainer = EmeraldBubbleLight,
    onPrimaryContainer = LightTextPrimary,
    secondary = LightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceHigh,
    onSecondaryContainer = LightTextPrimary,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline,
    outlineVariant = LightOutlineStrong,
    error = Color(0xFFB84747),
    onError = Color.White
)

private val CharcoalShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

object CharcoalTheme {
    val colors: CharcoalExtendedColors
        @Composable get() = LocalCharcoalColors.current
}

@Composable
fun CharcoalTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) CharcoalDarkScheme else CharcoalLightScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalCharcoalColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CharcoalTypography,
            shapes = CharcoalShapes,
            content = content
        )
    }
}

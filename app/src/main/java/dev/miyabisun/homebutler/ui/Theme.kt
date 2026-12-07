package dev.miyabisun.homebutler.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.miyabisun.homebutler.ThemeMode

data class ButlerPalette(
    val isDark: Boolean,
    val surface: Color,
    val washBase: Color,
    val surfaceRaised: Color,
    val border: Color,
    val onSurface: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSubtle: Color,
    val danger: Color,
    val dangerSubtle: Color,
    val ok: Color,
    val okSubtle: Color,
    val scrim: Color,
)

val SumiPalette = ButlerPalette(
    isDark = true,
    surface = Color(0xFF141210),
    washBase = Color(0xFF1C1916),
    surfaceRaised = Color(0xFF24201C),
    border = Color(0xFF3A332C),
    onSurface = Color(0xFFF2ECE4),
    muted = Color(0xFFA89E92),
    accent = Color(0xFFD99B26),
    onAccent = Color(0xFF1A1408),
    accentSubtle = Color(0x28D99B26),
    danger = Color(0xFFF06A6A),
    dangerSubtle = Color(0xFF3B1E1B),
    ok = Color(0xFF45C486),
    okSubtle = Color(0xFF183326),
    scrim = Color(0x80000000),
)

val KinariPalette = ButlerPalette(
    isDark = false,
    surface = Color(0xFFFAF6EF),
    washBase = Color(0xFFF6EFE0),
    surfaceRaised = Color(0xFFFFFDF8),
    border = Color(0xFFE3D9C9),
    onSurface = Color(0xFF3A2F28),
    muted = Color(0xFF6F6257),
    accent = Color(0xFF9A6A00),
    onAccent = Color(0xFFFFFDF8),
    accentSubtle = Color(0x1A9A6A00),
    danger = Color(0xFF9C2B1D),
    dangerSubtle = Color(0xFFF9E9E4),
    ok = Color(0xFF1B6B3A),
    okSubtle = Color(0xFFE5F3EA),
    scrim = Color(0x663A2F28),
)

val LocalButlerPalette = staticCompositionLocalOf { SumiPalette }

@Composable
fun HomeButlerTheme(
    themeMode: ThemeMode,
    updateSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (useDark) SumiPalette else KinariPalette
    val view = LocalView.current
    if (updateSystemBars && !view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !useDark
            controller.isAppearanceLightNavigationBars = !useDark
        }
    }
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.surface,
            onBackground = palette.onSurface,
            surface = palette.surfaceRaised,
            onSurface = palette.onSurface,
            surfaceVariant = palette.washBase,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.surface,
            onBackground = palette.onSurface,
            surface = palette.surfaceRaised,
            onSurface = palette.onSurface,
            surfaceVariant = palette.washBase,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
            error = palette.danger,
        )
    }

    CompositionLocalProvider(LocalButlerPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

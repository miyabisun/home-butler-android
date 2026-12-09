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
    // Surface layer
    val surface: Color,
    val surfaceSubtle: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val scrim: Color,
    // Text layer
    val onSurface: Color,
    val muted: Color,
    // Border layer
    val borderSubtle: Color,
    val borderControl: Color,
    // Interaction layer
    val hover: Color,
    val active: Color,
    // Primary layer
    val primary: Color,
    val onPrimary: Color,
    val primaryHover: Color,
    val primarySubtle: Color,
    val link: Color,
    // Semantic layer
    val success: Color,
    val successSubtle: Color,
    val onSuccess: Color,
    val warning: Color,
    val warningSubtle: Color,
    val onWarning: Color,
    val danger: Color,
    val dangerSubtle: Color,
    val onDanger: Color,
)

val SumiPalette = ButlerPalette(
    isDark = true,
    surface = Color(0xFF131517),
    surfaceSubtle = Color(0xFF1A1D20),
    surfaceRaised = Color(0xFF22262A),
    surfaceSunken = Color(0xFF0E1012),
    scrim = Color(0x99000000),
    onSurface = Color(0xFFECEFF2),
    muted = Color(0xFF97A0AA),
    borderSubtle = Color(0xFF2D3238),
    borderControl = Color(0xFF6D757F),
    hover = Color(0x0FFFFFFF),
    active = Color(0x1CFFFFFF),
    primary = Color(0xFF7AA5D8),
    onPrimary = Color(0xFF0D1A29),
    primaryHover = Color(0xFF92B7E2),
    primarySubtle = Color(0x297AA5D8),
    link = Color(0xFF7FB0E5),
    success = Color(0xFF4AC47C),
    successSubtle = Color(0xFF152D20),
    onSuccess = Color(0xFF0A2114),
    warning = Color(0xFFE5A93B),
    warningSubtle = Color(0xFF2D2310),
    onWarning = Color(0xFF211604),
    danger = Color(0xFFF26D6D),
    dangerSubtle = Color(0xFF361A1B),
    onDanger = Color(0xFF290A0A),
)

val YukiPalette = ButlerPalette(
    isDark = false,
    surface = Color(0xFFF6F7F8),
    surfaceSubtle = Color(0xFFEDEFF2),
    surfaceRaised = Color(0xFFFFFFFF),
    surfaceSunken = Color(0xFFF0F2F4),
    scrim = Color(0x661C2024),
    onSurface = Color(0xFF1C2024),
    muted = Color(0xFF586069),
    borderSubtle = Color(0xFFDCDFE4),
    borderControl = Color(0xFF818891),
    hover = Color(0x0F1C2024),
    active = Color(0x1C1C2024),
    primary = Color(0xFF2C4E78),
    onPrimary = Color(0xFFFFFFFF),
    primaryHover = Color(0xFF213D60),
    primarySubtle = Color(0x1A2C4E78),
    link = Color(0xFF1D5A9E),
    success = Color(0xFF176D3B),
    successSubtle = Color(0xFFE7F5EC),
    onSuccess = Color(0xFFFFFFFF),
    warning = Color(0xFF8F5900),
    warningSubtle = Color(0xFFFDF2D8),
    onWarning = Color(0xFFFFFFFF),
    danger = Color(0xFFB42921),
    dangerSubtle = Color(0xFFFBEAE8),
    onDanger = Color(0xFFFFFFFF),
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
    val palette = if (useDark) SumiPalette else YukiPalette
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
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primarySubtle,
            onPrimaryContainer = palette.primary,
            background = palette.surface,
            onBackground = palette.onSurface,
            surface = palette.surfaceRaised,
            onSurface = palette.onSurface,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            outline = palette.borderControl,
            outlineVariant = palette.borderSubtle,
            error = palette.danger,
            onError = palette.onDanger,
            errorContainer = palette.dangerSubtle,
            onErrorContainer = palette.danger,
            scrim = palette.scrim,
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primarySubtle,
            onPrimaryContainer = palette.primary,
            background = palette.surface,
            onBackground = palette.onSurface,
            surface = palette.surfaceRaised,
            onSurface = palette.onSurface,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.muted,
            outline = palette.borderControl,
            outlineVariant = palette.borderSubtle,
            error = palette.danger,
            onError = palette.onDanger,
            errorContainer = palette.dangerSubtle,
            onErrorContainer = palette.danger,
            scrim = palette.scrim,
        )
    }

    CompositionLocalProvider(LocalButlerPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

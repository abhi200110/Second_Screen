package com.example.pad2display.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * App Theme Modes supported by the Lovable design system.
 */
enum class AppThemeMode {
    LIGHT,
    DARK,
    SYSTEM
}

/**
 * Semantic Color Tokens defined in the Lovable UI Design System (src/styles.css).
 */
data class LovableColors(
    val background: Color,
    val panel: Color,
    val panel2: Color,
    val line: Color,
    val foreground: Color,
    val muted: Color,
    val primary: Color,
    val primaryLight: Color,
    val primaryForeground: Color,
    val accent: Color,
    val accentBg: Color,
    val warn: Color,
    val warnBg: Color,
    val danger: Color,
    val dangerBg: Color,
    val future: Color,
    val isDark: Boolean
)

// Lovable Day Mode Palette (Clean, airy workspace with Sky-Blue primary accent per .mockup f1eacb1)
val LovableLightColors = LovableColors(
    background = Color(0xFFF8F9FA),
    panel = Color(0xFFFFFFFF),
    panel2 = Color(0xFFF1F3F5),
    line = Color(0xFFE2E5E9),
    foreground = Color(0xFF1E2028),
    muted = Color(0xFF6C7280),
    primary = Color(0xFF1496DB),
    primaryLight = Color(0xFF47BFE6),
    primaryForeground = Color(0xFFFFFFFF),
    accent = Color(0xFF059669),
    accentBg = Color(0xFFD1FAE5),
    warn = Color(0xFFD97706),
    warnBg = Color(0xFFFEF3C7),
    danger = Color(0xFFDC2626),
    dangerBg = Color(0xFFFEE2E2),
    future = Color(0xFF4E6EB8),
    isDark = false
)

// Lovable Night Mode Palette (Deep calm slate with luminous Sky-Blue accent per .mockup f1eacb1)
val LovableDarkColors = LovableColors(
    background = Color(0xFF161822),
    panel = Color(0xFF1F2230),
    panel2 = Color(0xFF282C3D),
    line = Color(0xFF373C50),
    foreground = Color(0xFFF1F2F6),
    muted = Color(0xFF969AB0),
    primary = Color(0xFF56BDF2),
    primaryLight = Color(0xFF83D4ED),
    primaryForeground = Color(0xFF161822),
    accent = Color(0xFF34D399),
    accentBg = Color(0xFF064E3B),
    warn = Color(0xFFFBBF24),
    warnBg = Color(0xFF78350F),
    danger = Color(0xFFF87171),
    dangerBg = Color(0xFF7F1D1D),
    future = Color(0xFF819FD6),
    isDark = true
)

// Legacy Visily Compatibility Aliases for components referencing old constants
val VisilyBg get() = LovableDarkColors.background
val VisilySurface get() = LovableDarkColors.panel
val VisilyCardBg get() = LovableDarkColors.panel2
val VisilyCardBorder get() = LovableDarkColors.line
val VisilyCardSelected get() = LovableDarkColors.panel
val VisilyPrimary get() = LovableDarkColors.primary
val VisilyPrimaryLight get() = LovableDarkColors.primaryLight
val VisilySuccess get() = LovableDarkColors.accent
val VisilySuccessBg get() = LovableDarkColors.accentBg
val VisilyWarning get() = LovableDarkColors.warn
val VisilyWarningBg get() = LovableDarkColors.warnBg
val VisilyDanger get() = LovableDarkColors.danger
val VisilyDangerBg get() = LovableDarkColors.dangerBg
val VisilyTextPrimary get() = LovableDarkColors.foreground
val VisilyTextSecondary get() = LovableDarkColors.muted
val VisilyTextMuted get() = LovableDarkColors.muted

val LocalLovableColors = staticCompositionLocalOf { LovableDarkColors }

/**
 * Access the active Lovable design tokens in any Composable.
 */
object LovableTheme {
    val colors: LovableColors
        @Composable
        @ReadOnlyComposable
        get() = LocalLovableColors.current
}

/**
 * Global reactive theme state holder.
 */
object ThemeState {
    var themeMode by mutableStateOf(AppThemeMode.DARK)

    fun toggleTheme() {
        themeMode = if (themeMode == AppThemeMode.DARK) AppThemeMode.LIGHT else AppThemeMode.DARK
    }
}

@Composable
fun SecondScreenTheme(
    themeMode: AppThemeMode = ThemeState.themeMode,
    content: @Composable () -> Unit
) {
    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> isSystemDark
    }

    val colors = if (isDark) LovableDarkColors else LovableLightColors

    val materialColorScheme = if (isDark) {
        darkColorScheme(
            primary = colors.primary,
            onPrimary = colors.primaryForeground,
            primaryContainer = colors.primary,
            onPrimaryContainer = Color.White,
            secondary = colors.accent,
            onSecondary = Color.Black,
            surface = colors.panel,
            onSurface = colors.foreground,
            surfaceVariant = colors.panel2,
            onSurfaceVariant = colors.muted,
            background = colors.background,
            onBackground = colors.foreground,
            outline = colors.line
        )
    } else {
        lightColorScheme(
            primary = colors.primary,
            onPrimary = Color.White,
            primaryContainer = colors.panel2,
            onPrimaryContainer = colors.primary,
            secondary = colors.accent,
            onSecondary = Color.White,
            surface = colors.panel,
            onSurface = colors.foreground,
            surfaceVariant = colors.panel2,
            onSurfaceVariant = colors.muted,
            background = colors.background,
            onBackground = colors.foreground,
            outline = colors.line
        )
    }

    CompositionLocalProvider(LocalLovableColors provides colors) {
        MaterialTheme(
            colorScheme = materialColorScheme,
            content = content
        )
    }
}

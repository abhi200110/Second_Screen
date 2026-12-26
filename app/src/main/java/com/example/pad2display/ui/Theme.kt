package com.example.pad2display.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.content.edit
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
 * Global reactive theme state holder persisted in `secondscreen_prefs`.
 */
object ThemeState {
    private const val PREFS_NAME = "secondscreen_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    var themeMode by mutableStateOf(AppThemeMode.DARK)
        private set

    fun init(context: Context) {
        val saved = try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_THEME_MODE, null)
        } catch (_: Exception) {
            null
        }
        themeMode = AppThemeMode.entries.firstOrNull { it.name == saved } ?: AppThemeMode.DARK
    }

    fun updateThemeMode(mode: AppThemeMode, context: Context? = null) {
        themeMode = mode
        if (context != null) {
            try {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit { putString(KEY_THEME_MODE, mode.name) }
            } catch (_: Exception) {}
        }
    }

    fun toggleTheme(context: Context? = null) {
        val next = if (themeMode == AppThemeMode.DARK) AppThemeMode.LIGHT else AppThemeMode.DARK
        updateThemeMode(next, context)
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

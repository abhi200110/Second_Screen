package com.example.pad2display.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Visily Dark Theme Color Palette
val VisilyBg = Color(0xFF0F121A)
val VisilySurface = Color(0xFF161C27)
val VisilyCardBg = Color(0xFF1D2433)
val VisilyCardBorder = Color(0xFF2B3548)
val VisilyCardSelected = Color(0xFF1E293B)
val VisilyPrimary = Color(0xFF2563EB) // Electric Blue
val VisilyPrimaryLight = Color(0xFF3B82F6)
val VisilySuccess = Color(0xFF10B981) // Emerald Green
val VisilySuccessBg = Color(0xFF064E3B)
val VisilyWarning = Color(0xFFF59E0B) // Amber
val VisilyWarningBg = Color(0xFF78350F)
val VisilyDanger = Color(0xFFEF4444) // Coral Red
val VisilyDangerBg = Color(0xFF7F1D1D)
val VisilyTextPrimary = Color(0xFFF8FAFC)
val VisilyTextSecondary = Color(0xFF94A3B8)
val VisilyTextMuted = Color(0xFF64748B)

private val VisilyColorScheme = darkColorScheme(
    primary = VisilyPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = VisilyPrimary,
    onPrimaryContainer = Color.White,
    secondary = VisilySuccess,
    onSecondary = Color.Black,
    surface = VisilySurface,
    onSurface = VisilyTextPrimary,
    surfaceVariant = VisilyCardBg,
    onSurfaceVariant = VisilyTextSecondary,
    background = VisilyBg,
    onBackground = VisilyTextPrimary,
    outline = VisilyCardBorder
)

@Composable
fun SecondScreenTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VisilyColorScheme,
        content = content
    )
}

package com.example.pad2display.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 5 Primary Navigation Tabs as specified in the Lovable UX Design Reference:
 * Overview, Session, Mirror, Diagnostics, Settings.
 */
enum class NavTab(
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    OVERVIEW("Overview", Icons.Filled.Home, Icons.Outlined.Home),
    SESSION("Session", Icons.Filled.Tune, Icons.Outlined.Tune),
    MIRROR("Mirror", Icons.Filled.Tv, Icons.Outlined.Tv),
    DIAGNOSTICS("Diagnostics", Icons.Filled.Analytics, Icons.Outlined.Analytics),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings);

    companion object {
        // Compatibility aliases for previous enum entries
        val HOME = OVERVIEW
        val DISPLAY = SESSION
        val AUDIO = SESSION
        val INPUT = SESSION
    }
}

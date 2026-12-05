package com.example.pad2display.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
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
    OVERVIEW("Overview", Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
    SESSION("Session", Icons.Filled.Cable, Icons.Outlined.Cable),
    MIRROR("Mirror", Icons.Filled.Tv, Icons.Outlined.Tv),
    DIAGNOSTICS("Diagnostics", Icons.Filled.Speed, Icons.Outlined.Speed),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings);

    companion object {
        // Compatibility aliases for previous enum entries
        val HOME = OVERVIEW
        val DISPLAY = SESSION
        val AUDIO = SESSION
        val INPUT = SESSION
    }
}

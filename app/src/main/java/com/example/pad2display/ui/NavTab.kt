package com.example.pad2display.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 5 Primary Navigation Tabs as specified in the Visily UX Design Reference.
 */
enum class NavTab(
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("Home", Icons.Filled.Home, Icons.Outlined.Home),
    DISPLAY("Display", Icons.Filled.DisplaySettings, Icons.Outlined.DisplaySettings),
    AUDIO("Audio", Icons.Filled.VolumeUp, Icons.Outlined.VolumeUp),
    INPUT("Input", Icons.Filled.TouchApp, Icons.Outlined.TouchApp),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

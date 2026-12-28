package com.example.pad2display.ui

import androidx.annotation.StringRes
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
import com.example.pad2display.R

/**
 * 5 Primary Navigation Tabs as specified in the Lovable UX Design Reference:
 * Overview, Session, Mirror, Diagnostics, Settings.
 */
enum class NavTab(
    @StringRes val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    OVERVIEW(R.string.nav_overview, Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
    SESSION(R.string.nav_session, Icons.Filled.Cable, Icons.Outlined.Cable),
    MIRROR(R.string.nav_mirror, Icons.Filled.Tv, Icons.Outlined.Tv),
    DIAGNOSTICS(R.string.nav_diagnostics, Icons.Filled.Speed, Icons.Outlined.Speed),
    SETTINGS(R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings)
}

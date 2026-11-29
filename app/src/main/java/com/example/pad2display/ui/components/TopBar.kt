package com.example.pad2display.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.ui.LovableTheme
import com.example.pad2display.ui.NavTab
import com.example.pad2display.ui.ThemeState

/**
 * Top AppShell Navigation Header matching the Lovable UI Design System.
 */
@Composable
fun SecondScreenTopBar(
    connectionState: ConnectionState,
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
    showTabletNav: Boolean = true,
    showDiagnosticsTab: Boolean = true,
    modifier: Modifier = Modifier
) {
    val isStreaming = connectionState == ConnectionState.STREAMING
    val isConnecting = connectionState == ConnectionState.CONNECTING || connectionState == ConnectionState.NEGOTIATING

    Surface(
        color = LovableTheme.colors.panel.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App Icon with Signal Gradient + Brand Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTabSelected(NavTab.OVERVIEW) }
                    .padding(end = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(LovableTheme.colors.primary, LovableTheme.colors.primaryLight)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tv,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = "SecondScreen",
                    color = LovableTheme.colors.foreground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )

                Spacer(modifier = Modifier.width(6.dp))

                // "RECEIVER" Small Pill Badge
                Surface(
                    color = LovableTheme.colors.panel2,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, LovableTheme.colors.line)
                ) {
                    Text(
                        text = "RECEIVER",
                        color = LovableTheme.colors.muted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Tablet / Landscape Pill Navigation Bar
            if (showTabletNav) {
                Surface(
                    color = LovableTheme.colors.panel2,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, LovableTheme.colors.line),
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NavTab.entries
                            .filter { showDiagnosticsTab || it != NavTab.DIAGNOSTICS }
                            .forEach { tab ->
                            val isSelected = currentTab == tab
                            val tabBgColor by animateColorAsState(
                                targetValue = if (isSelected) LovableTheme.colors.panel else Color.Transparent,
                                label = "tabBg"
                            )
                            val tabTextColor by animateColorAsState(
                                targetValue = if (isSelected) LovableTheme.colors.primary else LovableTheme.colors.muted,
                                label = "tabText"
                            )
                            val borderStroke = if (isSelected) BorderStroke(1.dp, LovableTheme.colors.line) else null

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(tabBgColor)
                                    .then(if (borderStroke != null) Modifier.border(borderStroke, RoundedCornerShape(20.dp)) else Modifier)
                                    .clickable { onTabSelected(tab) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.title,
                                    tint = tabTextColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.title,
                                    color = tabTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))
            }

            // Connection Status Pill
            Surface(
                color = LovableTheme.colors.panel2,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, LovableTheme.colors.line),
                modifier = Modifier.padding(end = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LovableStatusDot(
                        live = isStreaming,
                        warn = isConnecting,
                        small = true
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = when {
                            isStreaming -> "Connected"
                            isConnecting -> "Connecting..."
                            connectionState == ConnectionState.DISCONNECTED -> "Receiver offline"
                            else -> "Receiver online"
                        },
                        color = when {
                            isStreaming -> LovableTheme.colors.accent
                            isConnecting -> LovableTheme.colors.warn
                            connectionState == ConnectionState.DISCONNECTED -> LovableTheme.colors.muted
                            else -> LovableTheme.colors.foreground
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Day / Night Theme Toggle Button
            IconButton(
                onClick = { ThemeState.toggleTheme() },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(LovableTheme.colors.panel2)
                    .border(1.dp, LovableTheme.colors.line, CircleShape)
            ) {
                Icon(
                    imageVector = if (LovableTheme.colors.isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = "Toggle Theme",
                    tint = LovableTheme.colors.muted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

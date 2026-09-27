package com.example.pad2display.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.ui.VisilyPrimary
import com.example.pad2display.ui.VisilySuccess
import com.example.pad2display.ui.VisilySurface
import com.example.pad2display.ui.VisilyTextMuted
import com.example.pad2display.ui.VisilyTextPrimary
import com.example.pad2display.ui.VisilyWarning

@Composable
fun SecondScreenTopBar(
    connectionState: ConnectionState,
    onOpenDeveloperMode: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = VisilySurface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App Icon + Title
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(VisilyPrimary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cast,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Text(
                text = "SecondScreen",
                color = VisilyTextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.weight(1f))

            // Live Connection Status Pill
            when (connectionState) {
                ConnectionState.STREAMING -> {
                    StatusBadge(
                        text = "Connected",
                        dotColor = VisilySuccess,
                        containerColor = VisilySuccess.copy(alpha = 0.12f)
                    )
                }
                ConnectionState.CONNECTING, ConnectionState.NEGOTIATING -> {
                    StatusBadge(
                        text = "Connecting...",
                        dotColor = VisilyWarning,
                        containerColor = VisilyWarning.copy(alpha = 0.12f)
                    )
                }
                ConnectionState.DISCOVERING -> {
                    StatusBadge(
                        text = "Ready to connect",
                        dotColor = VisilySuccess,
                        containerColor = VisilySuccess.copy(alpha = 0.12f)
                    )
                }
                else -> {
                    StatusBadge(
                        text = "Offline",
                        dotColor = VisilyTextMuted,
                        containerColor = Color.Transparent
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Developer / Diagnostic Mode Icon Button
            IconButton(onClick = onOpenDeveloperMode) {
                Icon(
                    imageVector = Icons.Outlined.Analytics,
                    contentDescription = "Developer Diagnostics",
                    tint = VisilyTextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            // Settings Icon Button
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = VisilyTextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

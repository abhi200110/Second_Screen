package com.example.pad2display.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.uibc.UibcState
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun InputScreen(
    uibcState: UibcState,
    isTouchEnabled: Boolean,
    onToggleTouch: () -> Unit,
    onToggleSmartDoubleClick: () -> Unit = {},
    onToggleDoubleTapStabilizer: () -> Unit = {},
    onToggleLongPressRightClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedInputMode by remember { mutableStateOf("TOUCH") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Section Header
        SectionHeader(
            title = "Input Configuration",
            subtitle = "UIBC touchback & stylus controls"
        )

        // Master UIBC Toggle Card
        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isTouchEnabled) VisilySuccess.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.TouchApp,
                        contentDescription = null,
                        tint = if (isTouchEnabled) VisilySuccess else VisilyTextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "UIBC Touchback",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Control Windows with tablet touch & stylus",
                        color = VisilyTextSecondary,
                        fontSize = 12.sp
                    )
                }

                Switch(
                    checked = isTouchEnabled,
                    onCheckedChange = { onToggleTouch() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = VisilySuccess
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Touch & Click Precision
        SectionHeader(
            title = "Touch & Click Precision",
            subtitle = "Windows desktop app launch & click behavior"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Smart Double-Click (Tap to Open Apps)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (uibcState.isSmartDoubleClickEnabled) VisilyPrimary.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = if (uibcState.isSmartDoubleClickEnabled) VisilyPrimaryLight else VisilyTextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tap to Open Apps (Smart Double-Click)",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Single stationary tap launches Windows desktop apps & files without rapid double-tapping",
                            color = VisilyTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = uibcState.isSmartDoubleClickEnabled,
                        onCheckedChange = { onToggleSmartDoubleClick() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = VisilyPrimary
                        )
                    )
                }

                // 2. Double-Tap Coordinate Stabilization
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (uibcState.isDoubleTapStabilizerEnabled) VisilySuccess.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Gesture,
                            contentDescription = null,
                            tint = if (uibcState.isDoubleTapStabilizerEnabled) VisilySuccess else VisilyTextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Double-Tap Coordinate Stabilization",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Eliminates finger drift by locking second tap to first tap's coordinate for 100% reliable double-clicks",
                            color = VisilyTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = uibcState.isDoubleTapStabilizerEnabled,
                        onCheckedChange = { onToggleDoubleTapStabilizer() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = VisilySuccess
                        )
                    )
                }

                // 3. Long-Press Context Menu (Right Click)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (uibcState.isLongPressRightClickEnabled) VisilyWarning.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = null,
                            tint = if (uibcState.isLongPressRightClickEnabled) VisilyWarning else VisilyTextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Long-Press Context Menu (Right-Click)",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Hold for 500ms to invoke native Windows context menu with haptic feedback",
                            color = VisilyTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = uibcState.isLongPressRightClickEnabled,
                        onCheckedChange = { onToggleLongPressRightClick() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = VisilyWarning
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Input Modes (Page 5 in Visily PDF)
        SectionHeader(
            title = "Input Emulation Mode",
            subtitle = "How gestures are interpreted"
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            InputModeOption(
                title = "Multi-Touch Screen",
                description = "Direct touch pointing with up to 10 simultaneous contact points for tapping, dragging, and zooming.",
                icon = Icons.Default.TouchApp,
                isSelected = selectedInputMode == "TOUCH",
                onClick = { selectedInputMode = "TOUCH" }
            )

            InputModeOption(
                title = "Stylus & Active Pen",
                description = "OnePlus Stylo 2 active stylus with 4096 pressure levels, tilt recognition, and eraser button.",
                icon = Icons.Default.Edit,
                isSelected = selectedInputMode == "STYLUS",
                onClick = { selectedInputMode = "STYLUS" }
            )

            InputModeOption(
                title = "Virtual Trackpad / Mouse",
                description = "Relative cursor motion emulation with physical-style left/right clicks.",
                icon = Icons.Default.Mouse,
                isSelected = selectedInputMode == "MOUSE",
                onClick = { selectedInputMode = "MOUSE" }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // UIBC Live Telemetry Card
        SectionHeader(
            title = "UIBC Telemetry",
            subtitle = "User Input Back Channel metrics"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Connection Status", color = VisilyTextSecondary, fontSize = 13.sp)
                    StatusBadge(
                        text = if (uibcState.isConnected) "CONNECTED" else if (uibcState.isNegotiated) "NEGOTIATED" else "IDLE",
                        dotColor = if (uibcState.isConnected) VisilySuccess else if (uibcState.isNegotiated) VisilyWarning else VisilyTextMuted
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Packets Dispatched", color = VisilyTextSecondary, fontSize = 13.sp)
                    Text("${uibcState.packetsSent}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Last Dispatched Event", color = VisilyTextSecondary, fontSize = 13.sp)
                    Text(
                        text = uibcState.lastEvent.ifBlank { "None" },
                        color = VisilyPrimaryLight,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun InputModeOption(
    title: String,
    description: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    VisilyCard(
        borderColor = if (isSelected) VisilySuccess else VisilyCardBorder,
        backgroundColor = if (isSelected) VisilyCardSelected else VisilyCardBg,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) VisilySuccess.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.05f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) VisilySuccess else VisilyTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    color = VisilyTextSecondary,
                    fontSize = 11.sp
                )
            }

            if (isSelected) {
                StatusBadge(text = "ACTIVE", dotColor = VisilySuccess)
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Input Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun InputScreenPreview() {
    SecondScreenTheme {
        InputScreen(
            uibcState = com.example.pad2display.uibc.UibcState(
                isNegotiated = true,
                isConnected = true,
                isTouchEnabled = true,
                packetsSent = 1420L,
                lastEvent = "TOUCH_DOWN Touch P=1 (1500, 1060)"
            ),
            isTouchEnabled = true,
            onToggleTouch = {}
        )
    }
}

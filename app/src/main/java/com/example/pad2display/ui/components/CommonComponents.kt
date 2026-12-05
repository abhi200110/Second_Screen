package com.example.pad2display.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.ui.LovableTheme

/**
 * Extension helper for VideoFormatInfo dimensions string.
 */
val VideoFormatInfo.dimensionsLabel: String
    get() = "$width × $height"

/**
 * Standard Lovable Card Panel.
 */
@Composable
fun LovablePanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    backgroundColor: Color = LovableTheme.colors.panel,
    borderColor: Color = LovableTheme.colors.line,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        content()
    }
}

/**
 * Lovable Uppercase Category Label.
 */
@Composable
fun LovableLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LovableTheme.colors.muted
) {
    Text(
        text = text.uppercase(),
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        modifier = modifier
    )
}

/**
 * Lovable Future/Status Badge (e.g. "Coming soon", "Active", "Beta").
 */
@Composable
fun LovableBadge(
    text: String,
    dotColor: Color = LovableTheme.colors.future,
    modifier: Modifier = Modifier
) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = dotColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Animated Pulsing Status Dot.
 */
@Composable
fun LovableStatusDot(
    live: Boolean,
    warn: Boolean = false,
    small: Boolean = false,
    modifier: Modifier = Modifier
) {
    val size = if (small) 6.dp else 8.dp
    val targetColor = when {
        warn -> LovableTheme.colors.warn
        live -> LovableTheme.colors.accent
        else -> LovableTheme.colors.accent
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val alphaAnim by infiniteTransition.animateFloat(
        initialValue = if (live || warn) 0.4f else 1.0f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (warn) 600 else 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(targetColor.copy(alpha = if (live || warn) alphaAnim else 1f))
    )
}

/**
 * Lovable Segmented Button Control (Fit, Fill, Stretch, etc.).
 */
@Composable
fun <T> LovableSegmentedControl(
    options: List<T>,
    selectedOption: T,
    onOptionSelected: (T) -> Unit,
    labelProvider: (T) -> String = { it.toString() },
    modifier: Modifier = Modifier
) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { option ->
                val isSelected = option == selectedOption
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) LovableTheme.colors.panel else Color.Transparent,
                    label = "segBg"
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) LovableTheme.colors.primary else LovableTheme.colors.muted,
                    label = "segText"
                )
                val borderStroke = if (isSelected) BorderStroke(1.dp, LovableTheme.colors.line) else null

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(bgColor)
                        .then(if (borderStroke != null) Modifier.border(borderStroke, RoundedCornerShape(6.dp)) else Modifier)
                        .clickable { onOptionSelected(option) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelProvider(option),
                        color = textColor,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

/**
 * Monospace Key-Value Readout Row.
 */
@Composable
fun LovableReadout(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = LovableTheme.colors.muted,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            color = LovableTheme.colors.foreground,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Progress Bar for CPU/GPU/Thermal Readouts.
 */
@Composable
fun LovableProgressBar(
    label: String,
    value: Int,
    unit: String,
    max: Int = 100,
    modifier: Modifier = Modifier,
    barColor: Color = LovableTheme.colors.primary
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = LovableTheme.colors.muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "$value$unit",
                color = LovableTheme.colors.foreground,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(LovableTheme.colors.line)
        ) {
            val fraction = (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(barColor)
            )
        }
    }
}

/**
 * Interactive Lovable Toggle Switch Card.
 */
@Composable
fun LovableToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = LovableTheme.colors.foreground,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            // Animated Custom Pill Switch
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (checked) LovableTheme.colors.primary else LovableTheme.colors.line)
                    .padding(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .offset(x = if (checked) 20.dp else 0.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }
    }
}

// ==========================================
// Backwards Compatibility Wrappers for Visily
// ==========================================

@Composable
fun StatusBadge(
    text: String,
    dotColor: Color,
    containerColor: Color = Color.Transparent,
    borderColor: Color = dotColor.copy(alpha = 0.4f),
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = dotColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.uppercase(),
            color = LovableTheme.colors.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
        if (subtitle != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = subtitle,
                color = LovableTheme.colors.muted.copy(alpha = 0.8f),
                fontSize = 11.sp
            )
        }
        if (trailingText != null) {
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = trailingText,
                color = LovableTheme.colors.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun VisilyCard(
    modifier: Modifier = Modifier,
    borderColor: Color = LovableTheme.colors.line,
    backgroundColor: Color = LovableTheme.colors.panel,
    content: @Composable () -> Unit
) {
    LovablePanel(
        modifier = modifier,
        borderColor = borderColor,
        backgroundColor = backgroundColor,
        content = content
    )
}

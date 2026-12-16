package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val ChassisGradientTop = Color(0xFF151A24)
private val ChassisGradientBottom = Color(0xFF0A0D14)
private val MachinedWell = Color(0xFF05070B)
private val MachinedRim = Color(0xFF2B3549)
private val MachinedInnerGlow = Color(0xFF394661)

@Composable
fun CinemaMachinedContainer(
    modifier: Modifier = Modifier,
    accentColor: Color = CinemaBorder,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(ChassisGradientTop.copy(alpha = 0.96f), ChassisGradientBottom.copy(alpha = 0.98f))
                )
            )
            .border(1.dp, accentColor, RoundedCornerShape(10.dp)),
        content = content
    )
}

@Composable
fun CinemaHudTelemetryCell(
    label: String,
    value: String,
    subValue: String? = null,
    isActive: Boolean = false,
    accentColor: Color = CinemaAmber,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cellShape = RoundedCornerShape(6.dp)
    val bgBrush = if (isActive) {
        Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.20f), Color(0xFF090C12)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF121722), Color(0xFF080A0F)))
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clip(cellShape)
                        .clickable(onClick = onClick)
                } else {
                    Modifier.clip(cellShape)
                }
            )
            .background(bgBrush)
            .border(
                width = 0.8.dp,
                color = if (isActive) accentColor.copy(alpha = 0.85f) else MachinedRim,
                shape = cellShape
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isActive) accentColor else SteelMuted,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = if (isActive) accentColor else TungstenWhite,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
        if (subValue != null) {
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall,
                color = MistGrey,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }
    }
}

@Composable
fun CinemaHardwareButton(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    accentColor: Color = CinemaAmber,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(6.dp)
    val bgBrush = when {
        !enabled -> Brush.verticalGradient(listOf(Color(0xFF0D1017), Color(0xFF090B10)))
        selected -> Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.24f), Color(0xFF12151C)))
        else -> Brush.verticalGradient(listOf(Color(0xFF19202D), Color(0xFF0C1018)))
    }
    val rimColor = when {
        !enabled -> Color(0xFF1A202C)
        selected -> accentColor
        else -> MachinedRim
    }
    val textColor = when {
        !enabled -> SteelMuted.copy(alpha = 0.45f)
        selected -> TungstenWhite
        else -> MistGrey
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, rimColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (selected) accentColor else SteelMuted.copy(alpha = 0.35f))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun CinemaHardwareSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    accentColor: Color = CinemaAmber,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MachinedWell)
            .border(0.8.dp, if (checked) accentColor.copy(alpha = 0.5f) else MachinedRim, shape)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) TungstenWhite else SteelMuted
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = SteelMuted
            )
        }
        // Machined Rocker Switch Indicator
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xFF0A0D13))
                .border(1.dp, if (checked) accentColor else MachinedRim, RoundedCornerShape(5.dp))
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (!checked) Color(0xFF1F2636) else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "OFF",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!checked) TungstenWhite else SteelMuted
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (checked) accentColor else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "ON",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (checked) Color.Black else SteelMuted
                )
            }
        }
    }
}

/**
 * High-precision machined cinema vernier wheel ruler for Shutter, ISO, Kelvin, Focus, EV, and Zoom.
 */
@Composable
fun CinemaVernierRuler(
    label: String,
    displayValue: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    accentColor: Color = CinemaAmber,
    enabled: Boolean = true,
    centerZeroMarker: Boolean = false,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-4f)
    val currentValue by rememberUpdatedState(value)
    var lastDetentBucket by remember { mutableIntStateOf(-1) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MachinedWell)
            .border(0.8.dp, if (enabled) MachinedRim else Color(0xFF161B26), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = SteelMuted
            )
            Text(
                text = displayValue,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (enabled) accentColor else SteelMuted
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFF04060A), Color(0xFF0E131D), Color(0xFF04060A))
                    )
                )
                .border(0.6.dp, Color(0xFF1E2638), RoundedCornerShape(6.dp))
                .pointerInput(enabled, valueRange) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures { _, dragAmount ->
                        val deltaFrac = -dragAmount / size.width.toFloat().coerceAtLeast(120f)
                        val next = (currentValue + deltaFrac * span).coerceIn(
                            valueRange.start,
                            valueRange.endInclusive
                        )
                        val bucket = (((next - valueRange.start) / span) * 28f).roundToInt()
                        if (bucket != lastDetentBucket) {
                            lastDetentBucket = bucket
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onValueChange(next)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
                val centerX = w * 0.5f

                // Sliding vernier tick marks synchronized with normalized position
                val totalTicks = 36
                val pxPerUnit = w * 1.1f
                val offsetPx = (0.5f - frac) * pxPerUnit
                for (i in 0..totalTicks) {
                    val tFrac = i.toFloat() / totalTicks
                    val x = centerX + (tFrac - 0.5f) * pxPerUnit + offsetPx
                    if (x in 6f..(w - 6f)) {
                        val isMajor = i % 6 == 0
                        val tickH = if (isMajor) h * 0.48f else h * 0.25f
                        val distAlpha = (1f - abs(x - centerX) / (w * 0.55f)).coerceIn(0.15f, 1f)
                        drawLine(
                            color = (if (isMajor) TungstenWhite else MistGrey).copy(alpha = distAlpha * 0.78f),
                            start = Offset(x, h - tickH),
                            end = Offset(x, h - 3f),
                            strokeWidth = if (isMajor) 2f else 1.2f
                        )
                    }
                }

                // Optional center zero indicator line
                if (centerZeroMarker && valueRange.start < 0f && valueRange.endInclusive > 0f) {
                    val zeroFrac = (0f - valueRange.start) / span
                    val zx = centerX + (zeroFrac - frac) * pxPerUnit
                    if (zx in 4f..(w - 4f)) {
                        drawCircle(OpticalCyan, radius = 3f, center = Offset(zx, 7f))
                    }
                }

                // Fixed center readout hairline needle
                drawLine(
                    color = if (enabled) accentColor else SteelMuted,
                    start = Offset(centerX, 2f),
                    end = Offset(centerX, h - 2f),
                    strokeWidth = 2.5f
                )
            }
        }
    }
}

@Composable
fun CinemaPrecisionFader(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    accentColor: Color = OpticalCyan,
    formatValue: (Float) -> String = { String.format("%.2f", it) },
    modifier: Modifier = Modifier
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-4f)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MistGrey)
            Text(formatValue(value), style = MaterialTheme.typography.labelMedium, color = accentColor)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MachinedWell)
                .border(0.6.dp, Color(0xFF1E2638), RoundedCornerShape(6.dp))
                .pointerInput(valueRange) {
                    detectHorizontalDragGestures { change, _ ->
                        val f = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + f * span)
                    }
                }
                .pointerInput(valueRange) {
                    detectDragGestures { change, _ ->
                        val f = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + f * span)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val cy = h * 0.5f
                val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
                val padX = 12f
                val trackW = (w - padX * 2f).coerceAtLeast(1f)
                val thumbX = padX + frac * trackW

                // Recessed fader rail
                drawRoundRect(
                    color = Color(0xFF171E2C),
                    topLeft = Offset(padX, cy - 2.5f),
                    size = Size(trackW, 5f),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )

                // Active fill bar
                val anchorX = if (valueRange.start < 0f && valueRange.endInclusive > 0f) {
                    padX + ((0f - valueRange.start) / span) * trackW
                } else {
                    padX
                }
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.8f),
                    topLeft = Offset(min(anchorX, thumbX), cy - 2.5f),
                    size = Size(abs(thumbX - anchorX).coerceAtLeast(2f), 5f),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )

                // Graduated ticks
                for (i in 0..8) {
                    val tx = padX + (i / 8f) * trackW
                    drawLine(
                        color = Color(0xFF313D54),
                        start = Offset(tx, h - 6f),
                        end = Offset(tx, h - 2f),
                        strokeWidth = 1f
                    )
                }

                // Machined fader knob
                drawRoundRect(
                    color = Color(0xFF283246),
                    topLeft = Offset(thumbX - 7f, cy - 10f),
                    size = Size(14f, 20f),
                    cornerRadius = CornerRadius(3f, 3f)
                )
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(thumbX - 7f, cy - 10f),
                    size = Size(14f, 20f),
                    cornerRadius = CornerRadius(3f, 3f),
                    style = Stroke(1.3f)
                )
                drawLine(accentColor, Offset(thumbX, cy - 5f), Offset(thumbX, cy + 5f), 2f)
            }
        }
    }
}

/**
 * Interactive 2D Cinema Color Wheel (DaVinci Resolve style Lift/Gamma/Gain & Tint/Temp pad).
 */
@Composable
fun CinemaColorWheelPad(
    title: String,
    offsetX: Float, // -1..1
    offsetY: Float, // -1..1
    onOffsetChange: (Float, Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MachinedWell)
            .border(0.8.dp, MachinedRim, RoundedCornerShape(10.dp))
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = TungstenWhite)
            Text(
                text = "RST",
                style = MaterialTheme.typography.labelSmall,
                color = OpticalCyan,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onReset)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(104.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val r = min(cx, cy).coerceAtLeast(1f)
                        var nx = ((change.position.x - cx) / r)
                        var ny = ((change.position.y - cy) / r)
                        val mag = sqrt(nx * nx + ny * ny)
                        if (mag > 1f) {
                            nx /= mag
                            ny /= mag
                        }
                        onOffsetChange(nx.coerceIn(-1f, 1f), ny.coerceIn(-1f, 1f))
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = min(size.width, size.height) * 0.46f
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f

                // Spectral hue wheel ring + dark center
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color(0x88FF3B30),
                            Color(0x88FFD60A),
                            Color(0x8830D158),
                            Color(0x8832D7EE),
                            Color(0x880A84FF),
                            Color(0x88FF2D55),
                            Color(0x88FF3B30)
                        ),
                        center = Offset(cx, cy)
                    ),
                    radius = r,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xEE080B10), Color(0x44080B10)),
                        center = Offset(cx, cy),
                        radius = r
                    ),
                    radius = r,
                    center = Offset(cx, cy)
                )
                drawCircle(MachinedInnerGlow, radius = r, center = Offset(cx, cy), style = Stroke(2f))
                drawLine(Color(0x33FFFFFF), Offset(cx - r, cy), Offset(cx + r, cy), 1f)
                drawLine(Color(0x33FFFFFF), Offset(cx, cy - r), Offset(cx, cy + r), 1f)

                val px = cx + offsetX.coerceIn(-1f, 1f) * r * 0.85f
                val py = cy + offsetY.coerceIn(-1f, 1f) * r * 0.85f
                drawCircle(CinemaAmber, radius = 6.5f, center = Offset(px, py), style = Stroke(2f))
                drawCircle(TungstenWhite, radius = 2.5f, center = Offset(px, py))
            }
        }
    }
}

@Composable
fun CinemaLedVuStrip(
    leftDb: Float,
    rightDb: Float,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .width(46.dp)
            .height(16.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MachinedWell)
            .border(0.6.dp, MachinedRim, RoundedCornerShape(3.dp))
            .padding(2.dp)
    ) {
        val segments = 8
        val gap = 1.5f
        val segW = (size.width - gap * (segments - 1)) / segments
        val rowH = (size.height - 2f) * 0.5f

        val lNorm = ((leftDb + 60f) / 60f).coerceIn(0f, 1f)
        val rNorm = ((rightDb + 60f) / 60f).coerceIn(0f, 1f)

        for (i in 0 until segments) {
            val thresh = (i + 0.5f) / segments
            val activeColor = when {
                i >= 7 -> TallyCrimson
                i >= 5 -> CinemaAmber
                else -> ScopeEmerald
            }
            val x = i * (segW + gap)
            drawRect(
                color = if (lNorm >= thresh) activeColor else Color(0xFF1A202C),
                topLeft = Offset(x, 0f),
                size = Size(segW, rowH)
            )
            drawRect(
                color = if (rNorm >= thresh) activeColor else Color(0xFF1A202C),
                topLeft = Offset(x, rowH + 2f),
                size = Size(segW, rowH)
            )
        }
    }
}

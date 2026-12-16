package com.example.ui.scopes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.cameracore.*
import com.example.monitoring.MonitoringFrameData
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.min

@Composable
fun ViewfinderMonitoringOverlay(
    frameData: MonitoringFrameData,
    monitoringConfig: MonitoringConfig,
    telemetry: LiveTelemetry,
    portraitModeActive: Boolean,
    hardwareBokehActive: Boolean,
    portraitBlurIntensity: Float,
    smartTrackingConfig: SmartTrackingConfig = SmartTrackingConfig(),
    trackedSubject: TrackedSubjectState = TrackedSubjectState(),
    slateConfig: SlateConfig = SlateConfig(),
    isSlateOverlayVisible: Boolean = false,
    fps: Int = 24,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Software Portrait Background Blur Bitmap (clearly badged when active)
        val blurBmp = frameData.portraitBlurBitmap
        if (portraitModeActive && !hardwareBokehActive && blurBmp != null && portraitBlurIntensity > 0.02f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(
                    image = blurBmp.asImageBitmap(),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.toInt(), size.height.toInt())
                )
            }
        }

        // Zebra / False Color / Focus Peaking Bitmap Overlay
        val overlayBmp = frameData.overlayBitmap
        if (overlayBmp != null && (monitoringConfig.zebraEnabled || monitoringConfig.falseColorEnabled || monitoringConfig.focusPeakingEnabled)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(
                    image = overlayBmp.asImageBitmap(),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.toInt(), size.height.toInt())
                )
            }
        }

        // Grids, Frame Guides, Safe Area, Crosshair, Level Indicator, Face Boxes
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Frame Aspect Ratio Guides (adjustable matte opacity + corner ticks)
            val targetAspect = monitoringConfig.frameGuide.aspectRatio
            if (targetAspect != null && h > 0f) {
                val maskColor = Color.Black.copy(alpha = monitoringConfig.frameGuideMaskAlpha.coerceIn(0f, 1f))
                val viewAspect = w / h
                if (viewAspect > targetAspect) {
                    val guideW = h * targetAspect
                    val barW = (w - guideW) / 2f
                    drawRect(maskColor, Offset.Zero, Size(barW, h))
                    drawRect(maskColor, Offset(w - barW, 0f), Size(barW, h))
                    drawRect(Color(0xBBFFFFFF), Offset(barW, 0f), Size(guideW, h), style = Stroke(1.5f))
                } else {
                    val guideH = w / targetAspect
                    val barH = (h - guideH) / 2f
                    drawRect(maskColor, Offset.Zero, Size(w, barH))
                    drawRect(maskColor, Offset(0f, h - barH), Size(w, barH))
                    drawRect(Color(0xBBFFFFFF), Offset(0f, barH), Size(w, guideH), style = Stroke(1.5f))
                }
            }

            // Grid Overlays
            val gridColor = Color(0x66FFFFFF)
            when (monitoringConfig.gridOverlay) {
                GridOverlayType.RULE_OF_THIRDS -> {
                    for (i in 1..2) {
                        val x = w * i / 3f
                        val y = h * i / 3f
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
                    }
                }
                GridOverlayType.GOLDEN_RATIO -> {
                    val phi1 = 0.382f
                    val phi2 = 0.618f
                    drawLine(gridColor, Offset(w * phi1, 0f), Offset(w * phi1, h), strokeWidth = 1.5f)
                    drawLine(gridColor, Offset(w * phi2, 0f), Offset(w * phi2, h), strokeWidth = 1.5f)
                    drawLine(gridColor, Offset(0f, h * phi1), Offset(w, h * phi1), strokeWidth = 1.5f)
                    drawLine(gridColor, Offset(0f, h * phi2), Offset(w, h * phi2), strokeWidth = 1.5f)
                }
                GridOverlayType.SQUARE_GRID -> {
                    for (i in 1..3) {
                        val x = w * i / 4f
                        val y = h * i / 4f
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    }
                }
                GridOverlayType.NONE -> Unit
            }

            // Safe Area Guides (Action 93% & Title 85%)
            if (monitoringConfig.safeAreaGuide) {
                drawRect(
                    color = Color(0x88FFD60A),
                    topLeft = Offset(w * 0.035f, h * 0.035f),
                    size = Size(w * 0.93f, h * 0.93f),
                    style = Stroke(1.5f)
                )
                drawRect(
                    color = Color(0x6632D7EE),
                    topLeft = Offset(w * 0.075f, h * 0.075f),
                    size = Size(w * 0.85f, h * 0.85f),
                    style = Stroke(1.5f)
                )
            }

            // Center Crosshair & Spot Meter Reticle
            if (monitoringConfig.centerCrosshair || monitoringConfig.spotMeterEnabled) {
                val cx = w / 2f
                val cy = h / 2f
                if (monitoringConfig.centerCrosshair) {
                    val arm = 20f
                    drawLine(Color(0xCCFF9F0A), Offset(cx - arm, cy), Offset(cx + arm, cy), 2f)
                    drawLine(Color(0xCCFF9F0A), Offset(cx, cy - arm), Offset(cx, cy + arm), 2f)
                }
                if (monitoringConfig.spotMeterEnabled) {
                    drawCircle(
                        color = OpticalCyan.copy(alpha = 0.65f),
                        radius = 16f,
                        center = Offset(cx, cy),
                        style = Stroke(1.5f)
                    )
                }
            }

            // Digital Horizon / Level Indicator
            if (monitoringConfig.levelIndicator) {
                val cx = w / 2f
                val cy = h / 2f
                val roll = telemetry.rollDegrees.coerceIn(-45f, 45f)
                val levelOk = abs(roll) < 1.5f
                val levelColor = if (levelOk) ScopeEmerald else Color(0xAAFFFFFF)
                rotate(degrees = -roll, pivot = Offset(cx, cy)) {
                    drawLine(levelColor, Offset(cx - 80f, cy), Offset(cx - 28f, cy), 2.5f)
                    drawLine(levelColor, Offset(cx + 28f, cy), Offset(cx + 80f, cy), 2.5f)
                }
            }

            // Face & Eye Tracking Boxes
            telemetry.detectedFaces.forEach { face ->
                val b = face.normalizedBounds
                val left = b.left * w
                val top = b.top * h
                val fw = (b.right - b.left) * w
                val fh = (b.bottom - b.top) * h
                val boxColor = if (face.hasEyesDetected) ScopeEmerald else CinemaAmber
                drawRect(
                    color = boxColor,
                    topLeft = Offset(left, top),
                    size = Size(fw, fh),
                    style = Stroke(3f)
                )
            }

            // Smart Object Lock & Center Framing Target Overlay
            if (smartTrackingConfig.enabled) {
                val cx = w * 0.5f
                val cy = h * 0.5f
                if (smartTrackingConfig.centerLockEnabled) {
                    val dzRadius = min(w, h) * smartTrackingConfig.deadZoneRadius
                    drawCircle(
                        color = OpticalCyan.copy(alpha = 0.42f),
                        radius = dzRadius,
                        center = Offset(cx, cy),
                        style = Stroke(2f)
                    )
                }

                trackedSubject.displayBox?.let { db ->
                    val left = db.left * w
                    val top = db.top * h
                    val bw = db.width * w
                    val bh = db.height * h
                    val right = left + bw
                    val bottom = top + bh

                    val trackColor = when (trackedSubject.status) {
                        TrackingStatus.LOCKED -> ScopeEmerald
                        TrackingStatus.OCCLUDED -> CinemaAmber
                        TrackingStatus.LOST -> TallyCrimson
                        TrackingStatus.MANUAL_HOLD -> OpticalCyan
                        TrackingStatus.IDLE -> MistGrey
                    }

                    // Subtle full box
                    drawRect(
                        color = trackColor.copy(alpha = 0.4f),
                        topLeft = Offset(left, top),
                        size = Size(bw, bh),
                        style = Stroke(2f)
                    )

                    // High-visibility cinema corner brackets
                    val armW = (bw * 0.22f).coerceIn(14f, 44f)
                    val armH = (bh * 0.22f).coerceIn(14f, 44f)
                    val bracketStroke = 5f
                    // Top-left
                    drawLine(trackColor, Offset(left, top), Offset(left + armW, top), bracketStroke)
                    drawLine(trackColor, Offset(left, top), Offset(left, top + armH), bracketStroke)
                    // Top-right
                    drawLine(trackColor, Offset(right, top), Offset(right - armW, top), bracketStroke)
                    drawLine(trackColor, Offset(right, top), Offset(right, top + armH), bracketStroke)
                    // Bottom-left
                    drawLine(trackColor, Offset(left, bottom), Offset(left + armW, bottom), bracketStroke)
                    drawLine(trackColor, Offset(left, bottom), Offset(left, bottom - armH), bracketStroke)
                    // Bottom-right
                    drawLine(trackColor, Offset(right, bottom), Offset(right - armW, bottom), bracketStroke)
                    drawLine(trackColor, Offset(right, bottom), Offset(right, bottom - armH), bracketStroke)

                    // Target center indicator
                    drawCircle(
                        color = trackColor,
                        radius = 5f,
                        center = Offset(left + bw * 0.5f, top + bh * 0.5f)
                    )

                    // Tracked Eye reticles
                    trackedSubject.eyePointsNormalized.forEach { eye ->
                        drawCircle(
                            color = OpticalCyan,
                            radius = 7f,
                            center = Offset(eye.x * w, eye.y * h),
                            style = Stroke(2.5f)
                        )
                    }
                }
            }
        }

        // Spot Meter IRE + False Color Legend + Honest Tracking Badges
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (monitoringConfig.spotMeterEnabled) {
                Text(
                    text = "SPOT ${frameData.spotIre.toInt()} IRE • R:${frameData.spotRedPct.toInt()} G:${frameData.spotGreenPct.toInt()} B:${frameData.spotBluePct.toInt()} • AVG ${frameData.averageLumaIre.toInt()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (frameData.spotIre > 92f) TallyCrimson else OpticalCyan,
                    modifier = Modifier
                        .background(Color(0xBB06080C), RoundedCornerShape(4.dp))
                        .border(0.6.dp, Color(0xFF283144), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            if (portraitModeActive && !hardwareBokehActive && portraitBlurIntensity > 0.02f) {
                Text(
                    text = "SOFTWARE PORTRAIT BLUR",
                    style = MaterialTheme.typography.labelSmall,
                    color = CinemaAmber,
                    modifier = Modifier
                        .background(Color(0xBB090B10), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            if (smartTrackingConfig.enabled) {
                val (badgeText, badgeColor) = when (trackedSubject.status) {
                    TrackingStatus.LOST -> "TRACKING LOST • TAP SUBJECT" to TallyCrimson
                    TrackingStatus.OCCLUDED -> "OCCLUDED • REACQUIRING (${trackedSubject.occludedFrames})" to CinemaAmber
                    TrackingStatus.LOCKED, TrackingStatus.MANUAL_HOLD -> {
                        val prefix = if (smartTrackingConfig.centerLockEnabled) "DIGITAL CENTER LOCK" else "SUBJECT TRACK"
                        val idPart = trackedSubject.trackingId?.let { " #$it" } ?: ""
                        val modeTag = if (smartTrackingConfig.preserveOriginalVideo) " [PREVIEW ONLY]" else ""
                        "$prefix • ${trackedSubject.label}$idPart$modeTag" to ScopeEmerald
                    }
                    TrackingStatus.IDLE -> "SMART TRACK ARMED • TAP SUBJECT" to OpticalCyan
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    modifier = Modifier
                        .background(Color(0xCC090B10), RoundedCornerShape(6.dp))
                        .border(1.dp, badgeColor.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        // False Color Broadcast IRE Scale Legend
        if (monitoringConfig.falseColorEnabled && monitoringConfig.falseColorLegendVisible) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .background(Color(0xD907090E), RoundedCornerShape(6.dp))
                    .border(0.8.dp, CinemaBorder, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("IRE", style = MaterialTheme.typography.labelSmall, color = MistGrey)
                FalseColorLegendChip("0", Color(0xFF6E00B4))
                FalseColorLegendChip("15", Color(0xFF005AFF))
                FalseColorLegendChip("35", Color(0xFF00C8D2))
                FalseColorLegendChip("45", Color(0xFF30D158))
                FalseColorLegendChip("60", Color(0xFFFF96B9))
                FalseColorLegendChip("80", Color(0xFFFFD60A))
                FalseColorLegendChip("95+", Color(0xFFFF3B30))
            }
        }

        // Visual Digital Slate Pre-Roll Clapper Overlay
        if (isSlateOverlayVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xE605070B)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .border(2.dp, CinemaAmber, RoundedCornerShape(10.dp))
                        .background(Color(0xFF0C1018), RoundedCornerShape(10.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = slateConfig.productionTitle.ifBlank { "CINEPRO PRODUCTION" },
                        style = MaterialTheme.typography.titleLarge,
                        color = CinemaAmber
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CAM: ${slateConfig.cameraId}", style = MaterialTheme.typography.labelLarge, color = OpticalCyan)
                        Text("REEL: ${slateConfig.reel}", style = MaterialTheme.typography.labelLarge, color = TungstenWhite)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("SCENE: ${slateConfig.scene}", style = MaterialTheme.typography.headlineMedium, color = TungstenWhite)
                        Text("SHOT: ${slateConfig.shot}", style = MaterialTheme.typography.headlineMedium, color = MistGrey)
                        Text("TAKE: ${slateConfig.take}", style = MaterialTheme.typography.headlineMedium, color = TallyCrimson)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("TC ${telemetry.embeddedTimecode}", style = MaterialTheme.typography.labelMedium, color = ScopeEmerald)
                        Text("${fps} FPS", style = MaterialTheme.typography.labelMedium, color = MistGrey)
                    }
                }
            }
        }
    }
}

@Composable
private fun FalseColorLegendChip(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(modifier = Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = TungstenWhite)
    }
}

@Composable
fun ScopesDockPanel(
    frameData: MonitoringFrameData,
    config: MonitoringConfig,
    telemetry: LiveTelemetry,
    modifier: Modifier = Modifier
) {
    val hasAnyScope = config.showLuminanceHistogram ||
        config.showRgbHistogram ||
        config.showWaveform ||
        config.showRgbParade ||
        config.showVectorscope ||
        config.showExposureMeter ||
        config.showAudioMeter ||
        config.clippingIndicators

    if (!hasAnyScope) return

    Column(
        modifier = modifier
            .width((178f * config.scopeSize.scale).dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF090B10).copy(alpha = config.scopeOpacity.coerceIn(0.35f, 1f)))
            .border(1.dp, CinemaBorder, RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (config.anamorphicDeSqueeze != AnamorphicDeSqueeze.NONE) {
            Text(
                text = "DE-SQUEEZE ${config.anamorphicDeSqueeze.label}",
                style = MaterialTheme.typography.labelSmall,
                color = OpticalCyan
            )
        }
        if (config.clippingIndicators) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "HI ${String.format("%.1f%%", frameData.highlightClippedPct)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (frameData.highlightClippedPct > 2f) TallyCrimson else MistGrey
                )
                Text(
                    text = "IRE ${frameData.averageLumaIre.toInt()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan
                )
                Text(
                    text = "SH ${String.format("%.1f%%", frameData.shadowClippedPct)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (frameData.shadowClippedPct > 5f) ScopeBlue else MistGrey
                )
            }
        }

        if (config.showLuminanceHistogram || config.showRgbHistogram) {
            HistogramScopeCanvas(
                frameData = frameData,
                showRgb = config.showRgbHistogram,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            )
        }

        if (config.showWaveform) {
            WaveformScopeCanvas(
                columns = frameData.waveformColumns,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            )
        }

        if (config.showRgbParade) {
            RgbParadeCanvas(
                paradeR = frameData.paradeR,
                paradeG = frameData.paradeG,
                paradeB = frameData.paradeB,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            )
        }

        if (config.showVectorscope) {
            VectorscopeCanvas(
                grid = frameData.vectorscopeGrid,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
            )
        }

        if (config.showExposureMeter) {
            ExposureMeterBar(
                avgIre = frameData.averageLumaIre,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (config.showAudioMeter) {
            AudioLevelMeterBar(
                leftDb = telemetry.audioLeftDb,
                rightDb = telemetry.audioRightDb,
                vuDb = telemetry.audioVuDb,
                ppmDb = telemetry.audioPpmDb,
                peakDb = telemetry.audioPeakDb,
                sourceLabel = telemetry.activeAudioSourceLabel,
                isBluetooth = telemetry.isBluetoothAudioActive
            )
        }
    }
}

@Composable
private fun HistogramScopeCanvas(
    frameData: MonitoringFrameData,
    showRgb: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
            .padding(2.dp)
    ) {
        val bins = frameData.lumaHistogram.size
        if (bins == 0) return@Canvas
        val stepW = size.width / bins

        if (showRgb) {
            drawHistChannel(frameData.redHistogram, Color(0xAAFF3B30), stepW)
            drawHistChannel(frameData.greenHistogram, Color(0xAA30D158), stepW)
            drawHistChannel(frameData.blueHistogram, Color(0xAA0A84FF), stepW)
        } else {
            drawHistChannel(frameData.lumaHistogram, Color(0xCCE6EBF5), stepW)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHistChannel(
    values: FloatArray,
    color: Color,
    stepW: Float
) {
    val path = Path()
    path.moveTo(0f, size.height)
    values.forEachIndexed { idx, v ->
        val x = idx * stepW
        val y = size.height * (1f - v.coerceIn(0f, 1f))
        path.lineTo(x, y)
    }
    path.lineTo(size.width, size.height)
    path.close()
    drawPath(path, color)
}

@Composable
private fun WaveformScopeCanvas(
    columns: List<IntArray>,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
            .padding(2.dp)
    ) {
        drawLine(Color(0x33FFFFFF), Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1f)
        if (columns.isEmpty()) return@Canvas
        val colW = size.width / columns.size
        columns.forEachIndexed { cIdx, buckets ->
            val rowH = size.height / buckets.size
            buckets.forEachIndexed { rIdx, count ->
                if (count > 0) {
                    val alpha = (0.25f + count * 0.25f).coerceIn(0.25f, 1f)
                    drawRect(
                        color = ScopeEmerald.copy(alpha = alpha),
                        topLeft = Offset(cIdx * colW, rIdx * rowH),
                        size = Size(colW.coerceAtLeast(1.5f), rowH.coerceAtLeast(1.5f))
                    )
                }
            }
        }
    }
}

@Composable
private fun RgbParadeCanvas(
    paradeR: List<IntArray>,
    paradeG: List<IntArray>,
    paradeB: List<IntArray>,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
            .padding(2.dp)
    ) {
        val thirdW = size.width / 3f
        drawParadeChannel(paradeR, TallyCrimson, 0f, thirdW)
        drawParadeChannel(paradeG, ScopeEmerald, thirdW, thirdW)
        drawParadeChannel(paradeB, ScopeBlue, thirdW * 2f, thirdW)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawParadeChannel(
    cols: List<IntArray>,
    color: Color,
    offsetX: Float,
    channelW: Float
) {
    if (cols.isEmpty()) return
    val colW = channelW / cols.size
    cols.forEachIndexed { cIdx, buckets ->
        val rowH = size.height / buckets.size
        buckets.forEachIndexed { rIdx, count ->
            if (count > 0) {
                val alpha = (0.3f + count * 0.25f).coerceIn(0.3f, 1f)
                drawRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(offsetX + cIdx * colW, rIdx * rowH),
                    size = Size(colW.coerceAtLeast(1f), rowH.coerceAtLeast(1f))
                )
            }
        }
    }
}

@Composable
private fun VectorscopeCanvas(
    grid: IntArray,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .background(Color(0xFF06080C), RoundedCornerShape(6.dp))
            .padding(2.dp)
    ) {
        val r = min(size.width, size.height) / 2f - 2f
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(Color(0x44FFFFFF), radius = r, center = Offset(cx, cy), style = Stroke(1f))
        drawLine(Color(0x33FFFFFF), Offset(cx - r, cy), Offset(cx + r, cy), 1f)
        drawLine(Color(0x33FFFFFF), Offset(cx, cy - r), Offset(cx, cy + r), 1f)
        // Skin-tone I-line indicator
        drawLine(Color(0x66FF9F0A), Offset(cx, cy), Offset(cx - r * 0.45f, cy - r * 0.72f), 1.5f)

        val dim = 32
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                val count = grid[y * dim + x]
                if (count > 0) {
                    val nx = (x - 16f) / 16f
                    val ny = (y - 16f) / 16f
                    val alpha = (0.35f + count * 0.15f).coerceIn(0.35f, 1f)
                    drawCircle(
                        color = OpticalCyan.copy(alpha = alpha),
                        radius = 2f,
                        center = Offset(cx + nx * r, cy + ny * r)
                    )
                }
            }
        }
    }
}

@Composable
private fun ExposureMeterBar(avgIre: Float, modifier: Modifier = Modifier) {
    val evEstimate = ((avgIre - 48f) / 16f).coerceIn(-3f, 3f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("-3", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
            Text(
                text = String.format("EV %+.1f", evEstimate),
                style = MaterialTheme.typography.labelSmall,
                color = if (abs(evEstimate) > 1.8f) CinemaAmber else TungstenWhite
            )
            Text("+3", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .background(Color(0xFF151B26), RoundedCornerShape(4.dp))
        ) {
            val mid = size.width / 2f
            val pos = mid + (evEstimate / 3f) * (size.width / 2f - 4f)
            drawLine(Color(0x55FFFFFF), Offset(mid, 0f), Offset(mid, size.height), 2f)
            drawCircle(CinemaAmber, radius = 3.5f, center = Offset(pos, size.height / 2f))
        }
    }
}

@Composable
fun AudioLevelMeterBar(
    leftDb: Float,
    rightDb: Float,
    vuDb: Float = leftDb,
    ppmDb: Float = -60f,
    peakDb: Float,
    sourceLabel: String,
    isBluetooth: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = if (isBluetooth) "${sourceLabel.take(10)} (BT)" else sourceLabel.take(14),
                style = MaterialTheme.typography.labelSmall,
                color = if (isBluetooth) CinemaAmber else MistGrey
            )
            Text(
                text = "${peakDb.toInt()} dBFS",
                style = MaterialTheme.typography.labelSmall,
                color = if (peakDb > -3f) TallyCrimson else ScopeEmerald
            )
        }
        SingleDbBar(label = "L", db = leftDb)
        SingleDbBar(label = "R", db = rightDb)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("VU ${vuDb.toInt()}", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
            Text("PPM ${ppmDb.toInt()}", style = MaterialTheme.typography.labelSmall, color = OpticalCyan)
        }
    }
}

@Composable
private fun SingleDbBar(label: String, db: Float) {
    val fraction = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = SteelMuted)
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(5.dp)
                .background(Color(0xFF161C28), RoundedCornerShape(3.dp))
        ) {
            val fillW = size.width * fraction
            val barColor = when {
                db > -3f -> TallyCrimson
                db > -12f -> CinemaAmber
                else -> ScopeEmerald
            }
            drawRect(barColor, Offset.Zero, Size(fillW, size.height))
        }
    }
}

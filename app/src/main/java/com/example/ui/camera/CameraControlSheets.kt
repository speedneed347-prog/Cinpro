package com.example.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.CameraUiState
import com.example.cameracore.*
import com.example.data.CameraPresetEntity
import com.example.data.StreamProfileEntity
import com.example.remote.RemoteCameraEngine
import com.example.remote.RemoteSessionUiState
import com.example.streaming.RtmpStreamState
import com.example.streaming.RtmpStreamStatus
import com.example.ui.components.*
import com.example.ui.theme.*
import kotlin.math.roundToInt

enum class ActiveControlSheet {
    NONE,
    MANUAL_DSLR,
    VIDEO_PRO,
    PHOTO_PRO,
    SCOPES,
    LUTS_COLOR,
    AUDIO_PRO,
    PRESETS,
    STREAM_REMOTE,
    AI_ASSIST,
    SMART_TRACKING,
    SLATE_PROD
}

@Composable
fun ManualDslrSheet(
    state: CameraUiState,
    onUpdateManual: ((ManualCameraSettings) -> ManualCameraSettings) -> Unit,
    onUpdateMonitoring: ((MonitoringConfig) -> MonitoringConfig) -> Unit,
    onRunRackFocus: (Boolean) -> Unit,
    onRunRackFocusCue: (Char) -> Unit,
    onClose: () -> Unit
) {
    val profile = state.activeProfile
    val manual = state.manualSettings

    ControlSheetContainer(title = "EXPOSURE, OPTICS & FOCUS CONSOLE", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Shutter Speed & Cinema Angle
            val equivAngle = ShutterPresets.calculateShutterAngleDeg(
                manual.shutterSpeedNs ?: state.telemetry.currentShutterNs,
                state.videoConfig.targetFps
            )
            val shutterLabel = if (equivAngle != null) {
                "${ShutterPresets.formatShutter(manual.shutterSpeedNs)} (${String.format("%.1f°", equivAngle)})"
            } else {
                ShutterPresets.formatShutter(manual.shutterSpeedNs)
            }
            SectionHeader("SHUTTER SPEED / ANGLE", shutterLabel)
            if (profile?.supportsManualSensor == true) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CinemaHardwareButton(
                        label = "AUTO",
                        selected = manual.shutterSpeedNs == null && manual.shutterAngleDeg == null,
                        accentColor = OpticalCyan,
                        onClick = { onUpdateManual { it.copy(shutterSpeedNs = null, shutterAngleDeg = null) } }
                    )
                    ShutterPresets.standardShutterNs.forEach { (label, ns) ->
                        val supported = ns in profile.minExposureNs..profile.maxExposureNs
                        CinemaHardwareButton(
                            label = label,
                            selected = manual.shutterSpeedNs == ns && manual.shutterAngleDeg == null,
                            enabled = supported,
                            onClick = { if (supported) onUpdateManual { it.copy(shutterSpeedNs = ns, shutterAngleDeg = null) } }
                        )
                    }
                }

                SectionHeader(
                    "CINEMA SHUTTER ANGLE (${state.videoConfig.targetFps} FPS)",
                    manual.shutterAngleDeg?.let { "${it}°" } ?: "SPEED LOCK"
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShutterPresets.standardShutterAngles.forEach { angle ->
                        val ns = ShutterPresets.shutterNsFromAngle(angle, state.videoConfig.targetFps)
                        val supported = ns in profile.minExposureNs..profile.maxExposureNs
                        CinemaHardwareButton(
                            label = "${angle}°",
                            selected = manual.shutterAngleDeg == angle,
                            enabled = supported,
                            onClick = {
                                if (supported) {
                                    onUpdateManual { it.copy(shutterAngleDeg = angle, shutterSpeedNs = ns) }
                                }
                            }
                        )
                    }
                }
            } else {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("Manual Shutter") ?: "Manual shutter unsupported by device HAL.")
            }

            // ISO Sensitivity with Vernier Wheel
            val isoText = manual.iso?.let { "ISO $it" } ?: "AUTO (${state.telemetry.currentIso ?: "--"})"
            SectionHeader("ISO GAIN", isoText)
            if (profile?.supportsManualSensor == true && profile.isoRange != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CinemaHardwareButton(
                        label = "AUTO",
                        selected = manual.iso == null,
                        accentColor = OpticalCyan,
                        onClick = { onUpdateManual { it.copy(iso = null) } }
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        CinemaVernierRuler(
                            label = "MANUAL ISO WHEEL",
                            displayValue = "${manual.iso ?: profile.minIso}",
                            value = (manual.iso ?: profile.minIso).toFloat(),
                            valueRange = profile.minIso.toFloat()..profile.maxIso.toFloat(),
                            onValueChange = { v ->
                                val iso = v.roundToInt()
                                onUpdateManual { m -> m.copy(iso = iso) }
                            }
                        )
                    }
                }
            } else {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("Manual ISO") ?: "Manual ISO unsupported.")
            }

            // Physical Aperture
            val apVal = manual.aperture ?: profile?.lens?.maxAperture ?: 1.8f
            SectionHeader("IRIS / APERTURE", "f/$apVal")
            if (profile != null && !profile.isFixedAperture) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    profile.availableApertures.forEach { ap ->
                        CinemaHardwareButton(
                            label = "f/$ap",
                            selected = manual.aperture == ap,
                            onClick = { onUpdateManual { it.copy(aperture = ap) } }
                        )
                    }
                }
            } else {
                Text(
                    text = "Fixed optical iris f/${profile?.lens?.maxAperture ?: 1.8f} — mechanical aperture blade not present on this lens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SteelMuted
                )
            }

            // Focus & 3-Point Cine Rack Focus A / B / C
            SectionHeader("FOCUS & 3-POINT RACK SYSTEM", manual.focusMode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FocusMode.entries.forEach { fm ->
                    val enabled = fm != FocusMode.MANUAL || profile?.supportsManualFocus == true
                    CinemaHardwareButton(
                        label = fm.label,
                        selected = manual.focusMode == fm,
                        enabled = enabled,
                        onClick = { if (enabled) onUpdateManual { it.copy(focusMode = fm) } }
                    )
                }
                CinemaHardwareButton(
                    label = "AF-L",
                    selected = manual.focusLocked,
                    accentColor = TallyCrimson,
                    onClick = { onUpdateManual { it.copy(focusLocked = !it.focusLocked) } }
                )
                CinemaHardwareButton(
                    label = "LENS LOCK",
                    selected = manual.lensLocked,
                    accentColor = TallyCrimson,
                    onClick = { onUpdateManual { it.copy(lensLocked = !it.lensLocked) } }
                )
            }
            if (manual.focusMode == FocusMode.MANUAL && profile?.supportsManualFocus == true) {
                CinemaVernierRuler(
                    label = "FOLLOW FOCUS (MIN ${String.format("%.1f D", profile.minimumFocusDistanceDiopters)})",
                    displayValue = "${String.format("%.2f D", manual.focusDistanceDiopters)}",
                    value = manual.focusDistanceDiopters,
                    valueRange = 0f..profile.minimumFocusDistanceDiopters.coerceAtLeast(0.1f),
                    accentColor = OpticalCyan,
                    onValueChange = { d -> onUpdateManual { it.copy(focusDistanceDiopters = d) } }
                )

                // Optical Hardware Focus Snaps (Infinity, Hyperfocal, Macro)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CinemaHardwareButton(
                        label = "INF (0.0 D)",
                        selected = manual.focusDistanceDiopters <= 0.05f,
                        accentColor = OpticalCyan,
                        onClick = { onUpdateManual { it.copy(focusDistanceDiopters = 0f) } }
                    )
                    if (profile.hyperfocalDistanceDiopters > 0f) {
                        val hyp = profile.hyperfocalDistanceDiopters.coerceIn(0f, profile.minimumFocusDistanceDiopters.coerceAtLeast(0.1f))
                        CinemaHardwareButton(
                            label = "HYP (${String.format("%.2f D", hyp)})",
                            selected = kotlin.math.abs(manual.focusDistanceDiopters - hyp) < 0.08f,
                            accentColor = ScopeEmerald,
                            onClick = { onUpdateManual { it.copy(focusDistanceDiopters = hyp) } }
                        )
                    }
                    CinemaHardwareButton(
                        label = "MACRO (${String.format("%.1f D", profile.minimumFocusDistanceDiopters)})",
                        selected = kotlin.math.abs(manual.focusDistanceDiopters - profile.minimumFocusDistanceDiopters) < 0.1f,
                        accentColor = CinemaAmber,
                        onClick = { onUpdateManual { it.copy(focusDistanceDiopters = profile.minimumFocusDistanceDiopters) } }
                    )
                }

                // Set Cue Points A / B / C
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CinemaHardwareButton(
                        label = "SET A (${String.format("%.1f", manual.rackFocusPointA)})",
                        selected = false,
                        accentColor = OpticalCyan,
                        onClick = { onUpdateManual { it.copy(rackFocusPointA = it.focusDistanceDiopters) } }
                    )
                    CinemaHardwareButton(
                        label = "SET B (${String.format("%.1f", manual.rackFocusPointB)})",
                        selected = false,
                        accentColor = CinemaAmber,
                        onClick = { onUpdateManual { it.copy(rackFocusPointB = it.focusDistanceDiopters) } }
                    )
                    CinemaHardwareButton(
                        label = "SET C (${String.format("%.1f", manual.rackFocusPointC)})",
                        selected = false,
                        accentColor = ScopeEmerald,
                        onClick = { onUpdateManual { it.copy(rackFocusPointC = it.focusDistanceDiopters) } }
                    )
                }

                // Trigger Cue Points A / B / C + A<->B
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CinemaHardwareButton(
                        label = if (state.isRackFocusing) "RACKING..." else "GO A",
                        selected = state.isRackFocusing,
                        enabled = !state.isRackFocusing,
                        accentColor = OpticalCyan,
                        onClick = { onRunRackFocusCue('A') }
                    )
                    CinemaHardwareButton(
                        label = "GO B",
                        selected = false,
                        enabled = !state.isRackFocusing,
                        accentColor = CinemaAmber,
                        onClick = { onRunRackFocusCue('B') }
                    )
                    CinemaHardwareButton(
                        label = "GO C",
                        selected = false,
                        enabled = !state.isRackFocusing,
                        accentColor = ScopeEmerald,
                        onClick = { onRunRackFocusCue('C') }
                    )
                    CinemaHardwareButton(
                        label = "A→B",
                        selected = false,
                        enabled = !state.isRackFocusing,
                        onClick = { onRunRackFocus(true) }
                    )
                    CinemaHardwareButton(
                        label = "B→A",
                        selected = false,
                        enabled = !state.isRackFocusing,
                        onClick = { onRunRackFocus(false) }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(600L to "0.6s", 1200L to "1.2s", 2500L to "2.5s", 4000L to "4.0s").forEach { (ms, lbl) ->
                        CinemaHardwareButton(
                            label = "SPEED $lbl",
                            selected = manual.rackFocusDurationMs == ms,
                            onClick = { onUpdateManual { it.copy(rackFocusDurationMs = ms) } }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CinemaHardwareButton(
                    label = "FOCUS PEAKING",
                    selected = state.monitoringConfig.focusPeakingEnabled,
                    accentColor = ScopeEmerald,
                    onClick = { onUpdateMonitoring { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) } }
                )
                CinemaHardwareButton(
                    label = "2x FOCUS MAG",
                    selected = state.monitoringConfig.focusMagnification,
                    accentColor = OpticalCyan,
                    onClick = { onUpdateMonitoring { it.copy(focusMagnification = !it.focusMagnification) } }
                )
            }

            // White Balance & Kelvin + Tint
            SectionHeader(
                "WHITE BALANCE / KELVIN",
                if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) "${manual.kelvinTemp}K (Tint ${manual.tintShift})" else manual.whiteBalanceMode.label
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WhiteBalanceMode.entries.forEach { wb ->
                    val allowed = wb != WhiteBalanceMode.CUSTOM_KELVIN || profile?.supportsManualPostProcessing == true
                    CinemaHardwareButton(
                        label = wb.label,
                        selected = manual.whiteBalanceMode == wb,
                        enabled = allowed,
                        onClick = { if (allowed) onUpdateManual { it.copy(whiteBalanceMode = wb) } }
                    )
                }
                CinemaHardwareButton(
                    label = "AWB-L",
                    selected = manual.awbLocked,
                    enabled = profile?.supportsAwbLock == true && manual.whiteBalanceMode != WhiteBalanceMode.CUSTOM_KELVIN,
                    accentColor = TallyCrimson,
                    onClick = { onUpdateManual { it.copy(awbLocked = !it.awbLocked) } }
                )
            }
            if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) {
                CinemaVernierRuler(
                    label = "COLOR TEMP (KELVIN)",
                    displayValue = "${manual.kelvinTemp}K",
                    value = manual.kelvinTemp.toFloat(),
                    valueRange = 2200f..9500f,
                    accentColor = CinemaAmber,
                    onValueChange = { k -> onUpdateManual { it.copy(kelvinTemp = k.roundToInt()) } }
                )
                CinemaVernierRuler(
                    label = "GREEN / MAGENTA TINT",
                    displayValue = String.format("%+d", manual.tintShift),
                    value = manual.tintShift.toFloat(),
                    valueRange = -50f..50f,
                    centerZeroMarker = true,
                    accentColor = ScopeEmerald,
                    onValueChange = { t -> onUpdateManual { it.copy(tintShift = t.roundToInt()) } }
                )
            }

            // Exposure Compensation, AE Lock & Metering
            val evVal = manual.exposureCompensationSteps * (profile?.aeCompensationStepEv ?: 0.33f)
            SectionHeader("EXPOSURE BIAS & METERING", String.format("%+.1f EV", evVal))
            val minEv = profile?.aeCompensationRange?.first ?: -6
            val maxEv = profile?.aeCompensationRange?.last ?: 6
            CinemaVernierRuler(
                label = "EV COMPENSATION TRIM",
                displayValue = String.format("%+.1f EV", evVal),
                value = manual.exposureCompensationSteps.toFloat(),
                valueRange = minEv.toFloat()..maxEv.toFloat(),
                centerZeroMarker = true,
                onValueChange = { s -> onUpdateManual { it.copy(exposureCompensationSteps = s.roundToInt()) } }
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CinemaHardwareButton(
                    label = "AE-LOCK",
                    selected = manual.aeLocked,
                    accentColor = TallyCrimson,
                    onClick = { onUpdateManual { it.copy(aeLocked = !it.aeLocked) } }
                )
                MeteringMode.entries.forEach { mm ->
                    CinemaHardwareButton(
                        label = mm.label,
                        selected = manual.meteringMode == mm,
                        onClick = { onUpdateManual { it.copy(meteringMode = mm) } }
                    )
                }
            }

            // Stabilization, Anti-Flicker & Lens Correction
            SectionHeader("STABILIZATION & OPTICS", manual.stabilizationMode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StabilizationMode.entries.forEach { st ->
                    val enabled = when (st) {
                        StabilizationMode.OFF -> true
                        StabilizationMode.EIS -> profile?.supportsEis == true
                        StabilizationMode.OIS -> profile?.supportsOis == true
                        StabilizationMode.HYBRID -> profile?.supportsEis == true && profile.supportsOis
                    }
                    CinemaHardwareButton(
                        label = st.label,
                        selected = manual.stabilizationMode == st,
                        enabled = enabled,
                        onClick = { if (enabled) onUpdateManual { it.copy(stabilizationMode = st) } }
                    )
                }
            }

            SectionHeader("ANTI-FLICKER & LENS GEOMETRY", manual.flickerMode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FlickerControlMode.entries.forEach { fm ->
                    val supported = profile?.supportedAntibandingModes?.contains(fm) != false
                    CinemaHardwareButton(
                        label = fm.label,
                        selected = manual.flickerMode == fm,
                        enabled = supported,
                        onClick = { if (supported) onUpdateManual { it.copy(flickerMode = fm) } }
                    )
                }
                CinemaHardwareButton(
                    label = "DISTORTION CORR",
                    selected = manual.distortionCorrectionEnabled,
                    enabled = profile?.supportsDistortionCorrection == true || profile?.supportsColorCorrection == true,
                    onClick = { onUpdateManual { it.copy(distortionCorrectionEnabled = !it.distortionCorrectionEnabled) } }
                )
            }

            HorizontalDivider(color = CinemaBorder)
            SectionHeader("HARDWARE SENSOR & ISP PIPELINE", "${manual.toneCurveMode.label} • NR:${manual.noiseReductionMode.label}")

            Text("Hardware Noise Reduction (HAL)", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HardwareNoiseReductionMode.entries.forEach { nr ->
                    val supported = profile?.supportedNoiseReductionModes?.contains(nr) == true
                    CinemaHardwareButton(
                        label = nr.label,
                        selected = manual.noiseReductionMode == nr,
                        enabled = supported,
                        accentColor = OpticalCyan,
                        onClick = { if (supported) onUpdateManual { it.copy(noiseReductionMode = nr) } }
                    )
                }
            }

            Text("Hardware Edge Sharpening", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HardwareEdgeMode.entries.forEach { em ->
                    val supported = profile?.supportedEdgeModes?.contains(em) == true
                    CinemaHardwareButton(
                        label = em.label,
                        selected = manual.edgeMode == em,
                        enabled = supported,
                        accentColor = CinemaAmber,
                        onClick = { if (supported) onUpdateManual { it.copy(edgeMode = em) } }
                    )
                }
            }

            Text("Sensor Gamma / Tone-Map Curve", style = MaterialTheme.typography.labelSmall, color = SteelMuted)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HardwareToneCurveMode.entries.forEach { tc ->
                    val supported = tc == HardwareToneCurveMode.STANDARD || profile?.supportsToneMapCurve == true
                    CinemaHardwareButton(
                        label = tc.label,
                        selected = manual.toneCurveMode == tc,
                        enabled = supported,
                        accentColor = ScopeEmerald,
                        onClick = { if (supported) onUpdateManual { it.copy(toneCurveMode = tc) } }
                    )
                }
            }
            if (profile?.supportsToneMapCurve == true) {
                val curvePts = remember(manual.toneCurveMode, profile.maxTonemapCurvePoints) {
                    ShutterPresets.generateToneMapCurvePairs(manual.toneCurveMode, profile.maxTonemapCurvePoints)
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF06080C))
                        .border(0.8.dp, CinemaBorder, RoundedCornerShape(6.dp))
                        .padding(6.dp)
                ) {
                    // Linear reference diagonal
                    drawLine(
                        color = Color(0x33FFFFFF),
                        start = Offset(0f, size.height),
                        end = Offset(size.width, 0f),
                        strokeWidth = 1f
                    )
                    if (curvePts.size >= 4) {
                        val path = Path()
                        var i = 0
                        while (i + 1 < curvePts.size) {
                            val px = curvePts[i].coerceIn(0f, 1f) * size.width
                            val py = (1f - curvePts[i + 1].coerceIn(0f, 1f)) * size.height
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                            i += 2
                        }
                        val curveColor = when (manual.toneCurveMode) {
                            HardwareToneCurveMode.STANDARD -> OpticalCyan
                            HardwareToneCurveMode.CINEMA_FLAT -> CinemaAmber
                            HardwareToneCurveMode.LOG_C -> ScopeEmerald
                        }
                        drawPath(path = path, color = curveColor, style = Stroke(width = 2.5f))
                    }
                }
            } else {
                UnsupportedReasonBanner("Hardware TONEMAP_CURVE is locked to STANDARD sRGB by this camera HAL.")
            }

            if ((profile?.availableFocalLengths?.size ?: 0) > 1) {
                SectionHeader("DISCRETE OPTICAL FOCAL LENGTH", "${manual.selectedFocalLengthMm ?: profile?.lens?.focalLengthMm ?: 0f} mm")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profile?.availableFocalLengths?.forEach { fl ->
                        val activeFl = manual.selectedFocalLengthMm ?: profile.lens.focalLengthMm
                        CinemaHardwareButton(
                            label = "${fl}mm",
                            selected = kotlin.math.abs(activeFl - fl) < 0.05f,
                            accentColor = CinemaAmber,
                            onClick = { onUpdateManual { it.copy(selectedFocalLengthMm = fl) } }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VideoProSheet(
    state: CameraUiState,
    onUpdateVideo: (Boolean, (VideoConfig) -> VideoConfig) -> Unit,
    onUpdatePortrait: ((PortraitConfig) -> PortraitConfig) -> Unit,
    onClose: () -> Unit
) {
    val profile = state.activeProfile
    val vc = state.videoConfig

    ControlSheetContainer(title = "CINEMA CODEC & RECORDING DECK", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader("SENSOR RASTER", vc.resolution.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoResolution.entries.forEach { res ->
                    val supported = profile?.supportedVideoResolutions?.contains(res) == true
                    CinemaHardwareButton(
                        label = res.label,
                        selected = vc.resolution == res,
                        enabled = supported,
                        onClick = { if (supported) onUpdateVideo(true) { it.copy(resolution = res) } }
                    )
                }
            }

            val supportedFps = profile?.supportedFpsByResolution?.get(vc.resolution) ?: listOf(30)
            SectionHeader("PROJECT FRAME RATE", "${vc.targetFps} FPS")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(12, 15, 24, 25, 30, 48, 50, 60, 90, 120, 240).forEach { fps ->
                    val supported = supportedFps.contains(fps)
                    CinemaHardwareButton(
                        label = "$fps",
                        selected = vc.targetFps == fps,
                        enabled = supported,
                        onClick = { if (supported) onUpdateVideo(true) { it.copy(targetFps = fps) } }
                    )
                }
            }

            SectionHeader("CODEC & DYNAMIC RANGE", vc.codec.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoCodec.entries.forEach { codec ->
                    val supported = profile?.supportedVideoCodecs?.contains(codec) == true
                    CinemaHardwareButton(
                        label = codec.label,
                        selected = vc.codec == codec,
                        enabled = supported,
                        onClick = { if (supported) onUpdateVideo(false) { it.copy(codec = codec) } }
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CinemaHardwareButton(
                    label = "10-BIT HDR",
                    selected = vc.bitDepth10Bit,
                    enabled = profile?.supports10Bit == true,
                    accentColor = OpticalCyan,
                    onClick = { onUpdateVideo(true) { it.copy(bitDepth10Bit = !it.bitDepth10Bit, hdrEnabled = !it.bitDepth10Bit) } }
                )
                CinemaHardwareButton(
                    label = "LOG GAMMA",
                    selected = vc.logProfileEnabled,
                    enabled = profile?.supportsLogProfile == true,
                    accentColor = OpticalCyan,
                    onClick = { onUpdateVideo(false) { it.copy(logProfileEnabled = !it.logProfileEnabled) } }
                )
                CinemaHardwareButton(
                    label = "PROXY 480P",
                    selected = vc.proxyRecordingEnabled,
                    accentColor = ScopeEmerald,
                    onClick = { onUpdateVideo(false) { it.copy(proxyRecordingEnabled = !it.proxyRecordingEnabled) } }
                )
                CinemaHardwareButton(
                    label = "VERTICAL 9:16",
                    selected = vc.verticalRecording,
                    onClick = { onUpdateVideo(true) { it.copy(verticalRecording = !it.verticalRecording) } }
                )
            }
            if (profile?.supports10Bit != true) {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("10-Bit / HDR Video") ?: "10-bit HDR unavailable on this sensor/encoder.")
            }

            val remSec = ShutterPresets.estimateRemainingRecordSeconds(state.telemetry.availableStorageBytes, vc.bitrateMbps)
            SectionHeader("RECORDING BITRATE", "${vc.bitrateMbps} Mbps • REM ${ShutterPresets.formatRemainingTime(remSec)}")
            CinemaPrecisionFader(
                label = "Target Bitrate (${vc.bitrateMode.label})",
                value = vc.bitrateMbps.toFloat(),
                valueRange = 10f..150f,
                accentColor = CinemaAmber,
                formatValue = { "${it.roundToInt()} Mbps" },
                onValueChange = { mbps -> onUpdateVideo(true) { it.copy(bitrateMbps = mbps.roundToInt()) } }
            )

            SectionHeader("REEL AUTO-SPLIT LIMIT", if (vc.autoSplitMb == 0) "CONTINUOUS" else "${vc.autoSplitMb} MB")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0 to "OFF", 1024 to "1 GB", 2048 to "2 GB", 3800 to "3.8 GB").forEach { (mb, lbl) ->
                    CinemaHardwareButton(
                        label = lbl,
                        selected = vc.autoSplitMb == mb,
                        onClick = { onUpdateVideo(false) { it.copy(autoSplitMb = mb) } }
                    )
                }
            }

            if (state.shootingMode == ShootingMode.TIME_LAPSE || state.shootingMode == ShootingMode.HYPERLAPSE) {
                SectionHeader("TIME-LAPSE SHUTTER INTERVAL", "${vc.timeLapseIntervalMs / 1000f}s")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(1000L, 2000L, 5000L, 10000L, 30000L).forEach { ms ->
                        CinemaHardwareButton(
                            label = "${ms / 1000}s",
                            selected = vc.timeLapseIntervalMs == ms,
                            onClick = { onUpdateVideo(false) { it.copy(timeLapseIntervalMs = ms) } }
                        )
                    }
                }
                SectionHeader("OUTPUT TIMELINE FPS", "${vc.timeLapseOutputFps} fps")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(24, 25, 30, 60).forEach { fps ->
                        CinemaHardwareButton(
                            label = "$fps",
                            selected = vc.timeLapseOutputFps == fps,
                            onClick = { onUpdateVideo(false) { it.copy(timeLapseOutputFps = fps) } }
                        )
                    }
                }
            }

            if (state.shootingMode == ShootingMode.PORTRAIT) {
                val portraitLabel = if (profile?.supportsBokehExtension == true) {
                    "HARDWARE BOKEH ACTIVE"
                } else {
                    "DOF BLUR (${(state.portraitConfig.backgroundBlurIntensity * 100).roundToInt()}%)"
                }
                SectionHeader("PORTRAIT DEPTH FALLOFF", portraitLabel)
                CinemaPrecisionFader(
                    label = "Background Defocus",
                    value = state.portraitConfig.backgroundBlurIntensity,
                    valueRange = 0f..1f,
                    formatValue = { "${(it * 100).roundToInt()}%" },
                    onValueChange = { b -> onUpdatePortrait { it.copy(backgroundBlurIntensity = b) } }
                )
                CinemaHardwareSwitchRow(
                    title = "Face / Eye Auto Detection",
                    subtitle = "Prioritize eye plane focus during shallow depth capture.",
                    checked = state.portraitConfig.faceDetectionEnabled,
                    onCheckedChange = { on -> onUpdatePortrait { it.copy(faceDetectionEnabled = on) } }
                )
            }
        }
    }
}

@Composable
fun PhotoProSheet(
    state: CameraUiState,
    onUpdatePhoto: (Boolean, (PhotoConfig) -> PhotoConfig) -> Unit,
    onClose: () -> Unit
) {
    val profile = state.activeProfile
    val pc = state.photoConfig
    ControlSheetContainer(title = "STILL & RAW CAPTURE DECK", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader("STILL FILE FORMAT", pc.format.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PhotoFormat.entries.forEach { fmt ->
                    val supported = when (fmt) {
                        PhotoFormat.JPEG -> true
                        PhotoFormat.HEIC -> profile?.supportsHeic == true
                        PhotoFormat.RAW_DNG, PhotoFormat.RAW_PLUS_JPEG -> profile?.supportsRawDng == true
                    }
                    CinemaHardwareButton(
                        label = fmt.label,
                        selected = pc.format == fmt,
                        enabled = supported,
                        onClick = { if (supported) onUpdatePhoto(true) { it.copy(format = fmt) } }
                    )
                }
            }
            if (profile?.supportsRawDng != true) {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("RAW DNG") ?: "RAW DNG unsupported.")
            }

            CinemaHardwareSwitchRow(
                title = "Exposure Bracketing (3-Frame HDR)",
                subtitle = "Captures -2 / 0 / +2 EV stops and blends highlights & shadows.",
                checked = pc.exposureBracketingEnabled,
                onCheckedChange = { enabled -> onUpdatePhoto(false) { it.copy(exposureBracketingEnabled = enabled) } }
            )

            SectionHeader("SELF-TIMER DELAY", if (pc.selfTimerSeconds == 0) "OFF" else "${pc.selfTimerSeconds}s")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 3, 5, 10).forEach { sec ->
                    CinemaHardwareButton(
                        label = if (sec == 0) "OFF" else "${sec}s",
                        selected = pc.selfTimerSeconds == sec,
                        onClick = { onUpdatePhoto(false) { it.copy(selfTimerSeconds = sec) } }
                    )
                }
            }

            SectionHeader("CONTINUOUS BURST", if (pc.burstCount == 1) "SINGLE" else "${pc.burstCount} FRAMES")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 10).forEach { b ->
                    CinemaHardwareButton(
                        label = if (b == 1) "SINGLE" else "${b}X BURST",
                        selected = pc.burstCount == b,
                        onClick = { onUpdatePhoto(false) { it.copy(burstCount = b) } }
                    )
                }
            }
        }
    }
}

@Composable
fun ScopesConfigSheet(
    config: MonitoringConfig,
    onUpdate: ((MonitoringConfig) -> MonitoringConfig) -> Unit,
    onClose: () -> Unit
) {
    ControlSheetContainer(title = "SCOPES, ASSIST & FRAME MATTE", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionHeader("SIGNAL SCOPES", "LIVE HARDWARE ANALYSIS")
            FlowToggleRow(
                items = listOf(
                    Triple("LUMA HIST", config.showLuminanceHistogram) { onUpdate { it.copy(showLuminanceHistogram = !it.showLuminanceHistogram) } },
                    Triple("RGB HIST", config.showRgbHistogram) { onUpdate { it.copy(showRgbHistogram = !it.showRgbHistogram) } },
                    Triple("WAVEFORM", config.showWaveform) { onUpdate { it.copy(showWaveform = !it.showWaveform) } },
                    Triple("RGB PARADE", config.showRgbParade) { onUpdate { it.copy(showRgbParade = !it.showRgbParade) } },
                    Triple("VECTORSCOPE", config.showVectorscope) { onUpdate { it.copy(showVectorscope = !it.showVectorscope) } },
                    Triple("CLIPPING", config.clippingIndicators) { onUpdate { it.copy(clippingIndicators = !it.clippingIndicators) } },
                    Triple("EXP METER", config.showExposureMeter) { onUpdate { it.copy(showExposureMeter = !it.showExposureMeter) } },
                    Triple("AUDIO VU", config.showAudioMeter) { onUpdate { it.copy(showAudioMeter = !it.showAudioMeter) } }
                )
            )

            SectionHeader("EXPOSURE & FOCUS ASSISTS", "VIEWFINDER OVERLAYS")
            FlowToggleRow(
                items = listOf(
                    Triple("ZEBRA (${config.zebraThresholdIre}%)", config.zebraEnabled) { onUpdate { it.copy(zebraEnabled = !it.zebraEnabled) } },
                    Triple("FALSE COLOR", config.falseColorEnabled) { onUpdate { it.copy(falseColorEnabled = !it.falseColorEnabled) } },
                    Triple("IRE LEGEND", config.falseColorLegendVisible) { onUpdate { it.copy(falseColorLegendVisible = !it.falseColorLegendVisible) } },
                    Triple("SPOT METER", config.spotMeterEnabled) { onUpdate { it.copy(spotMeterEnabled = !it.spotMeterEnabled) } },
                    Triple("PEAKING", config.focusPeakingEnabled) { onUpdate { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) } },
                    Triple("SAFE AREA", config.safeAreaGuide) { onUpdate { it.copy(safeAreaGuide = !it.safeAreaGuide) } },
                    Triple("CROSSHAIR", config.centerCrosshair) { onUpdate { it.copy(centerCrosshair = !it.centerCrosshair) } },
                    Triple("HORIZON", config.levelIndicator) { onUpdate { it.copy(levelIndicator = !it.levelIndicator) } }
                )
            )
            if (config.zebraEnabled) {
                CinemaPrecisionFader(
                    label = "Zebra Highlight Threshold",
                    value = config.zebraThresholdIre.toFloat(),
                    valueRange = 70f..100f,
                    accentColor = TallyCrimson,
                    formatValue = { "${it.roundToInt()} IRE" },
                    onValueChange = { z -> onUpdate { it.copy(zebraThresholdIre = z.roundToInt()) } }
                )
            }

            if (config.focusPeakingEnabled) {
                SectionHeader("PEAKING COLOR & SENSITIVITY", config.focusPeakingColor.label)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PeakingColor.entries.forEach { pc ->
                        CinemaHardwareButton(
                            label = pc.label.uppercase(),
                            selected = config.focusPeakingColor == pc,
                            accentColor = Color(pc.argb),
                            onClick = { onUpdate { it.copy(focusPeakingColor = pc) } }
                        )
                    }
                }
                CinemaPrecisionFader(
                    label = "Edge Sensitivity Threshold",
                    value = config.focusPeakingThreshold.toFloat(),
                    valueRange = 18f..90f,
                    accentColor = Color(config.focusPeakingColor.argb),
                    formatValue = { "${it.roundToInt()}" },
                    onValueChange = { th -> onUpdate { it.copy(focusPeakingThreshold = th.roundToInt()) } }
                )
            }

            SectionHeader("SCOPE DOCK & OPACITY", "${(config.scopeOpacity * 100).roundToInt()}%")
            CinemaPrecisionFader(
                label = "Scope Panel Opacity",
                value = config.scopeOpacity,
                valueRange = 0.4f..1.0f,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { op -> onUpdate { it.copy(scopeOpacity = op) } }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScopeSizePreset.entries.forEach { sz ->
                    CinemaHardwareButton(
                        label = sz.label.uppercase(),
                        selected = config.scopeSize == sz,
                        onClick = { onUpdate { it.copy(scopeSize = sz) } }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScopeDockPosition.entries.forEach { dock ->
                    CinemaHardwareButton(
                        label = dock.label.uppercase(),
                        selected = config.scopeDock == dock,
                        onClick = { onUpdate { it.copy(scopeDock = dock) } }
                    )
                }
            }

            SectionHeader("COMPOSITION GRIDS", config.gridOverlay.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GridOverlayType.entries.forEach { g ->
                    CinemaHardwareButton(
                        label = g.label.uppercase(),
                        selected = config.gridOverlay == g,
                        onClick = { onUpdate { it.copy(gridOverlay = g) } }
                    )
                }
            }

            SectionHeader("ASPECT RATIO MATTE & DESQUEEZE", config.frameGuide.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FrameGuideType.entries.forEach { fg ->
                    CinemaHardwareButton(
                        label = fg.label,
                        selected = config.frameGuide == fg,
                        onClick = { onUpdate { it.copy(frameGuide = fg) } }
                    )
                }
            }
            if (config.frameGuide != FrameGuideType.NONE) {
                CinemaPrecisionFader(
                    label = "Letterbox Matte Opacity",
                    value = config.frameGuideMaskAlpha,
                    valueRange = 0.15f..1.0f,
                    accentColor = CinemaAmber,
                    formatValue = { "${(it * 100).roundToInt()}%" },
                    onValueChange = { a -> onUpdate { it.copy(frameGuideMaskAlpha = a) } }
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AnamorphicDeSqueeze.entries.forEach { sq ->
                    CinemaHardwareButton(
                        label = "DESQUEEZE ${sq.label}",
                        selected = config.anamorphicDeSqueeze == sq,
                        accentColor = OpticalCyan,
                        onClick = { onUpdate { it.copy(anamorphicDeSqueeze = sq) } }
                    )
                }
            }
        }
    }
}

@Composable
fun LutAndColorSheet(
    state: CameraUiState,
    onUpdateGrading: ((ColorGradingConfig) -> ColorGradingConfig) -> Unit,
    onImportCubeLut: () -> Unit,
    onExportCubeLut: () -> Unit,
    onDeleteCustomLut: (String) -> Unit,
    onClose: () -> Unit
) {
    val g = state.colorGrading
    ControlSheetContainer(title = "3D LUT, COLOR WHEELS & FILM LAB", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CinemaHardwareSwitchRow(
                title = "Real-Time GPU 3D LUT Engine",
                subtitle = "17x17x17 OpenGL ES trilinear color pipeline.",
                checked = g.lutEnabled,
                accentColor = CinemaAmber,
                onCheckedChange = { on -> onUpdateGrading { it.copy(lutEnabled = on) } }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = "IMPORT .CUBE",
                    selected = false,
                    accentColor = OpticalCyan,
                    onClick = onImportCubeLut,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "EXPORT .CUBE",
                    selected = false,
                    accentColor = ScopeEmerald,
                    onClick = onExportCubeLut,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.availableLuts.forEach { lut ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        CinemaHardwareButton(
                            label = lut.name,
                            selected = g.activeLutId == lut.id && g.lutEnabled,
                            onClick = { onUpdateGrading { it.copy(lutEnabled = true, activeLutId = lut.id) } }
                        )
                        if (!lut.isBuiltIn) {
                            IconButton(onClick = { onDeleteCustomLut(lut.id) }) {
                                Icon(Icons.Default.Close, contentDescription = "Delete custom LUT", tint = TallyCrimson, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            CinemaPrecisionFader(
                label = "3D LUT Blend Intensity",
                value = g.lutIntensity,
                valueRange = 0f..1f,
                accentColor = CinemaAmber,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { v -> onUpdateGrading { it.copy(lutIntensity = v) } }
            )

            SectionHeader("TARGET COLOR SPACE", g.colorSpace.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ColorSpaceTarget.entries.forEach { cs ->
                    val supported = (cs != ColorSpaceTarget.REC_2020_HLG && cs != ColorSpaceTarget.HDR10) ||
                        state.activeProfile?.supports10Bit == true
                    CinemaHardwareButton(
                        label = cs.label,
                        selected = g.colorSpace == cs,
                        enabled = supported,
                        onClick = { if (supported) onUpdateGrading { it.copy(colorSpace = cs) } }
                    )
                }
            }

            CinemaHardwareSwitchRow(
                title = "Bake Grade & Film Effects Into MP4",
                subtitle = "OFF = Monitoring LUT only, records clean sensor log/Rec.709.",
                checked = g.bakeLutIntoVideo,
                accentColor = TallyCrimson,
                onCheckedChange = { b -> onUpdateGrading { it.copy(bakeLutIntoVideo = b) } }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = "FLIP HORIZ",
                    selected = g.flipHorizontal,
                    onClick = { onUpdateGrading { it.copy(flipHorizontal = !it.flipHorizontal) } },
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "FLIP VERT",
                    selected = g.flipVertical,
                    onClick = { onUpdateGrading { it.copy(flipVertical = !it.flipVertical) } },
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = CinemaBorder)
            SectionHeader("INTERACTIVE COLOR WHEELS", "DAVINCI-STYLE 2D")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CinemaColorWheelPad(
                    title = "TEMP / TINT",
                    offsetX = g.temperature.coerceIn(-1f, 1f),
                    offsetY = g.tint.coerceIn(-1f, 1f),
                    onOffsetChange = { x, y ->
                        onUpdateGrading { it.copy(temperature = x, tint = y) }
                    },
                    onReset = { onUpdateGrading { it.copy(temperature = 0f, tint = 0f) } },
                    modifier = Modifier.weight(1f)
                )
                val rgbX = ((g.redGain - g.blueGain) / 0.55f).coerceIn(-1f, 1f)
                val rgbY = ((1.0f - g.greenGain) / 0.45f).coerceIn(-1f, 1f)
                CinemaColorWheelPad(
                    title = "RGB GAIN",
                    offsetX = rgbX,
                    offsetY = rgbY,
                    onOffsetChange = { x, y ->
                        val r = (1.0f + x * 0.35f).coerceIn(0.5f, 1.6f)
                        val b = (1.0f - x * 0.35f).coerceIn(0.5f, 1.6f)
                        val gr = (1.0f - y * 0.35f).coerceIn(0.5f, 1.6f)
                        onUpdateGrading { it.copy(redGain = r, greenGain = gr, blueGain = b) }
                    },
                    onReset = { onUpdateGrading { it.copy(redGain = 1f, greenGain = 1f, blueGain = 1f) } },
                    modifier = Modifier.weight(1f)
                )
            }

            SectionHeader("FILM OPTICS & ANALOG TEXTURE", "GLSL ES SHADER")
            CinemaPrecisionFader(
                label = "35mm Film Grain",
                value = g.filmGrainIntensity,
                valueRange = 0f..1f,
                accentColor = CinemaAmber,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { v -> onUpdateGrading { it.copy(filmGrainIntensity = v) } }
            )
            CinemaPrecisionFader(
                label = "Highlight Halation Glow",
                value = g.halationIntensity,
                valueRange = 0f..1f,
                accentColor = TallyCrimson,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { v -> onUpdateGrading { it.copy(halationIntensity = v) } }
            )
            CinemaPrecisionFader(
                label = "Optical Lens Vignette",
                value = g.vignetteIntensity,
                valueRange = 0f..1f,
                accentColor = OpticalCyan,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { v -> onUpdateGrading { it.copy(vignetteIntensity = v) } }
            )

            HorizontalDivider(color = CinemaBorder)
            SectionHeader("PRIMARY LIFT / GAMMA / GAIN", "PRECISION FADERS")
            GradingSlider("Exposure Trim (EV)", g.exposureEv, -2f..2f) { v -> onUpdateGrading { it.copy(exposureEv = v) } }
            GradingSlider("Contrast", g.contrast, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(contrast = v) } }
            GradingSlider("Saturation", g.saturation, 0f..1.8f) { v -> onUpdateGrading { it.copy(saturation = v) } }
            GradingSlider("Lift (Shadows)", g.lift, -0.3f..0.3f) { v -> onUpdateGrading { it.copy(lift = v) } }
            GradingSlider("Gamma (Midtones)", g.gamma, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(gamma = v) } }
            GradingSlider("Gain (Highlights)", g.gain, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(gain = v) } }
            GradingSlider("Highlights Roll-Off", g.highlights, -1f..1f) { v -> onUpdateGrading { it.copy(highlights = v) } }
            GradingSlider("Shadows Recovery", g.shadows, -1f..1f) { v -> onUpdateGrading { it.copy(shadows = v) } }
            GradingSlider("GPU Detail Sharpen", g.sharpness, 0f..1f) { v -> onUpdateGrading { it.copy(sharpness = v) } }

            CinemaHardwareButton(
                label = "RESET ALL COLOR GRADING",
                selected = false,
                accentColor = TallyCrimson,
                onClick = { onUpdateGrading { ColorGradingConfig() } },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun AudioProSheet(
    state: CameraUiState,
    audioInputs: List<AudioDeviceInfoUi>,
    headphoneConnected: Boolean,
    onUpdateAudio: ((AudioConfig) -> AudioConfig) -> Unit,
    onPlayCalibrationTone: () -> Unit,
    onClose: () -> Unit
) {
    val ac = state.audioConfig
    ControlSheetContainer(title = "BROADCAST AUDIO & SYNC CONSOLE", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CinemaHardwareSwitchRow(
                title = "Master Audio Capture",
                subtitle = "Record synchronized multi-channel audio track.",
                checked = ac.enabled,
                accentColor = ScopeEmerald,
                onCheckedChange = { on -> onUpdateAudio { c -> c.copy(enabled = on) } }
            )
            CinemaHardwareSwitchRow(
                title = "Audio-Only Field Recorder",
                subtitle = "Capture standalone ${ac.format.label} via AudioRecord.",
                checked = ac.audioOnlyMode,
                accentColor = CinemaAmber,
                onCheckedChange = { on -> onUpdateAudio { c -> c.copy(audioOnlyMode = on) } }
            )

            SectionHeader("ROUTED INPUT TRANSDUCERS", "${audioInputs.size} ACTIVE")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                audioInputs.forEach { dev ->
                    CinemaHardwareButton(
                        label = "${dev.typeLabel}: ${dev.name.take(14)}",
                        selected = ac.selectedDeviceId == dev.id || (ac.selectedDeviceId == null && !dev.isExternal),
                        onClick = { onUpdateAudio { it.copy(selectedDeviceId = dev.id) } }
                    )
                }
            }

            if (state.telemetry.isBluetoothAudioActive) {
                UnsupportedReasonBanner("Bluetooth microphone active — expect wireless latency and reduced bandwidth vs USB/wired mics.")
            }

            SectionHeader("CODEC & SAMPLE CLOCK", "${ac.sampleRate / 1000} kHz")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioFormatType.entries.forEach { fmt ->
                    CinemaHardwareButton(
                        label = fmt.label,
                        selected = ac.format == fmt,
                        onClick = { onUpdateAudio { it.copy(format = fmt) } }
                    )
                }
                state.supportedSampleRates.forEach { rate ->
                    CinemaHardwareButton(
                        label = "${rate / 1000f}kHz".replace(".0", ""),
                        selected = ac.sampleRate == rate,
                        onClick = { onUpdateAudio { it.copy(sampleRate = rate) } }
                    )
                }
            }

            CinemaPrecisionFader(
                label = "Preamp Input Gain",
                value = ac.gainMultiplier,
                valueRange = 0.25f..3.0f,
                accentColor = ScopeEmerald,
                formatValue = { String.format("%.2fx", it) },
                onValueChange = { g -> onUpdateAudio { it.copy(gainMultiplier = g) } }
            )

            FlowToggleRow(
                items = listOf(
                    Triple("STEREO", ac.stereoEnabled) { onUpdateAudio { it.copy(stereoEnabled = !it.stereoEnabled) } },
                    Triple("WIND HPF", ac.windNoiseReduction) { onUpdateAudio { it.copy(windNoiseReduction = !it.windNoiseReduction) } },
                    Triple("NOISE SUPP", ac.noiseSuppression) { onUpdateAudio { it.copy(noiseSuppression = !it.noiseSuppression) } },
                    Triple("HP MONITOR", ac.headphoneMonitoring && headphoneConnected) {
                        if (headphoneConnected) onUpdateAudio { it.copy(headphoneMonitoring = !it.headphoneMonitoring) }
                    }
                )
            )

            CinemaHardwareSwitchRow(
                title = "Broadcast Soft-Knee Limiter (-3 dBFS)",
                subtitle = "Prevents digital hard-clipping distortion on sudden loud peaks.",
                checked = ac.softClipLimiterEnabled,
                accentColor = ScopeEmerald,
                onCheckedChange = { on -> onUpdateAudio { it.copy(softClipLimiterEnabled = on) } }
            )

            if (ac.windNoiseReduction) {
                SectionHeader("WIND HPF CUTOFF", "${ac.highPassCutoffHz} Hz")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(80, 100, 120).forEach { hz ->
                        CinemaHardwareButton(
                            label = "$hz Hz",
                            selected = ac.highPassCutoffHz == hz,
                            accentColor = CinemaAmber,
                            onClick = { onUpdateAudio { it.copy(highPassCutoffHz = hz) } }
                        )
                    }
                }
            }

            CinemaHardwareButton(
                label = "PLAY 1 kHz (-12 dBFS) CALIBRATION TONE",
                selected = false,
                accentColor = OpticalCyan,
                onClick = onPlayCalibrationTone,
                modifier = Modifier.fillMaxWidth()
            )

            if (!headphoneConnected) {
                Text(
                    "Connect wired, USB, or Bluetooth headphones for zero-latency live monitoring.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SteelMuted
                )
            }
        }
    }
}

@Composable
fun SlateProductionSheet(
    slate: SlateConfig,
    onUpdateSlate: ((SlateConfig) -> SlateConfig) -> Unit,
    onIncrementTake: () -> Unit,
    onPlaySyncBeep: () -> Unit,
    onClose: () -> Unit
) {
    ControlSheetContainer(title = "DIGITAL PRODUCTION SLATE & CLAPPER", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Live Slate Preview Banner
            CinemaMachinedContainer(accentColor = CinemaAmber) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(slate.productionTitle, style = MaterialTheme.typography.labelMedium, color = CinemaAmber)
                        Text(slate.formattedTag, style = MaterialTheme.typography.titleMedium, color = TungstenWhite)
                    }
                    Text(
                        text = "REEL ${slate.reel} • ${slate.shot}",
                        style = MaterialTheme.typography.labelLarge,
                        color = OpticalCyan
                    )
                }
            }

            SectionHeader("CAMERA UNIT ID", slate.cameraId)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("A-CAM", "B-CAM", "C-CAM", "D-CAM").forEach { cam ->
                    CinemaHardwareButton(
                        label = cam,
                        selected = slate.cameraId == cam,
                        onClick = { onUpdateSlate { it.copy(cameraId = cam) } }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = slate.reel,
                    onValueChange = { r -> onUpdateSlate { it.copy(reel = r.uppercase().take(6)) } },
                    label = { Text("Reel") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = slate.scene,
                    onValueChange = { s -> onUpdateSlate { it.copy(scene = s.uppercase().take(8)) } },
                    label = { Text("Scene") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = slate.shot,
                    onValueChange = { sh -> onUpdateSlate { it.copy(shot = sh.uppercase().take(8)) } },
                    label = { Text("Shot") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            SectionHeader("QUICK SHOT TYPE", slate.shot)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("WS", "MS", "MCU", "CU", "ECU", "OTS", "INS", "EST").forEach { type ->
                    CinemaHardwareButton(
                        label = type,
                        selected = slate.shot == type,
                        onClick = { onUpdateSlate { it.copy(shot = type) } }
                    )
                }
            }

            SectionHeader("TAKE COUNTER", "TAKE ${slate.take.toString().padStart(2, '0')}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CinemaHardwareButton(
                    label = "- TAKE",
                    selected = false,
                    enabled = slate.take > 1,
                    onClick = { onUpdateSlate { it.copy(take = (it.take - 1).coerceAtLeast(1)) } },
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "+ TAKE",
                    selected = true,
                    accentColor = CinemaAmber,
                    onClick = onIncrementTake,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "RESET T01",
                    selected = false,
                    accentColor = OpticalCyan,
                    onClick = { onUpdateSlate { it.copy(take = 1) } },
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = slate.productionTitle,
                onValueChange = { t -> onUpdateSlate { it.copy(productionTitle = t.uppercase().take(24)) } },
                label = { Text("Production Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = slate.director,
                onValueChange = { d -> onUpdateSlate { it.copy(director = d.take(32)) } },
                label = { Text("Director / DOP (Optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            CinemaHardwareSwitchRow(
                title = "Auto-Increment Take After Clip",
                subtitle = "Automatically advances take number when recording completes.",
                checked = slate.autoIncrementTake,
                accentColor = ScopeEmerald,
                onCheckedChange = { on -> onUpdateSlate { it.copy(autoIncrementTake = on) } }
            )
            CinemaHardwareSwitchRow(
                title = "Visual Clapper Pre-Roll (1.1s)",
                subtitle = "Flashes digital slate overlay on viewfinder at start of REC.",
                checked = slate.visualSlatePreRoll,
                accentColor = CinemaAmber,
                onCheckedChange = { on -> onUpdateSlate { it.copy(visualSlatePreRoll = on) } }
            )
            CinemaHardwareSwitchRow(
                title = "1 kHz Sync Beep on REC Start",
                subtitle = "Emits crisp 240ms marker tone for multi-cam audio sync.",
                checked = slate.syncBeepEnabled,
                accentColor = OpticalCyan,
                onCheckedChange = { on -> onUpdateSlate { it.copy(syncBeepEnabled = on) } }
            )

            CinemaHardwareButton(
                label = "TEST SYNC BEEP NOW",
                selected = false,
                accentColor = OpticalCyan,
                onClick = onPlaySyncBeep,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun LiveStreamAndRemoteSheet(
    rtmpState: RtmpStreamState,
    maskedSavedKey: String,
    streamProfiles: List<StreamProfileEntity>,
    remoteState: RemoteSessionUiState,
    onStartRtmp: (String, String, Int) -> Unit,
    onStopRtmp: () -> Unit,
    onSaveStreamProfile: (String, String, String, Int) -> Unit,
    onStartRemoteHost: () -> Unit,
    onStopRemoteHost: () -> Unit,
    onConnectRemotePeer: (String, String) -> Unit,
    onSendRemoteCommand: (String) -> Unit,
    onClose: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) }
    var rtmpUrl by remember { mutableStateOf(rtmpState.targetUrl.ifBlank { "rtmp://a.rtmp.youtube.com/live2" }) }
    var streamKey by remember { mutableStateOf("") }
    var bitrateKbps by remember { mutableStateOf(4500) }
    var peerIp by remember { mutableStateOf(remoteState.peerHostAddress) }
    var peerPin by remember { mutableStateOf(remoteState.peerPairingPin) }

    ControlSheetContainer(title = "RTMP BROADCAST & MULTI-CAM SYNC", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = "RTMP LIVE STREAM",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "WI-FI MULTI-CAM (${remoteState.connectedPeers})",
                    selected = selectedTab == 1,
                    accentColor = OpticalCyan,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedTab == 0) {
                    Text(
                        text = "${rtmpState.status.name}: ${rtmpState.statusMessage}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (rtmpState.status == RtmpStreamStatus.LIVE) TallyCrimson else OpticalCyan
                    )
                    if (rtmpState.status == RtmpStreamStatus.LIVE) {
                        Text(
                            text = "Bitrate: ${rtmpState.liveBitrateKbps} kbps • Frames Sent: ${rtmpState.framesSent} • Dropped: ${rtmpState.droppedFrames}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScopeEmerald
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CinemaHardwareButton(
                            label = "YOUTUBE LIVE",
                            selected = rtmpUrl.contains("youtube"),
                            onClick = { rtmpUrl = "rtmp://a.rtmp.youtube.com/live2" }
                        )
                        CinemaHardwareButton(
                            label = "TWITCH",
                            selected = rtmpUrl.contains("twitch"),
                            onClick = { rtmpUrl = "rtmp://live.twitch.tv/app" }
                        )
                        streamProfiles.forEach { prof ->
                            CinemaHardwareButton(
                                label = prof.name,
                                selected = rtmpUrl == prof.rtmpUrl,
                                onClick = {
                                    rtmpUrl = prof.rtmpUrl
                                    bitrateKbps = prof.bitrateKbps
                                }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = rtmpUrl,
                        onValueChange = { rtmpUrl = it },
                        label = { Text("RTMP Server URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = streamKey,
                        onValueChange = { streamKey = it },
                        label = { Text("Stream Key (Keystore AES-256: $maskedSavedKey)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    SectionHeader("STREAM ENCODE BITRATE", "$bitrateKbps kbps")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2500, 4500, 6500, 10000).forEach { kbps ->
                            CinemaHardwareButton(
                                label = "${kbps / 1000f}M",
                                selected = bitrateKbps == kbps,
                                onClick = { bitrateKbps = kbps }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CinemaHardwareButton(
                            label = if (rtmpState.status == RtmpStreamStatus.LIVE) "STOP STREAM" else "GO LIVE (RTMP)",
                            selected = rtmpState.status == RtmpStreamStatus.LIVE,
                            accentColor = if (rtmpState.status == RtmpStreamStatus.LIVE) TallyCrimson else CinemaAmber,
                            onClick = {
                                if (rtmpState.status == RtmpStreamStatus.LIVE || rtmpState.status == RtmpStreamStatus.CONNECTING) {
                                    onStopRtmp()
                                } else {
                                    onStartRtmp(rtmpUrl, streamKey, bitrateKbps)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        CinemaHardwareButton(
                            label = "SAVE PROFILE",
                            selected = false,
                            accentColor = OpticalCyan,
                            onClick = { onSaveStreamProfile("Custom ${bitrateKbps / 1000}M", "RTMP", rtmpUrl, bitrateKbps) }
                        )
                    }
                } else {
                    Text(
                        text = remoteState.statusMessage,
                        style = MaterialTheme.typography.labelLarge,
                        color = OpticalCyan
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CinemaHardwareButton(
                            label = if (remoteState.isHostRunning) "STOP LAN HOST" else "START CAMERA HOST",
                            selected = remoteState.isHostRunning,
                            accentColor = ScopeEmerald,
                            onClick = { if (remoteState.isHostRunning) onStopRemoteHost() else onStartRemoteHost() },
                            modifier = Modifier.weight(1f)
                        )
                        if (remoteState.isHostRunning) {
                            Text(
                                text = "PIN ${remoteState.pairingPin}",
                                style = MaterialTheme.typography.titleMedium,
                                color = CinemaAmber
                            )
                        }
                    }

                    if (remoteState.isHostRunning) {
                        val qrMatrix = remember(remoteState.qrPairingPayload) {
                            RemoteCameraEngine.generatePairingQrMatrix(remoteState.qrPairingPayload, 25)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CinemaSlate, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(96.dp)
                                    .background(Color.White, RoundedCornerShape(6.dp))
                                    .padding(6.dp)
                            ) {
                                val cell = size.width / 25f
                                for (y in 0 until 25) {
                                    for (x in 0 until 25) {
                                        if (qrMatrix[y * 25 + x]) {
                                            drawRect(
                                                color = Color.Black,
                                                topLeft = Offset(x * cell, y * cell),
                                                size = Size(cell, cell)
                                            )
                                        }
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("LAN Host Active", style = MaterialTheme.typography.titleSmall, color = TungstenWhite)
                                Text("${remoteState.localIp}:${remoteState.port}", style = MaterialTheme.typography.bodySmall, color = OpticalCyan)
                                Text("Pairing PIN: ${remoteState.pairingPin}", style = MaterialTheme.typography.labelMedium, color = CinemaAmber)
                                Text("Peers Paired: ${remoteState.connectedPeers}", style = MaterialTheme.typography.bodySmall, color = MistGrey)
                            }
                        }
                    }

                    HorizontalDivider(color = CinemaBorder)
                    SectionHeader("PAIR PEER CAMERA (CONTROLLER)", if (remoteState.peerConnected) "Offset ${remoteState.clockOffsetMs}ms" else "DISCONNECTED")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = peerIp,
                            onValueChange = { peerIp = it },
                            label = { Text("Peer LAN IP") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = peerPin,
                            onValueChange = { peerPin = it },
                            label = { Text("PIN") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    CinemaHardwareButton(
                        label = "PAIR & SYNC NTP CLOCK",
                        selected = remoteState.peerConnected,
                        enabled = peerIp.isNotBlank() && peerPin.length >= 4,
                        accentColor = OpticalCyan,
                        onClick = { onConnectRemotePeer(peerIp, peerPin) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (remoteState.peerConnected) {
                        Text(
                            text = "NTP Clock Offset: ${remoteState.clockOffsetMs} ms (±${remoteState.syncAccuracyMs} ms accuracy)",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScopeEmerald
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CinemaHardwareButton(label = "REMOTE REC", selected = false, accentColor = TallyCrimson, onClick = { onSendRemoteCommand("RECORD") }, modifier = Modifier.weight(1f))
                            CinemaHardwareButton(label = "STOP", selected = false, onClick = { onSendRemoteCommand("STOP") }, modifier = Modifier.weight(1f))
                            CinemaHardwareButton(label = "PHOTO", selected = false, accentColor = OpticalCyan, onClick = { onSendRemoteCommand("PHOTO") }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AiAssistSheet(
    insight: AiSceneInsight,
    onApplyEv: () -> Unit,
    onApplyKelvin: () -> Unit,
    onClose: () -> Unit
) {
    ControlSheetContainer(title = "OFFLINE SCENE TELEMETRY ASSIST", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CinemaMachinedContainer(accentColor = OpticalCyan) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(insight.sceneLabel, style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
                    Text("Composition: ${insight.compositionNote}", style = MaterialTheme.typography.bodySmall, color = TungstenWhite)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (insight.lowLightDetected) AssistTag("Low Light", OpticalCyan)
                        if (insight.backlitDetected) AssistTag("Backlit", CinemaAmber)
                        if (insight.horizonTilted) AssistTag("Tilt Alert", TallyCrimson)
                        if (insight.trackingSubjectLocked) AssistTag("Subject Locked", ScopeEmerald)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = if (insight.suggestedEvDelta == 0f) "EV BALANCED" else "APPLY ${String.format("%+.1f EV", insight.suggestedEvDelta)}",
                    selected = insight.suggestedEvDelta != 0f,
                    enabled = insight.suggestedEvDelta != 0f,
                    accentColor = CinemaAmber,
                    onClick = onApplyEv,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "APPLY ${insight.suggestedKelvin}K WB",
                    selected = false,
                    accentColor = OpticalCyan,
                    onClick = onApplyKelvin,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "100% offline frame & sensor analysis. Manual ISO, shutter, focus, and WB remain untouched unless triggered.",
                style = MaterialTheme.typography.bodySmall,
                color = SteelMuted
            )
        }
    }
}

@Composable
fun SmartObjectLockSheet(
    state: CameraUiState,
    onUpdateTracking: ((SmartTrackingConfig) -> SmartTrackingConfig) -> Unit,
    onResetFraming: () -> Unit,
    onUnlockSubject: () -> Unit,
    onClose: () -> Unit
) {
    val cfg = state.smartTrackingConfig
    val subj = state.trackedSubject

    ControlSheetContainer(title = "SMART OBJECT LOCK & GIMBAL EIS", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CinemaMachinedContainer(
                accentColor = when {
                    !cfg.enabled -> CinemaBorder
                    subj.status == TrackingStatus.LOST -> TallyCrimson
                    subj.status == TrackingStatus.OCCLUDED -> CinemaAmber
                    subj.status == TrackingStatus.LOCKED || subj.status == TrackingStatus.MANUAL_HOLD -> ScopeEmerald
                    else -> OpticalCyan
                }
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (cfg.enabled) subj.status.label else "Smart Tracking Disabled",
                            style = MaterialTheme.typography.titleSmall,
                            color = when {
                                !cfg.enabled -> SteelMuted
                                subj.status == TrackingStatus.LOST -> TallyCrimson
                                subj.status == TrackingStatus.OCCLUDED -> CinemaAmber
                                subj.status == TrackingStatus.LOCKED || subj.status == TrackingStatus.MANUAL_HOLD -> ScopeEmerald
                                else -> OpticalCyan
                            }
                        )
                        Text(
                            text = if (subj.aiLatencyMs > 0L) "${subj.aiLatencyMs}ms • ${(subj.aiScaleFactor * 100).roundToInt()}%" else "READY",
                            style = MaterialTheme.typography.labelSmall,
                            color = OpticalCyan
                        )
                    }
                    if (cfg.enabled && subj.label.isNotBlank()) {
                        Text(
                            text = "Target: ${subj.label}${subj.trackingId?.let { " (#$it)" } ?: ""} • Crop ${String.format("%.2fx", subj.framing.cropScale)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TungstenWhite
                        )
                    }
                    Text(
                        text = "${subj.engineBackend}. Uses real-time GPU adaptive framing (no mechanical gimbal).",
                        style = MaterialTheme.typography.bodySmall,
                        color = SteelMuted
                    )
                }
            }

            CinemaHardwareSwitchRow(
                title = "Smart Object Tracking",
                subtitle = "Tap any person, face, or object in preview to lock.",
                checked = cfg.enabled,
                accentColor = ScopeEmerald,
                onCheckedChange = { on -> onUpdateTracking { it.copy(enabled = on) } },
                modifier = Modifier.testTag("smart_tracking_switch")
            )

            CinemaHardwareSwitchRow(
                title = "Auto Center Lock",
                subtitle = "Smoothly keeps tracked subject centered in frame.",
                checked = cfg.centerLockEnabled,
                enabled = cfg.enabled,
                accentColor = CinemaAmber,
                onCheckedChange = { on -> onUpdateTracking { it.copy(centerLockEnabled = on) } }
            )

            CinemaHardwareSwitchRow(
                title = "Preserve Original Video (Preview Only)",
                subtitle = "OFF = apply Center Lock & EIS crop to recorded MP4.",
                checked = cfg.preserveOriginalVideo,
                enabled = cfg.enabled,
                accentColor = OpticalCyan,
                onCheckedChange = { on -> onUpdateTracking { it.copy(preserveOriginalVideo = on) } }
            )

            SectionHeader("TRACKING TARGET MODE", cfg.mode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrackingMode.entries.forEach { tm ->
                    CinemaHardwareButton(
                        label = tm.label,
                        selected = cfg.mode == tm,
                        onClick = { onUpdateTracking { it.copy(mode = tm) } }
                    )
                }
            }

            SectionHeader("GYRO STABILIZATION", cfg.stabilizationLevel.label)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StabilizationLevel.entries.forEach { lvl ->
                    CinemaHardwareButton(
                        label = lvl.label.uppercase(),
                        selected = cfg.stabilizationLevel == lvl,
                        onClick = { onUpdateTracking { it.copy(stabilizationLevel = lvl) } }
                    )
                }
            }

            SectionHeader("FOLLOW RESPONSE", cfg.trackingSpeed.label)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TrackingSpeed.entries.forEach { spd ->
                    CinemaHardwareButton(
                        label = spd.label.uppercase(),
                        selected = cfg.trackingSpeed == spd,
                        onClick = { onUpdateTracking { it.copy(trackingSpeed = spd) } }
                    )
                }
            }

            CinemaPrecisionFader(
                label = "Tracking Sensitivity",
                value = cfg.sensitivity,
                valueRange = 0.25f..1.0f,
                accentColor = ScopeEmerald,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { s -> onUpdateTracking { it.copy(sensitivity = s) } }
            )

            CinemaPrecisionFader(
                label = "Center Dead-Zone Radius",
                value = cfg.deadZoneRadius,
                valueRange = 0.02f..0.16f,
                accentColor = OpticalCyan,
                formatValue = { "${(it * 100).roundToInt()}%" },
                onValueChange = { dz -> onUpdateTracking { it.copy(deadZoneRadius = dz) } }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = "RESET FRAMING",
                    selected = false,
                    enabled = cfg.enabled,
                    accentColor = CinemaAmber,
                    onClick = onResetFraming,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "CLEAR TARGET",
                    selected = false,
                    enabled = cfg.enabled && subj.rawBox != null,
                    accentColor = TallyCrimson,
                    onClick = onUnlockSubject,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun AssistTag(label: String, color: Color) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
fun PresetsManagerSheet(
    presets: List<CameraPresetEntity>,
    onApply: (CameraPresetEntity) -> Unit,
    onSaveNew: (String) -> Unit,
    onRename: (Long, String) -> Unit,
    onDuplicate: (CameraPresetEntity) -> Unit,
    onDelete: (Long) -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onClose: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<CameraPresetEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }

    ControlSheetContainer(title = "CAMERA PRESETS & SHOW LUT BANK", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Save current rig setup as...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "SAVE",
                    selected = newName.isNotBlank(),
                    accentColor = CinemaAmber,
                    onClick = {
                        if (newName.isNotBlank()) {
                            onSaveNew(newName)
                            newName = ""
                        }
                    }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CinemaHardwareButton(
                    label = "EXPORT JSON",
                    selected = false,
                    accentColor = OpticalCyan,
                    onClick = onExportJson,
                    modifier = Modifier.weight(1f)
                )
                CinemaHardwareButton(
                    label = "IMPORT JSON",
                    selected = false,
                    accentColor = ScopeEmerald,
                    onClick = onImportJson,
                    modifier = Modifier.weight(1f)
                )
            }

            LazyColumn(
                modifier = Modifier.heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(presets, key = { it.id }) { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0A0E16))
                            .border(0.8.dp, Color(0xFF283245), RoundedCornerShape(8.dp))
                            .clickable { onApply(preset) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(preset.name, style = MaterialTheme.typography.titleSmall, color = TungstenWhite)
                            Text(
                                text = "${preset.videoResolution} • ${preset.targetFps}fps • ${preset.codec}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MistGrey
                            )
                        }
                        IconButton(onClick = { onDuplicate(preset) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate preset", tint = MistGrey)
                        }
                        if (!preset.isBuiltIn) {
                            IconButton(onClick = {
                                renameTarget = preset
                                renameInput = preset.name
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename preset", tint = OpticalCyan)
                            }
                            IconButton(onClick = { onDelete(preset.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete preset", tint = TallyCrimson)
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Preset") },
            text = {
                OutlinedTextField(value = renameInput, onValueChange = { renameInput = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameInput.isNotBlank()) onRename(target.id, renameInput)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ControlSheetContainer(
    title: String,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xF5131823), Color(0xFA07090E))
                )
            )
            .border(1.dp, Color(0xFF2B3549), shape)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(CinemaAmber)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = TungstenWhite
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_sheet_button")) {
                    Icon(Icons.Default.Close, contentDescription = "Close panel", tint = MistGrey)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.5.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(CinemaAmber, CinemaAmber.copy(alpha = 0.25f), Color.Transparent)
                        )
                    )
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SectionHeader(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = TungstenWhite)
        Text(value, style = MaterialTheme.typography.labelMedium, color = OpticalCyan)
    }
}

@Composable
private fun UnsupportedReasonBanner(reason: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CinemaAmberContainer.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .border(0.8.dp, CinemaAmber.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Info, contentDescription = null, tint = CinemaAmber, modifier = Modifier.size(18.dp))
        Text(reason, style = MaterialTheme.typography.bodySmall, color = MistGrey)
    }
}

@Composable
private fun GradingSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    CinemaPrecisionFader(
        label = label,
        value = value,
        valueRange = range,
        accentColor = OpticalCyan,
        formatValue = { String.format("%.2f", it) },
        onValueChange = onChange
    )
}

@Composable
private fun FlowToggleRow(items: List<Triple<String, Boolean, () -> Unit>>) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { (label, selected, onClick) ->
            CinemaHardwareButton(
                label = label,
                selected = selected,
                accentColor = CinemaAmber,
                onClick = onClick
            )
        }
    }
}

package com.example.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.CameraUiState
import com.example.cameracore.*
import com.example.data.CameraPresetEntity
import com.example.data.StreamProfileEntity
import com.example.remote.RemoteCameraEngine
import com.example.remote.RemoteSessionUiState
import com.example.streaming.RtmpStreamState
import com.example.streaming.RtmpStreamStatus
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
    SMART_TRACKING
}

@Composable
fun ManualDslrSheet(
    state: CameraUiState,
    onUpdateManual: ((ManualCameraSettings) -> ManualCameraSettings) -> Unit,
    onUpdateMonitoring: ((MonitoringConfig) -> MonitoringConfig) -> Unit,
    onRunRackFocus: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val profile = state.activeProfile
    val manual = state.manualSettings

    ControlSheetContainer(title = "Manual DSLR & Cinema Controls", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Shutter Speed & Shutter Angle
            SectionHeader("Shutter Speed", ShutterPresets.formatShutter(manual.shutterSpeedNs))
            if (profile?.supportsManualSensor == true) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = manual.shutterSpeedNs == null && manual.shutterAngleDeg == null,
                        onClick = { onUpdateManual { it.copy(shutterSpeedNs = null, shutterAngleDeg = null) } },
                        label = { Text("AUTO") }
                    )
                    ShutterPresets.standardShutterNs.forEach { (label, ns) ->
                        val supported = ns in profile.minExposureNs..profile.maxExposureNs
                        FilterChip(
                            selected = manual.shutterSpeedNs == ns && manual.shutterAngleDeg == null,
                            onClick = { if (supported) onUpdateManual { it.copy(shutterSpeedNs = ns, shutterAngleDeg = null) } },
                            enabled = supported,
                            label = { Text(label) }
                        )
                    }
                }

                SectionHeader(
                    "Cinema Shutter Angle (${state.videoConfig.targetFps}fps)",
                    manual.shutterAngleDeg?.let { "${it}°" } ?: "Manual Speed"
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShutterPresets.standardShutterAngles.forEach { angle ->
                        val ns = ShutterPresets.shutterNsFromAngle(angle, state.videoConfig.targetFps)
                        val supported = ns in profile.minExposureNs..profile.maxExposureNs
                        FilterChip(
                            selected = manual.shutterAngleDeg == angle,
                            onClick = {
                                if (supported) {
                                    onUpdateManual { it.copy(shutterAngleDeg = angle, shutterSpeedNs = ns) }
                                }
                            },
                            enabled = supported,
                            label = { Text("${angle}°") }
                        )
                    }
                }
            } else {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("Manual Shutter") ?: "Manual shutter unsupported by device HAL.")
            }

            // ISO
            val isoText = manual.iso?.let { "ISO $it" } ?: "AUTO (${state.telemetry.currentIso ?: "--"})"
            SectionHeader("ISO Sensitivity", isoText)
            if (profile?.supportsManualSensor == true && profile.isoRange != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = manual.iso == null,
                        onClick = { onUpdateManual { it.copy(iso = null) } },
                        label = { Text("AUTO") }
                    )
                    Slider(
                        value = (manual.iso ?: profile.minIso).toFloat(),
                        onValueChange = { val iso = it.roundToInt(); onUpdateManual { m -> m.copy(iso = iso) } },
                        valueRange = profile.minIso.toFloat()..profile.maxIso.toFloat(),
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("Manual ISO") ?: "Manual ISO unsupported.")
            }

            // Physical Aperture
            val apVal = manual.aperture ?: profile?.lens?.maxAperture ?: 1.8f
            SectionHeader("Aperture", "f/$apVal")
            if (profile != null && !profile.isFixedAperture) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profile.availableApertures.forEach { ap ->
                        FilterChip(
                            selected = manual.aperture == ap,
                            onClick = { onUpdateManual { it.copy(aperture = ap) } },
                            label = { Text("f/$ap") }
                        )
                    }
                }
            } else {
                Text(
                    text = "Fixed physical aperture f/${profile?.lens?.maxAperture ?: 1.8f}. Smartphone lenses without a mechanical iris cannot physically vary f-stop.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SteelMuted
                )
            }

            // Focus & Rack Focus A-B
            SectionHeader("Focus & Rack A↔B", manual.focusMode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FocusMode.entries.forEach { fm ->
                    val enabled = fm != FocusMode.MANUAL || profile?.supportsManualFocus == true
                    FilterChip(
                        selected = manual.focusMode == fm,
                        onClick = { if (enabled) onUpdateManual { it.copy(focusMode = fm) } },
                        enabled = enabled,
                        label = { Text(fm.label) }
                    )
                }
                FilterChip(
                    selected = manual.focusLocked,
                    onClick = { onUpdateManual { it.copy(focusLocked = !it.focusLocked) } },
                    label = { Text("AF-L") }
                )
                FilterChip(
                    selected = manual.lensLocked,
                    onClick = { onUpdateManual { it.copy(lensLocked = !it.lensLocked) } },
                    label = { Text("Lens Lock") }
                )
            }
            if (manual.focusMode == FocusMode.MANUAL && profile?.supportsManualFocus == true) {
                Text(
                    text = "Focus Distance: ${String.format("%.2f D", manual.focusDistanceDiopters)} (Min ${String.format("%.1f D", profile.minimumFocusDistanceDiopters)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MistGrey
                )
                Slider(
                    value = manual.focusDistanceDiopters,
                    onValueChange = { d -> onUpdateManual { it.copy(focusDistanceDiopters = d) } },
                    valueRange = 0f..profile.minimumFocusDistanceDiopters.coerceAtLeast(0.1f)
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = { onUpdateManual { it.copy(rackFocusPointA = it.focusDistanceDiopters) } }) {
                        Text("Set A (${String.format("%.1f", manual.rackFocusPointA)})")
                    }
                    OutlinedButton(onClick = { onUpdateManual { it.copy(rackFocusPointB = it.focusDistanceDiopters) } }) {
                        Text("Set B (${String.format("%.1f", manual.rackFocusPointB)})")
                    }
                    Button(
                        onClick = { onRunRackFocus(true) },
                        enabled = !state.isRackFocusing
                    ) {
                        Text(if (state.isRackFocusing) "Racking..." else "Rack A→B")
                    }
                    Button(
                        onClick = { onRunRackFocus(false) },
                        enabled = !state.isRackFocusing
                    ) {
                        Text("Rack B→A")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(600L to "0.6s", 1200L to "1.2s", 2500L to "2.5s").forEach { (ms, lbl) ->
                        FilterChip(
                            selected = manual.rackFocusDurationMs == ms,
                            onClick = { onUpdateManual { it.copy(rackFocusDurationMs = ms) } },
                            label = { Text("Rack $lbl") }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.monitoringConfig.focusPeakingEnabled,
                    onClick = { onUpdateMonitoring { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) } },
                    label = { Text("Focus Peaking") }
                )
                FilterChip(
                    selected = state.monitoringConfig.focusMagnification,
                    onClick = { onUpdateMonitoring { it.copy(focusMagnification = !it.focusMagnification) } },
                    label = { Text("2x Focus Mag") }
                )
            }

            // White Balance & Kelvin + Tint
            SectionHeader(
                "White Balance",
                if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) "${manual.kelvinTemp}K (Tint ${manual.tintShift})" else manual.whiteBalanceMode.label
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WhiteBalanceMode.entries.forEach { wb ->
                    val allowed = wb != WhiteBalanceMode.CUSTOM_KELVIN || profile?.supportsManualPostProcessing == true
                    FilterChip(
                        selected = manual.whiteBalanceMode == wb,
                        onClick = { if (allowed) onUpdateManual { it.copy(whiteBalanceMode = wb) } },
                        enabled = allowed,
                        label = { Text(wb.label) }
                    )
                }
            }
            if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) {
                Text("Kelvin: ${manual.kelvinTemp}K", style = MaterialTheme.typography.labelSmall, color = MistGrey)
                Slider(
                    value = manual.kelvinTemp.toFloat(),
                    onValueChange = { k -> onUpdateManual { it.copy(kelvinTemp = k.roundToInt()) } },
                    valueRange = 2200f..9500f
                )
                Text("Tint (G/M): ${manual.tintShift}", style = MaterialTheme.typography.labelSmall, color = MistGrey)
                Slider(
                    value = manual.tintShift.toFloat(),
                    onValueChange = { t -> onUpdateManual { it.copy(tintShift = t.roundToInt()) } },
                    valueRange = -50f..50f
                )
            }

            // Exposure Compensation, AE Lock & Metering
            val evVal = manual.exposureCompensationSteps * (profile?.aeCompensationStepEv ?: 0.33f)
            SectionHeader("Exposure & Metering", String.format("%+.1f EV", evVal))
            val minEv = profile?.aeCompensationRange?.first ?: -6
            val maxEv = profile?.aeCompensationRange?.last ?: 6
            Slider(
                value = manual.exposureCompensationSteps.toFloat(),
                onValueChange = { s -> onUpdateManual { it.copy(exposureCompensationSteps = s.roundToInt()) } },
                valueRange = minEv.toFloat()..maxEv.toFloat()
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = manual.aeLocked,
                    onClick = { onUpdateManual { it.copy(aeLocked = !it.aeLocked) } },
                    label = { Text("AE-Lock") }
                )
                MeteringMode.entries.forEach { mm ->
                    FilterChip(
                        selected = manual.meteringMode == mm,
                        onClick = { onUpdateManual { it.copy(meteringMode = mm) } },
                        label = { Text(mm.label) }
                    )
                }
            }

            // Stabilization, Anti-Flicker & Lens Correction
            SectionHeader("Stabilization & Optics", manual.stabilizationMode.label)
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
                    FilterChip(
                        selected = manual.stabilizationMode == st,
                        onClick = { if (enabled) onUpdateManual { it.copy(stabilizationMode = st) } },
                        enabled = enabled,
                        label = { Text(st.label) }
                    )
                }
            }

            SectionHeader("Flicker & Lens Correction", manual.flickerMode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FlickerControlMode.entries.forEach { fm ->
                    val supported = profile?.supportedAntibandingModes?.contains(fm) != false
                    FilterChip(
                        selected = manual.flickerMode == fm,
                        onClick = { if (supported) onUpdateManual { it.copy(flickerMode = fm) } },
                        enabled = supported,
                        label = { Text(fm.label) }
                    )
                }
                FilterChip(
                    selected = manual.distortionCorrectionEnabled,
                    onClick = { onUpdateManual { it.copy(distortionCorrectionEnabled = !it.distortionCorrectionEnabled) } },
                    enabled = profile?.supportsDistortionCorrection == true || profile?.supportsColorCorrection == true,
                    label = { Text("Lens Correction") }
                )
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

    ControlSheetContainer(title = "Cinema Video & Mode Config", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader("Resolution", vc.resolution.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoResolution.entries.forEach { res ->
                    val supported = profile?.supportedVideoResolutions?.contains(res) == true
                    FilterChip(
                        selected = vc.resolution == res,
                        onClick = { if (supported) onUpdateVideo(true) { it.copy(resolution = res) } },
                        enabled = supported,
                        label = { Text(res.label) }
                    )
                }
            }

            val supportedFps = profile?.supportedFpsByResolution?.get(vc.resolution) ?: listOf(30)
            SectionHeader("Frame Rate", "${vc.targetFps} FPS")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(12, 15, 24, 25, 30, 48, 50, 60, 90, 120, 240).forEach { fps ->
                    val supported = supportedFps.contains(fps)
                    FilterChip(
                        selected = vc.targetFps == fps,
                        onClick = { if (supported) onUpdateVideo(true) { it.copy(targetFps = fps) } },
                        enabled = supported,
                        label = { Text("$fps") }
                    )
                }
            }

            SectionHeader("Codec & Color Profile", vc.codec.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoCodec.entries.forEach { codec ->
                    val supported = profile?.supportedVideoCodecs?.contains(codec) == true
                    FilterChip(
                        selected = vc.codec == codec,
                        onClick = { if (supported) onUpdateVideo(false) { it.copy(codec = codec) } },
                        enabled = supported,
                        label = { Text(codec.label) }
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = vc.bitDepth10Bit,
                    onClick = { onUpdateVideo(true) { it.copy(bitDepth10Bit = !it.bitDepth10Bit, hdrEnabled = !it.bitDepth10Bit) } },
                    enabled = profile?.supports10Bit == true,
                    label = { Text("10-Bit HDR") }
                )
                FilterChip(
                    selected = vc.logProfileEnabled,
                    onClick = { onUpdateVideo(false) { it.copy(logProfileEnabled = !it.logProfileEnabled) } },
                    enabled = profile?.supportsLogProfile == true,
                    label = { Text("Log Profile") }
                )
                FilterChip(
                    selected = vc.proxyRecordingEnabled,
                    onClick = { onUpdateVideo(false) { it.copy(proxyRecordingEnabled = !it.proxyRecordingEnabled) } },
                    label = { Text("Proxy 480p MP4") }
                )
                FilterChip(
                    selected = vc.verticalRecording,
                    onClick = { onUpdateVideo(true) { it.copy(verticalRecording = !it.verticalRecording) } },
                    label = { Text("Vertical 9:16") }
                )
            }
            if (profile?.supports10Bit != true) {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("10-Bit / HDR Video") ?: "10-bit HDR unavailable on this sensor/encoder.")
            }

            SectionHeader("Video Bitrate", "${vc.bitrateMbps} Mbps (${vc.bitrateMode.label})")
            Slider(
                value = vc.bitrateMbps.toFloat(),
                onValueChange = { mbps -> onUpdateVideo(true) { it.copy(bitrateMbps = mbps.roundToInt()) } },
                valueRange = 10f..150f
            )

            SectionHeader("Auto-Split File Limit", if (vc.autoSplitMb == 0) "Off" else "${vc.autoSplitMb} MB")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Off", 1024 to "1 GB", 2048 to "2 GB", 3800 to "3.8 GB").forEach { (mb, lbl) ->
                    FilterChip(
                        selected = vc.autoSplitMb == mb,
                        onClick = { onUpdateVideo(false) { it.copy(autoSplitMb = mb) } },
                        label = { Text(lbl) }
                    )
                }
            }

            if (state.shootingMode == ShootingMode.TIME_LAPSE || state.shootingMode == ShootingMode.HYPERLAPSE) {
                SectionHeader("Time-Lapse Interval", "${vc.timeLapseIntervalMs / 1000f}s")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1000L, 2000L, 5000L, 10000L, 30000L).forEach { ms ->
                        FilterChip(
                            selected = vc.timeLapseIntervalMs == ms,
                            onClick = { onUpdateVideo(false) { it.copy(timeLapseIntervalMs = ms) } },
                            label = { Text("${ms / 1000}s") }
                        )
                    }
                }
                SectionHeader("Output Playback FPS", "${vc.timeLapseOutputFps} fps")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(24, 25, 30, 60).forEach { fps ->
                        FilterChip(
                            selected = vc.timeLapseOutputFps == fps,
                            onClick = { onUpdateVideo(false) { it.copy(timeLapseOutputFps = fps) } },
                            label = { Text("$fps") }
                        )
                    }
                }
            }

            if (state.shootingMode == ShootingMode.PORTRAIT) {
                val portraitLabel = if (profile?.supportsBokehExtension == true) {
                    "Hardware Optical Bokeh Active"
                } else {
                    "Software Background Blur (${(state.portraitConfig.backgroundBlurIntensity * 100).roundToInt()}%)"
                }
                SectionHeader("Portrait Depth & Tracking", portraitLabel)
                Slider(
                    value = state.portraitConfig.backgroundBlurIntensity,
                    onValueChange = { b -> onUpdatePortrait { it.copy(backgroundBlurIntensity = b) } },
                    valueRange = 0f..1f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.portraitConfig.faceDetectionEnabled,
                        onClick = { onUpdatePortrait { it.copy(faceDetectionEnabled = !it.faceDetectionEnabled) } },
                        label = { Text("Face / Eye Track") }
                    )
                }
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
    ControlSheetContainer(title = "Professional Photography", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionHeader("Capture Format", pc.format.label)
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
                    FilterChip(
                        selected = pc.format == fmt,
                        onClick = { if (supported) onUpdatePhoto(true) { it.copy(format = fmt) } },
                        enabled = supported,
                        label = { Text(fmt.label) }
                    )
                }
            }
            if (profile?.supportsRawDng != true) {
                UnsupportedReasonBanner(profile?.unsupportedReasons?.get("RAW DNG") ?: "RAW DNG unsupported.")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Exposure Bracketing (3-Frame HDR Fusion)", style = MaterialTheme.typography.titleSmall)
                    Text("Captures -2 / 0 / +2 EV stops and blends highlights & shadows.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(
                    checked = pc.exposureBracketingEnabled,
                    onCheckedChange = { enabled -> onUpdatePhoto(false) { it.copy(exposureBracketingEnabled = enabled) } }
                )
            }

            SectionHeader("Self-Timer", if (pc.selfTimerSeconds == 0) "Off" else "${pc.selfTimerSeconds}s")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 3, 5, 10).forEach { sec ->
                    FilterChip(
                        selected = pc.selfTimerSeconds == sec,
                        onClick = { onUpdatePhoto(false) { it.copy(selfTimerSeconds = sec) } },
                        label = { Text(if (sec == 0) "Off" else "${sec}s") }
                    )
                }
            }

            SectionHeader("Burst Shooting", if (pc.burstCount == 1) "Single" else "${pc.burstCount} Frames")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 10).forEach { b ->
                    FilterChip(
                        selected = pc.burstCount == b,
                        onClick = { onUpdatePhoto(false) { it.copy(burstCount = b) } },
                        label = { Text(if (b == 1) "Single" else "${b}x") }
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
    ControlSheetContainer(title = "Cinematic Monitoring & Framing", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionHeader("Real-Time Scopes", "Live Frame Analysis")
            FlowToggleRow(
                items = listOf(
                    Triple("Luma Hist", config.showLuminanceHistogram) { onUpdate { it.copy(showLuminanceHistogram = !it.showLuminanceHistogram) } },
                    Triple("RGB Hist", config.showRgbHistogram) { onUpdate { it.copy(showRgbHistogram = !it.showRgbHistogram) } },
                    Triple("Waveform", config.showWaveform) { onUpdate { it.copy(showWaveform = !it.showWaveform) } },
                    Triple("RGB Parade", config.showRgbParade) { onUpdate { it.copy(showRgbParade = !it.showRgbParade) } },
                    Triple("Vectorscope", config.showVectorscope) { onUpdate { it.copy(showVectorscope = !it.showVectorscope) } },
                    Triple("Clipping", config.clippingIndicators) { onUpdate { it.copy(clippingIndicators = !it.clippingIndicators) } },
                    Triple("Exp Meter", config.showExposureMeter) { onUpdate { it.copy(showExposureMeter = !it.showExposureMeter) } },
                    Triple("Audio Meter", config.showAudioMeter) { onUpdate { it.copy(showAudioMeter = !it.showAudioMeter) } }
                )
            )

            SectionHeader("Exposure & Focus Assists", "Pixel Overlays")
            FlowToggleRow(
                items = listOf(
                    Triple("Zebra (${config.zebraThresholdIre}%)", config.zebraEnabled) { onUpdate { it.copy(zebraEnabled = !it.zebraEnabled) } },
                    Triple("False Color", config.falseColorEnabled) { onUpdate { it.copy(falseColorEnabled = !it.falseColorEnabled) } },
                    Triple("Focus Peaking", config.focusPeakingEnabled) { onUpdate { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) } },
                    Triple("Safe Area", config.safeAreaGuide) { onUpdate { it.copy(safeAreaGuide = !it.safeAreaGuide) } },
                    Triple("Crosshair", config.centerCrosshair) { onUpdate { it.copy(centerCrosshair = !it.centerCrosshair) } },
                    Triple("Level", config.levelIndicator) { onUpdate { it.copy(levelIndicator = !it.levelIndicator) } }
                )
            )
            if (config.zebraEnabled) {
                Text("Zebra Threshold: ${config.zebraThresholdIre} IRE", style = MaterialTheme.typography.labelSmall, color = MistGrey)
                Slider(
                    value = config.zebraThresholdIre.toFloat(),
                    onValueChange = { z -> onUpdate { it.copy(zebraThresholdIre = z.roundToInt()) } },
                    valueRange = 70f..100f
                )
            }

            SectionHeader("Scope Layout & Opacity", "${(config.scopeOpacity * 100).roundToInt()}%")
            Slider(
                value = config.scopeOpacity,
                onValueChange = { op -> onUpdate { it.copy(scopeOpacity = op) } },
                valueRange = 0.4f..1.0f
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScopeSizePreset.entries.forEach { sz ->
                    FilterChip(
                        selected = config.scopeSize == sz,
                        onClick = { onUpdate { it.copy(scopeSize = sz) } },
                        label = { Text(sz.label) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScopeDockPosition.entries.forEach { dock ->
                    FilterChip(
                        selected = config.scopeDock == dock,
                        onClick = { onUpdate { it.copy(scopeDock = dock) } },
                        label = { Text(dock.label) }
                    )
                }
            }

            SectionHeader("Grid Overlays", config.gridOverlay.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GridOverlayType.entries.forEach { g ->
                    FilterChip(
                        selected = config.gridOverlay == g,
                        onClick = { onUpdate { it.copy(gridOverlay = g) } },
                        label = { Text(g.label) }
                    )
                }
            }

            SectionHeader("Frame Aspect & Anamorphic", config.anamorphicDeSqueeze.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FrameGuideType.entries.forEach { fg ->
                    FilterChip(
                        selected = config.frameGuide == fg,
                        onClick = { onUpdate { it.copy(frameGuide = fg) } },
                        label = { Text(fg.label) }
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AnamorphicDeSqueeze.entries.forEach { sq ->
                    FilterChip(
                        selected = config.anamorphicDeSqueeze == sq,
                        onClick = { onUpdate { it.copy(anamorphicDeSqueeze = sq) } },
                        label = { Text("Desqueeze ${sq.label}") }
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
    ControlSheetContainer(title = "3D LUT & Color Grading", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(
                        checked = g.lutEnabled,
                        onCheckedChange = { on -> onUpdateGrading { it.copy(lutEnabled = on) } }
                    )
                    Text("GPU LUT", style = MaterialTheme.typography.titleSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onImportCubeLut) {
                        Icon(Icons.Default.Add, contentDescription = "Import .cube LUT", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import")
                    }
                    OutlinedButton(onClick = onExportCubeLut) {
                        Icon(Icons.Default.Download, contentDescription = "Export .cube LUT", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export .cube")
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.availableLuts.forEach { lut ->
                    FilterChip(
                        selected = g.activeLutId == lut.id && g.lutEnabled,
                        onClick = {
                            onUpdateGrading { it.copy(lutEnabled = true, activeLutId = lut.id) }
                        },
                        label = { Text(lut.name) },
                        trailingIcon = if (!lut.isBuiltIn) {
                            {
                                IconButton(onClick = { onDeleteCustomLut(lut.id) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Delete custom LUT", modifier = Modifier.size(16.dp))
                                }
                            }
                        } else null
                    )
                }
            }

            Text("LUT Intensity: ${(g.lutIntensity * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MistGrey)
            Slider(
                value = g.lutIntensity,
                onValueChange = { v -> onUpdateGrading { it.copy(lutIntensity = v) } },
                valueRange = 0f..1f
            )

            SectionHeader("Target Color Space", g.colorSpace.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ColorSpaceTarget.entries.forEach { cs ->
                    val supported = (cs != ColorSpaceTarget.REC_2020_HLG && cs != ColorSpaceTarget.HDR10) ||
                        state.activeProfile?.supports10Bit == true
                    FilterChip(
                        selected = g.colorSpace == cs,
                        onClick = { if (supported) onUpdateGrading { it.copy(colorSpace = cs) } },
                        enabled = supported,
                        label = { Text(cs.label) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Bake LUT into Recorded Video", style = MaterialTheme.typography.titleSmall)
                    Text("Off preserves original sensor footage untouched.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(
                    checked = g.bakeLutIntoVideo,
                    onCheckedChange = { b -> onUpdateGrading { it.copy(bakeLutIntoVideo = b) } }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = g.flipHorizontal,
                    onClick = { onUpdateGrading { it.copy(flipHorizontal = !it.flipHorizontal) } },
                    label = { Text("Flip H") }
                )
                FilterChip(
                    selected = g.flipVertical,
                    onClick = { onUpdateGrading { it.copy(flipVertical = !it.flipVertical) } },
                    label = { Text("Flip V") }
                )
            }

            HorizontalDivider(color = CinemaBorder)
            SectionHeader("Real-Time GPU Color Wheels & Detail", "OpenGL ES")
            GradingSlider("Exposure Trim", g.exposureEv, -2f..2f) { v -> onUpdateGrading { it.copy(exposureEv = v) } }
            GradingSlider("Contrast", g.contrast, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(contrast = v) } }
            GradingSlider("Saturation", g.saturation, 0f..1.8f) { v -> onUpdateGrading { it.copy(saturation = v) } }
            GradingSlider("Lift (Shadows Offset)", g.lift, -0.3f..0.3f) { v -> onUpdateGrading { it.copy(lift = v) } }
            GradingSlider("Gamma (Midtones)", g.gamma, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(gamma = v) } }
            GradingSlider("Gain (Highlights Mult)", g.gain, 0.5f..1.8f) { v -> onUpdateGrading { it.copy(gain = v) } }
            GradingSlider("Highlights", g.highlights, -1f..1f) { v -> onUpdateGrading { it.copy(highlights = v) } }
            GradingSlider("Shadows", g.shadows, -1f..1f) { v -> onUpdateGrading { it.copy(shadows = v) } }
            GradingSlider("Temp Warm/Cool", g.temperature, -1f..1f) { v -> onUpdateGrading { it.copy(temperature = v) } }
            GradingSlider("Tint G/M", g.tint, -1f..1f) { v -> onUpdateGrading { it.copy(tint = v) } }
            GradingSlider("Red Gain", g.redGain, 0.5f..1.6f) { v -> onUpdateGrading { it.copy(redGain = v) } }
            GradingSlider("Green Gain", g.greenGain, 0.5f..1.6f) { v -> onUpdateGrading { it.copy(greenGain = v) } }
            GradingSlider("Blue Gain", g.blueGain, 0.5f..1.6f) { v -> onUpdateGrading { it.copy(blueGain = v) } }
            GradingSlider("GPU Sharpness", g.sharpness, 0f..1f) { v -> onUpdateGrading { it.copy(sharpness = v) } }

            TextButton(onClick = { onUpdateGrading { ColorGradingConfig() } }) {
                Text("Reset Color Grading")
            }
        }
    }
}

@Composable
fun AudioProSheet(
    state: CameraUiState,
    audioInputs: List<AudioDeviceInfoUi>,
    headphoneConnected: Boolean,
    onUpdateAudio: ((AudioConfig) -> AudioConfig) -> Unit,
    onClose: () -> Unit
) {
    val ac = state.audioConfig
    ControlSheetContainer(title = "Professional Audio", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Audio Recording Enabled", style = MaterialTheme.typography.titleSmall)
                Switch(checked = ac.enabled, onCheckedChange = { onUpdateAudio { c -> c.copy(enabled = it) } })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Audio-Only Studio Mode", style = MaterialTheme.typography.titleSmall)
                    Text("Record standalone ${ac.format.label} via AudioRecord", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(checked = ac.audioOnlyMode, onCheckedChange = { onUpdateAudio { c -> c.copy(audioOnlyMode = it) } })
            }

            SectionHeader("Detected Audio Inputs", "${audioInputs.size} Source(s)")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                audioInputs.forEach { dev ->
                    FilterChip(
                        selected = ac.selectedDeviceId == dev.id || (ac.selectedDeviceId == null && !dev.isExternal),
                        onClick = { onUpdateAudio { it.copy(selectedDeviceId = dev.id) } },
                        label = { Text("${dev.typeLabel}: ${dev.name.take(14)}") }
                    )
                }
            }

            if (state.telemetry.isBluetoothAudioActive) {
                UnsupportedReasonBanner("Bluetooth microphone active — expect wireless latency and reduced bandwidth vs USB/wired mics.")
            }

            SectionHeader("Audio Format & Sample Rate", "${ac.sampleRate / 1000} kHz")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioFormatType.entries.forEach { fmt ->
                    FilterChip(
                        selected = ac.format == fmt,
                        onClick = { onUpdateAudio { it.copy(format = fmt) } },
                        label = { Text(fmt.label) }
                    )
                }
                state.supportedSampleRates.forEach { rate ->
                    FilterChip(
                        selected = ac.sampleRate == rate,
                        onClick = { onUpdateAudio { it.copy(sampleRate = rate) } },
                        label = { Text("${rate / 1000f}kHz".replace(".0", "")) }
                    )
                }
            }

            SectionHeader("Input Gain", "${String.format("%.1fx", ac.gainMultiplier)}")
            Slider(
                value = ac.gainMultiplier,
                onValueChange = { g -> onUpdateAudio { it.copy(gainMultiplier = g) } },
                valueRange = 0.25f..3.0f
            )

            FlowToggleRow(
                items = listOf(
                    Triple("Stereo", ac.stereoEnabled) { onUpdateAudio { it.copy(stereoEnabled = !it.stereoEnabled) } },
                    Triple("Wind Filter", ac.windNoiseReduction) { onUpdateAudio { it.copy(windNoiseReduction = !it.windNoiseReduction) } },
                    Triple("Noise Suppress", ac.noiseSuppression) { onUpdateAudio { it.copy(noiseSuppression = !it.noiseSuppression) } },
                    Triple("HP Monitor", ac.headphoneMonitoring && headphoneConnected) {
                        if (headphoneConnected) onUpdateAudio { it.copy(headphoneMonitoring = !it.headphoneMonitoring) }
                    }
                )
            )
            if (!headphoneConnected) {
                Text("Connect wired, USB, or Bluetooth headphones to enable live headphone monitoring.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
            }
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

    ControlSheetContainer(title = "Live Stream & Multi-Cam LAN", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    label = { Text("RTMP Live Stream") }
                )
                FilterChip(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    label = { Text("Wi-Fi Multi-Cam (${remoteState.connectedPeers})") }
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
                        FilterChip(
                            selected = rtmpUrl.contains("youtube"),
                            onClick = { rtmpUrl = "rtmp://a.rtmp.youtube.com/live2" },
                            label = { Text("YouTube Live") }
                        )
                        FilterChip(
                            selected = rtmpUrl.contains("twitch"),
                            onClick = { rtmpUrl = "rtmp://live.twitch.tv/app" },
                            label = { Text("Twitch") }
                        )
                        streamProfiles.forEach { prof ->
                            FilterChip(
                                selected = rtmpUrl == prof.rtmpUrl,
                                onClick = {
                                    rtmpUrl = prof.rtmpUrl
                                    bitrateKbps = prof.bitrateKbps
                                },
                                label = { Text(prof.name) }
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

                    SectionHeader("Stream Bitrate", "$bitrateKbps kbps")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2500, 4500, 6500, 10000).forEach { kbps ->
                            FilterChip(
                                selected = bitrateKbps == kbps,
                                onClick = { bitrateKbps = kbps },
                                label = { Text("${kbps / 1000f}M") }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (rtmpState.status == RtmpStreamStatus.LIVE || rtmpState.status == RtmpStreamStatus.CONNECTING) {
                                    onStopRtmp()
                                } else {
                                    onStartRtmp(rtmpUrl, streamKey, bitrateKbps)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (rtmpState.status == RtmpStreamStatus.LIVE) TallyCrimson else CinemaAmber
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (rtmpState.status == RtmpStreamStatus.LIVE) "Stop Stream" else "Go Live (RTMP)")
                        }
                        OutlinedButton(
                            onClick = { onSaveStreamProfile("Custom ${bitrateKbps / 1000}M", "RTMP", rtmpUrl, bitrateKbps) }
                        ) {
                            Text("Save")
                        }
                    }
                } else {
                    Text(
                        text = remoteState.statusMessage,
                        style = MaterialTheme.typography.labelLarge,
                        color = OpticalCyan
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { if (remoteState.isHostRunning) onStopRemoteHost() else onStartRemoteHost() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (remoteState.isHostRunning) "Stop LAN Host" else "Start Camera Host")
                        }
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
                    SectionHeader("Connect to Peer Camera (Controller)", if (remoteState.peerConnected) "Offset ${remoteState.clockOffsetMs}ms" else "Disconnected")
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
                    Button(
                        onClick = { onConnectRemotePeer(peerIp, peerPin) },
                        enabled = peerIp.isNotBlank() && peerPin.length >= 4,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Pair & Sync NTP Clock")
                    }

                    if (remoteState.peerConnected) {
                        Text(
                            text = "NTP Clock Offset: ${remoteState.clockOffsetMs} ms (±${remoteState.syncAccuracyMs} ms accuracy)",
                            style = MaterialTheme.typography.bodySmall,
                            color = ScopeEmerald
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { onSendRemoteCommand("RECORD") }, modifier = Modifier.weight(1f)) { Text("Remote REC") }
                            OutlinedButton(onClick = { onSendRemoteCommand("STOP") }, modifier = Modifier.weight(1f)) { Text("Stop") }
                            OutlinedButton(onClick = { onSendRemoteCommand("PHOTO") }, modifier = Modifier.weight(1f)) { Text("Photo") }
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
    ControlSheetContainer(title = "On-Device AI Scene Assist", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CinemaSlate),
                modifier = Modifier.fillMaxWidth()
            ) {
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
                Button(
                    onClick = onApplyEv,
                    enabled = insight.suggestedEvDelta != 0f,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (insight.suggestedEvDelta == 0f) "EV Balanced"
                        else "Apply ${String.format("%+.1f EV", insight.suggestedEvDelta)}"
                    )
                }
                OutlinedButton(onClick = onApplyKelvin, modifier = Modifier.weight(1f)) {
                    Text("Apply ${insight.suggestedKelvin}K WB")
                }
            }

            Text(
                text = "100% offline frame & sensor analysis. Manual ISO, shutter, focus, and WB remain untouched unless you tap an action above.",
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

    ControlSheetContainer(title = "Smart Object Lock & Tracking", onClose = onClose) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Live Status & Hardware Capability Summary Card
            Card(
                colors = CardDefaults.cardColors(containerColor = CinemaSlate),
                modifier = Modifier.fillMaxWidth()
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
                            text = if (subj.aiLatencyMs > 0L) "${subj.aiLatencyMs}ms • ${(subj.aiScaleFactor * 100).roundToInt()}%" else "Ready",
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

            // Master Toggles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Smart Object Tracking", style = MaterialTheme.typography.titleSmall)
                    Text("Tap any person, face, or object in preview to lock.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(
                    checked = cfg.enabled,
                    onCheckedChange = { on -> onUpdateTracking { it.copy(enabled = on) } },
                    modifier = Modifier.testTag("smart_tracking_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto Center Lock", style = MaterialTheme.typography.titleSmall)
                    Text("Smoothly keeps tracked subject centered in frame.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(
                    checked = cfg.centerLockEnabled,
                    onCheckedChange = { on -> onUpdateTracking { it.copy(centerLockEnabled = on) } },
                    enabled = cfg.enabled
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Preserve Original Video (Preview Only)", style = MaterialTheme.typography.titleSmall)
                    Text("Off = apply Center Lock & EIS crop to recorded MP4.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
                Switch(
                    checked = cfg.preserveOriginalVideo,
                    onCheckedChange = { on -> onUpdateTracking { it.copy(preserveOriginalVideo = on) } },
                    enabled = cfg.enabled
                )
            }

            // Tracking Modes
            SectionHeader("Tracking Mode", cfg.mode.label)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrackingMode.entries.forEach { tm ->
                    FilterChip(
                        selected = cfg.mode == tm,
                        onClick = { onUpdateTracking { it.copy(mode = tm) } },
                        label = { Text(tm.label) }
                    )
                }
            }

            // Stabilization Level
            SectionHeader("Intelligent Stabilization", cfg.stabilizationLevel.label)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StabilizationLevel.entries.forEach { lvl ->
                    FilterChip(
                        selected = cfg.stabilizationLevel == lvl,
                        onClick = { onUpdateTracking { it.copy(stabilizationLevel = lvl) } },
                        label = { Text(lvl.label) }
                    )
                }
            }

            // Tracking Speed
            SectionHeader("Tracking Speed", cfg.trackingSpeed.label)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TrackingSpeed.entries.forEach { spd ->
                    FilterChip(
                        selected = cfg.trackingSpeed == spd,
                        onClick = { onUpdateTracking { it.copy(trackingSpeed = spd) } },
                        label = { Text(spd.label) }
                    )
                }
            }

            // Sensitivity & Dead-Zone Sliders
            SectionHeader("Tracking Sensitivity", "${(cfg.sensitivity * 100).roundToInt()}%")
            Slider(
                value = cfg.sensitivity,
                onValueChange = { s -> onUpdateTracking { it.copy(sensitivity = s) } },
                valueRange = 0.25f..1.0f
            )

            SectionHeader("Center Dead-Zone Radius", "${(cfg.deadZoneRadius * 100).roundToInt()}%")
            Slider(
                value = cfg.deadZoneRadius,
                onValueChange = { dz -> onUpdateTracking { it.copy(deadZoneRadius = dz) } },
                valueRange = 0.02f..0.16f
            )

            // Reset & Unlock Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onResetFraming,
                    enabled = cfg.enabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reset Framing")
                }
                OutlinedButton(
                    onClick = onUnlockSubject,
                    enabled = cfg.enabled && subj.rawBox != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear Target")
                }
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

    ControlSheetContainer(title = "Cinema & Photo Presets", onClose = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Save current look as...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onSaveNew(newName)
                            newName = ""
                        }
                    }
                ) {
                    Text("Save")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportJson, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Share, contentDescription = "Export presets")
                    Spacer(Modifier.width(4.dp))
                    Text("Export JSON")
                }
                OutlinedButton(onClick = onImportJson, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.FileOpen, contentDescription = "Import presets")
                    Spacer(Modifier.width(4.dp))
                    Text("Import JSON")
                }
            }

            LazyColumn(
                modifier = Modifier.heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(presets, key = { it.id }) { preset ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CinemaSlate),
                        onClick = { onApply(preset) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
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
                                Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate preset")
                            }
                            if (!preset.isBuiltIn) {
                                IconButton(onClick = {
                                    renameTarget = preset
                                    renameInput = preset.name
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Rename preset")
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
    Surface(
        color = Color(0xF010141D),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 480.dp)
            .border(1.dp, CinemaBorder, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = CinemaAmber)
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_sheet_button")) {
                    Icon(Icons.Default.Close, contentDescription = "Close panel")
                }
            }
            Spacer(Modifier.height(8.dp))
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
        Text(title, style = MaterialTheme.typography.titleSmall, color = TungstenWhite)
        Text(value, style = MaterialTheme.typography.labelLarge, color = OpticalCyan)
    }
}

@Composable
private fun UnsupportedReasonBanner(reason: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CinemaAmberContainer.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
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
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MistGrey)
            Text(String.format("%.2f", value), style = MaterialTheme.typography.labelSmall, color = OpticalCyan)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun FlowToggleRow(items: List<Triple<String, Boolean, () -> Unit>>) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { (label, selected, onClick) ->
            FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
        }
    }
}

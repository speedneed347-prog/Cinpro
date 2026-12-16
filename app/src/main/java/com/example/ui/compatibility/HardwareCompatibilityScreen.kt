package com.example.ui.compatibility

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CineProApplication
import com.example.CineProViewModel
import com.example.R
import com.example.cameracore.CameraHardwareProfile
import com.example.cameracore.FeatureVerificationEntry
import com.example.cameracore.VerificationStatus
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardwareCompatibilityScreen(
    viewModel: CineProViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val audioInputs by viewModel.availableAudioInputs.collectAsStateWithLifecycle()
    val encoders = remember(context) {
        (context.applicationContext as CineProApplication).container.capabilityRegistry.enumerateVideoEncoders()
    }

    Scaffold(
        containerColor = CinemaObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compat_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("compat_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refreshVerificationReport() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Run Hardware Self-Test", tint = OpticalCyan)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CinemaCarbon)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.activeProfile?.let { active ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
                        modifier = Modifier.fillMaxWidth().border(1.dp, CinemaAmber, RoundedCornerShape(14.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Active Device Tier", style = MaterialTheme.typography.labelMedium, color = OpticalCyan)
                            Text(active.compatibilityTier.title, style = MaterialTheme.typography.titleLarge, color = CinemaAmber)
                            Text(active.compatibilityTier.summary, style = MaterialTheme.typography.bodySmall, color = MistGrey)
                        }
                    }
                }
            }

            if (state.verificationReport.isNotEmpty()) {
                item {
                    FeatureVerificationReportCard(
                        entries = state.verificationReport,
                        onRefresh = { viewModel.refreshVerificationReport() }
                    )
                }
            }

            items(state.profiles, key = { "${it.lens.cameraId}_${it.lens.physicalCameraId}" }) { profile ->
                CameraProfileReportCard(profile = profile)
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
                    modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Hardware MediaCodec Video Encoders", style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
                        if (encoders.isEmpty()) {
                            Text("No video encoders reported.", style = MaterialTheme.typography.bodySmall, color = MistGrey)
                        } else {
                            encoders.take(10).forEach { enc ->
                                Text(
                                    text = "• ${enc.mimeType} — ${enc.codecName} (${if (enc.isHardwareAccelerated) "HW" else "SW"}${if (enc.supports10Bit) ", 10-bit" else ""})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TungstenWhite
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
                    modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Detected Audio Inputs", style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
                        if (audioInputs.isEmpty()) {
                            Text("Grant microphone permission or refresh audio devices to list inputs.", style = MaterialTheme.typography.bodySmall, color = MistGrey)
                        } else {
                            audioInputs.forEach { dev ->
                                Text(
                                    text = "• ${dev.name} (${dev.typeLabel}) — Stereo: ${if (dev.supportsStereo) "Yes" else "Mono"}${if (dev.isBluetooth) " [BT Latency]" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TungstenWhite
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureVerificationReportCard(
    entries: List<FeatureVerificationEntry>,
    onRefresh: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
        modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Feature Verification Report", style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
                OutlinedButton(onClick = onRefresh) {
                    Text("Run Self-Test")
                }
            }
            entries.forEach { entry ->
                val statusColor = when (entry.status) {
                    VerificationStatus.SUPPORTED -> ScopeEmerald
                    VerificationStatus.LIMITED -> CinemaAmber
                    VerificationStatus.UNSUPPORTED -> TallyCrimson
                    VerificationStatus.NOT_TESTED -> SteelMuted
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CinemaSlate, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${entry.category}: ${entry.feature}", style = MaterialTheme.typography.labelLarge, color = TungstenWhite, modifier = Modifier.weight(1f))
                        Text(
                            text = entry.status.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Black,
                            modifier = Modifier
                                .background(statusColor, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = MistGrey)
                }
            }
        }
    }
}

@Composable
private fun CameraProfileReportCard(profile: CameraHardwareProfile) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
        modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "${profile.lens.lensType.label} (${profile.lens.displayFactor})",
                    style = MaterialTheme.typography.titleMedium,
                    color = TungstenWhite
                )
                Text(
                    text = "ID ${profile.lens.cameraId} • ${profile.hardwareLevelName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpticalCyan
                )
            }

            Text(
                text = "Focal: ${profile.lens.focalLengthMm}mm (${profile.lens.equivalent35mm}mm eq) • Aperture: f/${profile.lens.maxAperture} • ISO: ${profile.isoRange?.let { "${it.first}–${it.last}" } ?: "Auto Only"}",
                style = MaterialTheme.typography.bodySmall,
                color = MistGrey
            )

            HorizontalDivider(color = CinemaBorder)

            CapabilityRow("Manual Sensor (ISO / Shutter)", profile.supportsManualSensor)
            CapabilityRow("Manual Focus (Diopters)", profile.supportsManualFocus)
            CapabilityRow("RAW DNG Sensor Capture", profile.supportsRawDng)
            CapabilityRow("HEIC Photo Format", profile.supportsHeic)
            CapabilityRow("Optical Stabilization (OIS)", profile.supportsOis)
            CapabilityRow("Electronic Stabilization (EIS)", profile.supportsEis)
            CapabilityRow("10-Bit / HDR Video", profile.supports10Bit)
            CapabilityRow("Log Tone Profile", profile.supportsLogProfile)
            CapabilityRow("Concurrent Dual-Camera", profile.supportsConcurrentCameras)
            CapabilityRow("Distortion / Color Correction", profile.supportsDistortionCorrection || profile.supportsColorCorrection)
            CapabilityRow("Hardware Night / HDR / Bokeh Ext", profile.supportsNightExtension || profile.supportsHdrExtension || profile.supportsBokehExtension)

            if (profile.isLogicalMultiCamera && profile.physicalCameraIds.isNotEmpty()) {
                Text(
                    text = "Logical Multi-Cam Physical IDs: ${profile.physicalCameraIds.joinToString()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan
                )
            }
            Text(
                text = "Video Resolutions: ${profile.supportedVideoResolutions.joinToString { it.label }}",
                style = MaterialTheme.typography.labelSmall,
                color = TungstenWhite
            )
            Text(
                text = "Codecs: ${profile.supportedVideoCodecs.joinToString { it.label }}",
                style = MaterialTheme.typography.labelSmall,
                color = TungstenWhite
            )
            Text(
                text = "High-Speed FPS: ${if (profile.highSpeedFpsRanges.isEmpty()) "None (>30fps unsupported)" else profile.highSpeedFpsRanges.joinToString { "${it}fps" }}",
                style = MaterialTheme.typography.labelSmall,
                color = MistGrey
            )

            if (profile.unsupportedReasons.isNotEmpty()) {
                HorizontalDivider(color = CinemaBorder)
                Text("Hardware Limitations", style = MaterialTheme.typography.labelMedium, color = CinemaAmber)
                profile.unsupportedReasons.forEach { (feature, reason) ->
                    Text("• $feature: $reason", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
                }
            }
        }
    }
}

@Composable
private fun CapabilityRow(label: String, supported: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MistGrey)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(
                imageVector = if (supported) Icons.Default.CheckCircle else Icons.Default.Cancel,
                contentDescription = null,
                tint = if (supported) ScopeEmerald else SteelMuted,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (supported) "Supported" else "Unavailable",
                style = MaterialTheme.typography.labelSmall,
                color = if (supported) ScopeEmerald else SteelMuted
            )
        }
    }
}

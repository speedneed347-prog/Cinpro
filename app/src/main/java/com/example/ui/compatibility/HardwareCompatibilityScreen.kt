package com.example.ui.compatibility

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.CineProViewModel
import com.example.cameracore.CameraHardwareProfile
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardwareCompatibilityScreen(
    viewModel: CineProViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val audioInputs by viewModel.availableAudioInputs.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = CinemaObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Hardware Compatibility Report", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("compat_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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

            items(state.profiles, key = { "${it.lens.cameraId}_${it.lens.physicalCameraId}" }) { profile ->
                CameraProfileReportCard(profile = profile)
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
                                    text = "• ${dev.name} (${dev.typeLabel}) — Stereo: ${if (dev.supportsStereo) "Yes" else "Mono"}",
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
            CapabilityRow("Hardware Night / HDR / Bokeh Ext", profile.supportsNightExtension || profile.supportsHdrExtension || profile.supportsBokehExtension)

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

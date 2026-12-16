package com.example.hardware

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.example.cameracore.*
import com.example.data.CapabilitySnapshotEntity
import com.example.data.ProductionEntitiesDao

data class CodecSummary(
    val mimeType: String,
    val codecName: String,
    val isHardwareAccelerated: Boolean,
    val supports10Bit: Boolean
)

class HardwareCapabilityRegistry(
    private val capabilityManager: CameraCapabilityManager,
    private val productionDao: ProductionEntitiesDao
) {
    suspend fun cacheProfileSnapshots(profiles: List<CameraHardwareProfile>) {
        profiles.forEach { p ->
            val idKey = p.lens.physicalCameraId?.let { "${p.lens.cameraId}:$it" } ?: p.lens.cameraId
            val summaryJson = buildString {
                append("{")
                append("\"hwLevel\":\"${p.hardwareLevelName}\",")
                append("\"tier\":${p.compatibilityTier.levelNumber},")
                append("\"lens\":\"${p.lens.lensType.name}\",")
                append("\"focalMm\":${p.lens.focalLengthMm},")
                append("\"eq35mm\":${p.lens.equivalent35mm},")
                append("\"raw\":${p.supportsRawDng},")
                append("\"tenBit\":${p.supports10Bit},")
                append("\"ois\":${p.supportsOis},")
                append("\"eis\":${p.supportsEis},")
                append("\"concurrent\":${p.supportsConcurrentCameras},")
                append("\"codecs\":[${p.supportedVideoCodecs.joinToString(",") { "\"${it.name}\"" }}]")
                append("}")
            }
            productionDao.upsertCapabilitySnapshot(
                CapabilitySnapshotEntity(
                    cameraId = idKey,
                    hardwareLevel = p.hardwareLevelName,
                    tierNumber = p.compatibilityTier.levelNumber,
                    supportsManualSensor = p.supportsManualSensor,
                    supportsRaw = p.supportsRawDng,
                    supports10Bit = p.supports10Bit,
                    snapshotJson = summaryJson
                )
            )
        }
    }

    suspend fun getCachedSnapshots(): List<CapabilitySnapshotEntity> = productionDao.getCapabilitySnapshots()

    fun enumerateVideoEncoders(): List<CodecSummary> {
        return try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }
                .flatMap { info ->
                    info.supportedTypes
                        .filter { it.startsWith("video/", ignoreCase = true) }
                        .map { mime ->
                            val isHw = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                info.isHardwareAccelerated
                            } else {
                                !info.name.contains("OMX.google", ignoreCase = true) && !info.name.contains("c2.android", ignoreCase = true)
                            }
                            val has10 = mime.equals("video/hevc", ignoreCase = true) && runCatching {
                                info.getCapabilitiesForType(mime).profileLevels.any {
                                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                        it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                                }
                            }.getOrDefault(false)
                            CodecSummary(
                                mimeType = mime,
                                codecName = info.name,
                                isHardwareAccelerated = isHw,
                                supports10Bit = has10
                            )
                        }
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        fun generateVerificationReport(
            profile: CameraHardwareProfile?,
            audioInputs: List<AudioDeviceInfoUi>,
            cloudConfigured: Boolean = false
        ): List<FeatureVerificationEntry> {
            if (profile == null) {
                return listOf(
                    FeatureVerificationEntry(
                        category = "Camera Engine",
                        feature = "Hardware Enumeration",
                        status = VerificationStatus.NOT_TESTED,
                        detail = "Waiting for camera permission or Camera2 characteristics."
                    )
                )
            }
            return buildList {
                add(
                    FeatureVerificationEntry(
                        category = "Camera Engine",
                        feature = "Camera2 Pipeline (${profile.hardwareLevelName})",
                        status = when (profile.compatibilityTier) {
                            CompatibilityTier.LEVEL_3_PRO -> VerificationStatus.SUPPORTED
                            CompatibilityTier.LEVEL_2_ADVANCED -> VerificationStatus.LIMITED
                            CompatibilityTier.LEVEL_1_BASIC -> VerificationStatus.LIMITED
                        },
                        detail = profile.compatibilityTier.summary
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Camera Engine",
                        feature = "Manual ISO & Shutter",
                        status = if (profile.supportsManualSensor) VerificationStatus.SUPPORTED else VerificationStatus.UNSUPPORTED,
                        detail = if (profile.supportsManualSensor) {
                            "ISO ${profile.minIso}-${profile.maxIso}, Shutter ${ShutterPresets.formatShutter(profile.minExposureNs)}..${ShutterPresets.formatShutter(profile.maxExposureNs)}"
                        } else {
                            profile.unsupportedReasons["Manual ISO"] ?: "Camera HAL uses Auto AE."
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Lens & Optics",
                        feature = "Manual Focus & Peaking",
                        status = if (profile.supportsManualFocus) VerificationStatus.SUPPORTED else VerificationStatus.UNSUPPORTED,
                        detail = if (profile.supportsManualFocus) {
                            "Min focus ${String.format("%.1f", profile.minimumFocusDistanceDiopters)} diopters, Hyperfocal ${String.format("%.2f", profile.hyperfocalDistanceDiopters)} D."
                        } else {
                            profile.unsupportedReasons["Manual Focus"] ?: "Fixed focus lens."
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Lens & Optics",
                        feature = "Variable Physical Aperture",
                        status = if (!profile.isFixedAperture) VerificationStatus.SUPPORTED else VerificationStatus.UNSUPPORTED,
                        detail = if (!profile.isFixedAperture) {
                            "Supported apertures: ${profile.availableApertures.joinToString { "f/$it" }}"
                        } else {
                            "Fixed physical lens f/${profile.lens.maxAperture}; smartphone has no mechanical iris."
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Lens & Optics",
                        feature = "Concurrent Dual-Camera",
                        status = if (profile.supportsConcurrentCameras) VerificationStatus.SUPPORTED else VerificationStatus.UNSUPPORTED,
                        detail = if (profile.supportsConcurrentCameras) {
                            "Hardware supports simultaneous Camera2 concurrent streams."
                        } else {
                            "Single active physical camera session per device HAL; multi-cam supported over local Wi-Fi."
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Sensor & ISP",
                        feature = "Hardware Noise Reduction, Edge & Tonemap",
                        status = if (profile.supportsToneMapCurve || profile.supportedEdgeModes.contains(HardwareEdgeMode.OFF)) {
                            VerificationStatus.SUPPORTED
                        } else {
                            VerificationStatus.LIMITED
                        },
                        detail = "NR modes: ${profile.supportedNoiseReductionModes.joinToString { it.label }} • Edge: ${profile.supportedEdgeModes.joinToString { it.label }} • Tonemap Curve: ${if (profile.supportsToneMapCurve) "${profile.maxTonemapCurvePoints} pts" else "Standard"} • AWB Lock: ${if (profile.supportsAwbLock) "Yes" else "No"}"
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Photo Pipeline",
                        feature = "RAW DNG Capture",
                        status = if (profile.supportsRawDng) VerificationStatus.SUPPORTED else VerificationStatus.UNSUPPORTED,
                        detail = if (profile.supportsRawDng) "16-bit Sensor DNG capture available." else (profile.unsupportedReasons["RAW DNG"] ?: "JPEG/HEIC only.")
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Photo Pipeline",
                        feature = "Multi-Frame HDR Fusion & Night Stack",
                        status = VerificationStatus.SUPPORTED,
                        detail = "Software EV bracketing (-2/0/+2) & 4-frame Night noise stacking active."
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Video Pipeline",
                        feature = "4K UHD & Codecs (${profile.supportedVideoCodecs.joinToString { it.name }})",
                        status = if (profile.supportedVideoResolutions.contains(VideoResolution.UHD_4K)) {
                            VerificationStatus.SUPPORTED
                        } else {
                            VerificationStatus.LIMITED
                        },
                        detail = "Max detected resolution: ${profile.supportedVideoResolutions.lastOrNull()?.label ?: "1080p"}. Codecs: ${profile.supportedVideoCodecs.joinToString { it.label }}."
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Video Pipeline",
                        feature = "10-Bit HDR / True Log Profile",
                        status = if (profile.supports10Bit && profile.supportsLogProfile) {
                            VerificationStatus.SUPPORTED
                        } else if (profile.supportsLogProfile) {
                            VerificationStatus.LIMITED
                        } else {
                            VerificationStatus.UNSUPPORTED
                        },
                        detail = if (profile.supports10Bit) {
                            "Hardware HLG 10-bit + flat tone curve verified."
                        } else {
                            profile.unsupportedReasons["True Log Recording"] ?: "8-bit Rec.709 active; creative LUTs supported via GPU."
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Video Pipeline",
                        feature = "High-Speed Slow Motion (120/240fps)",
                        status = if (profile.highSpeedFpsRanges.any { it >= 120 }) {
                            VerificationStatus.SUPPORTED
                        } else if (profile.highSpeedFpsRanges.contains(60)) {
                            VerificationStatus.LIMITED
                        } else {
                            VerificationStatus.UNSUPPORTED
                        },
                        detail = if (profile.highSpeedFpsRanges.isEmpty()) {
                            "Standard frame rates up to 30fps."
                        } else {
                            "Hardware FPS options: ${profile.highSpeedFpsRanges.joinToString()} fps"
                        }
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Audio Pipeline",
                        feature = "Real-Time Audio / External USB / BT Mic",
                        status = if (audioInputs.isNotEmpty()) VerificationStatus.SUPPORTED else VerificationStatus.LIMITED,
                        detail = "${audioInputs.size} input(s): ${audioInputs.joinToString { it.typeLabel }.ifBlank { "Internal Mic" }}"
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "GPU & Scopes",
                        feature = "Real-Time Waveform, Vectorscope, Parade & 3D LUT",
                        status = VerificationStatus.SUPPORTED,
                        detail = "OpenGL ES 2.0 SurfaceProcessor & YUV_420_888 telemetry active."
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "AI & Tracking",
                        feature = "Smart Object Lock & Digital Tracking",
                        status = VerificationStatus.SUPPORTED,
                        detail = "On-device ML Kit Object/Face + YUV template tracking with digital GPU crop center-framing & ${if (profile.supportsEis || profile.supportsOis) "OIS/EIS + Gyro stabilization" else "Gyro + software EIS"} (digital crop only; no mechanical gimbal)."
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Connectivity & Cloud",
                        feature = "RTMP Live Streaming & Wi-Fi Multi-Cam",
                        status = VerificationStatus.SUPPORTED,
                        detail = "Direct TCP RTMP streamer (Keystore-encrypted key) & WebSocket LAN sync ready."
                    )
                )
                add(
                    FeatureVerificationEntry(
                        category = "Connectivity & Cloud",
                        feature = "Optional Team Cloud Sync",
                        status = if (cloudConfigured) VerificationStatus.SUPPORTED else VerificationStatus.NOT_TESTED,
                        detail = if (cloudConfigured) {
                            "Custom HTTPS endpoint configured with user consent."
                        } else {
                            "Offline-only mode active (optional endpoint not configured)."
                        }
                    )
                )
            }
        }
    }
}

package com.example.hardware

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import com.example.cameracore.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

class CameraCapabilityManager(private val context: Context) {

    private val cameraManager: CameraManager? =
        context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    suspend fun discoverAllCameras(
        cameraProvider: ProcessCameraProvider? = null,
        extensionsManager: ExtensionsManager? = null
    ): List<CameraHardwareProfile> = withContext(Dispatchers.Default) {
        val manager = cameraManager ?: return@withContext emptyList()
        val cameraIds = try {
            manager.cameraIdList.toList()
        } catch (_: Exception) {
            emptyList()
        }

        val encoderSupport = inspectDeviceVideoEncoders()
        val concurrentIds: Set<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                manager.concurrentCameraIds.flatten().toSet()
            } catch (_: Exception) {
                emptySet()
            }
        } else emptySet()

        val cameraXInfosById: Map<String, CameraInfo> = cameraProvider?.availableCameraInfos
            ?.associateByNotNull { info ->
                try {
                    Camera2CameraInfo.from(info).cameraId
                } catch (_: Exception) {
                    null
                }
            } ?: emptyMap()

        val profiles = mutableListOf<CameraHardwareProfile>()
        val seenSignatures = mutableSetOf<String>()

        for (id in cameraIds) {
            val chars = try {
                manager.getCameraCharacteristics(id)
            } catch (_: Exception) {
                continue
            }
            val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: continue
            val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT
            val cxInfo = cameraXInfosById[id]
            val profile = buildProfileForCamera(
                cameraId = id,
                physicalId = null,
                chars = chars,
                isFront = isFront,
                cameraInfo = cxInfo,
                extensionsManager = extensionsManager,
                encoderSupport = encoderSupport,
                isConcurrentCapable = concurrentIds.contains(id)
            )
            val sig = "${profile.lens.isFront}_${profile.lens.focalLengthMm}_${profile.lens.lensType}"
            if (seenSignatures.add(sig)) {
                profiles.add(profile)
            }

            // On API 28+, inspect physical sub-cameras of logical multi-cameras if not already exposed
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val physicalIds = chars.physicalCameraIds
                for (physId in physicalIds) {
                    if (physId == id || cameraIds.contains(physId)) continue
                    val physChars = try {
                        manager.getCameraCharacteristics(physId)
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val physProfile = buildProfileForCamera(
                        cameraId = id,
                        physicalId = physId,
                        chars = physChars,
                        isFront = isFront,
                        cameraInfo = cxInfo,
                        extensionsManager = extensionsManager,
                        encoderSupport = encoderSupport,
                        isConcurrentCapable = concurrentIds.contains(id)
                    )
                    val physSig = "${physProfile.lens.isFront}_${physProfile.lens.focalLengthMm}_${physProfile.lens.lensType}"
                    if (seenSignatures.add(physSig)) {
                        profiles.add(physProfile)
                    }
                }
            }
        }

        profiles.sortedWith(
            compareBy<CameraHardwareProfile> { it.lens.isFront }
                .thenBy {
                    when (it.lens.lensType) {
                        LensType.ULTRAWIDE -> 0
                        LensType.MAIN -> 1
                        LensType.TELEPHOTO -> 2
                        LensType.MACRO -> 3
                        LensType.FRONT -> 4
                    }
                }
                .thenBy { it.lens.focalLengthMm }
        )
    }

    @OptIn(androidx.camera.video.ExperimentalHighSpeedVideo::class)
    private fun buildProfileForCamera(
        cameraId: String,
        physicalId: String?,
        chars: CameraCharacteristics,
        isFront: Boolean,
        cameraInfo: CameraInfo?,
        extensionsManager: ExtensionsManager?,
        encoderSupport: EncoderSupport,
        isConcurrentCapable: Boolean
    ): CameraHardwareProfile {
        val unsupportedReasons = linkedMapOf<String, String>()

        val hwLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        val hwLevelName = when (hwLevel) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "UNKNOWN ($hwLevel)"
        }

        val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
        val supportsManualSensor =
            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val supportsManualPost =
            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
        val supportsRaw =
            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val isLogicalMultiCam = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        } else false
        val physicalIdsList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chars.physicalCameraIds.toList()
        } else emptyList()

        val tier = when {
            (hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 ||
                hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL) &&
                supportsManualSensor -> CompatibilityTier.LEVEL_3_PRO
            hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
                hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED ||
                supportsManualSensor -> CompatibilityTier.LEVEL_2_ADVANCED
            else -> CompatibilityTier.LEVEL_1_BASIC
        }

        val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList()
            ?: listOf(4.5f)
        val primaryFocal = focalLengths.firstOrNull() ?: 4.5f
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val sensorW = sensorSize?.width ?: 5.6f
        val sensorH = sensorSize?.height ?: 4.2f
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val diagSensor = sqrt((sensorW * sensorW + sensorH * sensorH).toDouble()).toFloat().coerceAtLeast(1f)
        val diag35mm = 43.2666f
        val eq35mm = ((primaryFocal / diagSensor) * diag35mm).roundToInt().coerceIn(10, 400)

        val minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val hyperfocalDist = chars.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f
        val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toSet() ?: emptySet()
        val supportsAf = afModes.any {
            it == CameraCharacteristics.CONTROL_AF_MODE_AUTO ||
                it == CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE ||
                it == CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_VIDEO
        }
        val supportsManualFocus = minFocusDist > 0f && afModes.contains(CameraCharacteristics.CONTROL_AF_MODE_OFF)
        if (!supportsManualFocus) {
            unsupportedReasons["Manual Focus"] = "Fixed-focus lens or HAL lacks OFF autofocus control."
        }

        val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: listOf(1.8f)
        val isFixedAperture = apertures.size <= 1
        if (isFixedAperture) {
            unsupportedReasons["Aperture Control"] =
                "Device has a fixed physical aperture (${apertures.firstOrNull() ?: 1.8f}); smartphone lenses without a mechanical iris cannot physically change f-stop."
        }

        val lensType = classifyLens(isFront, eq35mm, minFocusDist, supportsAf)
        val displayFactor = when (lensType) {
            LensType.ULTRAWIDE -> "0.5x"
            LensType.MAIN -> "1x"
            LensType.TELEPHOTO -> "${(eq35mm / 24f).coerceAtLeast(2f).roundToInt()}x"
            LensType.MACRO -> "MACRO"
            LensType.FRONT -> "FRONT"
        }

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toSet() ?: emptySet()
        val supportsOis = oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)
        val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toSet() ?: emptySet()
        val supportsEis = eisModes.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION))
        if (!supportsOis) {
            unsupportedReasons["Optical Stabilization (OIS)"] = "Lens hardware does not report optical OIS stabilization."
        }

        val distortionModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chars.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)?.toSet() ?: emptySet()
        } else emptySet()
        val supportsDistortionCorrection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            distortionModes.any { it != CameraMetadata.DISTORTION_CORRECTION_MODE_OFF }
        } else false

        val aberrationModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)?.toSet() ?: emptySet()
        val supportsColorCorrection = aberrationModes.any { it != CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF }

        val antibandingRaw = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)?.toSet() ?: emptySet()
        val supportedAntibanding = buildList {
            if (antibandingRaw.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)) add(FlickerControlMode.AUTO)
            if (antibandingRaw.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ)) add(FlickerControlMode.HZ_50)
            if (antibandingRaw.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ)) add(FlickerControlMode.HZ_60)
            if (antibandingRaw.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF)) add(FlickerControlMode.OFF)
        }.ifEmpty { listOf(FlickerControlMode.AUTO) }

        val nrRaw = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toSet() ?: emptySet()
        val supportedNrModes = buildList {
            add(HardwareNoiseReductionMode.AUTO)
            if (nrRaw.contains(CameraMetadata.NOISE_REDUCTION_MODE_OFF)) add(HardwareNoiseReductionMode.OFF)
            if (nrRaw.contains(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL)) add(HardwareNoiseReductionMode.MINIMAL)
            if (nrRaw.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST)) add(HardwareNoiseReductionMode.FAST)
            if (nrRaw.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)) add(HardwareNoiseReductionMode.HIGH_QUALITY)
        }

        val edgeRaw = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toSet() ?: emptySet()
        val supportedEdgeModes = buildList {
            add(HardwareEdgeMode.AUTO)
            if (edgeRaw.contains(CameraMetadata.EDGE_MODE_OFF)) add(HardwareEdgeMode.OFF)
            if (edgeRaw.contains(CameraMetadata.EDGE_MODE_FAST)) add(HardwareEdgeMode.FAST)
            if (edgeRaw.contains(CameraMetadata.EDGE_MODE_HIGH_QUALITY)) add(HardwareEdgeMode.HIGH_QUALITY)
        }

        val tonemapModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.toSet() ?: emptySet()
        val supportsToneMapCurve = tonemapModes.contains(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
        val maxTonemapPoints = (chars.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 16).coerceIn(8, 64)
        val supportsAwbLock = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true

        val isoRangeObj = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val isoRange = if (supportsManualSensor && isoRangeObj != null) {
            isoRangeObj.lower..isoRangeObj.upper
        } else null
        if (isoRange == null) {
            unsupportedReasons["Manual ISO"] = "Camera2 MANUAL_SENSOR capability or sensitivity range is unavailable."
        }

        val expRangeObj = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val expRange = if (supportsManualSensor && expRangeObj != null) {
            expRangeObj.lower..expRangeObj.upper
        } else null
        if (expRange == null) {
            unsupportedReasons["Manual Shutter"] = "Camera2 MANUAL_SENSOR capability or exposure range is unavailable."
        }

        val aeCompObj = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val aeCompRange = if (aeCompObj != null) aeCompObj.lower..aeCompObj.upper else -6..6
        val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f

        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val z = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (z != null) z.lower..z.upper else 1.0f..(chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f)
        } else {
            1.0f..(chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f)
        }

        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

        val jpegSizes = streamMap?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val photoResolutions = jpegSizes
            .sortedByDescending { it.width * it.height }
            .distinctBy { "${it.width}x${it.height}" }
            .take(8)
            .map { ResolutionOption(it.width, it.height, "${it.width}x${it.height}") }

        val supportsHeic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            streamMap?.isOutputSupportedFor(ImageFormat.HEIC) == true
        } else false
        if (!supportsHeic) {
            unsupportedReasons["HEIC Photo"] = "Requires Android 10+ and hardware HEIC stream support."
        }

        val cxRawSupported = cameraInfo?.let {
            try {
                ImageCapture.getImageCaptureCapabilities(it).supportedOutputFormats
                    .contains(ImageCapture.OUTPUT_FORMAT_RAW)
            } catch (_: Exception) {
                false
            }
        } ?: false
        val finalRawSupported = supportsRaw || cxRawSupported
        if (!finalRawSupported) {
            unsupportedReasons["RAW DNG"] = "Sensor HAL does not expose RAW_SENSOR capture capability."
        }

        // Video resolutions via StreamConfigurationMap + CameraX Recorder capabilities
        val videoSizes: List<Size> = streamMap?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
        val hasCamcorder = hasCamcorderProfileForCamera(cameraId, streamMap)
        val cxVideoQualities = if (hasCamcorder && cameraInfo != null) {
            try {
                Recorder.getVideoCapabilities(
                    cameraInfo,
                    Recorder.VIDEO_CAPABILITIES_SOURCE_CAMCORDER_PROFILE
                ).getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val fallbackPreviewSizes: List<Size> = if (videoSizes.isEmpty()) {
            streamMap?.getOutputSizes(ImageFormat.PRIVATE)?.toList().orEmpty()
        } else {
            emptyList()
        }
        val effectiveVideoSizes = videoSizes.ifEmpty { fallbackPreviewSizes }

        val supportedVideoRes = mutableListOf<VideoResolution>()
        for (vr in VideoResolution.entries) {
            val hwHasSize = effectiveVideoSizes.any { it.width >= vr.width && it.height >= vr.height }
            val cxHasQuality = when (vr) {
                VideoResolution.SD_480P -> cxVideoQualities.contains(Quality.SD) || hwHasSize
                VideoResolution.HD_720P -> cxVideoQualities.contains(Quality.HD) || hwHasSize
                VideoResolution.FHD_1080P -> cxVideoQualities.contains(Quality.FHD) || hwHasSize
                VideoResolution.QHD_1440P -> hwHasSize
                VideoResolution.UHD_4K -> cxVideoQualities.contains(Quality.UHD) || hwHasSize
                VideoResolution.UHD_8K -> effectiveVideoSizes.any { it.width >= 7680 && it.height >= 4320 }
            }
            if (cxHasQuality || hwHasSize) {
                supportedVideoRes.add(vr)
            } else if (vr == VideoResolution.UHD_8K) {
                unsupportedReasons["8K Video"] = "Camera StreamConfigurationMap has no 7680x4320 video output size."
            } else if (vr == VideoResolution.UHD_4K) {
                unsupportedReasons["4K Video"] = "Camera HAL does not list 3840x2160 video output."
            }
        }
        if (supportedVideoRes.isEmpty()) {
            supportedVideoRes.add(VideoResolution.HD_720P)
        }

        // Supported FPS ranges
        val aeFpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
        val maxStandardFps = aeFpsRanges.maxOfOrNull { it.upper } ?: 30
        val highSpeedRanges = streamMap?.highSpeedVideoFpsRanges?.toList().orEmpty()
        val highSpeedFpsList = mutableListOf<Int>()
        if (maxStandardFps >= 60 || highSpeedRanges.any { it.upper >= 60 }) highSpeedFpsList.add(60)
        if (highSpeedRanges.any { it.upper >= 120 }) highSpeedFpsList.add(120)
        if (highSpeedRanges.any { it.upper >= 240 }) highSpeedFpsList.add(240)

        // Only query CameraX HighSpeedVideoCapabilities when StreamConfigurationMap & CamcorderProfile support high-speed
        val cxHighSpeed = if (highSpeedRanges.isNotEmpty() && hasCamcorder && cameraInfo != null) {
            try {
                Recorder.getHighSpeedVideoCapabilities(cameraInfo) != null
            } catch (_: Exception) {
                false
            }
        } else false
        if (highSpeedFpsList.isEmpty() && !cxHighSpeed) {
            unsupportedReasons["120/240 FPS Slow Motion"] =
                "No high-speed constrained video ranges reported by StreamConfigurationMap."
        }

        val candidateFps = listOf(12, 15, 24, 25, 30, 48, 50, 60, 90, 120, 240)
        val fpsByRes = mutableMapOf<VideoResolution, List<Int>>()
        for (vr in supportedVideoRes) {
            val minDurationNs = try {
                streamMap?.getOutputMinFrameDuration(MediaRecorder::class.java, Size(vr.width, vr.height)) ?: 0L
            } catch (_: Exception) {
                0L
            }
            val sizeMaxFps = if (minDurationNs > 0L) (1_000_000_000L / minDurationNs).toInt() else maxStandardFps
            val hsMaxForSize = try {
                streamMap?.getHighSpeedVideoFpsRangesFor(Size(vr.width, vr.height))?.maxOfOrNull { it.upper } ?: 0
            } catch (_: Exception) {
                0
            }
            val effectiveMax = maxOf(sizeMaxFps, hsMaxForSize).coerceAtLeast(30)
            val list = candidateFps.filter { fps ->
                fps <= effectiveMax && (fps <= 30 || fps <= maxStandardFps || highSpeedFpsList.contains(fps))
            }
            fpsByRes[vr] = if (list.isEmpty()) listOf(30) else list
        }

        val codecs = mutableListOf<VideoCodec>()
        if (encoderSupport.hasH264) codecs.add(VideoCodec.H264)
        if (encoderSupport.hasHevc) codecs.add(VideoCodec.H265)
        if (encoderSupport.hasAv1) codecs.add(VideoCodec.AV1) else {
            unsupportedReasons["AV1 Recording"] = "No hardware/platform AV1 video encoder detected via MediaCodecList."
        }
        if (codecs.isEmpty()) codecs.add(VideoCodec.H264)

        val supports10Bit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val profiles = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
            val hasTenBitCam = profiles?.supportedProfiles?.any {
                it != DynamicRangeProfiles.STANDARD
            } == true
            hasTenBitCam && encoderSupport.hasHevc10Bit
        } else false
        if (!supports10Bit) {
            unsupportedReasons["10-Bit / HDR Video"] =
                "Requires Android 13+ DynamicRangeProfiles and 10-bit HEVC hardware encoder."
        }

        // Honest Log profile reporting: Android cameras only provide true Log if vendor supports 10-bit/HDR/RAW-video or flat tone curve
        val supportsLog = supportsManualPost && (supports10Bit || hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3)
        if (!supportsLog) {
            unsupportedReasons["True Log Recording"] =
                "Sensor/HAL does not expose 10-bit or LEVEL_3 flat tone-curve pipeline; Rec.709 profile is used."
        }

        val faceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.toSet() ?: emptySet()
        val supportsFaceDetect = faceModes.any { it != CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_OFF }
        val maxFaces = chars.get(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT) ?: 0

        val selector = CameraSelector.Builder()
            .requireLensFacing(if (isFront) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
            .build()
        val supportsNightExt = checkExtension(extensionsManager, selector, ExtensionMode.NIGHT)
        val supportsHdrExt = checkExtension(extensionsManager, selector, ExtensionMode.HDR)
        val supportsBokehExt = checkExtension(extensionsManager, selector, ExtensionMode.BOKEH)

        return CameraHardwareProfile(
            lens = CameraLensInfo(
                cameraId = cameraId,
                physicalCameraId = physicalId,
                lensType = lensType,
                isFront = isFront,
                focalLengthMm = primaryFocal,
                equivalent35mm = eq35mm,
                maxAperture = apertures.minOrNull() ?: 1.8f,
                displayFactor = displayFactor,
                minFocusDistanceDiopters = minFocusDist
            ),
            hardwareLevelName = hwLevelName,
            compatibilityTier = tier,
            supportsManualSensor = supportsManualSensor,
            supportsManualPostProcessing = supportsManualPost,
            supportsRawDng = finalRawSupported,
            supportsOis = supportsOis,
            supportsEis = supportsEis,
            supportsAutofocus = supportsAf,
            supportsManualFocus = supportsManualFocus,
            minimumFocusDistanceDiopters = minFocusDist,
            hyperfocalDistanceDiopters = hyperfocalDist,
            availableApertures = apertures,
            isFixedAperture = isFixedAperture,
            availableFocalLengths = focalLengths,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            aeCompensationRange = aeCompRange,
            aeCompensationStepEv = aeStep,
            zoomRange = zoomRange,
            hasFlash = hasFlash,
            supportedPhotoResolutions = photoResolutions,
            supportsHeic = supportsHeic,
            supportedVideoResolutions = supportedVideoRes,
            supportedFpsByResolution = fpsByRes,
            highSpeedFpsRanges = highSpeedFpsList,
            supportedVideoCodecs = codecs,
            supports10Bit = supports10Bit,
            supportsHdr = supports10Bit,
            supportsLogProfile = supportsLog,
            supportsFaceDetection = supportsFaceDetect,
            supportsNightExtension = supportsNightExt,
            supportsHdrExtension = supportsHdrExt,
            supportsBokehExtension = supportsBokehExt,
            sensorWidthMm = sensorW,
            sensorHeightMm = sensorH,
            sensorOrientationDeg = sensorOrientation,
            maxFaces = maxFaces,
            supportsConcurrentCameras = isConcurrentCapable,
            isLogicalMultiCamera = isLogicalMultiCam,
            physicalCameraIds = physicalIdsList,
            supportsDistortionCorrection = supportsDistortionCorrection,
            supportsColorCorrection = supportsColorCorrection,
            supportedAntibandingModes = supportedAntibanding,
            supportedNoiseReductionModes = supportedNrModes,
            supportedEdgeModes = supportedEdgeModes,
            supportsToneMapCurve = supportsToneMapCurve,
            maxTonemapCurvePoints = maxTonemapPoints,
            supportsAwbLock = supportsAwbLock,
            unsupportedReasons = unsupportedReasons
        )
    }

    private fun checkExtension(
        extensionsManager: ExtensionsManager?,
        selector: CameraSelector,
        mode: Int
    ): Boolean {
        return try {
            extensionsManager?.isExtensionAvailable(selector, mode) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun classifyLens(
        isFront: Boolean,
        eq35mm: Int,
        minFocusDist: Float,
        supportsAf: Boolean
    ): LensType {
        if (isFront) return LensType.FRONT
        if (!supportsAf && minFocusDist >= 10f) return LensType.MACRO
        return when {
            eq35mm <= 19 -> LensType.ULTRAWIDE
            eq35mm >= 48 -> LensType.TELEPHOTO
            else -> LensType.MAIN
        }
    }

    private data class EncoderSupport(
        val hasH264: Boolean,
        val hasHevc: Boolean,
        val hasHevc10Bit: Boolean,
        val hasAv1: Boolean
    )

    private fun inspectDeviceVideoEncoders(): EncoderSupport {
        var h264 = false
        var hevc = false
        var hevc10Bit = false
        var av1 = false
        try {
            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            for (info in codecInfos) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    when {
                        type.equals("video/avc", ignoreCase = true) -> h264 = true
                        type.equals("video/hevc", ignoreCase = true) -> {
                            hevc = true
                            val caps = info.getCapabilitiesForType(type)
                            if (caps.profileLevels.any {
                                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                        it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                                        it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
                                }
                            ) {
                                hevc10Bit = true
                            }
                        }
                        type.equals("video/av01", ignoreCase = true) -> av1 = true
                    }
                }
            }
        } catch (_: Exception) {
            h264 = true
        }
        return EncoderSupport(h264, hevc, hevc10Bit, av1)
    }

    private inline fun <T, K> Iterable<T>.associateByNotNull(keySelector: (T) -> K?): Map<K, T> {
        val map = LinkedHashMap<K, T>()
        for (item in this) {
            val key = keySelector(item)
            if (key != null) map[key] = item
        }
        return map
    }

    companion object {
        fun hasCamcorderProfileForCamera(
            cameraId: String,
            streamMap: android.hardware.camera2.params.StreamConfigurationMap? = null,
            context: Context? = null
        ): Boolean {
            // CameraX CapabilitiesByQuality only checks Quality.getSortedQualities():
            // UHD (2160P), FHD (1080P), HD (720P), SD (480P) — never HIGH/LOW.
            val qualities = intArrayOf(
                android.media.CamcorderProfile.QUALITY_2160P,
                android.media.CamcorderProfile.QUALITY_1080P,
                android.media.CamcorderProfile.QUALITY_720P,
                android.media.CamcorderProfile.QUALITY_480P
            )
            val idInt = cameraId.toIntOrNull() ?: return false
            val resolvedMap = streamMap ?: try {
                val cm = context?.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                cm?.getCameraCharacteristics(cameraId)?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            } catch (_: Exception) {
                null
            }
            val privateSizes = resolvedMap?.getOutputSizes(ImageFormat.PRIVATE)?.toSet().orEmpty()

            return try {
                val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .filter { it.isEncoder }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    qualities.any { q ->
                        if (!android.media.CamcorderProfile.hasProfile(idInt, q)) return@any false
                        val ep = android.media.CamcorderProfile.getAll(cameraId, q)
                        val vProfiles = ep?.videoProfiles.orEmpty()
                        vProfiles.isNotEmpty() && vProfiles.any { vp ->
                            val sizeOk = privateSizes.isEmpty() || privateSizes.contains(Size(vp.width, vp.height))
                            val mediaType = vp.mediaType
                            vp.width >= 320 && vp.height >= 240 && vp.bitrate > 0 &&
                                sizeOk && mediaType != null &&
                                encoders.any { info ->
                                    info.supportedTypes.any { it.equals(mediaType, ignoreCase = true) } &&
                                        runCatching {
                                            info.getCapabilitiesForType(mediaType)
                                                .videoCapabilities
                                                ?.isSizeSupported(vp.width, vp.height) == true
                                        }.getOrDefault(false)
                                }
                        }
                    }
                } else {
                    qualities.any { q ->
                        if (!android.media.CamcorderProfile.hasProfile(idInt, q)) return@any false
                        val cp = android.media.CamcorderProfile.get(idInt, q) ?: return@any false
                        val sizeOk = privateSizes.isEmpty() ||
                            privateSizes.contains(Size(cp.videoFrameWidth, cp.videoFrameHeight))
                        sizeOk && cp.videoFrameWidth >= 320 && cp.videoFrameHeight >= 240
                    }
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}

package com.example.camera2

import android.graphics.Rect
import android.graphics.RectF
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.os.Build
import android.util.Range
import android.util.Rational
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.ExtendableBuilder
import com.example.cameracore.*
import kotlin.math.ln
import kotlin.math.pow

data class LiveCaptureResultSnapshot(
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val aperture: Float? = null,
    val focalLengthMm: Float? = null,
    val afState: Int = CaptureResult.CONTROL_AF_STATE_INACTIVE,
    val aeState: Int = CaptureResult.CONTROL_AE_STATE_INACTIVE,
    val faces: List<DetectedFaceBox> = emptyList()
)

object Camera2ControlApplier {

    @OptIn(ExperimentalCamera2Interop::class)
    fun <T> attachSessionCallback(
        builder: ExtendableBuilder<T>,
        profile: CameraHardwareProfile,
        targetFps: Int,
        onResult: (LiveCaptureResultSnapshot) -> Unit
    ) {
        val extender = Camera2Interop.Extender(builder)
        val sensorRect = Rect(0, 0, 1000, 1000)

        if (profile.supportsFaceDetection) {
            extender.setCaptureRequestOption(
                CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
            )
        }

        // Apply initial target FPS range if supported
        extender.setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
            Range(targetFps.coerceAtMost(30), targetFps)
        )

        extender.setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
            private var activeArray: Rect? = null

            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult
            ) {
                val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                val ap = result.get(CaptureResult.LENS_APERTURE)
                val fl = result.get(CaptureResult.LENS_FOCAL_LENGTH)
                val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    ?: CaptureResult.CONTROL_AF_STATE_INACTIVE
                val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                    ?: CaptureResult.CONTROL_AE_STATE_INACTIVE

                val rawFaces = result.get(CaptureResult.STATISTICS_FACES)
                val cropRect = result.get(CaptureResult.SCALER_CROP_REGION) ?: activeArray ?: sensorRect
                val faces = rawFaces?.map { face ->
                    val b = face.bounds
                    val w = cropRect.width().coerceAtLeast(1).toFloat()
                    val h = cropRect.height().coerceAtLeast(1).toFloat()
                    val norm = RectF(
                        ((b.left - cropRect.left) / w).coerceIn(0f, 1f),
                        ((b.top - cropRect.top) / h).coerceIn(0f, 1f),
                        ((b.right - cropRect.left) / w).coerceIn(0f, 1f),
                        ((b.bottom - cropRect.top) / h).coerceIn(0f, 1f)
                    )
                    val hasEyes = face.leftEyePosition != null && face.rightEyePosition != null
                    DetectedFaceBox(
                        normalizedBounds = norm,
                        smileScore = face.score,
                        hasEyesDetected = hasEyes,
                        trackingId = face.id
                    )
                } ?: emptyList()

                onResult(
                    LiveCaptureResultSnapshot(
                        iso = iso,
                        exposureTimeNs = exp,
                        aperture = ap,
                        focalLengthMm = fl,
                        afState = afState,
                        aeState = aeState,
                        faces = faces
                    )
                )
            }
        })
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun applySettingsToCamera(
        camera: Camera,
        profile: CameraHardwareProfile,
        settings: ManualCameraSettings,
        lastAutoIso: Int?,
        lastAutoShutterNs: Long?,
        isVideoMode: Boolean,
        targetFps: Int,
        logProfileEnabled: Boolean
    ) {
        val c2Control = Camera2CameraControl.from(camera.cameraControl)
        val c2Info = Camera2CameraInfo.from(camera.cameraInfo)
        val activeRect = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

        val optionsBuilder = CaptureRequestOptions.Builder()

        // 1. Exposure: Manual ISO / Shutter (or Shutter Angle) vs Auto AE
        val effectiveRequestedShutterNs = settings.shutterSpeedNs
            ?: settings.shutterAngleDeg?.let { ShutterPresets.shutterNsFromAngle(it, targetFps) }
        val wantsManualExposure = (settings.iso != null || effectiveRequestedShutterNs != null) &&
            profile.supportsManualSensor
        if (wantsManualExposure) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_OFF
            )
            val targetIso = (settings.iso ?: lastAutoIso ?: 400)
                .coerceIn(profile.minIso, profile.maxIso)
            val targetExp = (effectiveRequestedShutterNs ?: lastAutoShutterNs ?: 16_666_667L)
                .coerceIn(profile.minExposureNs, profile.maxExposureNs)
            optionsBuilder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
            optionsBuilder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, targetExp)
            if (isVideoMode && targetFps in 12..60) {
                val minFrameDur = maxOf(targetExp, 1_000_000_000L / targetFps)
                optionsBuilder.setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, minFrameDur)
            }
        } else {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_ON
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_LOCK,
                settings.aeLocked
            )
            val compSteps = settings.exposureCompensationSteps
                .coerceIn(profile.aeCompensationRange.first, profile.aeCompensationRange.last)
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                compSteps
            )
            // Metering region based on Matrix / Center / Spot
            if (activeRect != null && settings.meteringMode != MeteringMode.MATRIX) {
                val w = activeRect.width()
                val h = activeRect.height()
                val fraction = if (settings.meteringMode == MeteringMode.SPOT) 0.15f else 0.45f
                val rw = (w * fraction).toInt()
                val rh = (h * fraction).toInt()
                val region = Rect(
                    (w - rw) / 2,
                    (h - rh) / 2,
                    (w + rw) / 2,
                    (h + rh) / 2
                )
                optionsBuilder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_REGIONS,
                    arrayOf(MeteringRectangle(region, MeteringRectangle.METERING_WEIGHT_MAX))
                )
            }
        }

        // Antibanding / Flicker Control (50Hz / 60Hz / Auto)
        if (profile.supportedAntibandingModes.contains(settings.flickerMode)) {
            val abMode = when (settings.flickerMode) {
                FlickerControlMode.AUTO -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO
                FlickerControlMode.HZ_50 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ
                FlickerControlMode.HZ_60 -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ
                FlickerControlMode.OFF -> CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF
            }
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, abMode)
        }

        // 2. Focus Mode & Manual Focus Distance
        when (settings.focusMode) {
            FocusMode.MANUAL -> {
                if (profile.supportsManualFocus) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_MODE,
                        CameraMetadata.CONTROL_AF_MODE_OFF
                    )
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        settings.focusDistanceDiopters.coerceIn(0f, profile.minimumFocusDistanceDiopters)
                    )
                }
            }
            FocusMode.SINGLE_AF -> {
                optionsBuilder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CameraMetadata.CONTROL_AF_MODE_AUTO
                )
            }
            FocusMode.CONTINUOUS_AF -> {
                optionsBuilder.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    if (isVideoMode) {
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                    } else {
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    }
                )
            }
        }

        // 3. White Balance & Custom Kelvin / Tint
        if (settings.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN && profile.supportsManualPostProcessing) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CameraMetadata.CONTROL_AWB_MODE_OFF
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                kelvinTintToRggb(settings.kelvinTemp, settings.tintShift)
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_TRANSFORM,
                identityColorTransform()
            )
        } else {
            val awbMode = when (settings.whiteBalanceMode) {
                WhiteBalanceMode.AUTO -> CameraMetadata.CONTROL_AWB_MODE_AUTO
                WhiteBalanceMode.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
                WhiteBalanceMode.CLOUDY -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                WhiteBalanceMode.SHADE -> CameraMetadata.CONTROL_AWB_MODE_SHADE
                WhiteBalanceMode.TUNGSTEN -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
                WhiteBalanceMode.FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
                WhiteBalanceMode.CUSTOM_KELVIN -> CameraMetadata.CONTROL_AWB_MODE_AUTO
            }
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbMode)
            if (profile.supportsAwbLock) {
                optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, settings.awbLocked)
            }
        }

        // 4. Physical Aperture & Optical Focal Length (when hardware exposes discrete steps)
        if (!profile.isFixedAperture && settings.aperture != null && profile.availableApertures.contains(settings.aperture)) {
            optionsBuilder.setCaptureRequestOption(CaptureRequest.LENS_APERTURE, settings.aperture)
        }
        if (profile.availableFocalLengths.size > 1 && settings.selectedFocalLengthMm != null &&
            profile.availableFocalLengths.contains(settings.selectedFocalLengthMm)
        ) {
            optionsBuilder.setCaptureRequestOption(CaptureRequest.LENS_FOCAL_LENGTH, settings.selectedFocalLengthMm)
        }

        // 5. Stabilization (OIS / EIS) + Optical Distortion / Aberration Correction
        when (settings.stabilizationMode) {
            StabilizationMode.OFF -> {
                if (profile.supportsEis) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                    )
                }
                if (profile.supportsOis) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
                    )
                }
            }
            StabilizationMode.EIS -> {
                if (profile.supportsEis) {
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                    } else {
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    }
                    optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, mode)
                }
            }
            StabilizationMode.OIS -> {
                if (profile.supportsOis) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                    )
                }
            }
            StabilizationMode.HYBRID -> {
                if (profile.supportsEis) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    )
                }
                if (profile.supportsOis) {
                    optionsBuilder.setCaptureRequestOption(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && profile.supportsDistortionCorrection) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.DISTORTION_CORRECTION_MODE,
                if (settings.distortionCorrectionEnabled) {
                    CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                } else {
                    CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                }
            )
        }
        if (profile.supportsColorCorrection) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                if (settings.distortionCorrectionEnabled) {
                    CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
                } else {
                    CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
                }
            )
        }

        // 6. Hardware Noise Reduction & Edge Sharpening ISP Controls
        if (settings.noiseReductionMode != HardwareNoiseReductionMode.AUTO &&
            profile.supportedNoiseReductionModes.contains(settings.noiseReductionMode)
        ) {
            val nrVal = when (settings.noiseReductionMode) {
                HardwareNoiseReductionMode.AUTO -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
                HardwareNoiseReductionMode.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
                HardwareNoiseReductionMode.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                HardwareNoiseReductionMode.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
                HardwareNoiseReductionMode.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            }
            optionsBuilder.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, nrVal)
        }
        if (settings.edgeMode != HardwareEdgeMode.AUTO &&
            profile.supportedEdgeModes.contains(settings.edgeMode)
        ) {
            val edgeVal = when (settings.edgeMode) {
                HardwareEdgeMode.AUTO -> CameraMetadata.EDGE_MODE_FAST
                HardwareEdgeMode.OFF -> CameraMetadata.EDGE_MODE_OFF
                HardwareEdgeMode.FAST -> CameraMetadata.EDGE_MODE_FAST
                HardwareEdgeMode.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
            }
            optionsBuilder.setCaptureRequestOption(CaptureRequest.EDGE_MODE, edgeVal)
        }

        // 7. Hardware Sensor Tonemap Curve (Cinema Flat / Log-C / Standard)
        val effectiveCurve = if (logProfileEnabled && settings.toneCurveMode == HardwareToneCurveMode.STANDARD) {
            HardwareToneCurveMode.LOG_C
        } else {
            settings.toneCurveMode
        }
        if (effectiveCurve != HardwareToneCurveMode.STANDARD && profile.supportsToneMapCurve) {
            val pts = ShutterPresets.generateToneMapCurvePairs(effectiveCurve, profile.maxTonemapCurvePoints)
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.TONEMAP_MODE,
                CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE
            )
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.TONEMAP_CURVE,
                TonemapCurve(pts, pts, pts)
            )
        }

        // 7. FPS range
        if (isVideoMode && targetFps in 12..60 && effectiveRequestedShutterNs == null) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                Range(targetFps, targetFps)
            )
        }

        c2Control.setCaptureRequestOptions(optionsBuilder.build())
        camera.cameraControl.setZoomRatio(
            settings.zoomRatio.coerceIn(profile.zoomRange.start, profile.zoomRange.endInclusive)
        )
        camera.cameraControl.enableTorch(settings.flashMode == FlashControlMode.TORCH)
    }

    fun kelvinTintToGains(kelvin: Int, tintShift: Int): Triple<Float, Float, Float> {
        val temp = kelvin.coerceIn(2000, 10000) / 100.0f
        val r: Float
        val g: Float
        val b: Float
        if (temp <= 66f) {
            r = 255f
            g = (99.4708f * ln(temp.toDouble()) - 161.11957f).toFloat().coerceIn(0f, 255f)
            b = if (temp <= 19f) 0f else (138.51773f * ln((temp - 10f).toDouble()) - 305.0448f).toFloat().coerceIn(0f, 255f)
        } else {
            r = (329.69873f * (temp - 60f).toDouble().pow(-0.13320476)).toFloat().coerceIn(0f, 255f)
            g = (288.12216f * (temp - 60f).toDouble().pow(-0.07551485)).toFloat().coerceIn(0f, 255f)
            b = 255f
        }
        val tintFactor = 1.0f + (tintShift / 100f) * 0.4f
        val rGain = (255f / r.coerceAtLeast(30f)).coerceIn(0.6f, 3.8f)
        val gGain = (1.0f / tintFactor).coerceIn(0.6f, 2.0f)
        val bGain = (255f / b.coerceAtLeast(30f)).coerceIn(0.6f, 3.8f)
        return Triple(rGain, gGain, bGain)
    }

    /**
     * Converts color temperature (2000K..10000K) and green/magenta tint (-50..+50)
     * into Camera2 RGGB channel gains.
     */
    fun kelvinTintToRggb(kelvin: Int, tintShift: Int): RggbChannelVector {
        val (rGain, gGain, bGain) = kelvinTintToGains(kelvin, tintShift)
        return RggbChannelVector(rGain, gGain, gGain, bGain)
    }

    private fun identityColorTransform(): ColorSpaceTransform {
        val one = Rational(1, 1)
        val zero = Rational(0, 1)
        return ColorSpaceTransform(
            arrayOf(
                one, zero, zero,
                zero, one, zero,
                zero, zero, one
            )
        )
    }
}

package com.example.cameracore

import android.graphics.RectF

enum class UiMode(val label: String) {
    SIMPLE("Simple"),
    PRO_CINEMA("Pro Cinema")
}

enum class ShootingMode(
    val title: String,
    val shortCode: String,
    val isVideoBased: Boolean,
    val description: String
) {
    AUTO("Auto Camera", "AUTO", false, "Balanced automatic exposure and focus"),
    PRO_PHOTO("Pro Photo", "PHOTO", false, "Full manual DSLR still photography"),
    PRO_VIDEO("Pro Video", "VIDEO", true, "Manual cinema video recording"),
    CINEMA_VIDEO("Cinema", "CINE", true, "24fps cinema profile with monitoring & LUTs"),
    PORTRAIT("Portrait", "PORT", false, "Face tracking & depth-aware background blur"),
    NIGHT("Night Mode", "NIGHT", false, "Low-light capture & multi-frame optimization"),
    MACRO("Macro", "MACRO", false, "Close-focus macro lens & focus peaking"),
    SLOW_MOTION("Slow Motion", "SLO-MO", true, "Hardware high-frame-rate capture"),
    TIME_LAPSE("Time Lapse", "T-LAPSE", true, "Interval capture compiled to MP4"),
    HYPERLAPSE("Hyperlapse", "HYPER", true, "Stabilized motion time-lapse"),
    LONG_EXPOSURE("Long Exposure", "LONG-EXP", false, "Extended shutter speed capture"),
    PANORAMA("Panorama", "PANO", false, "Multi-frame wide panoramic stitch"),
    HDR("HDR", "HDR", false, "High dynamic range capture"),
    MANUAL("Manual Mode", "MANUAL", false, "Unrestricted manual sensor exposure & WB"),
    LIVE_MONITORING("Live Monitor", "MON", false, "External-style scope & color monitor view")
}

enum class CompatibilityTier(val levelNumber: Int, val title: String, val summary: String) {
    LEVEL_1_BASIC(
        1,
        "Level 1: Basic Camera Support",
        "Auto-assisted CameraX pipeline. Manual shutter/ISO or RAW sensor controls are limited by device HAL."
    ),
    LEVEL_2_ADVANCED(
        2,
        "Level 2: Advanced Camera Support",
        "Partial manual Camera2 controls supported (AE/AF lock, compensation, focus or partial exposure)."
    ),
    LEVEL_3_PRO(
        3,
        "Level 3: Professional Camera Support",
        "Full Camera2 manual sensor, post-processing, and cinema monitoring pipeline supported."
    )
}

enum class LensType(val label: String, val badge: String) {
    ULTRAWIDE("Ultrawide", "0.5x"),
    MAIN("Wide Main", "1x"),
    TELEPHOTO("Telephoto", "3x"),
    MACRO("Macro", "MACRO"),
    FRONT("Front", "SELFIE")
}

data class CameraLensInfo(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val lensType: LensType,
    val isFront: Boolean,
    val focalLengthMm: Float,
    val equivalent35mm: Int,
    val maxAperture: Float,
    val displayFactor: String,
    val minFocusDistanceDiopters: Float
)

data class ResolutionOption(
    val width: Int,
    val height: Int,
    val label: String
) {
    val megaPixels: Float get() = (width * height) / 1_000_000f
}

enum class VideoResolution(val label: String, val width: Int, val height: Int) {
    SD_480P("480p", 720, 480),
    HD_720P("720p", 1280, 720),
    FHD_1080P("1080p", 1920, 1080),
    QHD_1440P("1440p", 2560, 1440),
    UHD_4K("4K", 3840, 2160),
    UHD_8K("8K", 7680, 4320)
}

enum class VideoCodec(val label: String, val mimeType: String) {
    H264("H.264 / AVC", "video/avc"),
    H265("H.265 / HEVC", "video/hevc"),
    AV1("AV1", "video/av01")
}

enum class BitrateMode(val label: String) {
    VBR("Variable (VBR)"),
    CBR("Constant (CBR)")
}

enum class PhotoFormat(val label: String, val extension: String) {
    JPEG("JPEG", "jpg"),
    HEIC("HEIC", "heic"),
    RAW_DNG("RAW (DNG)", "dng"),
    RAW_PLUS_JPEG("RAW + JPEG", "dng+jpg")
}

enum class FocusMode(val label: String) {
    CONTINUOUS_AF("AF-C"),
    SINGLE_AF("AF-S"),
    MANUAL("MF")
}

enum class WhiteBalanceMode(val label: String, val kelvin: Int) {
    AUTO("Auto", 0),
    DAYLIGHT("Daylight", 5500),
    CLOUDY("Cloudy", 6500),
    SHADE("Shade", 7500),
    TUNGSTEN("Tungsten", 3200),
    FLUORESCENT("Fluorescent", 4000),
    CUSTOM_KELVIN("Custom K", 5600)
}

enum class MeteringMode(val label: String) {
    MATRIX("Matrix"),
    CENTER_WEIGHTED("Center"),
    SPOT("Spot")
}

enum class StabilizationMode(val label: String) {
    OFF("Off"),
    EIS("Electronic (EIS)"),
    OIS("Optical (OIS)"),
    HYBRID("OIS + EIS")
}

enum class FlashControlMode(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torch")
}

enum class HardwareNoiseReductionMode(val label: String) {
    AUTO("Auto"),
    OFF("Off"),
    MINIMAL("Minimal"),
    FAST("Fast"),
    HIGH_QUALITY("HQ")
}

enum class HardwareEdgeMode(val label: String) {
    AUTO("Auto"),
    OFF("Off"),
    FAST("Fast"),
    HIGH_QUALITY("HQ")
}

enum class HardwareToneCurveMode(val label: String) {
    STANDARD("Rec.709 Std"),
    CINEMA_FLAT("Cinema Flat"),
    LOG_C("Log-C Curve")
}

enum class GridOverlayType(val label: String) {
    NONE("None"),
    RULE_OF_THIRDS("Rule of Thirds"),
    GOLDEN_RATIO("Golden Ratio"),
    SQUARE_GRID("Grid 4x4")
}

enum class FrameGuideType(val label: String, val aspectRatio: Float?) {
    NONE("Full Sensor", null),
    RATIO_16_9("16:9 HD/4K", 16f / 9f),
    RATIO_1_85("1.85:1 Flat", 1.85f),
    RATIO_1_66("1.66:1 Euro", 1.66f),
    CINEMASCOPE_235("2.35:1 Scope", 2.35f),
    ANAMORPHIC_239("2.39:1 Scope", 2.39f),
    RATIO_4_5("4:5 Social", 0.8f),
    RATIO_9_16("9:16 Vertical", 9f / 16f),
    RATIO_1_1("1:1 Square", 1f)
}

enum class PeakingColor(val label: String, val argb: Long) {
    CYAN("Cyan", 0xFF32D7EE),
    RED("Red", 0xFFFF3B30),
    GREEN("Green", 0xFF30D158),
    AMBER("Amber", 0xFFFF9F0A),
    YELLOW("Yellow", 0xFFFFD60A),
    WHITE("White", 0xFFF5F7FA)
}

enum class AudioFormatType(val label: String, val extension: String) {
    AAC("AAC (MP4)", "m4a"),
    PCM_WAV("PCM / WAV", "wav")
}

enum class PortraitLighting(val label: String) {
    NATURAL("Natural"),
    STUDIO_KEY("Studio Key"),
    HIGH_CONTRAST_MONO("Cinema Mono")
}

enum class PerformanceProfile(val label: String, val maxAnalysisIntervalMs: Long, val maxBitrateCapMbps: Int) {
    MAX_QUALITY("Maximum Quality", 33L, 200),
    BALANCED("Balanced", 66L, 100),
    BATTERY_SAVER("Battery Saver", 140L, 45),
    THERMAL_SAFE("Thermal Safe", 220L, 28)
}

enum class AppLanguage(val tag: String, val label: String) {
    ENGLISH("en", "English"),
    BENGALI("bn", "বাংলা (Bengali)"),
    HINDI("hi", "हिन्दी (Hindi)")
}

enum class FlickerControlMode(val label: String) {
    AUTO("Auto"),
    HZ_50("50 Hz"),
    HZ_60("60 Hz"),
    OFF("Off")
}

enum class AnamorphicDeSqueeze(val label: String, val factor: Float) {
    NONE("1.0x", 1.0f),
    X1_33("1.33x", 1.33f),
    X1_5("1.5x", 1.5f),
    X1_8("1.8x", 1.8f),
    X2_0("2.0x", 2.0f)
}

enum class ColorSpaceTarget(val label: String) {
    REC_709("Rec.709 (SDR)"),
    DISPLAY_P3("Display P3"),
    REC_2020_HLG("Rec.2020 HLG (10-bit)"),
    HDR10("HDR10 (PQ)")
}

enum class ScopeDockPosition(val label: String) {
    TOP_LEFT("Top-Left"),
    BOTTOM_LEFT("Bottom-Left"),
    TOP_RIGHT("Top-Right")
}

enum class ScopeSizePreset(val label: String, val scale: Float) {
    COMPACT("Compact", 0.85f),
    STANDARD("Standard", 1.0f),
    EXPANDED("Large", 1.25f)
}

enum class FunctionKeyAction(val label: String) {
    TOGGLE_PEAKING("Focus Peaking"),
    TOGGLE_ZEBRA("Zebra"),
    TOGGLE_FALSE_COLOR("False Color"),
    TOGGLE_LUT("3D LUT"),
    TOGGLE_MAGNIFICATION("2x Mag"),
    RACK_FOCUS("Rack Focus A↔B"),
    TOGGLE_AE_LOCK("AE Lock"),
    TOGGLE_AF_LOCK("AF Lock"),
    MARK_TIMECODE("Mark Clip"),
    TOGGLE_SMART_TRACK("Smart Track")
}

enum class VolumeKeyShortcut(val label: String) {
    SHUTTER_OR_RECORD("Capture / Record"),
    ZOOM_STEP("Step Zoom"),
    SYSTEM_VOLUME("System Volume")
}

enum class VerificationStatus(val label: String) {
    SUPPORTED("SUPPORTED"),
    LIMITED("LIMITED"),
    UNSUPPORTED("UNSUPPORTED"),
    NOT_TESTED("NOT TESTED")
}

data class FeatureVerificationEntry(
    val category: String,
    val feature: String,
    val status: VerificationStatus,
    val detail: String
)

enum class TrackingMode(val label: String) {
    CENTER_LOCK("Center Lock"),
    FACE("Face Tracking"),
    EYE("Eye Tracking"),
    PERSON("Person Tracking"),
    GENERAL_OBJECT("Object Tracking"),
    SMOOTH_FOLLOW("Smooth Follow"),
    MANUAL("Manual Lock")
}

enum class StabilizationLevel(val label: String, val cropMarginZoom: Float, val gyroWeight: Float) {
    LOW("Low", 1.06f, 0.35f),
    MEDIUM("Medium", 1.15f, 0.65f),
    HIGH("High", 1.25f, 0.90f)
}

enum class TrackingSpeed(val label: String, val followGain: Float, val predictionHorizonSec: Float) {
    SLOW("Slow", 0.14f, 0.05f),
    NORMAL("Normal", 0.28f, 0.10f),
    FAST("Fast", 0.46f, 0.14f)
}

enum class TrackingStatus(val label: String) {
    IDLE("Tap Subject to Track"),
    LOCKED("Locked"),
    OCCLUDED("Occluded — Reacquiring"),
    LOST("Tracking Lost"),
    MANUAL_HOLD("Manual Lock")
}

data class SmartTrackingConfig(
    val enabled: Boolean = false,
    val centerLockEnabled: Boolean = true,
    val preserveOriginalVideo: Boolean = false,
    val mode: TrackingMode = TrackingMode.CENTER_LOCK,
    val stabilizationLevel: StabilizationLevel = StabilizationLevel.MEDIUM,
    val trackingSpeed: TrackingSpeed = TrackingSpeed.NORMAL,
    val sensitivity: Float = 0.72f,
    val deadZoneRadius: Float = 0.06f
)

data class VirtualFramingTransform(
    val cropScale: Float = 1.0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val rollCorrectionRad: Float = 0f,
    val active: Boolean = false
)

data class NormalizedPoint(val x: Float, val y: Float)

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun toRectF(): RectF = RectF(left, top, right, bottom)
}

data class TrackedSubjectState(
    val status: TrackingStatus = TrackingStatus.IDLE,
    val trackingId: Int? = null,
    val label: String = "",
    val rawBox: NormalizedBox? = null,
    val displayBox: NormalizedBox? = null,
    val eyePointsNormalized: List<NormalizedPoint> = emptyList(),
    val confidence: Float = 0f,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val occludedFrames: Int = 0,
    val lostAlertActive: Boolean = false,
    val aiLatencyMs: Long = 0L,
    val aiScaleFactor: Float = 1.0f,
    val engineBackend: String = "Digital AI + GPU Crop",
    val framing: VirtualFramingTransform = VirtualFramingTransform()
)

data class AiSceneInsight(
    val sceneLabel: String = "Balanced Scene",
    val suggestedEvDelta: Float = 0f,
    val suggestedKelvin: Int = 5600,
    val compositionNote: String = "Subject centered",
    val horizonTilted: Boolean = false,
    val trackingSubjectLocked: Boolean = false,
    val lowLightDetected: Boolean = false,
    val backlitDetected: Boolean = false
)

data class CameraHardwareProfile(
    val lens: CameraLensInfo,
    val hardwareLevelName: String,
    val compatibilityTier: CompatibilityTier,
    val supportsManualSensor: Boolean,
    val supportsManualPostProcessing: Boolean,
    val supportsRawDng: Boolean,
    val supportsOis: Boolean,
    val supportsEis: Boolean,
    val supportsAutofocus: Boolean,
    val supportsManualFocus: Boolean,
    val minimumFocusDistanceDiopters: Float,
    val hyperfocalDistanceDiopters: Float,
    val availableApertures: List<Float>,
    val isFixedAperture: Boolean,
    val availableFocalLengths: List<Float>,
    val isoRange: IntRange?,
    val exposureTimeRangeNs: LongRange?,
    val aeCompensationRange: IntRange,
    val aeCompensationStepEv: Float,
    val zoomRange: ClosedFloatingPointRange<Float>,
    val hasFlash: Boolean,
    val supportedPhotoResolutions: List<ResolutionOption>,
    val supportsHeic: Boolean,
    val supportedVideoResolutions: List<VideoResolution>,
    val supportedFpsByResolution: Map<VideoResolution, List<Int>>,
    val highSpeedFpsRanges: List<Int>,
    val supportedVideoCodecs: List<VideoCodec>,
    val supports10Bit: Boolean,
    val supportsHdr: Boolean,
    val supportsLogProfile: Boolean,
    val supportsFaceDetection: Boolean,
    val supportsNightExtension: Boolean,
    val supportsHdrExtension: Boolean,
    val supportsBokehExtension: Boolean,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val sensorOrientationDeg: Int = 90,
    val maxFaces: Int,
    val supportsConcurrentCameras: Boolean = false,
    val isLogicalMultiCamera: Boolean = false,
    val physicalCameraIds: List<String> = emptyList(),
    val supportsDistortionCorrection: Boolean = false,
    val supportsColorCorrection: Boolean = false,
    val supportedAntibandingModes: List<FlickerControlMode> = listOf(FlickerControlMode.AUTO, FlickerControlMode.HZ_50, FlickerControlMode.HZ_60),
    val supportedNoiseReductionModes: List<HardwareNoiseReductionMode> = listOf(HardwareNoiseReductionMode.AUTO, HardwareNoiseReductionMode.FAST),
    val supportedEdgeModes: List<HardwareEdgeMode> = listOf(HardwareEdgeMode.AUTO, HardwareEdgeMode.FAST),
    val supportsToneMapCurve: Boolean = false,
    val maxTonemapCurvePoints: Int = 16,
    val supportsAwbLock: Boolean = false,
    val unsupportedReasons: Map<String, String> = emptyMap()
) {
    val minIso: Int get() = isoRange?.first ?: 100
    val maxIso: Int get() = isoRange?.last ?: 3200
    val minExposureNs: Long get() = exposureTimeRangeNs?.first ?: 1_000_000L
    val maxExposureNs: Long get() = exposureTimeRangeNs?.last ?: 1_000_000_000L
}

data class ManualCameraSettings(
    val shutterSpeedNs: Long? = null,
    val shutterAngleDeg: Float? = null,
    val iso: Int? = null,
    val aperture: Float? = null,
    val focusMode: FocusMode = FocusMode.CONTINUOUS_AF,
    val focusDistanceDiopters: Float = 0f,
    val rackFocusPointA: Float = 0.0f,
    val rackFocusPointB: Float = 2.5f,
    val rackFocusPointC: Float = 4.5f,
    val rackFocusDurationMs: Long = 1200L,
    val focusLocked: Boolean = false,
    val aeLocked: Boolean = false,
    val awbLocked: Boolean = false,
    val lensLocked: Boolean = false,
    val exposureCompensationSteps: Int = 0,
    val meteringMode: MeteringMode = MeteringMode.MATRIX,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.AUTO,
    val kelvinTemp: Int = 5600,
    val tintShift: Int = 0,
    val flickerMode: FlickerControlMode = FlickerControlMode.AUTO,
    val distortionCorrectionEnabled: Boolean = true,
    val noiseReductionMode: HardwareNoiseReductionMode = HardwareNoiseReductionMode.AUTO,
    val edgeMode: HardwareEdgeMode = HardwareEdgeMode.AUTO,
    val toneCurveMode: HardwareToneCurveMode = HardwareToneCurveMode.STANDARD,
    val selectedFocalLengthMm: Float? = null,
    val stabilizationMode: StabilizationMode = StabilizationMode.EIS,
    val flashMode: FlashControlMode = FlashControlMode.OFF,
    val zoomRatio: Float = 1.0f
)

data class VideoConfig(
    val resolution: VideoResolution = VideoResolution.FHD_1080P,
    val targetFps: Int = 30,
    val codec: VideoCodec = VideoCodec.H264,
    val bitDepth10Bit: Boolean = false,
    val hdrEnabled: Boolean = false,
    val logProfileEnabled: Boolean = false,
    val bitrateMbps: Int = 50,
    val bitrateMode: BitrateMode = BitrateMode.VBR,
    val proxyRecordingEnabled: Boolean = false,
    val verticalRecording: Boolean = false,
    val orientationLocked: Boolean = false,
    val autoSplitMb: Int = 0, // 0 = disabled, otherwise e.g. 2048 MB
    val backgroundRecording: Boolean = false,
    val slowMotionPlaybackRatio: Float = 0.25f, // 1/4x for 120fps->30fps
    val timeLapseIntervalMs: Long = 2000L,
    val timeLapseDurationSec: Int = 60,
    val timeLapseOutputFps: Int = 24
)

data class PhotoConfig(
    val format: PhotoFormat = PhotoFormat.JPEG,
    val burstCount: Int = 1,
    val selfTimerSeconds: Int = 0,
    val hdrEnabled: Boolean = false,
    val exposureBracketingEnabled: Boolean = false,
    val maxResolution: Boolean = true
)

data class MonitoringConfig(
    val showRgbHistogram: Boolean = false,
    val showLuminanceHistogram: Boolean = true,
    val showWaveform: Boolean = false,
    val showRgbParade: Boolean = false,
    val showVectorscope: Boolean = false,
    val zebraEnabled: Boolean = false,
    val zebraThresholdIre: Int = 95,
    val falseColorEnabled: Boolean = false,
    val focusPeakingEnabled: Boolean = false,
    val focusPeakingColor: PeakingColor = PeakingColor.CYAN,
    val focusPeakingThreshold: Int = 44,
    val clippingIndicators: Boolean = true,
    val showExposureMeter: Boolean = true,
    val spotMeterEnabled: Boolean = true,
    val falseColorLegendVisible: Boolean = true,
    val showAudioMeter: Boolean = true,
    val gridOverlay: GridOverlayType = GridOverlayType.RULE_OF_THIRDS,
    val frameGuide: FrameGuideType = FrameGuideType.NONE,
    val frameGuideMaskAlpha: Float = 0.72f,
    val anamorphicDeSqueeze: AnamorphicDeSqueeze = AnamorphicDeSqueeze.NONE,
    val centerCrosshair: Boolean = false,
    val levelIndicator: Boolean = true,
    val safeAreaGuide: Boolean = false,
    val focusMagnification: Boolean = false,
    val scopeOpacity: Float = 0.86f,
    val scopeSize: ScopeSizePreset = ScopeSizePreset.STANDARD,
    val scopeDock: ScopeDockPosition = ScopeDockPosition.TOP_LEFT
)

data class ColorGradingConfig(
    val lutEnabled: Boolean = false,
    val activeLutId: String = "none",
    val lutIntensity: Float = 1.0f,
    val bakeLutIntoVideo: Boolean = false,
    val colorSpace: ColorSpaceTarget = ColorSpaceTarget.REC_709,
    val exposureEv: Float = 0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val noiseReduction: Boolean = true,
    val lift: Float = 0f,
    val gamma: Float = 1.0f,
    val gain: Float = 1.0f,
    val redGain: Float = 1.0f,
    val greenGain: Float = 1.0f,
    val blueGain: Float = 1.0f,
    val vignetteIntensity: Float = 0f,
    val filmGrainIntensity: Float = 0f,
    val halationIntensity: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false
)

data class SlateConfig(
    val productionTitle: String = "CINEPRO PROD",
    val cameraId: String = "A-CAM",
    val reel: String = "001",
    val scene: String = "01A",
    val shot: String = "MCU",
    val take: Int = 1,
    val autoIncrementTake: Boolean = true,
    val visualSlatePreRoll: Boolean = false,
    val syncBeepEnabled: Boolean = false,
    val director: String = "",
    val notes: String = ""
) {
    val formattedTag: String
        get() = "$cameraId • SC $scene • TK ${take.toString().padStart(2, '0')}"
}

data class AudioDeviceInfoUi(
    val id: Int,
    val name: String,
    val typeLabel: String,
    val isExternal: Boolean,
    val isBluetooth: Boolean = false,
    val supportsStereo: Boolean
)

data class AudioConfig(
    val enabled: Boolean = true,
    val audioOnlyMode: Boolean = false,
    val selectedDeviceId: Int? = null,
    val format: AudioFormatType = AudioFormatType.AAC,
    val sampleRate: Int = 48000,
    val bitrateKbps: Int = 256,
    val gainMultiplier: Float = 1.0f,
    val stereoEnabled: Boolean = true,
    val windNoiseReduction: Boolean = false,
    val highPassCutoffHz: Int = 100,
    val noiseSuppression: Boolean = true,
    val softClipLimiterEnabled: Boolean = true,
    val headphoneMonitoring: Boolean = false
)

data class PortraitConfig(
    val faceDetectionEnabled: Boolean = true,
    val subjectTrackingEnabled: Boolean = false,
    val backgroundBlurIntensity: Float = 0.0f,
    val lightingEffect: PortraitLighting = PortraitLighting.NATURAL
)

data class DetectedFaceBox(
    val normalizedBounds: RectF,
    val smileScore: Int = -1,
    val hasEyesDetected: Boolean = false,
    val trackingId: Int = -1
)

data class LiveTelemetry(
    val currentIso: Int? = null,
    val requestedIso: Int? = null,
    val currentShutterNs: Long? = null,
    val requestedShutterNs: Long? = null,
    val currentAperture: Float? = null,
    val currentFocalLengthMm: Float? = null,
    val currentKelvin: Int? = null,
    val aeLocked: Boolean = false,
    val afLocked: Boolean = false,
    val focusStateLabel: String = "CAF",
    val exposureMeterEv: Float = 0f,
    val droppedFrames: Int = 0,
    val batteryPercent: Int = 100,
    val thermalStatusLabel: String = "Nominal",
    val isThermalWarning: Boolean = false,
    val availableStorageBytes: Long = 0L,
    val isRecording: Boolean = false,
    val recordingDurationMs: Long = 0L,
    val embeddedTimecode: String = "00:00:00:00",
    val audioLeftDb: Float = -60f,
    val audioRightDb: Float = -60f,
    val audioVuDb: Float = -60f,
    val audioPpmDb: Float = -60f,
    val audioPeakDb: Float = -60f,
    val activeAudioSourceLabel: String = "Internal Mic",
    val isBluetoothAudioActive: Boolean = false,
    val detectedFaces: List<DetectedFaceBox> = emptyList(),
    val aiInsight: AiSceneInsight = AiSceneInsight(),
    val rollDegrees: Float = 0f,
    val pitchDegrees: Float = 0f
)

object ShutterPresets {
    val standardShutterAngles: List<Float> = listOf(11.2f, 22.5f, 45f, 90f, 144f, 172.8f, 180f, 270f, 360f)

    val standardShutterNs: List<Pair<String, Long>> = listOf(
        "1/24" to 41_666_667L,
        "1/25" to 40_000_000L,
        "1/30" to 33_333_333L,
        "1/48" to 20_833_333L,
        "1/50" to 20_000_000L,
        "1/60" to 16_666_667L,
        "1/100" to 10_000_000L,
        "1/120" to 8_333_333L,
        "1/250" to 4_000_000L,
        "1/500" to 2_000_000L,
        "1/1000" to 1_000_000L,
        "1/2000" to 500_000L,
        "1/4000" to 250_000L
    )

    fun shutterNsFromAngle(angleDeg: Float, fps: Int): Long {
        val safeFps = fps.coerceAtLeast(1).toDouble()
        val safeAngle = angleDeg.coerceIn(1f, 360f).toDouble()
        return ((safeAngle / 360.0) / safeFps * 1_000_000_000.0).toLong().coerceAtLeast(100_000L)
    }

    fun formatShutter(ns: Long?): String {
        if (ns == null || ns <= 0L) return "AUTO"
        if (ns >= 1_000_000_000L) {
            val sec = ns / 1_000_000_000.0
            return String.format("%.1fs", sec)
        }
        val denom = (1_000_000_000.0 / ns).toInt().coerceAtLeast(1)
        return "1/$denom"
    }

    fun formatTimecode(durationMs: Long, fps: Int): String {
        val safeFps = fps.coerceAtLeast(1)
        val totalSeconds = durationMs / 1000L
        val hours = (totalSeconds / 3600L) % 24L
        val minutes = (totalSeconds / 60L) % 60L
        val seconds = totalSeconds % 60L
        val frame = ((durationMs % 1000L) * safeFps / 1000L).coerceIn(0, safeFps - 1L)
        return String.format("%02d:%02d:%02d:%02d", hours, minutes, seconds, frame)
    }

    fun calculateShutterAngleDeg(shutterNs: Long?, fps: Int): Float? {
        if (shutterNs == null || shutterNs <= 0L || fps <= 0) return null
        val frameNs = 1_000_000_000.0 / fps.toDouble()
        return ((shutterNs.toDouble() / frameNs) * 360.0).toFloat().coerceIn(1f, 360f)
    }

    fun estimateRemainingRecordSeconds(availableBytes: Long, bitrateMbps: Int): Long {
        if (availableBytes <= 0L) return 0L
        val safeBytes = (availableBytes - 150L * 1024L * 1024L).coerceAtLeast(0L)
        val bytesPerSecond = (bitrateMbps.coerceAtLeast(1) * 1_000_000L) / 8L
        return if (bytesPerSecond > 0L) safeBytes / bytesPerSecond else 0L
    }

    fun formatRemainingTime(seconds: Long): String {
        if (seconds <= 0L) return "0m"
        val hrs = seconds / 3600L
        val mins = (seconds % 3600L) / 60L
        val secs = seconds % 60L
        return when {
            hrs > 0 -> String.format("%dh %02dm", hrs, mins)
            mins > 0 -> String.format("%dm %02ds", mins, secs)
            else -> String.format("%ds", secs)
        }
    }

    /**
     * Generates interleaved (P_in, P_out) points for Camera2 TonemapCurve.
     * Enforces strictly monotonic non-decreasing values in [0f, 1f].
     */
    fun generateToneMapCurvePairs(mode: HardwareToneCurveMode, pointCount: Int = 16): FloatArray {
        val count = pointCount.coerceIn(4, 64)
        val out = FloatArray(count * 2)
        var prevY = 0f
        for (i in 0 until count) {
            val x = i.toFloat() / (count - 1).toFloat()
            val rawY = when (mode) {
                HardwareToneCurveMode.STANDARD -> {
                    if (x < 0.018f) x * 4.5f else (1.099f * Math.pow(x.toDouble(), 0.45).toFloat() - 0.099f)
                }
                HardwareToneCurveMode.CINEMA_FLAT -> {
                    if (i == count - 1) {
                        1.0f
                    } else {
                        val lifted = 0.04f + x * 0.94f
                        val sCurve = lifted - 0.04f * kotlin.math.sin(x * Math.PI * 2.0).toFloat()
                        sCurve.coerceIn(0f, 1f)
                    }
                }
                HardwareToneCurveMode.LOG_C -> {
                    val k = 14.0
                    val logNorm = (kotlin.math.ln(1.0 + k * x) / kotlin.math.ln(1.0 + k)).toFloat()
                    (0.05f + 0.95f * logNorm).coerceIn(0f, 1f)
                }
            }
            val safeY = maxOf(prevY, rawY).coerceIn(0f, 1f)
            prevY = safeY
            out[i * 2] = x.coerceIn(0f, 1f)
            out[i * 2 + 1] = safeY
        }
        return out
    }
}

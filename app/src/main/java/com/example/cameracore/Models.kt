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

enum class GridOverlayType(val label: String) {
    NONE("None"),
    RULE_OF_THIRDS("Rule of Thirds"),
    GOLDEN_RATIO("Golden Ratio"),
    SQUARE_GRID("Grid 4x4")
}

enum class FrameGuideType(val label: String, val aspectRatio: Float?) {
    NONE("Full Sensor", null),
    RATIO_16_9("16:9 HD/4K", 16f / 9f),
    CINEMASCOPE_235("2.35:1 Scope", 2.35f),
    ANAMORPHIC_239("2.39:1 Anamorphic", 2.39f),
    RATIO_9_16("9:16 Vertical", 9f / 16f),
    RATIO_1_1("1:1 Square", 1f)
}

enum class PeakingColor(val label: String, val argb: Long) {
    CYAN("Cyan", 0xFF32D7EE),
    RED("Red", 0xFFFF3B30),
    GREEN("Green", 0xFF30D158),
    YELLOW("Yellow", 0xFFFFD60A)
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
    val maxFaces: Int,
    val unsupportedReasons: Map<String, String>
) {
    val minIso: Int get() = isoRange?.first ?: 100
    val maxIso: Int get() = isoRange?.last ?: 3200
    val minExposureNs: Long get() = exposureTimeRangeNs?.first ?: 1_000_000L
    val maxExposureNs: Long get() = exposureTimeRangeNs?.last ?: 1_000_000_000L
}

data class ManualCameraSettings(
    val shutterSpeedNs: Long? = null,
    val iso: Int? = null,
    val aperture: Float? = null,
    val focusMode: FocusMode = FocusMode.CONTINUOUS_AF,
    val focusDistanceDiopters: Float = 0f,
    val focusLocked: Boolean = false,
    val aeLocked: Boolean = false,
    val exposureCompensationSteps: Int = 0,
    val meteringMode: MeteringMode = MeteringMode.MATRIX,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.AUTO,
    val kelvinTemp: Int = 5600,
    val tintShift: Int = 0,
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
    val clippingIndicators: Boolean = true,
    val showExposureMeter: Boolean = true,
    val showAudioMeter: Boolean = true,
    val gridOverlay: GridOverlayType = GridOverlayType.RULE_OF_THIRDS,
    val frameGuide: FrameGuideType = FrameGuideType.NONE,
    val centerCrosshair: Boolean = false,
    val levelIndicator: Boolean = true,
    val safeAreaGuide: Boolean = false,
    val focusMagnification: Boolean = false
)

data class ColorGradingConfig(
    val lutEnabled: Boolean = false,
    val activeLutId: String = "none",
    val lutIntensity: Float = 1.0f,
    val bakeLutIntoVideo: Boolean = false,
    val exposureEv: Float = 0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val noiseReduction: Boolean = true
)

data class AudioDeviceInfoUi(
    val id: Int,
    val name: String,
    val typeLabel: String,
    val isExternal: Boolean,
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
    val noiseSuppression: Boolean = true,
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
    val currentShutterNs: Long? = null,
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
    val audioLeftDb: Float = -60f,
    val audioRightDb: Float = -60f,
    val audioPeakDb: Float = -60f,
    val activeAudioSourceLabel: String = "Internal Mic",
    val detectedFaces: List<DetectedFaceBox> = emptyList(),
    val rollDegrees: Float = 0f,
    val pitchDegrees: Float = 0f
)

object ShutterPresets {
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

    fun formatShutter(ns: Long?): String {
        if (ns == null || ns <= 0L) return "AUTO"
        if (ns >= 1_000_000_000L) {
            val sec = ns / 1_000_000_000.0
            return String.format("%.1fs", sec)
        }
        val denom = (1_000_000_000.0 / ns).toInt().coerceAtLeast(1)
        return "1/$denom"
    }
}

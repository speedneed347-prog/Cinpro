package com.example.camerax

import android.content.Context
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.camera2.Camera2ControlApplier
import com.example.camera2.LiveCaptureResultSnapshot
import com.example.cameracore.*
import com.example.lut.CubeLut3D
import com.example.lut.GpuLutSurfaceProcessor
import com.example.monitoring.MonitoringAnalyzer
import com.example.video.VideoRecordingEngine
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CameraSessionController(
    private val context: Context,
    private val videoEngine: VideoRecordingEngine
) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var activeCamera: Camera? = null

    var imageCapture: ImageCapture? = null
        private set
    var videoCapture: VideoCapture<Recorder>? = null
        private set
    var imageAnalysis: ImageAnalysis? = null
        private set

    private var gpuProcessor: GpuLutSurfaceProcessor? = null
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    suspend fun ensureInitialized(): Pair<ProcessCameraProvider, ExtensionsManager?> {
        val provider = cameraProvider ?: suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }, ContextCompat.getMainExecutor(context))
        }.also { cameraProvider = it }

        val ext = extensionsManager ?: try {
            suspendCancellableCoroutine { cont ->
                val future = ExtensionsManager.getInstanceAsync(context, provider)
                future.addListener({
                    try {
                        cont.resume(future.get())
                    } catch (e: Exception) {
                        cont.resume(null)
                    }
                }, ContextCompat.getMainExecutor(context))
            }.also { extensionsManager = it }
        } catch (_: Exception) {
            null
        }
        return provider to ext
    }

    @OptIn(
        androidx.camera.video.ExperimentalHighSpeedVideo::class,
        androidx.camera.core.ExperimentalSessionConfig::class
    )
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun bindCameraSession(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        profile: CameraHardwareProfile,
        shootingMode: ShootingMode,
        manualSettings: ManualCameraSettings,
        videoConfig: VideoConfig,
        photoConfig: PhotoConfig,
        colorGrading: ColorGradingConfig,
        smartTracking: SmartTrackingConfig = SmartTrackingConfig(),
        analyzer: MonitoringAnalyzer,
        gradingProvider: () -> ColorGradingConfig,
        lutProvider: () -> CubeLut3D?,
        framingProvider: () -> VirtualFramingTransform = { VirtualFramingTransform() },
        onLiveResult: (LiveCaptureResultSnapshot) -> Unit,
        onBindError: (String) -> Unit
    ) {
        val provider = cameraProvider ?: return
        try {
            provider.unbindAll()

            val baseSelector = buildSelectorForProfile(profile)
            val finalSelector = resolveExtensionSelectorIfAvailable(
                baseSelector = baseSelector,
                shootingMode = shootingMode,
                profile = profile
            )

            val previewBuilder = Preview.Builder()
            Camera2ControlApplier.attachSessionCallback(
                builder = previewBuilder,
                profile = profile,
                targetFps = videoConfig.targetFps,
                onResult = onLiveResult
            )
            val preview = previewBuilder.build().apply {
                surfaceProvider = previewView.surfaceProvider
            }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
                .apply {
                    setAnalyzer(cameraExecutor, analyzer)
                }
            imageAnalysis = analysis

            val hasCamcorderProfiles = com.example.hardware.CameraCapabilityManager.hasCamcorderProfileForCamera(
                cameraId = profile.lens.cameraId,
                context = context
            )

            // High-speed Slow Motion Session if supported by hardware & mode == SLOW_MOTION
            if (shootingMode == ShootingMode.SLOW_MOTION && videoConfig.targetFps >= 60 && profile.highSpeedFpsRanges.isNotEmpty() && hasCamcorderProfiles) {
                val recorder = videoEngine.buildRecorder(videoConfig, useCodecCapabilitiesFallback = false)
                val vc = VideoCapture.withOutput(recorder)
                val camInfo = provider.getCameraInfo(finalSelector)
                val hsCaps = Recorder.getHighSpeedVideoCapabilities(camInfo)
                if (hsCaps != null) {
                    val hsBuilder = HighSpeedVideoSessionConfig.Builder(vc)
                        .setPreview(preview)
                        .setSlowMotionEnabled(true)
                    val ranges = camInfo.getSupportedFrameRateRanges(hsBuilder.build())
                    val desiredRange = ranges.firstOrNull { it.upper == videoConfig.targetFps }
                        ?: ranges.firstOrNull()
                    if (desiredRange != null) {
                        hsBuilder.setFrameRateRange(desiredRange)
                        val cam = provider.bindToLifecycle(lifecycleOwner, finalSelector, hsBuilder.build())
                        activeCamera = cam
                        videoCapture = vc
                        imageCapture = null
                        Camera2ControlApplier.applySettingsToCamera(
                            camera = cam,
                            profile = profile,
                            settings = manualSettings,
                            lastAutoIso = null,
                            lastAutoShutterNs = null,
                            isVideoMode = true,
                            targetFps = videoConfig.targetFps,
                            logProfileEnabled = videoConfig.logProfileEnabled
                        )
                        return
                    }
                }
            }

            // Standard CameraX UseCaseGroup (Preview + Analysis + ImageCapture / VideoCapture)
            val icBuilder = ImageCapture.Builder()
                .setCaptureMode(
                    if (shootingMode == ShootingMode.NIGHT || shootingMode == ShootingMode.PRO_PHOTO) {
                        ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    } else {
                        ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                    }
                )
                .setFlashMode(
                    when (manualSettings.flashMode) {
                        FlashControlMode.ON -> ImageCapture.FLASH_MODE_ON
                        FlashControlMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
                        else -> ImageCapture.FLASH_MODE_OFF
                    }
                )
            if (photoConfig.format == PhotoFormat.RAW_DNG && profile.supportsRawDng) {
                try {
                    icBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW)
                } catch (_: Exception) {
                }
            }
            val ic = icBuilder.build()
            imageCapture = ic

            val camInfo = provider.getCameraInfo(finalSelector)
            val supportedVideoQualities = if (hasCamcorderProfiles) {
                try {
                    Recorder.getVideoCapabilities(camInfo, Recorder.VIDEO_CAPABILITIES_SOURCE_CAMCORDER_PROFILE)
                        .getSupportedQualities(DynamicRange.SDR)
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val vc = if (hasCamcorderProfiles && supportedVideoQualities.isNotEmpty()) {
                val recorder = videoEngine.buildRecorder(videoConfig, useCodecCapabilitiesFallback = false)
                val vcBuilder = VideoCapture.Builder(recorder)
                if (videoConfig.hdrEnabled && profile.supports10Bit) {
                    val dr = if (colorGrading.colorSpace == ColorSpaceTarget.HDR10) {
                        DynamicRange.HDR10_10_BIT
                    } else {
                        DynamicRange.HLG_10_BIT
                    }
                    vcBuilder.setDynamicRange(dr)
                }
                if (videoConfig.targetFps in listOf(24, 25, 30, 48, 50, 60)) {
                    vcBuilder.setTargetFrameRate(Range(videoConfig.targetFps, videoConfig.targetFps))
                }
                vcBuilder.build()
            } else null
            videoCapture = vc

            val groupBuilder = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(analysis)

            if (shootingMode.isVideoBased && vc != null) {
                groupBuilder.addUseCase(vc)
            } else {
                groupBuilder.addUseCase(ic)
            }

            previewView.viewPort?.let { groupBuilder.setViewPort(it) }

            val needsColorGpu = colorGrading.lutEnabled ||
                colorGrading.exposureEv != 0f ||
                colorGrading.contrast != 1f ||
                colorGrading.saturation != 1f ||
                colorGrading.temperature != 0f ||
                colorGrading.tint != 0f ||
                colorGrading.highlights != 0f ||
                colorGrading.shadows != 0f ||
                colorGrading.lift != 0f ||
                colorGrading.gamma != 1f ||
                colorGrading.gain != 1f ||
                colorGrading.redGain != 1f ||
                colorGrading.greenGain != 1f ||
                colorGrading.blueGain != 1f ||
                colorGrading.sharpness > 0f ||
                colorGrading.vignetteIntensity > 0f ||
                colorGrading.filmGrainIntensity > 0f ||
                colorGrading.halationIntensity > 0f ||
                colorGrading.flipHorizontal ||
                colorGrading.flipVertical

            val needsGpuProcessing = needsColorGpu || smartTracking.enabled

            if (needsGpuProcessing) {
                val proc = gpuProcessor ?: GpuLutSurfaceProcessor(
                    gradingProvider = gradingProvider,
                    lutProvider = lutProvider,
                    framingProvider = framingProvider
                ).also { gpuProcessor = it }

                val applyTrackingToVideo = smartTracking.enabled &&
                    (smartTracking.centerLockEnabled || smartTracking.stabilizationLevel != StabilizationLevel.LOW) &&
                    !smartTracking.preserveOriginalVideo
                val applyColorToVideo = colorGrading.bakeLutIntoVideo && needsColorGpu

                val targets = if (shootingMode.isVideoBased && vc != null && (applyTrackingToVideo || applyColorToVideo)) {
                    CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE
                } else {
                    CameraEffect.PREVIEW
                }
                groupBuilder.addEffect(proc.createCameraEffect(targets))
            }

            val cam = provider.bindToLifecycle(lifecycleOwner, finalSelector, groupBuilder.build())
            activeCamera = cam

            Camera2ControlApplier.applySettingsToCamera(
                camera = cam,
                profile = profile,
                settings = manualSettings,
                lastAutoIso = null,
                lastAutoShutterNs = null,
                isVideoMode = shootingMode.isVideoBased,
                targetFps = videoConfig.targetFps,
                logProfileEnabled = videoConfig.logProfileEnabled
            )
        } catch (e: Exception) {
            onBindError(e.message ?: "Unable to bind camera hardware session")
        }
    }

    fun applyLiveControls(
        profile: CameraHardwareProfile,
        settings: ManualCameraSettings,
        lastAutoIso: Int?,
        lastAutoShutterNs: Long?,
        isVideoMode: Boolean,
        targetFps: Int,
        logProfileEnabled: Boolean
    ) {
        val cam = activeCamera ?: return
        Camera2ControlApplier.applySettingsToCamera(
            camera = cam,
            profile = profile,
            settings = settings,
            lastAutoIso = lastAutoIso,
            lastAutoShutterNs = lastAutoShutterNs,
            isVideoMode = isVideoMode,
            targetFps = targetFps,
            logProfileEnabled = logProfileEnabled
        )
    }

    fun tapToFocusAndMeter(
        previewView: PreviewView,
        x: Float,
        y: Float,
        lockFocusAndAe: Boolean = false
    ) {
        val cam = activeCamera ?: return
        val factory = previewView.meteringPointFactory
        val point = factory.createPoint(x, y)
        val actionBuilder = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
        if (lockFocusAndAe) {
            actionBuilder.disableAutoCancel()
        } else {
            actionBuilder.setAutoCancelDuration(3, TimeUnit.SECONDS)
        }
        cam.cameraControl.startFocusAndMetering(actionBuilder.build())
    }

    fun getCaptureExecutor(): ExecutorService = cameraExecutor

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun buildSelectorForProfile(profile: CameraHardwareProfile): CameraSelector {
        val targetFacing = if (profile.lens.isFront) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        return CameraSelector.Builder()
            .requireLensFacing(targetFacing)
            .addCameraFilter { infos ->
                val exact = infos.filter { info ->
                    try {
                        Camera2CameraInfo.from(info).cameraId == profile.lens.cameraId
                    } catch (_: Exception) {
                        false
                    }
                }
                exact.ifEmpty { infos }
            }
            .build()
    }

    private fun resolveExtensionSelectorIfAvailable(
        baseSelector: CameraSelector,
        shootingMode: ShootingMode,
        profile: CameraHardwareProfile
    ): CameraSelector {
        val ext = extensionsManager ?: return baseSelector
        val mode = when (shootingMode) {
            ShootingMode.NIGHT -> if (profile.supportsNightExtension) ExtensionMode.NIGHT else null
            ShootingMode.HDR -> if (profile.supportsHdrExtension) ExtensionMode.HDR else null
            ShootingMode.PORTRAIT -> if (profile.supportsBokehExtension) ExtensionMode.BOKEH else null
            else -> null
        } ?: return baseSelector

        return try {
            if (ext.isExtensionAvailable(baseSelector, mode)) {
                ext.getExtensionEnabledCameraSelector(baseSelector, mode)
            } else baseSelector
        } catch (_: Exception) {
            baseSelector
        }
    }

    fun release() {
        cameraProvider?.unbindAll()
        gpuProcessor?.release()
        gpuProcessor = null
        cameraExecutor.shutdown()
    }
}

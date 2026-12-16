package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CaptureResult
import android.net.Uri
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioMeterState
import com.example.camera2.LiveCaptureResultSnapshot
import com.example.cameracore.*
import com.example.data.*
import com.example.di.CineProContainer
import com.example.lut.CubeLut3D
import com.example.lut.LutEngine
import com.example.monitoring.MonitoringAnalyzer
import com.example.monitoring.MonitoringFrameData
import com.example.video.VideoRecordingCallbacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class CameraUiState(
    val isInitializing: Boolean = true,
    val cameraPermissionGranted: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val profiles: List<CameraHardwareProfile> = emptyList(),
    val activeProfile: CameraHardwareProfile? = null,
    val uiMode: UiMode = UiMode.PRO_CINEMA,
    val shootingMode: ShootingMode = ShootingMode.CINEMA_VIDEO,
    val manualSettings: ManualCameraSettings = ManualCameraSettings(),
    val videoConfig: VideoConfig = VideoConfig(),
    val photoConfig: PhotoConfig = PhotoConfig(),
    val monitoringConfig: MonitoringConfig = MonitoringConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val audioConfig: AudioConfig = AudioConfig(),
    val portraitConfig: PortraitConfig = PortraitConfig(),
    val telemetry: LiveTelemetry = LiveTelemetry(),
    val availableLuts: List<CubeLut3D> = LutEngine.builtInLuts,
    val presets: List<CameraPresetEntity> = emptyList(),
    val pendingRecovery: RecordingRecoveryEntity? = null,
    val countdownSeconds: Int = 0,
    val burstProgress: Pair<Int, Int>? = null,
    val panoramaFrameCount: Int = 0,
    val isTimeLapseRunning: Boolean = false,
    val timeLapseFramesCaptured: Int = 0,
    val lastCapturedUri: Uri? = null,
    val statusBanner: String? = null,
    val rebindVersion: Int = 0
)

class CineProViewModel(application: Application) : AndroidViewModel(application) {

    private val container: CineProContainer = (application as CineProApplication).container
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    val monitoringFrameData: StateFlow<MonitoringFrameData>
    val availableAudioInputs = container.audioEngine.availableInputs
    val headphoneConnected = container.audioEngine.headphoneConnected
    val appPreferences = container.settingsRepository.preferencesFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        AppPreferencesState()
    )

    private var lastAutoIso: Int? = null
    private var lastAutoShutterNs: Long? = null
    private var lastLiveSnapshot: LiveCaptureResultSnapshot? = null
    private val panoramaFrames = mutableListOf<Bitmap>()
    private var timeLapseJob: Job? = null
    private var fallbackVideoJob: Job? = null
    private var isFallbackVideoRecording = false
    private var currentRecoveryId: Long? = null
    private var currentSegmentIndex = 1

    val monitoringAnalyzer = MonitoringAnalyzer(
        configProvider = { _uiState.value.monitoringConfig },
        portraitBlurProvider = {
            val s = _uiState.value
            if (s.shootingMode == ShootingMode.PORTRAIT && s.activeProfile?.supportsBokehExtension != true) {
                s.portraitConfig.backgroundBlurIntensity
            } else 0f
        },
        facesProvider = { _uiState.value.telemetry.detectedFaces },
        onDroppedFrame = {
            _uiState.update { it.copy(telemetry = it.telemetry.copy(droppedFrames = it.telemetry.droppedFrames + 1)) }
        }
    )

    init {
        monitoringFrameData = monitoringAnalyzer.frameData
        observeLocalStores()
        observeSystemAndAudio()
    }

    private fun observeLocalStores() {
        viewModelScope.launch {
            if (container.database.presetDao().count() == 0) {
                container.database.presetDao().insertAll(DefaultPresetsSeed.builtInPresets)
            }
            container.database.presetDao().observeAll().collect { list ->
                _uiState.update { it.copy(presets = list) }
            }
        }

        viewModelScope.launch {
            container.database.customLutDao().observeAll().collect { customEntities ->
                val customLuts = customEntities.mapNotNull { ent ->
                    val f = File(ent.localFilePath)
                    if (f.exists()) {
                        f.inputStream().use { stream ->
                            LutEngine.parseCubeFile(stream, ent.name, ent.localFilePath).getOrNull()
                                ?.copy(id = ent.id)
                        }
                    } else null
                }
                _uiState.update { it.copy(availableLuts = LutEngine.builtInLuts + customLuts) }
            }
        }

        viewModelScope.launch {
            container.database.recoveryDao().observeIncomplete().collect { list ->
                _uiState.update { it.copy(pendingRecovery = list.firstOrNull()) }
            }
        }

        viewModelScope.launch {
            container.settingsRepository.preferencesFlow.collect { prefs ->
                _uiState.update {
                    it.copy(
                        uiMode = prefs.uiMode,
                        videoConfig = it.videoConfig.copy(
                            autoSplitMb = prefs.autoSplitMb,
                            backgroundRecording = prefs.backgroundRecording,
                            orientationLocked = prefs.orientationLocked
                        )
                    )
                }
            }
        }
    }

    private fun observeSystemAndAudio() {
        viewModelScope.launch {
            container.telemetryMonitor.observeSystemHealth().collect { health ->
                _uiState.update {
                    it.copy(
                        telemetry = it.telemetry.copy(
                            batteryPercent = health.batteryPercent,
                            thermalStatusLabel = health.thermalStatusLabel,
                            isThermalWarning = health.isThermalWarning,
                            availableStorageBytes = health.availableStorageBytes
                        )
                    )
                }
            }
        }

        viewModelScope.launch {
            container.telemetryMonitor.orientationDeg.collect { (pitch, roll) ->
                _uiState.update {
                    it.copy(telemetry = it.telemetry.copy(pitchDegrees = pitch, rollDegrees = roll))
                }
            }
        }

        viewModelScope.launch {
            container.audioEngine.meterState.collect { audio: AudioMeterState ->
                _uiState.update {
                    it.copy(
                        telemetry = it.telemetry.copy(
                            audioLeftDb = audio.leftDb,
                            audioRightDb = audio.rightDb,
                            audioPeakDb = audio.peakDb,
                            activeAudioSourceLabel = audio.activeDeviceName
                        )
                    )
                }
            }
        }
    }

    fun onPermissionsUpdated(cameraGranted: Boolean, micGranted: Boolean) {
        val newlyGranted = cameraGranted && !_uiState.value.cameraPermissionGranted
        _uiState.update {
            it.copy(cameraPermissionGranted = cameraGranted, micPermissionGranted = micGranted)
        }
        if (newlyGranted || (_uiState.value.profiles.isEmpty() && cameraGranted)) {
            initializeHardware()
        }
        if (micGranted) {
            container.audioEngine.refreshAudioDevices()
            container.audioEngine.startMonitoring(viewModelScope, _uiState.value.audioConfig)
        }
    }

    fun initializeHardware() {
        viewModelScope.launch {
            _uiState.update { it.copy(isInitializing = true) }
            val (provider, extManager) = try {
                container.cameraSessionController.ensureInitialized()
            } catch (_: Exception) {
                null to null
            }
            val profiles = container.capabilityManager.discoverAllCameras(provider, extManager)
            val defaultProfile = profiles.firstOrNull { !it.lens.isFront && it.lens.lensType == LensType.MAIN }
                ?: profiles.firstOrNull { !it.lens.isFront }
                ?: profiles.firstOrNull()

            val adjustedVideo = clampVideoConfigForProfile(_uiState.value.videoConfig, defaultProfile)
            _uiState.update {
                it.copy(
                    isInitializing = false,
                    profiles = profiles,
                    activeProfile = defaultProfile,
                    videoConfig = adjustedVideo,
                    rebindVersion = it.rebindVersion + 1
                )
            }
        }
    }

    fun bindPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val s = _uiState.value
        val profile = s.activeProfile ?: return
        if (!s.cameraPermissionGranted) return

        container.cameraSessionController.bindCameraSession(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            profile = profile,
            shootingMode = s.shootingMode,
            manualSettings = s.manualSettings,
            videoConfig = s.videoConfig,
            photoConfig = s.photoConfig,
            colorGrading = s.colorGrading,
            analyzer = monitoringAnalyzer,
            gradingProvider = { _uiState.value.colorGrading },
            lutProvider = {
                val g = _uiState.value.colorGrading
                _uiState.value.availableLuts.firstOrNull { it.id == g.activeLutId }
            },
            onLiveResult = { snap ->
                lastLiveSnapshot = snap
                if (_uiState.value.manualSettings.iso == null && snap.iso != null) {
                    lastAutoIso = snap.iso
                }
                if (_uiState.value.manualSettings.shutterSpeedNs == null && snap.exposureTimeNs != null) {
                    lastAutoShutterNs = snap.exposureTimeNs
                }
                val focusStr = when (snap.afState) {
                    CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED -> "AF LOCK"
                    CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "CAF OK"
                    CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN,
                    CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN -> "SEEK"
                    else -> if (_uiState.value.manualSettings.focusMode == FocusMode.MANUAL) "MF" else "AF"
                }
                _uiState.update { state ->
                    state.copy(
                        telemetry = state.telemetry.copy(
                            currentIso = snap.iso ?: state.telemetry.currentIso,
                            currentShutterNs = snap.exposureTimeNs ?: state.telemetry.currentShutterNs,
                            currentAperture = snap.aperture ?: state.activeProfile?.lens?.maxAperture,
                            currentFocalLengthMm = snap.focalLengthMm ?: state.activeProfile?.lens?.focalLengthMm,
                            focusStateLabel = focusStr,
                            detectedFaces = if (state.portraitConfig.faceDetectionEnabled) snap.faces else emptyList(),
                            aeLocked = state.manualSettings.aeLocked,
                            afLocked = state.manualSettings.focusLocked
                        )
                    )
                }
            },
            onBindError = { msg -> showBanner(msg) }
        )
    }

    fun selectLens(profile: CameraHardwareProfile) {
        if (_uiState.value.telemetry.isRecording) {
            showBanner("Stop recording before switching lenses")
            return
        }
        val clampedVideo = clampVideoConfigForProfile(_uiState.value.videoConfig, profile)
        _uiState.update {
            it.copy(
                activeProfile = profile,
                videoConfig = clampedVideo,
                manualSettings = it.manualSettings.copy(zoomRatio = 1.0f),
                rebindVersion = it.rebindVersion + 1
            )
        }
    }

    fun flipFrontRear() {
        val s = _uiState.value
        val curFront = s.activeProfile?.lens?.isFront ?: false
        val target = s.profiles.firstOrNull { it.lens.isFront != curFront && it.lens.lensType == LensType.MAIN }
            ?: s.profiles.firstOrNull { it.lens.isFront != curFront }
        if (target != null) selectLens(target)
    }

    fun setUiMode(mode: UiMode) {
        viewModelScope.launch { container.settingsRepository.setUiMode(mode) }
    }

    fun setShootingMode(mode: ShootingMode) {
        if (_uiState.value.telemetry.isRecording) {
            showBanner("Finish recording before changing mode")
            return
        }
        val profile = _uiState.value.activeProfile
        var nextVideo = _uiState.value.videoConfig
        var nextManual = _uiState.value.manualSettings
        var nextPhoto = _uiState.value.photoConfig

        when (mode) {
            ShootingMode.CINEMA_VIDEO -> {
                nextVideo = clampVideoConfigForProfile(nextVideo.copy(targetFps = 24), profile)
                if (profile?.supportsManualSensor == true) {
                    nextManual = nextManual.copy(shutterSpeedNs = 20_833_333L)
                }
            }
            ShootingMode.SLOW_MOTION -> {
                val maxHs = profile?.highSpeedFpsRanges?.maxOrNull()
                if (maxHs == null) {
                    showBanner("Device does not support 60/120/240fps high-speed recording; staying at max supported FPS")
                } else {
                    nextVideo = clampVideoConfigForProfile(nextVideo.copy(targetFps = maxHs), profile)
                }
            }
            ShootingMode.MACRO -> {
                val macroLens = _uiState.value.profiles.firstOrNull { it.lens.lensType == LensType.MACRO }
                if (macroLens != null) {
                    selectLens(macroLens)
                }
            }
            ShootingMode.LONG_EXPOSURE -> {
                if (profile?.supportsManualSensor == true) {
                    val maxExp = profile.maxExposureNs.coerceAtMost(2_000_000_000L)
                    nextManual = nextManual.copy(shutterSpeedNs = maxExp, iso = profile.minIso)
                } else {
                    showBanner("Manual long exposure requires Camera2 MANUAL_SENSOR support")
                }
            }
            ShootingMode.HDR -> {
                nextPhoto = nextPhoto.copy(hdrEnabled = true)
            }
            else -> Unit
        }

        _uiState.update {
            it.copy(
                shootingMode = mode,
                videoConfig = nextVideo,
                manualSettings = nextManual,
                photoConfig = nextPhoto,
                rebindVersion = it.rebindVersion + 1
            )
        }
    }

    fun updateManualSettings(transform: (ManualCameraSettings) -> ManualCameraSettings) {
        val s = _uiState.value
        val profile = s.activeProfile ?: return
        val updated = transform(s.manualSettings)
        _uiState.update { it.copy(manualSettings = updated) }
        container.cameraSessionController.applyLiveControls(
            profile = profile,
            settings = updated,
            lastAutoIso = lastAutoIso,
            lastAutoShutterNs = lastAutoShutterNs,
            isVideoMode = s.shootingMode.isVideoBased,
            targetFps = s.videoConfig.targetFps,
            logProfileEnabled = s.videoConfig.logProfileEnabled
        )
    }

    fun updateVideoConfig(rebindNeeded: Boolean = true, transform: (VideoConfig) -> VideoConfig) {
        val s = _uiState.value
        val updated = clampVideoConfigForProfile(transform(s.videoConfig), s.activeProfile)
        _uiState.update {
            it.copy(
                videoConfig = updated,
                rebindVersion = if (rebindNeeded) it.rebindVersion + 1 else it.rebindVersion
            )
        }
    }

    fun updatePhotoConfig(rebindNeeded: Boolean = false, transform: (PhotoConfig) -> PhotoConfig) {
        _uiState.update {
            it.copy(
                photoConfig = transform(it.photoConfig),
                rebindVersion = if (rebindNeeded) it.rebindVersion + 1 else it.rebindVersion
            )
        }
    }

    fun updateMonitoringConfig(transform: (MonitoringConfig) -> MonitoringConfig) {
        _uiState.update { it.copy(monitoringConfig = transform(it.monitoringConfig)) }
    }

    fun updateColorGrading(transform: (ColorGradingConfig) -> ColorGradingConfig) {
        val prev = _uiState.value.colorGrading
        val next = transform(prev)
        val prevActive = prev.lutEnabled || prev.exposureEv != 0f || prev.contrast != 1f || prev.saturation != 1f || prev.temperature != 0f || prev.tint != 0f
        val nextActive = next.lutEnabled || next.exposureEv != 0f || next.contrast != 1f || next.saturation != 1f || next.temperature != 0f || next.tint != 0f
        val needsRebind = (prevActive != nextActive) || (prev.bakeLutIntoVideo != next.bakeLutIntoVideo)
        _uiState.update {
            it.copy(
                colorGrading = next,
                rebindVersion = if (needsRebind) it.rebindVersion + 1 else it.rebindVersion
            )
        }
    }

    fun updateAudioConfig(transform: (AudioConfig) -> AudioConfig) {
        val next = transform(_uiState.value.audioConfig)
        _uiState.update { it.copy(audioConfig = next) }
        if (_uiState.value.micPermissionGranted) {
            container.audioEngine.startMonitoring(viewModelScope, next)
        }
    }

    fun updatePortraitConfig(transform: (PortraitConfig) -> PortraitConfig) {
        _uiState.update { it.copy(portraitConfig = transform(it.portraitConfig)) }
    }

    fun tapToFocus(previewView: PreviewView, x: Float, y: Float) {
        container.cameraSessionController.tapToFocusAndMeter(
            previewView = previewView,
            x = x,
            y = y,
            lockFocusAndAe = _uiState.value.manualSettings.focusLocked
        )
    }

    fun capturePhotoOrPanorama() {
        val s = _uiState.value
        val ic = container.cameraSessionController.imageCapture
        if (ic == null) {
            showBanner("Switch to a photo mode or wait for camera ready")
            return
        }

        if (s.shootingMode == ShootingMode.PANORAMA) {
            viewModelScope.launch {
                val bmp = container.photoEngine.captureInMemoryBitmap(
                    ic,
                    container.cameraSessionController.getCaptureExecutor()
                )
                if (bmp != null) {
                    panoramaFrames.add(bmp)
                    _uiState.update { it.copy(panoramaFrameCount = panoramaFrames.size) }
                    showBanner("Panorama frame ${panoramaFrames.size} captured. Pan right or tap Finish.")
                }
            }
            return
        }

        val profile = s.activeProfile
        viewModelScope.launch {
            val result = container.photoEngine.capturePhoto(
                imageCapture = ic,
                executor = container.cameraSessionController.getCaptureExecutor(),
                config = s.photoConfig,
                rawSupported = profile?.supportsRawDng == true,
                heicSupported = profile?.supportsHeic == true,
                onCountdownTick = { sec -> _uiState.update { it.copy(countdownSeconds = sec) } },
                onBurstProgress = { cur, tot -> _uiState.update { it.copy(burstProgress = cur to tot) } }
            )
            _uiState.update { it.copy(burstProgress = null) }
            val firstUri = result.uris.firstOrNull()
            if (firstUri != null) {
                recordCaptureMetadata(firstUri, isVideo = false)
                _uiState.update { it.copy(lastCapturedUri = firstUri) }
                showBanner("Saved ${result.uris.size} ${result.formatLabel} capture(s)")
            } else {
                showBanner(result.errorMessage ?: "Photo capture failed")
            }
        }
    }

    fun finishPanorama() {
        if (panoramaFrames.isEmpty()) return
        viewModelScope.launch {
            val framesCopy = panoramaFrames.toList()
            panoramaFrames.clear()
            _uiState.update { it.copy(panoramaFrameCount = 0) }
            val uri = container.photoEngine.stitchAndSavePanorama(framesCopy)
            if (uri != null) {
                recordCaptureMetadata(uri, isVideo = false)
                _uiState.update { it.copy(lastCapturedUri = uri) }
                showBanner("Panorama stitched & saved to DCIM/CinePro")
            } else {
                showBanner("Panorama stitch failed")
            }
        }
    }

    fun toggleRecording() {
        val s = _uiState.value
        if (s.audioConfig.audioOnlyMode) {
            if (container.audioEngine.meterState.value.isRecordingAudioOnly) {
                val uri = container.audioEngine.stopAudioOnlyRecording(s.audioConfig)
                _uiState.update { it.copy(telemetry = it.telemetry.copy(isRecording = false)) }
                if (uri != null) {
                    showBanner("Audio saved (${s.audioConfig.format.label})")
                }
            } else {
                if (!s.micPermissionGranted) {
                    showBanner("Grant microphone permission for audio recording")
                    return
                }
                container.audioEngine.startAudioOnlyRecording(viewModelScope, s.audioConfig)
                _uiState.update { it.copy(telemetry = it.telemetry.copy(isRecording = true, recordingDurationMs = 0L)) }
            }
            return
        }

        if (s.shootingMode == ShootingMode.TIME_LAPSE || s.shootingMode == ShootingMode.HYPERLAPSE) {
            if (s.isTimeLapseRunning) {
                stopTimeLapse()
            } else {
                startTimeLapse()
            }
            return
        }

        if (container.videoEngine.isRecording()) {
            container.videoEngine.stopRecording()
            return
        }

        if (isFallbackVideoRecording) {
            stopFallbackVideoRecording()
            return
        }

        val vc = container.cameraSessionController.videoCapture
        if (vc == null) {
            startFallbackVideoRecording()
            return
        }
        currentSegmentIndex = 1
        startVideoSegment(vc)
    }

    private fun startFallbackVideoRecording() {
        val s = _uiState.value
        val res = s.videoConfig.resolution
        val started = container.timeLapseEngine.startSession(
            targetWidth = res.width.coerceAtMost(1280),
            targetHeight = res.height.coerceAtMost(720),
            fps = s.videoConfig.targetFps.coerceIn(15, 30),
            bitrateMbps = s.videoConfig.bitrateMbps
        )
        if (!started) {
            showBanner("Unable to initialize MediaCodec fallback recorder")
            return
        }
        isFallbackVideoRecording = true
        val startTimeNs = System.nanoTime()
        monitoringAnalyzer.onRawVideoFrame = { image ->
            if (isFallbackVideoRecording) {
                val ptsUs = ((System.nanoTime() - startTimeNs) / 1000L).coerceAtLeast(0L)
                container.timeLapseEngine.appendYuv420ImageProxy(image, ptsUs)
            }
        }
        _uiState.update {
            it.copy(telemetry = it.telemetry.copy(isRecording = true, recordingDurationMs = 0L, droppedFrames = 0))
        }
        fallbackVideoJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            while (isActive && isFallbackVideoRecording) {
                _uiState.update {
                    it.copy(telemetry = it.telemetry.copy(recordingDurationMs = System.currentTimeMillis() - startMs))
                }
                delay(250L)
            }
        }
    }

    private fun stopFallbackVideoRecording() {
        isFallbackVideoRecording = false
        monitoringAnalyzer.onRawVideoFrame = null
        fallbackVideoJob?.cancel()
        fallbackVideoJob = null
        val s = _uiState.value
        viewModelScope.launch {
            val uri = container.timeLapseEngine.finishAndSaveToMediaStore("CinePro_${s.videoConfig.resolution.label}")
            _uiState.update {
                it.copy(
                    telemetry = it.telemetry.copy(isRecording = false),
                    lastCapturedUri = uri ?: it.lastCapturedUri
                )
            }
            if (uri != null) {
                recordCaptureMetadata(uri, isVideo = true)
                showBanner("Video saved to Movies/CinePro")
            } else {
                showBanner("No video frames captured")
            }
        }
    }

    private fun startVideoSegment(vc: androidx.camera.video.VideoCapture<androidx.camera.video.Recorder>) {
        val s = _uiState.value
        container.videoEngine.startRecording(
            videoCapture = vc,
            config = s.videoConfig,
            audioEnabled = s.audioConfig.enabled && s.micPermissionGranted,
            segmentIndex = currentSegmentIndex,
            callbacks = VideoRecordingCallbacks(
                onStarted = { displayName ->
                    viewModelScope.launch {
                        currentRecoveryId = container.database.recoveryDao().insert(
                            RecordingRecoveryEntity(
                                displayName = displayName,
                                mediaUri = "",
                                resolutionLabel = s.videoConfig.resolution.label,
                                fps = s.videoConfig.targetFps,
                                startedAtMs = System.currentTimeMillis(),
                                isCompleted = false
                            )
                        )
                    }
                    _uiState.update {
                        it.copy(
                            telemetry = it.telemetry.copy(isRecording = true, recordingDurationMs = 0L, droppedFrames = 0)
                        )
                    }
                },
                onProgress = { durMs, _, _ ->
                    _uiState.update {
                        it.copy(telemetry = it.telemetry.copy(recordingDurationMs = durMs))
                    }
                },
                onFinalized = { uri, err, splitNext ->
                    viewModelScope.launch {
                        currentRecoveryId?.let { container.database.recoveryDao().markCompleted(it) }
                        currentRecoveryId = null
                    }
                    _uiState.update {
                        it.copy(
                            telemetry = it.telemetry.copy(isRecording = false),
                            lastCapturedUri = uri ?: it.lastCapturedUri
                        )
                    }
                    if (uri != null) {
                        viewModelScope.launch { recordCaptureMetadata(uri, isVideo = true) }
                    }
                    if (err != null) {
                        showBanner(err)
                    } else if (splitNext) {
                        currentSegmentIndex++
                        startVideoSegment(vc)
                    } else {
                        showBanner("Video saved to Movies/CinePro")
                    }
                }
            )
        )
    }

    private fun startTimeLapse() {
        val s = _uiState.value
        val ic = container.cameraSessionController.imageCapture
        val res = s.videoConfig.resolution
        val started = container.timeLapseEngine.startSession(
            targetWidth = res.width.coerceAtMost(1920),
            targetHeight = res.height.coerceAtMost(1080),
            fps = s.videoConfig.timeLapseOutputFps,
            bitrateMbps = s.videoConfig.bitrateMbps
        )
        if (!started) {
            showBanner("Unable to initialize MediaCodec Time-Lapse encoder")
            return
        }
        _uiState.update {
            it.copy(
                isTimeLapseRunning = true,
                timeLapseFramesCaptured = 0,
                telemetry = it.telemetry.copy(isRecording = true, recordingDurationMs = 0L)
            )
        }
        timeLapseJob = viewModelScope.launch(Dispatchers.Default) {
            val startMs = System.currentTimeMillis()
            val maxDurMs = s.videoConfig.timeLapseDurationSec * 1000L
            while (isActive) {
                val bmp = ic?.let {
                    container.photoEngine.captureInMemoryBitmap(
                        it,
                        container.cameraSessionController.getCaptureExecutor()
                    )
                }
                if (bmp != null) {
                    container.timeLapseEngine.appendBitmapFrame(bmp)
                    bmp.recycle()
                    val count = _uiState.value.timeLapseFramesCaptured + 1
                    _uiState.update {
                        it.copy(
                            timeLapseFramesCaptured = count,
                            telemetry = it.telemetry.copy(recordingDurationMs = System.currentTimeMillis() - startMs)
                        )
                    }
                }
                if (maxDurMs > 0 && System.currentTimeMillis() - startMs >= maxDurMs) {
                    break
                }
                delay(s.videoConfig.timeLapseIntervalMs.coerceAtLeast(500L))
            }
            stopTimeLapse()
        }
    }

    private fun stopTimeLapse() {
        timeLapseJob?.cancel()
        timeLapseJob = null
        viewModelScope.launch {
            val prefix = if (_uiState.value.shootingMode == ShootingMode.HYPERLAPSE) {
                "CinePro_Hyperlapse"
            } else "CinePro_TimeLapse"
            val uri = container.timeLapseEngine.finishAndSaveToMediaStore(prefix)
            _uiState.update {
                it.copy(
                    isTimeLapseRunning = false,
                    telemetry = it.telemetry.copy(isRecording = false),
                    lastCapturedUri = uri ?: it.lastCapturedUri
                )
            }
            if (uri != null) {
                recordCaptureMetadata(uri, isVideo = true)
                showBanner("$prefix MP4 saved to Movies/CinePro")
            }
        }
    }

    fun dismissRecovery(session: RecordingRecoveryEntity) {
        viewModelScope.launch {
            container.database.recoveryDao().markCompleted(session.id)
        }
    }

    fun applyPreset(preset: CameraPresetEntity) {
        val profile = _uiState.value.activeProfile
        val notes = mutableListOf<String>()
        val mode = runCatching { ShootingMode.valueOf(preset.shootingMode) }.getOrDefault(ShootingMode.CINEMA_VIDEO)
        val reqRes = runCatching { VideoResolution.valueOf(preset.videoResolution) }.getOrDefault(VideoResolution.FHD_1080P)
        val reqCodec = runCatching { VideoCodec.valueOf(preset.codec) }.getOrDefault(VideoCodec.H264)
        val reqWb = runCatching { WhiteBalanceMode.valueOf(preset.whiteBalanceMode) }.getOrDefault(WhiteBalanceMode.AUTO)
        val reqFocus = runCatching { FocusMode.valueOf(preset.focusMode) }.getOrDefault(FocusMode.CONTINUOUS_AF)
        val reqStab = runCatching { StabilizationMode.valueOf(preset.stabilizationMode) }.getOrDefault(StabilizationMode.EIS)

        if (profile != null) {
            if (!profile.supportedVideoResolutions.contains(reqRes)) {
                notes += "${reqRes.label} unsupported, adjusted"
            }
            if (preset.iso != null && !profile.supportsManualSensor) {
                notes += "Manual ISO unsupported, using Auto"
            }
        }

        val clampedVideo = clampVideoConfigForProfile(
            _uiState.value.videoConfig.copy(
                resolution = reqRes,
                targetFps = preset.targetFps,
                codec = reqCodec,
                bitrateMbps = preset.bitrateMbps
            ),
            profile
        )

        val nextManual = _uiState.value.manualSettings.copy(
            iso = if (profile?.supportsManualSensor == true) preset.iso else null,
            shutterSpeedNs = if (profile?.supportsManualSensor == true) preset.shutterSpeedNs else null,
            whiteBalanceMode = reqWb,
            kelvinTemp = preset.kelvinTemp,
            focusMode = if (reqFocus == FocusMode.MANUAL && profile?.supportsManualFocus != true) FocusMode.CONTINUOUS_AF else reqFocus,
            stabilizationMode = reqStab
        )

        val nextColor = _uiState.value.colorGrading.copy(
            lutId = preset.lutId,
            lutEnabled = preset.lutEnabled,
            lutIntensity = preset.lutIntensity
        )

        _uiState.update {
            it.copy(
                shootingMode = mode,
                videoConfig = clampedVideo,
                manualSettings = nextManual,
                colorGrading = nextColor,
                rebindVersion = it.rebindVersion + 1
            )
        }
        showBanner(if (notes.isEmpty()) "Applied preset: ${preset.name}" else "${preset.name}: ${notes.joinToString()}")
    }

    private fun ColorGradingConfig.copy(lutId: String, lutEnabled: Boolean, lutIntensity: Float) =
        copy(activeLutId = lutId, lutEnabled = lutEnabled, lutIntensity = lutIntensity)

    fun saveCurrentAsPreset(name: String) {
        val s = _uiState.value
        viewModelScope.launch {
            container.database.presetDao().upsert(
                CameraPresetEntity(
                    name = name.trim().ifBlank { "Custom Preset" },
                    isBuiltIn = false,
                    shootingMode = s.shootingMode.name,
                    videoResolution = s.videoConfig.resolution.name,
                    targetFps = s.videoConfig.targetFps,
                    codec = s.videoConfig.codec.name,
                    bitrateMbps = s.videoConfig.bitrateMbps,
                    iso = s.manualSettings.iso,
                    shutterSpeedNs = s.manualSettings.shutterSpeedNs,
                    whiteBalanceMode = s.manualSettings.whiteBalanceMode.name,
                    kelvinTemp = s.manualSettings.kelvinTemp,
                    focusMode = s.manualSettings.focusMode.name,
                    stabilizationMode = s.manualSettings.stabilizationMode.name,
                    lutId = s.colorGrading.activeLutId,
                    lutEnabled = s.colorGrading.lutEnabled,
                    lutIntensity = s.colorGrading.lutIntensity
                )
            )
            showBanner("Saved preset: $name")
        }
    }

    fun renamePreset(id: Long, newName: String) {
        viewModelScope.launch { container.database.presetDao().rename(id, newName.trim()) }
    }

    fun duplicatePreset(preset: CameraPresetEntity) {
        viewModelScope.launch {
            container.database.presetDao().upsert(
                preset.copy(id = 0, name = "${preset.name} Copy", isBuiltIn = false, createdAtMs = System.currentTimeMillis())
            )
        }
    }

    fun deletePreset(id: Long) {
        viewModelScope.launch { container.database.presetDao().deleteById(id) }
    }

    fun exportPresetsJson(): String = json.encodeToString(_uiState.value.presets)

    fun importPresetsJson(rawJson: String) {
        viewModelScope.launch {
            runCatching {
                val decoded = json.decodeFromString<List<CameraPresetEntity>>(rawJson)
                decoded.map { it.copy(id = 0, isBuiltIn = false) }
            }.onSuccess { list ->
                container.database.presetDao().insertAll(list)
                showBanner("Imported ${list.size} preset(s)")
            }.onFailure {
                showBanner("Invalid preset JSON: ${it.message}")
            }
        }
    }

    fun importCubeLutFromUri(uri: Uri, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(getApplication<Application>().filesDir, "luts").apply { mkdirs() }
            val dest = File(dir, "lut_${System.currentTimeMillis()}.cube")
            val copied = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
            }.isSuccess

            if (!copied || !dest.exists()) {
                showBanner("Failed to read .cube LUT file")
                return@launch
            }
            val parsed = dest.inputStream().use { LutEngine.parseCubeFile(it, name, dest.absolutePath) }
            parsed.onSuccess { lut ->
                container.database.customLutDao().insert(
                    CustomLutEntity(
                        id = lut.id,
                        name = lut.name,
                        localFilePath = dest.absolutePath,
                        lutSize = lut.size
                    )
                )
                updateColorGrading { it.copy(lutEnabled = true, activeLutId = lut.id) }
                showBanner("Imported 3D LUT: ${lut.name} (${lut.size}³)")
            }.onFailure {
                dest.delete()
                showBanner("Invalid .cube file: ${it.message}")
            }
        }
    }

    fun deleteCustomLut(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.customLutDao().deleteById(id)
        }
    }

    private suspend fun recordCaptureMetadata(uri: Uri, isVideo: Boolean) {
        val s = _uiState.value
        val t = s.telemetry
        val prof = s.activeProfile
        container.galleryRepository.recordMetadata(
            CaptureMetadataEntity(
                mediaUri = uri.toString(),
                resolution = if (isVideo) s.videoConfig.resolution.label else prof?.supportedPhotoResolutions?.firstOrNull()?.label,
                frameRate = if (isVideo) "${s.videoConfig.targetFps} fps" else null,
                shutterSpeed = ShutterPresets.formatShutter(s.manualSettings.shutterSpeedNs ?: t.currentShutterNs),
                iso = (s.manualSettings.iso ?: t.currentIso)?.let { "ISO $it" },
                aperture = (t.currentAperture ?: prof?.lens?.maxAperture)?.let { "f/$it" },
                focalLength = (t.currentFocalLengthMm ?: prof?.lens?.focalLengthMm)?.let { String.format("%.1f mm", it) },
                lensInfo = prof?.lens?.let { "${it.lensType.label} (${it.equivalent35mm}mm eq)" },
                whiteBalance = if (s.manualSettings.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) {
                    "${s.manualSettings.kelvinTemp}K"
                } else s.manualSettings.whiteBalanceMode.label,
                exposureComp = "${s.manualSettings.exposureCompensationSteps} steps",
                codec = if (isVideo) s.videoConfig.codec.label else s.photoConfig.format.label,
                bitrate = if (isVideo) "${s.videoConfig.bitrateMbps} Mbps (${s.videoConfig.bitrateMode.label})" else null,
                colorSpace = if (isVideo && s.videoConfig.hdrEnabled && prof?.supports10Bit == true) "BT.2020 HLG 10-bit" else "Rec.709 / sRGB",
                audioFormat = if (isVideo && s.audioConfig.enabled) "${s.audioConfig.format.label} ${s.audioConfig.sampleRate / 1000}kHz" else null,
                durationMs = if (isVideo) t.recordingDurationMs else null
            )
        )
    }

    private fun clampVideoConfigForProfile(
        config: VideoConfig,
        profile: CameraHardwareProfile?
    ): VideoConfig {
        if (profile == null) return config
        val validRes = if (profile.supportedVideoResolutions.contains(config.resolution)) {
            config.resolution
        } else {
            profile.supportedVideoResolutions.lastOrNull() ?: VideoResolution.HD_720P
        }
        val fpsList = profile.supportedFpsByResolution[validRes].orEmpty()
        val validFps = if (fpsList.contains(config.targetFps)) {
            config.targetFps
        } else {
            fpsList.firstOrNull { it == 30 } ?: fpsList.lastOrNull() ?: 30
        }
        val validCodec = if (profile.supportedVideoCodecs.contains(config.codec)) {
            config.codec
        } else profile.supportedVideoCodecs.firstOrNull() ?: VideoCodec.H264

        return config.copy(
            resolution = validRes,
            targetFps = validFps,
            codec = validCodec,
            bitDepth10Bit = config.bitDepth10Bit && profile.supports10Bit,
            hdrEnabled = config.hdrEnabled && profile.supportsHdr,
            logProfileEnabled = config.logProfileEnabled && profile.supportsLogProfile
        )
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
    }

    fun onStartOrientation() = container.telemetryMonitor.startOrientationSensor()
    fun onStopOrientation() = container.telemetryMonitor.stopOrientationSensor()

    override fun onCleared() {
        super.onCleared()
        isFallbackVideoRecording = false
        monitoringAnalyzer.onRawVideoFrame = null
        fallbackVideoJob?.cancel()
        timeLapseJob?.cancel()
        container.audioEngine.stopMonitoring()
        container.telemetryMonitor.stopOrientationSensor()
        container.cameraSessionController.release()
    }
}

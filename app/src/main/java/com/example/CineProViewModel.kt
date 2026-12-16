package com.example

import android.app.Application
import android.graphics.Bitmap
import android.hardware.camera2.CaptureResult
import android.media.AudioManager
import android.media.ToneGenerator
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
import com.example.hardware.HardwareCapabilityRegistry
import com.example.lut.CubeLut3D
import com.example.lut.LutEngine
import com.example.monitoring.MonitoringAnalyzer
import com.example.monitoring.MonitoringFrameData
import com.example.remote.RemoteSessionUiState
import com.example.streaming.RtmpStreamState
import com.example.video.ProxyVideoEngine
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
import java.lang.ref.WeakReference
import kotlin.math.hypot

data class CameraUiState(
    val isInitializing: Boolean = true,
    val cameraPermissionGranted: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val profiles: List<CameraHardwareProfile> = emptyList(),
    val activeProfile: CameraHardwareProfile? = null,
    val verificationReport: List<FeatureVerificationEntry> = emptyList(),
    val supportedSampleRates: List<Int> = listOf(44100, 48000),
    val uiMode: UiMode = UiMode.PRO_CINEMA,
    val shootingMode: ShootingMode = ShootingMode.CINEMA_VIDEO,
    val manualSettings: ManualCameraSettings = ManualCameraSettings(),
    val videoConfig: VideoConfig = VideoConfig(),
    val photoConfig: PhotoConfig = PhotoConfig(),
    val monitoringConfig: MonitoringConfig = MonitoringConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val audioConfig: AudioConfig = AudioConfig(),
    val portraitConfig: PortraitConfig = PortraitConfig(),
    val smartTrackingConfig: SmartTrackingConfig = SmartTrackingConfig(),
    val trackedSubject: TrackedSubjectState = TrackedSubjectState(),
    val slateConfig: SlateConfig = SlateConfig(),
    val isSlateOverlayVisible: Boolean = false,
    val telemetry: LiveTelemetry = LiveTelemetry(),
    val availableLuts: List<CubeLut3D> = LutEngine.builtInLuts,
    val presets: List<CameraPresetEntity> = emptyList(),
    val pendingRecovery: RecordingRecoveryEntity? = null,
    val countdownSeconds: Int = 0,
    val burstProgress: Pair<Int, Int>? = null,
    val panoramaFrameCount: Int = 0,
    val isTimeLapseRunning: Boolean = false,
    val timeLapseFramesCaptured: Int = 0,
    val isRackFocusing: Boolean = false,
    val hudHidden: Boolean = false,
    val lastCapturedUri: Uri? = null,
    val lastProxyUri: Uri? = null,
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
    val rtmpState: StateFlow<RtmpStreamState> = container.rtmpEngine.state
    val remoteState: StateFlow<RemoteSessionUiState> = container.remoteEngine.state
    val uploadTasks = container.cloudSyncManager.uploadTasks.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )
    val remoteDevices = container.database.productionDao().observeRemoteDevices().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )
    val streamProfiles = container.database.productionDao().observeStreamProfiles().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )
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
    private var rackFocusJob: Job? = null
    private var isFallbackVideoRecording = false
    private var isProxyActiveForSession = false
    private var currentRecoveryId: Long? = null
    private var currentSegmentIndex = 1
    private var recordingStartTimecode = "00:00:00:00"
    private var lastAiEvalMs = 0L
    private var lastPreviewViewRef: WeakReference<PreviewView>? = null
    private var lastTrackedAfPoint: NormalizedPoint? = null
    private var lastTrackedAfTimeMs = 0L

    val monitoringAnalyzer = MonitoringAnalyzer(
        configProvider = { _uiState.value.monitoringConfig },
        portraitBlurProvider = {
            val s = _uiState.value
            if (s.shootingMode == ShootingMode.PORTRAIT && s.activeProfile?.supportsBokehExtension != true) {
                s.portraitConfig.backgroundBlurIntensity
            } else 0f
        },
        facesProvider = { _uiState.value.telemetry.detectedFaces },
        minAnalysisIntervalMsProvider = { appPreferences.value.performanceProfile.maxAnalysisIntervalMs },
        onDroppedFrame = {
            _uiState.update { it.copy(telemetry = it.telemetry.copy(droppedFrames = it.telemetry.droppedFrames + 1)) }
        }
    ).apply {
        onRawVideoFrame = { image ->
            if (isFallbackVideoRecording) {
                container.timeLapseEngine.appendYuv420ImageProxy(image, System.nanoTime() / 1000L)
            }
            if (isProxyActiveForSession) {
                container.proxyEngine.onPreviewFrame(image)
            }
            container.rtmpEngine.onPreviewFrame(image)
        }
        onTrackingFrame = { image, faces ->
            container.smartTrackerEngine.processAnalysisFrame(image, faces)
        }
        onTelemetryFrameAnalyzed = { frameData ->
            val now = System.currentTimeMillis()
            if (now - lastAiEvalMs >= 450L) {
                lastAiEvalMs = now
                val t = _uiState.value.telemetry
                val insight = container.aiAnalyzer.analyze(
                    frameData = frameData,
                    faces = t.detectedFaces,
                    rollDegrees = t.rollDegrees
                )
                _uiState.update { it.copy(telemetry = it.telemetry.copy(aiInsight = insight)) }
            }
        }
    }

    init {
        monitoringFrameData = monitoringAnalyzer.frameData
        _uiState.update { it.copy(supportedSampleRates = container.audioEngine.detectSupportedSampleRates()) }
        observeLocalStores()
        observeSystemAndAudio()
        observeSmartTracking()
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
                        monitoringConfig = it.monitoringConfig.copy(scopeOpacity = prefs.scopeOpacity),
                        videoConfig = it.videoConfig.copy(
                            autoSplitMb = prefs.autoSplitMb,
                            proxyRecordingEnabled = prefs.proxyRecordingEnabled,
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
                container.smartTrackerEngine.updateDevicePressure(health.isThermalWarning || health.lowMemoryPressure)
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
            container.telemetryMonitor.motionTelemetry.collect { motion ->
                container.smartTrackerEngine.updateMotion(motion)
            }
        }

        viewModelScope.launch {
            container.audioEngine.meterState.collect { audio: AudioMeterState ->
                _uiState.update {
                    it.copy(
                        telemetry = it.telemetry.copy(
                            audioLeftDb = audio.leftDb,
                            audioRightDb = audio.rightDb,
                            audioVuDb = audio.vuDb,
                            audioPpmDb = audio.ppmDb,
                            audioPeakDb = audio.peakDb,
                            activeAudioSourceLabel = audio.activeDeviceName,
                            isBluetoothAudioActive = audio.isBluetooth
                        )
                    )
                }
            }
        }
    }

    private fun observeSmartTracking() {
        viewModelScope.launch {
            container.smartTrackerEngine.state.collect { subj ->
                _uiState.update { state ->
                    val isLocked = subj.status == TrackingStatus.LOCKED || subj.status == TrackingStatus.MANUAL_HOLD
                    state.copy(
                        trackedSubject = subj,
                        telemetry = state.telemetry.copy(
                            aiInsight = state.telemetry.aiInsight.copy(trackingSubjectLocked = isLocked)
                        )
                    )
                }

                // Follow AF onto tracked subject center if subject moves >12% and AF is not manually locked
                val s = _uiState.value
                val box = subj.displayBox
                if (s.smartTrackingConfig.enabled &&
                    (subj.status == TrackingStatus.LOCKED || subj.status == TrackingStatus.MANUAL_HOLD) &&
                    box != null &&
                    !s.manualSettings.focusLocked &&
                    !s.manualSettings.lensLocked &&
                    s.manualSettings.focusMode != FocusMode.MANUAL
                ) {
                    val pv = lastPreviewViewRef?.get()
                    val now = System.currentTimeMillis()
                    val cx = box.centerX.coerceIn(0.05f, 0.95f)
                    val cy = box.centerY.coerceIn(0.05f, 0.95f)
                    val prev = lastTrackedAfPoint
                    val movedDist = if (prev != null) hypot(cx - prev.x, cy - prev.y) else 1f
                    if (pv != null && pv.width > 0 && pv.height > 0 && movedDist > 0.12f && now - lastTrackedAfTimeMs >= 900L) {
                        lastTrackedAfPoint = NormalizedPoint(cx, cy)
                        lastTrackedAfTimeMs = now
                        container.cameraSessionController.tapToFocusAndMeter(
                            previewView = pv,
                            x = cx * pv.width,
                            y = cy * pv.height,
                            lockFocusAndAe = false
                        )
                    }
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
            runCatching { container.capabilityRegistry.cacheProfileSnapshots(profiles) }
            val defaultProfile = profiles.firstOrNull { !it.lens.isFront && it.lens.lensType == LensType.MAIN }
                ?: profiles.firstOrNull { !it.lens.isFront }
                ?: profiles.firstOrNull()

            val adjustedVideo = clampVideoConfigForProfile(_uiState.value.videoConfig, defaultProfile)
            val report = HardwareCapabilityRegistry.generateVerificationReport(
                profile = defaultProfile,
                audioInputs = availableAudioInputs.value,
                cloudConfigured = appPreferences.value.cloudEndpointUrl.startsWith("https://")
            )
            _uiState.update {
                it.copy(
                    isInitializing = false,
                    profiles = profiles,
                    activeProfile = defaultProfile,
                    verificationReport = report,
                    videoConfig = adjustedVideo,
                    rebindVersion = it.rebindVersion + 1
                )
            }
        }
    }

    fun refreshVerificationReport() {
        val profile = _uiState.value.activeProfile
        val report = HardwareCapabilityRegistry.generateVerificationReport(
            profile = profile,
            audioInputs = availableAudioInputs.value,
            cloudConfigured = appPreferences.value.cloudEndpointUrl.startsWith("https://")
        )
        _uiState.update { it.copy(verificationReport = report) }
        showBanner("Hardware self-test updated (${report.count { e -> e.status == VerificationStatus.SUPPORTED }} supported)")
    }

    fun bindPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val s = _uiState.value
        val profile = s.activeProfile ?: return
        if (!s.cameraPermissionGranted) return
        lastPreviewViewRef = WeakReference(previewView)

        container.cameraSessionController.bindCameraSession(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            profile = profile,
            shootingMode = s.shootingMode,
            manualSettings = s.manualSettings,
            videoConfig = s.videoConfig,
            photoConfig = s.photoConfig,
            colorGrading = s.colorGrading,
            smartTracking = s.smartTrackingConfig,
            analyzer = monitoringAnalyzer,
            gradingProvider = { _uiState.value.colorGrading },
            lutProvider = {
                val g = _uiState.value.colorGrading
                _uiState.value.availableLuts.firstOrNull { it.id == g.activeLutId }
            },
            framingProvider = { container.smartTrackerEngine.getCurrentFraming() },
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
                    val reqShutter = state.manualSettings.shutterSpeedNs
                        ?: state.manualSettings.shutterAngleDeg?.let {
                            ShutterPresets.shutterNsFromAngle(it, state.videoConfig.targetFps)
                        }
                    state.copy(
                        telemetry = state.telemetry.copy(
                            currentIso = snap.iso ?: state.telemetry.currentIso,
                            requestedIso = state.manualSettings.iso,
                            currentShutterNs = snap.exposureTimeNs ?: state.telemetry.currentShutterNs,
                            requestedShutterNs = reqShutter,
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
        val report = HardwareCapabilityRegistry.generateVerificationReport(
            profile = profile,
            audioInputs = availableAudioInputs.value,
            cloudConfigured = appPreferences.value.cloudEndpointUrl.startsWith("https://")
        )
        _uiState.update {
            it.copy(
                activeProfile = profile,
                verificationReport = report,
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

    fun setHudHidden(hidden: Boolean) {
        _uiState.update { it.copy(hudHidden = hidden) }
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
                    nextManual = nextManual.copy(shutterSpeedNs = 20_833_333L, shutterAngleDeg = 180f)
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
                    nextManual = nextManual.copy(shutterSpeedNs = maxExp, shutterAngleDeg = null, iso = profile.minIso)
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

    fun runRackFocus(toPointB: Boolean) {
        runRackFocusCue(if (toPointB) 'B' else 'A')
    }

    fun runRackFocusCue(cue: Char) {
        val profile = _uiState.value.activeProfile
        if (profile?.supportsManualFocus != true) {
            showBanner("Rack Focus requires Camera2 Manual Focus support")
            return
        }
        if (_uiState.value.manualSettings.lensLocked) {
            showBanner("Lens is locked")
            return
        }
        rackFocusJob?.cancel()
        val settings = _uiState.value.manualSettings
        val startD = settings.focusDistanceDiopters
        val targetRaw = when (cue) {
            'A' -> settings.rackFocusPointA
            'B' -> settings.rackFocusPointB
            else -> settings.rackFocusPointC
        }
        val endD = targetRaw.coerceIn(0f, profile.minimumFocusDistanceDiopters)
        val duration = settings.rackFocusDurationMs.coerceIn(300L, 5000L)
        val steps = 28
        val stepDelay = duration / steps
        rackFocusJob = viewModelScope.launch {
            _uiState.update { it.copy(isRackFocusing = true) }
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val smooth = t * t * (3f - 2f * t)
                val nextDist = startD + (endD - startD) * smooth
                updateManualSettings {
                    it.copy(focusMode = FocusMode.MANUAL, focusDistanceDiopters = nextDist)
                }
                delay(stepDelay)
            }
            _uiState.update { it.copy(isRackFocusing = false) }
        }
    }

    fun applyAiExposureSuggestion() {
        val profile = _uiState.value.activeProfile ?: return
        val delta = _uiState.value.telemetry.aiInsight.suggestedEvDelta
        if (delta == 0f) {
            showBanner("Scene exposure is already balanced")
            return
        }
        val stepEv = profile.aeCompensationStepEv.coerceAtLeast(0.1f)
        val deltaSteps = (delta / stepEv).toInt()
        updateManualSettings {
            val nextSteps = (it.exposureCompensationSteps + deltaSteps)
                .coerceIn(profile.aeCompensationRange.first, profile.aeCompensationRange.last)
            it.copy(iso = null, shutterSpeedNs = null, shutterAngleDeg = null, exposureCompensationSteps = nextSteps)
        }
        showBanner("Applied AI exposure nudge (${String.format("%+.1f EV", delta)})")
    }

    fun applyAiWhiteBalanceSuggestion() {
        val targetK = _uiState.value.telemetry.aiInsight.suggestedKelvin
        updateManualSettings {
            it.copy(whiteBalanceMode = WhiteBalanceMode.CUSTOM_KELVIN, kelvinTemp = targetK)
        }
        showBanner("Applied AI White Balance (${targetK}K)")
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
        val prevActive = hasGpuGradingActive(prev)
        val nextActive = hasGpuGradingActive(next)
        val needsRebind = (prevActive != nextActive) || (prev.bakeLutIntoVideo != next.bakeLutIntoVideo)
        _uiState.update {
            it.copy(
                colorGrading = next,
                rebindVersion = if (needsRebind) it.rebindVersion + 1 else it.rebindVersion
            )
        }
    }

    private fun hasGpuGradingActive(g: ColorGradingConfig): Boolean {
        return g.lutEnabled || g.exposureEv != 0f || g.contrast != 1f || g.saturation != 1f ||
            g.temperature != 0f || g.tint != 0f || g.highlights != 0f || g.shadows != 0f ||
            g.lift != 0f || g.gamma != 1f || g.gain != 1f || g.redGain != 1f ||
            g.greenGain != 1f || g.blueGain != 1f || g.sharpness > 0f ||
            g.vignetteIntensity > 0f || g.filmGrainIntensity > 0f || g.halationIntensity > 0f ||
            g.flipHorizontal || g.flipVertical
    }

    fun updateSlateConfig(transform: (SlateConfig) -> SlateConfig) {
        _uiState.update { it.copy(slateConfig = transform(it.slateConfig)) }
    }

    fun incrementSlateTake() {
        _uiState.update { it.copy(slateConfig = it.slateConfig.copy(take = it.slateConfig.take + 1)) }
    }

    fun playAudioCalibrationTone() {
        container.audioEngine.playCalibrationTone1Khz()
        showBanner("Playing 1 kHz (-12 dBFS) calibration tone")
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

    fun updateSmartTracking(transform: (SmartTrackingConfig) -> SmartTrackingConfig) {
        val prev = _uiState.value.smartTrackingConfig
        val next = transform(prev)
        val prevVideoTarget = prev.enabled &&
            (prev.centerLockEnabled || prev.stabilizationLevel != StabilizationLevel.LOW) &&
            !prev.preserveOriginalVideo
        val nextVideoTarget = next.enabled &&
            (next.centerLockEnabled || next.stabilizationLevel != StabilizationLevel.LOW) &&
            !next.preserveOriginalVideo
        val needsRebind = (prev.enabled != next.enabled) || (prevVideoTarget != nextVideoTarget)

        container.smartTrackerEngine.updateConfig(next)
        _uiState.update {
            it.copy(
                smartTrackingConfig = next,
                rebindVersion = if (needsRebind) it.rebindVersion + 1 else it.rebindVersion
            )
        }
    }

    fun resetSmartTrackingFraming() {
        container.smartTrackerEngine.resetFraming()
        showBanner("Center framing reset")
    }

    fun unlockSmartTrackingSubject() {
        container.smartTrackerEngine.unlockSubject()
        lastTrackedAfPoint = null
        showBanner("Tracking target unlocked")
    }

    fun tapToFocus(previewView: PreviewView, x: Float, y: Float) {
        if (_uiState.value.smartTrackingConfig.enabled && previewView.width > 0 && previewView.height > 0) {
            val nx = (x / previewView.width.toFloat()).coerceIn(0f, 1f)
            val ny = (y / previewView.height.toFloat()).coerceIn(0f, 1f)
            container.smartTrackerEngine.lockSubjectAtScreenPoint(nx, ny)
        }
        if (_uiState.value.manualSettings.lensLocked) {
            showBanner("Lens focus locked")
            return
        }
        container.cameraSessionController.tapToFocusAndMeter(
            previewView = previewView,
            x = x,
            y = y,
            lockFocusAndAe = _uiState.value.manualSettings.focusLocked
        )
    }

    fun executeFunctionKey(action: FunctionKeyAction) {
        when (action) {
            FunctionKeyAction.TOGGLE_PEAKING -> updateMonitoringConfig { it.copy(focusPeakingEnabled = !it.focusPeakingEnabled) }
            FunctionKeyAction.TOGGLE_ZEBRA -> updateMonitoringConfig { it.copy(zebraEnabled = !it.zebraEnabled) }
            FunctionKeyAction.TOGGLE_FALSE_COLOR -> updateMonitoringConfig { it.copy(falseColorEnabled = !it.falseColorEnabled) }
            FunctionKeyAction.TOGGLE_LUT -> updateColorGrading { it.copy(lutEnabled = !it.lutEnabled) }
            FunctionKeyAction.TOGGLE_MAGNIFICATION -> updateMonitoringConfig { it.copy(focusMagnification = !it.focusMagnification) }
            FunctionKeyAction.RACK_FOCUS -> runRackFocus(toPointB = true)
            FunctionKeyAction.TOGGLE_AE_LOCK -> updateManualSettings { it.copy(aeLocked = !it.aeLocked) }
            FunctionKeyAction.TOGGLE_AF_LOCK -> updateManualSettings { it.copy(focusLocked = !it.focusLocked) }
            FunctionKeyAction.MARK_TIMECODE -> showBanner("Marked Timecode ${_uiState.value.telemetry.embeddedTimecode}")
            FunctionKeyAction.TOGGLE_SMART_TRACK -> updateSmartTracking { it.copy(enabled = !it.enabled) }
        }
    }

    fun handleVolumeKeyPressed(): Boolean {
        val shortcut = appPreferences.value.volumeShortcut
        return when (shortcut) {
            VolumeKeyShortcut.SYSTEM_VOLUME -> false
            VolumeKeyShortcut.SHUTTER_OR_RECORD -> {
                if (_uiState.value.shootingMode.isVideoBased || _uiState.value.audioConfig.audioOnlyMode) {
                    toggleRecording()
                } else {
                    capturePhotoOrPanorama()
                }
                true
            }
            VolumeKeyShortcut.ZOOM_STEP -> {
                val maxZ = _uiState.value.activeProfile?.zoomRange?.endInclusive ?: 4f
                updateManualSettings {
                    val nextZ = if (it.zoomRatio >= 2.0f) 1.0f else (it.zoomRatio + 0.5f).coerceAtMost(maxZ)
                    it.copy(zoomRatio = nextZ)
                }
                true
            }
        }
    }

    fun capturePhotoOrPanorama() {
        val s = _uiState.value
        if (!ProxyVideoEngine.hasSufficientStorage(s.telemetry.availableStorageBytes)) {
            showBanner("Low storage (<150 MB free) — free space before capturing")
            return
        }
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
        if ((s.shootingMode == ShootingMode.HDR || s.photoConfig.exposureBracketingEnabled) && profile != null) {
            viewModelScope.launch {
                showBanner("Capturing 3-frame bracketed HDR...")
                val res = container.photoEngine.captureHdrBracketed(
                    imageCapture = ic,
                    executor = container.cameraSessionController.getCaptureExecutor(),
                    aeCompRange = profile.aeCompensationRange,
                    setEvCompensation = { ev ->
                        updateManualSettings { it.copy(iso = null, shutterSpeedNs = null, exposureCompensationSteps = ev) }
                    },
                    restoreEv = s.manualSettings.exposureCompensationSteps
                )
                val uri = res.uris.firstOrNull()
                if (uri != null) {
                    recordCaptureMetadata(uri, isVideo = false)
                    _uiState.update { it.copy(lastCapturedUri = uri) }
                    showBanner("Saved ${res.formatLabel}")
                } else {
                    showBanner(res.errorMessage ?: "HDR fusion failed")
                }
            }
            return
        }

        if (s.shootingMode == ShootingMode.NIGHT && profile?.supportsNightExtension != true) {
            viewModelScope.launch {
                showBanner("Capturing 4-frame Night noise stack...")
                val res = container.photoEngine.captureNightStack(
                    imageCapture = ic,
                    executor = container.cameraSessionController.getCaptureExecutor()
                )
                val uri = res.uris.firstOrNull()
                if (uri != null) {
                    recordCaptureMetadata(uri, isVideo = false)
                    _uiState.update { it.copy(lastCapturedUri = uri) }
                    showBanner("Saved ${res.formatLabel}")
                } else {
                    showBanner(res.errorMessage ?: "Night stack failed")
                }
            }
            return
        }

        viewModelScope.launch {
            val cinemaMeta = com.example.photo.PhotoCinemaMetadata(
                iso = s.manualSettings.iso ?: s.telemetry.currentIso,
                exposureTimeNs = s.manualSettings.shutterSpeedNs ?: s.telemetry.currentShutterNs,
                aperture = s.manualSettings.aperture ?: profile?.lens?.maxAperture,
                focalLengthMm = s.manualSettings.selectedFocalLengthMm ?: profile?.lens?.focalLengthMm,
                slateTag = s.slateConfig.formattedTag
            )
            val result = container.photoEngine.capturePhoto(
                imageCapture = ic,
                executor = container.cameraSessionController.getCaptureExecutor(),
                config = s.photoConfig,
                rawSupported = profile?.supportsRawDng == true,
                heicSupported = profile?.supportsHeic == true,
                cinemaMeta = cinemaMeta,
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

    private fun playRecordingCueTone(start: Boolean) {
        if (!appPreferences.value.recordingSoundCue) return
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
            tg.startTone(if (start) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_BEEP2, 110)
        }
    }

    fun toggleRecording() {
        val s = _uiState.value
        val isStopping = s.telemetry.isRecording
        if (!isStopping && !ProxyVideoEngine.hasSufficientStorage(s.telemetry.availableStorageBytes)) {
            showBanner("Low storage (<150 MB free) — cannot start recording")
            return
        }

        if (s.audioConfig.audioOnlyMode) {
            if (container.audioEngine.meterState.value.isRecordingAudioOnly) {
                playRecordingCueTone(false)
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
                playRecordingCueTone(true)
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
            playRecordingCueTone(false)
            container.videoEngine.stopRecording()
            return
        }

        if (isFallbackVideoRecording) {
            playRecordingCueTone(false)
            stopFallbackVideoRecording()
            return
        }

        playRecordingCueTone(true)
        if (s.slateConfig.syncBeepEnabled) {
            container.audioEngine.playCalibrationTone1Khz(durationMs = 240)
        }
        if (s.slateConfig.visualSlatePreRoll) {
            viewModelScope.launch {
                _uiState.update { it.copy(isSlateOverlayVisible = true) }
                delay(1100L)
                _uiState.update { it.copy(isSlateOverlayVisible = false) }
            }
        }
        recordingStartTimecode = ShutterPresets.formatTimecode(System.currentTimeMillis() % 86_400_000L, s.videoConfig.targetFps)
        if (s.videoConfig.proxyRecordingEnabled) {
            isProxyActiveForSession = container.proxyEngine.startProxySession(
                fps = s.videoConfig.targetFps,
                vertical = s.videoConfig.verticalRecording
            )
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
        val w = if (s.videoConfig.verticalRecording) res.height.coerceAtMost(720) else res.width.coerceAtMost(1280)
        val h = if (s.videoConfig.verticalRecording) res.width.coerceAtMost(1280) else res.height.coerceAtMost(720)
        val started = container.timeLapseEngine.startSession(
            targetWidth = w,
            targetHeight = h,
            fps = s.videoConfig.targetFps.coerceIn(15, 30),
            bitrateMbps = s.videoConfig.bitrateMbps.coerceAtMost(appPreferences.value.performanceProfile.maxBitrateCapMbps),
            codecType = s.videoConfig.codec
        )
        if (!started) {
            isProxyActiveForSession = false
            container.proxyEngine.stopAndDiscard()
            showBanner("Unable to initialize MediaCodec fallback recorder")
            return
        }
        isFallbackVideoRecording = true
        _uiState.update {
            it.copy(
                telemetry = it.telemetry.copy(
                    isRecording = true,
                    recordingDurationMs = 0L,
                    droppedFrames = 0,
                    embeddedTimecode = recordingStartTimecode
                )
            )
        }
        fallbackVideoJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            while (isActive && isFallbackVideoRecording) {
                val elapsed = System.currentTimeMillis() - startMs
                val tc = ShutterPresets.formatTimecode(elapsed, s.videoConfig.targetFps)
                _uiState.update {
                    it.copy(telemetry = it.telemetry.copy(recordingDurationMs = elapsed, embeddedTimecode = tc))
                }
                delay(120L)
            }
        }
    }

    private fun stopFallbackVideoRecording() {
        isFallbackVideoRecording = false
        fallbackVideoJob?.cancel()
        fallbackVideoJob = null
        val s = _uiState.value
        viewModelScope.launch {
            val proxyUri = if (isProxyActiveForSession) container.proxyEngine.finishProxySession() else null
            isProxyActiveForSession = false
            val uri = container.timeLapseEngine.finishAndSaveToMediaStore("CinePro_${s.videoConfig.resolution.label}")
            _uiState.update {
                it.copy(
                    telemetry = it.telemetry.copy(isRecording = false),
                    lastCapturedUri = uri ?: it.lastCapturedUri,
                    lastProxyUri = proxyUri ?: it.lastProxyUri
                )
            }
            if (uri != null) {
                recordCaptureMetadata(uri, isVideo = true, proxyUri = proxyUri)
                showBanner(if (proxyUri != null) "Video + Proxy MP4 saved" else "Video saved to Movies/CinePro")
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
                            telemetry = it.telemetry.copy(
                                isRecording = true,
                                recordingDurationMs = 0L,
                                droppedFrames = 0,
                                embeddedTimecode = recordingStartTimecode
                            )
                        )
                    }
                },
                onProgress = { durMs, _, _ ->
                    val tc = ShutterPresets.formatTimecode(durMs, s.videoConfig.targetFps)
                    _uiState.update {
                        it.copy(telemetry = it.telemetry.copy(recordingDurationMs = durMs, embeddedTimecode = tc))
                    }
                },
                onFinalized = { uri, err, splitNext ->
                    viewModelScope.launch {
                        currentRecoveryId?.let { container.database.recoveryDao().markCompleted(it) }
                        currentRecoveryId = null
                        val proxyUri = if (!splitNext && isProxyActiveForSession) {
                            isProxyActiveForSession = false
                            container.proxyEngine.finishProxySession()
                        } else null

                        _uiState.update {
                            it.copy(
                                telemetry = it.telemetry.copy(isRecording = false),
                                lastCapturedUri = uri ?: it.lastCapturedUri,
                                lastProxyUri = proxyUri ?: it.lastProxyUri
                            )
                        }
                        if (uri != null) {
                            recordCaptureMetadata(uri, isVideo = true, proxyUri = proxyUri)
                            maybeEnqueueOptionalCloudUpload(proxyUri ?: uri, isProxy = proxyUri != null)
                        }
                        if (err != null) {
                            showBanner(err)
                        } else if (splitNext) {
                            currentSegmentIndex++
                            startVideoSegment(vc)
                        } else {
                            showBanner(if (proxyUri != null) "Saved Primary + Proxy MP4" else "Video saved to Movies/CinePro")
                        }
                    }
                }
            )
        )
    }

    private suspend fun maybeEnqueueOptionalCloudUpload(uri: Uri, isProxy: Boolean) {
        val prefs = appPreferences.value
        if (prefs.cloudUploadConsent && prefs.cloudEndpointUrl.startsWith("https://")) {
            container.cloudSyncManager.enqueueOptionalUpload(
                mediaUri = uri,
                isProxy = isProxy,
                endpointUrl = prefs.cloudEndpointUrl,
                consent = prefs.cloudUploadConsent,
                wifiOnly = prefs.cloudWifiOnly,
                proxyOnly = prefs.cloudProxyOnly
            )
        }
    }

    private fun startTimeLapse() {
        val s = _uiState.value
        val ic = container.cameraSessionController.imageCapture
        val res = s.videoConfig.resolution
        val started = container.timeLapseEngine.startSession(
            targetWidth = res.width.coerceAtMost(1920),
            targetHeight = res.height.coerceAtMost(1080),
            fps = s.videoConfig.timeLapseOutputFps,
            bitrateMbps = s.videoConfig.bitrateMbps,
            codecType = s.videoConfig.codec
        )
        if (!started) {
            showBanner("Unable to initialize MediaCodec Time-Lapse encoder")
            return
        }
        playRecordingCueTone(true)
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
                    val elapsed = System.currentTimeMillis() - startMs
                    _uiState.update {
                        it.copy(
                            timeLapseFramesCaptured = count,
                            telemetry = it.telemetry.copy(
                                recordingDurationMs = elapsed,
                                embeddedTimecode = ShutterPresets.formatTimecode(elapsed, s.videoConfig.timeLapseOutputFps)
                            )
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
        playRecordingCueTone(false)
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
                    category = "User Custom",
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

    fun exportCurrentGradeToCubeUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val g = _uiState.value.colorGrading
            val lut = if (g.lutEnabled) {
                _uiState.value.availableLuts.firstOrNull { it.id == g.activeLutId }
            } else null
            val exportLut = lut ?: LutEngine.buildGradedCubeLut(
                name = "CinePro_Grade",
                exposureEv = g.exposureEv,
                contrast = g.contrast,
                saturation = g.saturation,
                lift = g.lift,
                gamma = g.gamma,
                gain = g.gain,
                redGain = g.redGain,
                greenGain = g.greenGain,
                blueGain = g.blueGain
            )
            val ok = runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    LutEngine.exportCubeFile(exportLut, out).getOrThrow()
                }
            }.isSuccess
            showBanner(if (ok) "Exported .cube LUT: ${exportLut.name}" else "Failed to export .cube LUT")
        }
    }

    fun deleteCustomLut(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.customLutDao().deleteById(id)
        }
    }

    // RTMP Live Streaming Controls
    fun startRtmpStream(rtmpUrl: String, streamKey: String, bitrateKbps: Int) {
        val vc = _uiState.value.videoConfig
        container.rtmpEngine.startStream(
            scope = viewModelScope,
            rtmpUrl = rtmpUrl,
            streamKeyOverride = streamKey.takeIf { it.isNotBlank() },
            width = vc.resolution.width.coerceAtMost(1920),
            height = vc.resolution.height.coerceAtMost(1080),
            fps = vc.targetFps.coerceIn(24, 60),
            bitrateKbps = bitrateKbps
        )
    }

    fun stopRtmpStream() {
        container.rtmpEngine.stopStream()
    }

    fun saveStreamProfile(name: String, platform: String, rtmpUrl: String, bitrateKbps: Int) {
        viewModelScope.launch {
            container.database.productionDao().upsertStreamProfile(
                StreamProfileEntity(name = name, platform = platform, rtmpUrl = rtmpUrl, bitrateKbps = bitrateKbps)
            )
            showBanner("Saved RTMP profile: $name")
        }
    }

    // Remote Multi-Camera LAN Controls
    fun startRemoteHost() {
        container.remoteEngine.startHostServer(
            scope = viewModelScope,
            statusJsonProvider = {
                val s = _uiState.value
                """{"mode":"${s.shootingMode.name}","recording":${s.telemetry.isRecording},"tc":"${s.telemetry.embeddedTimecode}"}"""
            },
            onRemoteCommand = { cmd ->
                viewModelScope.launch(Dispatchers.Main) {
                    when {
                        cmd == "RECORD" && !_uiState.value.telemetry.isRecording -> toggleRecording()
                        cmd == "STOP" && _uiState.value.telemetry.isRecording -> toggleRecording()
                        cmd == "PHOTO" -> capturePhotoOrPanorama()
                        cmd.startsWith("ZOOM:") -> {
                            val z = cmd.substringAfter("ZOOM:").toFloatOrNull()
                            if (z != null) updateManualSettings { it.copy(zoomRatio = z) }
                        }
                        cmd.startsWith("ISO:") -> {
                            val i = cmd.substringAfter("ISO:").toIntOrNull()
                            if (i != null) updateManualSettings { it.copy(iso = i) }
                        }
                    }
                    showBanner("Remote command executed: $cmd")
                }
            }
        )
    }

    fun stopRemoteHost() {
        container.remoteEngine.stopHostServer()
    }

    fun connectRemotePeer(hostIp: String, pin: String) {
        container.remoteEngine.connectAndSyncPeer(viewModelScope, hostIp = hostIp, pin = pin)
    }

    fun sendRemotePeerCommand(cmd: String) {
        container.remoteEngine.sendRemoteCommand(viewModelScope, cmd) { ack ->
            showBanner("Peer response: $ack")
        }
    }

    private suspend fun recordCaptureMetadata(uri: Uri, isVideo: Boolean, proxyUri: Uri? = null) {
        val s = _uiState.value
        val t = s.telemetry
        val prof = s.activeProfile
        val tc = t.embeddedTimecode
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
                colorSpace = if (isVideo && s.videoConfig.hdrEnabled && prof?.supports10Bit == true) "BT.2020 HLG 10-bit" else s.colorGrading.colorSpace.label,
                audioFormat = if (isVideo && s.audioConfig.enabled) "${s.audioConfig.format.label} ${s.audioConfig.sampleRate / 1000}kHz" else null,
                timecode = tc,
                proxyUri = proxyUri?.toString(),
                durationMs = if (isVideo) t.recordingDurationMs else null
            )
        )
        if (isVideo) {
            val slate = s.slateConfig
            container.database.productionDao().insertSession(
                RecordingSessionEntity(
                    clipName = "${slate.cameraId}_SC${slate.scene}_TK${slate.take.toString().padStart(2, '0')}_${tc.replace(":", "")}",
                    startTimecode = recordingStartTimecode,
                    endTimecode = tc,
                    primaryUri = uri.toString(),
                    proxyUri = proxyUri?.toString(),
                    droppedFrames = t.droppedFrames,
                    durationMs = t.recordingDurationMs
                )
            )
            if (slate.autoIncrementTake) {
                _uiState.update { it.copy(slateConfig = it.slateConfig.copy(take = it.slateConfig.take + 1)) }
            }
        }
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
        lastPreviewViewRef = null
        isFallbackVideoRecording = false
        isProxyActiveForSession = false
        container.proxyEngine.stopAndDiscard()
        container.rtmpEngine.stopStream()
        container.remoteEngine.stopHostServer()
        rackFocusJob?.cancel()
        fallbackVideoJob?.cancel()
        timeLapseJob?.cancel()
        container.audioEngine.stopMonitoring()
        container.telemetryMonitor.stopOrientationSensor()
        container.smartTrackerEngine.release()
        container.cameraSessionController.release()
    }
}

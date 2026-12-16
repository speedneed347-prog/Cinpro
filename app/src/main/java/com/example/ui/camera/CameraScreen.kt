package com.example.ui.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.CameraUiState
import com.example.CineProApplication
import com.example.CineProViewModel
import com.example.R
import com.example.cameracore.*
import com.example.streaming.RtmpStreamStatus
import com.example.ui.scopes.ScopesDockPanel
import com.example.ui.scopes.ViewfinderMonitoringOverlay
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    viewModel: CineProViewModel,
    onNavigateGallery: () -> Unit,
    onNavigateSettings: () -> Unit,
    onNavigateCompatibility: () -> Unit
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as CineProApplication).container }
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs by viewModel.appPreferences.collectAsStateWithLifecycle()
    val frameData by viewModel.monitoringFrameData.collectAsStateWithLifecycle()
    val audioInputs by viewModel.availableAudioInputs.collectAsStateWithLifecycle()
    val headphoneConnected by viewModel.headphoneConnected.collectAsStateWithLifecycle()
    val rtmpState by viewModel.rtmpState.collectAsStateWithLifecycle()
    val remoteState by viewModel.remoteState.collectAsStateWithLifecycle()
    val streamProfiles by viewModel.streamProfiles.collectAsStateWithLifecycle()

    var activeSheet by remember { mutableStateOf(ActiveControlSheet.NONE) }
    var tapFocusPoint by remember { mutableStateOf<Offset?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var dimOverrideWake by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cam = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val mic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionsUpdated(cam, mic)
    }

    val cubeLutPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importCubeLutFromUri(uri, "Imported LUT")
        }
    }

    val cubeLutExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            viewModel.exportCurrentGradeToCubeUri(uri)
        }
    }

    val presetImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            if (!text.isNullOrBlank()) viewModel.importPresetsJson(text)
        }
    }

    LaunchedEffect(Unit) {
        val camGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionsUpdated(camGranted, micGranted)
        if (!camGranted) {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    LaunchedEffect(state.telemetry.isRecording) {
        if (!state.telemetry.isRecording) dimOverrideWake = false
    }

    DisposableEffect(Unit) {
        viewModel.onStartOrientation()
        onDispose { viewModel.onStopOrientation() }
    }

    // Rebind CameraX whenever active profile, mode, resolution, FPS, or GPU effect changes
    LaunchedEffect(state.rebindVersion, state.cameraPermissionGranted, previewViewRef) {
        val pv = previewViewRef ?: return@LaunchedEffect
        if (state.cameraPermissionGranted && state.activeProfile != null) {
            viewModel.bindPreview(lifecycleOwner, pv)
        }
    }

    if (!state.cameraPermissionGranted) {
        CameraPermissionGate(
            onRequestPermission = {
                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            },
            onOpenAppSettings = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                context.startActivity(intent)
            }
        )
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaObsidian)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        val isLandscape = maxWidth > maxHeight

        // 1. Full-Screen Camera Viewfinder + Monitoring Overlay
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(0.dp))
                .pointerInput(state.activeProfile) {
                    detectTransformGestures { _, _, zoom, _ ->
                        val prof = state.activeProfile ?: return@detectTransformGestures
                        val nextZoom = (state.manualSettings.zoomRatio * zoom)
                            .coerceIn(prof.zoomRange.start, prof.zoomRange.endInclusive)
                        viewModel.updateManualSettings { it.copy(zoomRatio = nextZoom) }
                    }
                }
                .pointerInput(previewViewRef) {
                    detectTapGestures(
                        onDoubleTap = { viewModel.setHudHidden(!state.hudHidden) },
                        onTap = { offset ->
                            if (dimOverrideWake) dimOverrideWake = false
                            tapFocusPoint = offset
                            previewViewRef?.let { viewModel.tapToFocus(it, offset.x, offset.y) }
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                        previewViewRef = this
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val mag = if (state.monitoringConfig.focusMagnification) 2.0f else 1.0f
                        val desqueeze = state.monitoringConfig.anamorphicDeSqueeze.factor
                        scaleX = mag * desqueeze
                        scaleY = mag
                    }
            )

            ViewfinderMonitoringOverlay(
                frameData = frameData,
                monitoringConfig = state.monitoringConfig,
                telemetry = state.telemetry,
                portraitModeActive = state.shootingMode == ShootingMode.PORTRAIT,
                hardwareBokehActive = state.activeProfile?.supportsBokehExtension == true,
                portraitBlurIntensity = state.portraitConfig.backgroundBlurIntensity,
                smartTrackingConfig = state.smartTrackingConfig,
                trackedSubject = state.trackedSubject
            )

            // Tap-to-focus reticle
            tapFocusPoint?.let { pt ->
                LaunchedEffect(pt) {
                    kotlinx.coroutines.delay(1400L)
                    if (tapFocusPoint == pt) tapFocusPoint = null
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset((pt.x - 32.dp.toPx()).roundToInt(), (pt.y - 32.dp.toPx()).roundToInt()) }
                        .size(64.dp)
                        .border(2.dp, CinemaAmber, RoundedCornerShape(8.dp))
                )
            }

            if (state.monitoringConfig.focusMagnification) {
                Text(
                    text = "2x FOCUS MAG",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpticalCyan,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xBB090B10), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            if (state.countdownSeconds > 0) {
                Text(
                    text = "${state.countdownSeconds}",
                    style = MaterialTheme.typography.displaySmall,
                    color = CinemaAmber,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xAA090B10), CircleShape)
                        .padding(24.dp)
                )
            }
        }

        // Screen Dimming during active recording (power saving)
        if (prefs.screenDimmingEnabled && state.telemetry.isRecording && !dimOverrideWake) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .clickable { dimOverrideWake = true }
            ) {
                Text(
                    text = "REC DIMMED • ${state.telemetry.embeddedTimecode} (Tap to wake)",
                    style = MaterialTheme.typography.labelMedium,
                    color = TallyCrimson,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xCC090B10), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // HUD Hidden Minimal Floating Controls
        if (state.hudHidden) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.telemetry.isRecording) {
                    Surface(color = TallyCrimsonContainer, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = "REC ${state.telemetry.embeddedTimecode}",
                            style = MaterialTheme.typography.labelMedium,
                            color = TallyCrimson,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                FilledTonalButton(
                    onClick = { viewModel.setHudHidden(false) },
                    modifier = Modifier.testTag("show_hud_button")
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = stringResource(R.string.hud_show), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.hud_show))
                }
            }
        } else {
            // 2. Top Status HUD
            TopStatusHudBar(
                state = state,
                rtmpLive = rtmpState.status == RtmpStreamStatus.LIVE,
                onToggleUiMode = {
                    val next = if (state.uiMode == UiMode.PRO_CINEMA) UiMode.SIMPLE else UiMode.PRO_CINEMA
                    viewModel.setUiMode(next)
                },
                onHideHud = { viewModel.setHudHidden(true) },
                onOpenCompatibility = onNavigateCompatibility,
                onOpenSettings = onNavigateSettings,
                onOpenCaptureConfig = {
                    activeSheet = if (state.shootingMode.isVideoBased) ActiveControlSheet.VIDEO_PRO else ActiveControlSheet.PHOTO_PRO
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            // 3. Pro Mode Scopes Dock + Right Tool Rail
            if (state.uiMode == UiMode.PRO_CINEMA) {
                val dockAlign = when (state.monitoringConfig.scopeDock) {
                    ScopeDockPosition.TOP_LEFT -> if (isLandscape) Alignment.CenterStart else Alignment.TopStart
                    ScopeDockPosition.BOTTOM_LEFT -> Alignment.BottomStart
                    ScopeDockPosition.TOP_RIGHT -> Alignment.TopEnd
                }
                ScopesDockPanel(
                    frameData = frameData,
                    config = state.monitoringConfig,
                    telemetry = state.telemetry,
                    modifier = Modifier
                        .align(dockAlign)
                        .padding(
                            start = if (state.monitoringConfig.scopeDock != ScopeDockPosition.TOP_RIGHT) 8.dp else 0.dp,
                            end = if (state.monitoringConfig.scopeDock == ScopeDockPosition.TOP_RIGHT) 68.dp else 0.dp,
                            top = if (state.monitoringConfig.scopeDock != ScopeDockPosition.BOTTOM_LEFT && !isLandscape) 56.dp else 0.dp,
                            bottom = if (state.monitoringConfig.scopeDock == ScopeDockPosition.BOTTOM_LEFT) 186.dp else 0.dp
                        )
                )

                ProRightToolRail(
                    activeSheet = activeSheet,
                    lutEnabled = state.colorGrading.lutEnabled,
                    smartTrackEnabled = state.smartTrackingConfig.enabled,
                    isStreaming = rtmpState.status == RtmpStreamStatus.LIVE || remoteState.isHostRunning || remoteState.peerConnected,
                    onSelectSheet = { sheet ->
                        activeSheet = if (activeSheet == sheet) ActiveControlSheet.NONE else sheet
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 8.dp)
                )
            }

            // 4. Status / Recovery / Panorama Banner
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 54.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.pendingRecovery?.let { rec ->
                    Surface(
                        color = TallyCrimsonContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, TallyCrimson, RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Interrupted recording (${rec.displayName}) detected",
                                style = MaterialTheme.typography.bodySmall,
                                color = TungstenWhite
                            )
                            TextButton(onClick = { viewModel.dismissRecovery(rec) }) {
                                Text("Dismiss", color = CinemaAmber)
                            }
                        }
                    }
                }

                state.statusBanner?.let { msg ->
                    LaunchedEffect(msg) {
                        kotlinx.coroutines.delay(3500L)
                        viewModel.clearBanner()
                    }
                    Surface(
                        color = Color(0xDD121620),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, CinemaAmber, RoundedCornerShape(8.dp))
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = TungstenWhite,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                if (state.smartTrackingConfig.enabled && state.trackedSubject.lostAlertActive) {
                    Surface(
                        color = TallyCrimsonContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, TallyCrimson, RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Tracking Lost — Tap new subject or Reset",
                                style = MaterialTheme.typography.labelMedium,
                                color = TungstenWhite
                            )
                            TextButton(onClick = viewModel::resetSmartTrackingFraming) {
                                Text("Reset", color = CinemaAmber)
                            }
                            TextButton(onClick = viewModel::unlockSmartTrackingSubject) {
                                Text("Clear", color = OpticalCyan)
                            }
                        }
                    }
                }

                if (state.panoramaFrameCount > 0) {
                    Surface(color = CinemaCarbon, shape = RoundedCornerShape(10.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Panorama: ${state.panoramaFrameCount} frames", style = MaterialTheme.typography.labelMedium)
                            Button(onClick = { viewModel.finishPanorama() }) {
                                Text("Stitch & Save")
                            }
                        }
                    }
                }
            }

            // 5. Bottom Cinema Deck (F-Keys + AI Chip, Telemetry Strip, Lenses + Zoom, Modes, Shutter/Record)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                AnimatedVisibility(visible = activeSheet != ActiveControlSheet.NONE) {
                    when (activeSheet) {
                        ActiveControlSheet.MANUAL_DSLR -> ManualDslrSheet(
                            state = state,
                            onUpdateManual = viewModel::updateManualSettings,
                            onUpdateMonitoring = viewModel::updateMonitoringConfig,
                            onRunRackFocus = viewModel::runRackFocus,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.VIDEO_PRO -> VideoProSheet(
                            state = state,
                            onUpdateVideo = viewModel::updateVideoConfig,
                            onUpdatePortrait = viewModel::updatePortraitConfig,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.PHOTO_PRO -> PhotoProSheet(
                            state = state,
                            onUpdatePhoto = viewModel::updatePhotoConfig,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.SCOPES -> ScopesConfigSheet(
                            config = state.monitoringConfig,
                            onUpdate = viewModel::updateMonitoringConfig,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.LUTS_COLOR -> LutAndColorSheet(
                            state = state,
                            onUpdateGrading = viewModel::updateColorGrading,
                            onImportCubeLut = { cubeLutPicker.launch(arrayOf("*/*")) },
                            onExportCubeLut = { cubeLutExporter.launch("CinePro_LUT.cube") },
                            onDeleteCustomLut = viewModel::deleteCustomLut,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.AUDIO_PRO -> AudioProSheet(
                            state = state,
                            audioInputs = audioInputs,
                            headphoneConnected = headphoneConnected,
                            onUpdateAudio = viewModel::updateAudioConfig,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.PRESETS -> PresetsManagerSheet(
                            presets = state.presets,
                            onApply = {
                                viewModel.applyPreset(it)
                                activeSheet = ActiveControlSheet.NONE
                            },
                            onSaveNew = viewModel::saveCurrentAsPreset,
                            onRename = viewModel::renamePreset,
                            onDuplicate = viewModel::duplicatePreset,
                            onDelete = viewModel::deletePreset,
                            onExportJson = {
                                val jsonStr = viewModel.exportPresetsJson()
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_TEXT, jsonStr)
                                    putExtra(Intent.EXTRA_SUBJECT, "CinePro Presets Export")
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Export CinePro Presets"))
                            },
                            onImportJson = { presetImportPicker.launch(arrayOf("application/json", "text/*")) },
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.STREAM_REMOTE -> LiveStreamAndRemoteSheet(
                            rtmpState = rtmpState,
                            maskedSavedKey = container.rtmpEngine.getMaskedSavedKey(),
                            streamProfiles = streamProfiles,
                            remoteState = remoteState,
                            onStartRtmp = viewModel::startRtmpStream,
                            onStopRtmp = viewModel::stopRtmpStream,
                            onSaveStreamProfile = viewModel::saveStreamProfile,
                            onStartRemoteHost = viewModel::startRemoteHost,
                            onStopRemoteHost = viewModel::stopRemoteHost,
                            onConnectRemotePeer = viewModel::connectRemotePeer,
                            onSendRemoteCommand = viewModel::sendRemotePeerCommand,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.AI_ASSIST -> AiAssistSheet(
                            insight = state.telemetry.aiInsight,
                            onApplyEv = viewModel::applyAiExposureSuggestion,
                            onApplyKelvin = viewModel::applyAiWhiteBalanceSuggestion,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.SMART_TRACKING -> SmartObjectLockSheet(
                            state = state,
                            onUpdateTracking = viewModel::updateSmartTracking,
                            onResetFraming = viewModel::resetSmartTrackingFraming,
                            onUnlockSubject = viewModel::unlockSmartTrackingSubject,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.NONE -> Unit
                    }
                }

                if (activeSheet == ActiveControlSheet.NONE) {
                    BottomControlDeck(
                        state = state,
                        f1Action = prefs.f1Action,
                        f2Action = prefs.f2Action,
                        f3Action = prefs.f3Action,
                        onRunFunctionKey = viewModel::executeFunctionKey,
                        onToggleSmartTrack = {
                            viewModel.updateSmartTracking { it.copy(enabled = !it.enabled) }
                        },
                        onApplyAiEv = viewModel::applyAiExposureSuggestion,
                        onSelectLens = viewModel::selectLens,
                        onFlipCamera = viewModel::flipFrontRear,
                        onZoomChange = { z -> viewModel.updateManualSettings { it.copy(zoomRatio = z) } },
                        onToggleFlash = {
                            viewModel.updateManualSettings { m ->
                                val next = when (m.flashMode) {
                                    FlashControlMode.OFF -> FlashControlMode.AUTO
                                    FlashControlMode.AUTO -> FlashControlMode.ON
                                    FlashControlMode.ON -> FlashControlMode.TORCH
                                    FlashControlMode.TORCH -> FlashControlMode.OFF
                                }
                                m.copy(flashMode = next)
                            }
                        },
                        onSelectMode = viewModel::setShootingMode,
                        onOpenManual = { activeSheet = ActiveControlSheet.MANUAL_DSLR },
                        onTriggerPrimary = {
                            if (state.shootingMode.isVideoBased || state.audioConfig.audioOnlyMode) {
                                viewModel.toggleRecording()
                            } else {
                                viewModel.capturePhotoOrPanorama()
                            }
                        },
                        onOpenGallery = onNavigateGallery
                    )
                }
            }
        }
    }
}

@Composable
private fun TopStatusHudBar(
    state: CameraUiState,
    rtmpLive: Boolean,
    onToggleUiMode: () -> Unit,
    onHideHud: () -> Unit,
    onOpenCompatibility: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCaptureConfig: () -> Unit,
    modifier: Modifier = Modifier
) {
    val t = state.telemetry
    val storageGb = t.availableStorageBytes / (1024.0 * 1024.0 * 1024.0)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC0D1119))
            .border(1.dp, CinemaBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left: Tally + Timecode + Format badge + Proxy/Live indicators
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (t.isRecording) TallyCrimson else SteelMuted)
                )
                Text(
                    text = if (t.isRecording) t.embeddedTimecode else formatDuration(t.recordingDurationMs),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (t.isRecording) TallyCrimson else TungstenWhite
                )
            }

            Surface(
                color = CinemaSlate,
                shape = RoundedCornerShape(6.dp),
                onClick = onOpenCaptureConfig,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                val badgeText = if (state.shootingMode.isVideoBased) {
                    "${state.videoConfig.resolution.label} ${state.videoConfig.targetFps}p"
                } else {
                    state.photoConfig.format.label
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = CinemaAmber,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            if (state.videoConfig.proxyRecordingEnabled) {
                Text(
                    text = "PXY",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan,
                    modifier = Modifier
                        .background(CinemaSlate, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            if (rtmpLive) {
                Text(
                    text = "LIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .background(TallyCrimson, RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }

        // Center: Battery, Storage, Thermal Warning
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${t.batteryPercent}%",
                style = MaterialTheme.typography.labelMedium,
                color = if (t.batteryPercent <= 15) TallyCrimson else ScopeEmerald
            )
            Text(
                text = String.format("%.1fGB", storageGb),
                style = MaterialTheme.typography.labelMedium,
                color = if (storageGb < 0.25) TallyCrimson else MistGrey
            )
            if (t.isThermalWarning) {
                Text(
                    text = "TEMP!",
                    style = MaterialTheme.typography.labelSmall,
                    color = TallyCrimson,
                    modifier = Modifier
                        .background(TallyCrimsonContainer, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }

        // Right: Simple/Pro toggle + Hide HUD + Hardware Report + Settings
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = if (state.uiMode == UiMode.PRO_CINEMA) CinemaAmberContainer else CinemaSlate,
                shape = RoundedCornerShape(6.dp),
                onClick = onToggleUiMode,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("ui_mode_toggle")
            ) {
                Text(
                    text = if (state.uiMode == UiMode.PRO_CINEMA) stringResource(R.string.mode_pro) else stringResource(R.string.mode_simple),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.uiMode == UiMode.PRO_CINEMA) CinemaAmber else TungstenWhite,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            IconButton(onClick = onHideHud, modifier = Modifier.testTag("hide_hud_button")) {
                Icon(Icons.Default.VisibilityOff, contentDescription = stringResource(R.string.hud_hide), tint = MistGrey)
            }
            IconButton(onClick = onOpenCompatibility, modifier = Modifier.testTag("compatibility_button")) {
                Icon(Icons.Default.Memory, contentDescription = "Hardware Compatibility", tint = OpticalCyan)
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("settings_button")) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = TungstenWhite)
            }
        }
    }
}

@Composable
private fun ProRightToolRail(
    activeSheet: ActiveControlSheet,
    lutEnabled: Boolean,
    smartTrackEnabled: Boolean,
    isStreaming: Boolean,
    onSelectSheet: (ActiveControlSheet) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xCC0D1119))
            .border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RailIcon(
            icon = Icons.Default.CenterFocusStrong,
            label = "Track",
            selected = activeSheet == ActiveControlSheet.SMART_TRACKING || smartTrackEnabled,
            onClick = { onSelectSheet(ActiveControlSheet.SMART_TRACKING) }
        )
        RailIcon(
            icon = Icons.Default.Tune,
            label = "Manual",
            selected = activeSheet == ActiveControlSheet.MANUAL_DSLR,
            onClick = { onSelectSheet(ActiveControlSheet.MANUAL_DSLR) }
        )
        RailIcon(
            icon = Icons.Default.BarChart,
            label = "Scopes",
            selected = activeSheet == ActiveControlSheet.SCOPES,
            onClick = { onSelectSheet(ActiveControlSheet.SCOPES) }
        )
        RailIcon(
            icon = Icons.Default.ColorLens,
            label = "LUT",
            selected = activeSheet == ActiveControlSheet.LUTS_COLOR || lutEnabled,
            onClick = { onSelectSheet(ActiveControlSheet.LUTS_COLOR) }
        )
        RailIcon(
            icon = Icons.Default.Mic,
            label = "Audio",
            selected = activeSheet == ActiveControlSheet.AUDIO_PRO,
            onClick = { onSelectSheet(ActiveControlSheet.AUDIO_PRO) }
        )
        RailIcon(
            icon = Icons.Default.Sensors,
            label = "Live",
            selected = activeSheet == ActiveControlSheet.STREAM_REMOTE || isStreaming,
            onClick = { onSelectSheet(ActiveControlSheet.STREAM_REMOTE) }
        )
        RailIcon(
            icon = Icons.Default.AutoAwesome,
            label = "AI",
            selected = activeSheet == ActiveControlSheet.AI_ASSIST,
            onClick = { onSelectSheet(ActiveControlSheet.AI_ASSIST) }
        )
        RailIcon(
            icon = Icons.Default.Bookmarks,
            label = "Preset",
            selected = activeSheet == ActiveControlSheet.PRESETS,
            onClick = { onSelectSheet(ActiveControlSheet.PRESETS) }
        )
    }
}

@Composable
private fun RailIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) CinemaAmber else MistGrey,
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) CinemaAmber else SteelMuted
            )
        }
    }
}

@Composable
private fun BottomControlDeck(
    state: CameraUiState,
    f1Action: FunctionKeyAction,
    f2Action: FunctionKeyAction,
    f3Action: FunctionKeyAction,
    onRunFunctionKey: (FunctionKeyAction) -> Unit,
    onToggleSmartTrack: () -> Unit,
    onApplyAiEv: () -> Unit,
    onSelectLens: (CameraHardwareProfile) -> Unit,
    onFlipCamera: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onToggleFlash: () -> Unit,
    onSelectMode: (ShootingMode) -> Unit,
    onOpenManual: () -> Unit,
    onTriggerPrimary: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val profile = state.activeProfile
    val t = state.telemetry
    val manual = state.manualSettings

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xD9090B10))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Pro Function Keys (F1 / F2 / F3) + Smart Track Pill + AI Quick Suggestion
        if (state.uiMode == UiMode.PRO_CINEMA) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (state.smartTrackingConfig.enabled) ScopeEmerald.copy(alpha = 0.22f) else CinemaSlate,
                    shape = RoundedCornerShape(10.dp),
                    onClick = onToggleSmartTrack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("smart_track_quick_pill")
                ) {
                    Text(
                        text = if (state.smartTrackingConfig.enabled) "TRACK: ON" else "TRACK: OFF",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.smartTrackingConfig.enabled) ScopeEmerald else MistGrey,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                FunctionQuickPill("F1: ${f1Action.label}", onClick = { onRunFunctionKey(f1Action) })
                FunctionQuickPill("F2: ${f2Action.label}", onClick = { onRunFunctionKey(f2Action) })
                FunctionQuickPill("F3: ${f3Action.label}", onClick = { onRunFunctionKey(f3Action) })
                if (abs(t.aiInsight.suggestedEvDelta) >= 0.3f) {
                    Surface(
                        color = OpticalCyan.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        onClick = onApplyAiEv,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = "AI ${String.format("%+.1f EV", t.aiInsight.suggestedEvDelta)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = OpticalCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Pro Telemetry Readout Strip (ISO / Shutter / Aperture / WB / Focus) with requested vs actual delta awareness
            val isoDisplay = when {
                t.requestedIso != null && t.currentIso != null && abs(t.requestedIso - t.currentIso) > 25 ->
                    "${t.requestedIso}→${t.currentIso}"
                manual.iso != null -> manual.iso.toString()
                else -> "A:${t.currentIso ?: "--"}"
            }
            val shutterDisplay = when {
                t.requestedShutterNs != null && t.currentShutterNs != null &&
                    abs(t.requestedShutterNs - t.currentShutterNs) > (t.requestedShutterNs * 0.15) ->
                    "${ShutterPresets.formatShutter(t.requestedShutterNs)}→${ShutterPresets.formatShutter(t.currentShutterNs)}"
                else -> ShutterPresets.formatShutter(manual.shutterSpeedNs ?: t.currentShutterNs)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CinemaCarbon)
                    .clickable(onClick = onOpenManual)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryChip("ISO", isoDisplay, manual.iso != null)
                TelemetryChip("SHUTTER", shutterDisplay, manual.shutterSpeedNs != null)
                TelemetryChip("F-STOP", "f/${manual.aperture ?: profile?.lens?.maxAperture ?: 1.8f}", false)
                TelemetryChip(
                    "WB",
                    if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) "${manual.kelvinTemp}K" else manual.whiteBalanceMode.label,
                    manual.whiteBalanceMode != WhiteBalanceMode.AUTO
                )
                TelemetryChip("FOCUS", t.focusStateLabel, manual.focusMode == FocusMode.MANUAL)
            }
        }

        // Lens Switcher + Smooth Zoom Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val rearOrFront = state.profiles.filter { it.lens.isFront == (profile?.lens?.isFront ?: false) }
                rearOrFront.forEach { lensProf ->
                    val selected = lensProf.lens.cameraId == profile?.lens?.cameraId &&
                        lensProf.lens.physicalCameraId == profile?.lens?.physicalCameraId
                    Surface(
                        color = if (selected) CinemaAmber else CinemaSlate,
                        shape = RoundedCornerShape(16.dp),
                        onClick = { onSelectLens(lensProf) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = lensProf.lens.displayFactor,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Color.Black else TungstenWhite,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (profile != null && profile.zoomRange.endInclusive > profile.zoomRange.start) {
                Slider(
                    value = manual.zoomRatio.coerceIn(profile.zoomRange.start, profile.zoomRange.endInclusive),
                    onValueChange = onZoomChange,
                    valueRange = profile.zoomRange.start..profile.zoomRange.endInclusive.coerceAtMost(10f),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = String.format("%.1fx", manual.zoomRatio),
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan
                )
            }
        }

        // Shooting Mode Carousel
        val visibleModes = if (state.uiMode == UiMode.SIMPLE) {
            listOf(ShootingMode.AUTO, ShootingMode.PRO_PHOTO, ShootingMode.PRO_VIDEO, ShootingMode.PORTRAIT, ShootingMode.NIGHT)
        } else {
            ShootingMode.entries
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            visibleModes.forEach { mode ->
                val selected = state.shootingMode == mode
                Surface(
                    color = if (selected) CinemaAmberContainer else Color.Transparent,
                    shape = RoundedCornerShape(14.dp),
                    onClick = { onSelectMode(mode) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(
                        text = mode.shortCode,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) CinemaAmber else MistGrey,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Primary Action Row: Gallery Thumbnail | Flash | Record/Shutter Trigger | Tier | Flip Camera
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = CinemaSlate,
                onClick = onOpenGallery,
                modifier = Modifier
                    .size(48.dp)
                    .border(1.dp, CinemaBorder, RoundedCornerShape(10.dp))
                    .testTag("gallery_button")
            ) {
                if (state.lastCapturedUri != null) {
                    AsyncImage(
                        model = state.lastCapturedUri,
                        contentDescription = "Open Media Gallery",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Media Gallery", tint = TungstenWhite)
                    }
                }
            }

            IconButton(
                onClick = onToggleFlash,
                enabled = profile?.hasFlash == true
            ) {
                val flashIcon = when (manual.flashMode) {
                    FlashControlMode.OFF -> Icons.Default.FlashOff
                    FlashControlMode.AUTO -> Icons.Default.FlashAuto
                    FlashControlMode.ON -> Icons.Default.FlashOn
                    FlashControlMode.TORCH -> Icons.Default.Highlight
                }
                Icon(
                    imageVector = flashIcon,
                    contentDescription = "Flash mode ${manual.flashMode.label}",
                    tint = if (manual.flashMode != FlashControlMode.OFF) CinemaAmber else MistGrey
                )
            }

            val isVideoTrigger = state.shootingMode.isVideoBased || state.audioConfig.audioOnlyMode
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .border(3.dp, if (isVideoTrigger) TallyCrimson else TungstenWhite, CircleShape)
                    .clickable(onClick = onTriggerPrimary)
                    .testTag("primary_capture_button")
            ) {
                if (isVideoTrigger) {
                    Box(
                        modifier = Modifier
                            .size(if (t.isRecording) 26.dp else 54.dp)
                            .clip(if (t.isRecording) RoundedCornerShape(6.dp) else CircleShape)
                            .background(TallyCrimson)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(TungstenWhite)
                    )
                }
            }

            Surface(
                color = CinemaSlate,
                shape = RoundedCornerShape(8.dp),
                onClick = onOpenManual,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                val tierNum = profile?.compatibilityTier?.levelNumber ?: 1
                Text(
                    text = "L$tierNum",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpticalCyan,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            IconButton(
                onClick = onFlipCamera,
                modifier = Modifier.testTag("flip_camera_button")
            ) {
                Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Front/Rear Camera", tint = TungstenWhite)
            }
        }
    }
}

@Composable
private fun FunctionQuickPill(label: String, onClick: () -> Unit) {
    Surface(
        color = CinemaSlate,
        shape = RoundedCornerShape(10.dp),
        onClick = onClick,
        modifier = Modifier.minimumInteractiveComponentSize()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = CinemaAmber,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun TelemetryChip(label: String, value: String, isManual: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = SteelMuted)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (isManual) CinemaAmber else TungstenWhite
        )
    }
}

@Composable
private fun CameraPermissionGate(
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaObsidian)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
            modifier = Modifier
                .widthIn(max = 460.dp)
                .border(1.dp, CinemaBorder, RoundedCornerShape(16.dp))
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = CinemaAmber,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = stringResource(R.string.perm_camera_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = TungstenWhite
                )
                Text(
                    text = stringResource(R.string.perm_camera_rationale),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MistGrey
                )
                Text(
                    text = stringResource(R.string.perm_mic_rationale),
                    style = MaterialTheme.typography.bodySmall,
                    color = SteelMuted
                )
                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("grant_camera_permission_btn")
                ) {
                    Text(stringResource(R.string.grant_permission))
                }
                TextButton(onClick = onOpenAppSettings) {
                    Text(stringResource(R.string.open_settings))
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return String.format("%02d:%02d:%02d", h, m, s)
}

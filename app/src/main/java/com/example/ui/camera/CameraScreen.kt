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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import com.example.ui.components.*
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
                trackedSubject = state.trackedSubject,
                slateConfig = state.slateConfig,
                isSlateOverlayVisible = state.isSlateOverlayVisible,
                fps = state.videoConfig.targetFps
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
                        .border(2.dp, CinemaAmber, RoundedCornerShape(6.dp))
                )
            }

            if (state.monitoringConfig.focusMagnification) {
                Text(
                    text = "2X FOCUS MAG",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpticalCyan,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color(0xCC07090E), RoundedCornerShape(4.dp))
                        .border(0.8.dp, OpticalCyan.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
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
            // 2. Top Machined Broadcast Telemetry Header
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
                onOpenSlate = {
                    activeSheet = if (activeSheet == ActiveControlSheet.SLATE_PROD) ActiveControlSheet.NONE else ActiveControlSheet.SLATE_PROD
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
                            top = if (state.monitoringConfig.scopeDock != ScopeDockPosition.BOTTOM_LEFT && !isLandscape) 86.dp else 0.dp,
                            bottom = if (state.monitoringConfig.scopeDock == ScopeDockPosition.BOTTOM_LEFT) 220.dp else 0.dp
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
                    .padding(top = 84.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.pendingRecovery?.let { rec ->
                    Surface(
                        color = TallyCrimsonContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, TallyCrimson, RoundedCornerShape(8.dp))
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
                        color = Color(0xE80A0E16),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.border(1.dp, CinemaAmber, RoundedCornerShape(6.dp))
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
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, TallyCrimson, RoundedCornerShape(8.dp))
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
                    Surface(color = CinemaCarbon, shape = RoundedCornerShape(8.dp)) {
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

            // 5. Bottom Cinema Hardware Deck + Active Sheet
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
                            onRunRackFocusCue = viewModel::runRackFocusCue,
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
                            onPlayCalibrationTone = viewModel::playAudioCalibrationTone,
                            onClose = { activeSheet = ActiveControlSheet.NONE }
                        )
                        ActiveControlSheet.SLATE_PROD -> SlateProductionSheet(
                            slate = state.slateConfig,
                            onUpdateSlate = viewModel::updateSlateConfig,
                            onIncrementTake = viewModel::incrementSlateTake,
                            onPlaySyncBeep = viewModel::playAudioCalibrationTone,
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
                        onUpdateManual = viewModel::updateManualSettings,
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
                        onOpenVideoConfig = { activeSheet = ActiveControlSheet.VIDEO_PRO },
                        onOpenSlate = { activeSheet = ActiveControlSheet.SLATE_PROD },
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
    onOpenSlate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val t = state.telemetry
    val storageGb = t.availableStorageBytes / (1024.0 * 1024.0 * 1024.0)
    val remSec = ShutterPresets.estimateRemainingRecordSeconds(
        availableBytes = t.availableStorageBytes,
        bitrateMbps = state.videoConfig.bitrateMbps
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xEB131823), Color(0xF507090E))
                )
            )
            .border(0.9.dp, Color(0xFF2B3549), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        // Primary Row: Tally + Timecode + Format Badge + Quick System Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
            ) {
                // Tally LED + Timecode
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (t.isRecording) TallyCrimsonContainer else Color(0xFF0A0D14))
                        .border(0.8.dp, if (t.isRecording) TallyCrimson else Color(0xFF252F42), RoundedCornerShape(5.dp))
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (t.isRecording) TallyCrimson else SteelMuted)
                    )
                    Text(
                        text = if (t.isRecording) t.embeddedTimecode else formatDuration(t.recordingDurationMs),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (t.isRecording) TallyCrimson else TungstenWhite
                    )
                }

                // Resolution / Photo Format Selector Pill
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF141A26))
                        .border(0.8.dp, CinemaAmber.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                        .clickable(onClick = onOpenCaptureConfig)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    val badgeText = if (state.shootingMode.isVideoBased) {
                        "${state.videoConfig.resolution.label} ${state.videoConfig.targetFps}p"
                    } else {
                        state.photoConfig.format.label
                    }
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = CinemaAmber
                    )
                }

                if (rtmpLive) {
                    Text(
                        text = "LIVE",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier
                            .background(TallyCrimson, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 3.dp)
                    )
                }
            }

            // Right System Controls
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (state.uiMode == UiMode.PRO_CINEMA) CinemaAmber.copy(alpha = 0.2f) else Color(0xFF141A26))
                        .border(
                            width = 0.8.dp,
                            color = if (state.uiMode == UiMode.PRO_CINEMA) CinemaAmber else Color(0xFF2B3549),
                            shape = RoundedCornerShape(5.dp)
                        )
                        .clickable(onClick = onToggleUiMode)
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .testTag("ui_mode_toggle")
                ) {
                    Text(
                        text = if (state.uiMode == UiMode.PRO_CINEMA) stringResource(R.string.mode_pro) else stringResource(R.string.mode_simple),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (state.uiMode == UiMode.PRO_CINEMA) CinemaAmber else TungstenWhite
                    )
                }
                IconButton(onClick = onHideHud, modifier = Modifier.testTag("hide_hud_button")) {
                    Icon(Icons.Default.VisibilityOff, contentDescription = stringResource(R.string.hud_hide), tint = MistGrey, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onOpenCompatibility, modifier = Modifier.testTag("compatibility_button")) {
                    Icon(Icons.Default.Memory, contentDescription = "Hardware Compatibility", tint = OpticalCyan, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("settings_button")) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings", tint = TungstenWhite, modifier = Modifier.size(19.dp))
                }
            }
        }

        // Secondary Telemetry Strip: Slate Tag + LED Audio VU + Remaining Time + Battery + Storage
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF0A0E16))
                    .border(0.7.dp, Color(0xFF2B3549), RoundedCornerShape(4.dp))
                    .clickable(onClick = onOpenSlate)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = state.slateConfig.formattedTag,
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan
                )
            }

            CinemaLedVuStrip(leftDb = t.audioLeftDb, rightDb = t.audioRightDb)

            Text(
                text = "REM ${ShutterPresets.formatRemainingTime(remSec)}",
                style = MaterialTheme.typography.labelSmall,
                color = if (remSec < 120L) TallyCrimson else MistGrey
            )
            Text(
                text = String.format("%.1fGB", storageGb),
                style = MaterialTheme.typography.labelSmall,
                color = if (storageGb < 0.25) TallyCrimson else SteelMuted
            )
            Text(
                text = "BAT ${t.batteryPercent}%",
                style = MaterialTheme.typography.labelSmall,
                color = if (t.batteryPercent <= 15) TallyCrimson else ScopeEmerald
            )
            if (state.manualSettings.awbLocked) {
                Text(
                    text = "AWB-L",
                    style = MaterialTheme.typography.labelSmall,
                    color = TallyCrimson,
                    modifier = Modifier
                        .background(TallyCrimsonContainer, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (state.manualSettings.noiseReductionMode != HardwareNoiseReductionMode.AUTO) {
                Text(
                    text = "NR:${state.manualSettings.noiseReductionMode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan,
                    modifier = Modifier
                        .background(Color(0xFF141A26), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (state.manualSettings.edgeMode != HardwareEdgeMode.AUTO) {
                Text(
                    text = "EDGE:${state.manualSettings.edgeMode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = CinemaAmber,
                    modifier = Modifier
                        .background(Color(0xFF141A26), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (state.manualSettings.toneCurveMode != HardwareToneCurveMode.STANDARD) {
                Text(
                    text = state.manualSettings.toneCurveMode.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = ScopeEmerald,
                    modifier = Modifier
                        .background(Color(0xFF141A26), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (state.videoConfig.proxyRecordingEnabled) {
                Text(
                    text = "PXY",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan,
                    modifier = Modifier
                        .background(Color(0xFF141A26), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (t.isThermalWarning) {
                Text(
                    text = "TEMP!",
                    style = MaterialTheme.typography.labelSmall,
                    color = TallyCrimson,
                    modifier = Modifier
                        .background(TallyCrimsonContainer, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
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
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xEB131823), Color(0xF507090E))
                )
            )
            .border(0.8.dp, Color(0xFF2B3549), RoundedCornerShape(10.dp))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RailIcon(
            icon = Icons.Default.MovieCreation,
            label = "Slate",
            selected = activeSheet == ActiveControlSheet.SLATE_PROD,
            onClick = { onSelectSheet(ActiveControlSheet.SLATE_PROD) }
        )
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
                modifier = Modifier.size(18.dp)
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
    onUpdateManual: ((ManualCameraSettings) -> ManualCameraSettings) -> Unit,
    onToggleFlash: () -> Unit,
    onSelectMode: (ShootingMode) -> Unit,
    onOpenManual: () -> Unit,
    onOpenVideoConfig: () -> Unit,
    onOpenSlate: () -> Unit,
    onTriggerPrimary: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val profile = state.activeProfile
    val t = state.telemetry
    val manual = state.manualSettings
    var quickScrubParam by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xEB121722), Color(0xFA06080D))
                )
            )
            .border(0.8.dp, Color(0xFF2B3549), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (state.uiMode == UiMode.PRO_CINEMA) {
            // 1. Hardware Tactile F-Keys + Smart Track + AI Quick Suggestion
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CinemaHardwareButton(
                    label = if (state.smartTrackingConfig.enabled) "TRACK: ON" else "TRACK: OFF",
                    selected = state.smartTrackingConfig.enabled,
                    accentColor = ScopeEmerald,
                    onClick = onToggleSmartTrack,
                    modifier = Modifier.testTag("smart_track_quick_pill")
                )
                CinemaHardwareButton(
                    label = "F1 ${f1Action.label}",
                    selected = false,
                    accentColor = CinemaAmber,
                    onClick = { onRunFunctionKey(f1Action) }
                )
                CinemaHardwareButton(
                    label = "F2 ${f2Action.label}",
                    selected = false,
                    accentColor = CinemaAmber,
                    onClick = { onRunFunctionKey(f2Action) }
                )
                CinemaHardwareButton(
                    label = "F3 ${f3Action.label}",
                    selected = false,
                    accentColor = CinemaAmber,
                    onClick = { onRunFunctionKey(f3Action) }
                )
                if (abs(t.aiInsight.suggestedEvDelta) >= 0.3f) {
                    CinemaHardwareButton(
                        label = "AI ${String.format("%+.1f EV", t.aiInsight.suggestedEvDelta)}",
                        selected = true,
                        accentColor = OpticalCyan,
                        onClick = onApplyAiEv
                    )
                }
            }

            // 2. Inline Quick Vernier Scrubber Drawer (opens above HUD telemetry cells when tapped)
            AnimatedVisibility(visible = quickScrubParam != null) {
                CinemaMachinedContainer(accentColor = CinemaAmber.copy(alpha = 0.8f)) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "QUICK ${quickScrubParam ?: ""} ADJUST",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = CinemaAmber
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CinemaHardwareButton(
                                    label = "AUTO",
                                    selected = false,
                                    accentColor = OpticalCyan,
                                    onClick = {
                                        when (quickScrubParam) {
                                            "ISO" -> onUpdateManual { it.copy(iso = null) }
                                            "SHUTTER" -> onUpdateManual { it.copy(shutterSpeedNs = null, shutterAngleDeg = null) }
                                            "WB" -> onUpdateManual { it.copy(whiteBalanceMode = WhiteBalanceMode.AUTO) }
                                            "FOCUS" -> onUpdateManual { it.copy(focusMode = FocusMode.CONTINUOUS_AF) }
                                        }
                                    }
                                )
                                CinemaHardwareButton(
                                    label = "FULL",
                                    selected = false,
                                    accentColor = ScopeEmerald,
                                    onClick = onOpenManual
                                )
                                CinemaHardwareButton(
                                    label = "✕",
                                    selected = false,
                                    accentColor = TallyCrimson,
                                    onClick = { quickScrubParam = null }
                                )
                            }
                        }

                        when (quickScrubParam) {
                            "ISO" -> {
                                val minIso = profile?.minIso ?: 100
                                val maxIso = profile?.maxIso ?: 3200
                                CinemaVernierRuler(
                                    label = "ISO GAIN",
                                    displayValue = manual.iso?.let { "ISO $it" } ?: "AUTO (${t.currentIso ?: "--"})",
                                    value = (manual.iso ?: t.currentIso ?: minIso).toFloat().coerceIn(minIso.toFloat(), maxIso.toFloat()),
                                    valueRange = minIso.toFloat()..maxIso.toFloat(),
                                    onValueChange = { v -> onUpdateManual { it.copy(iso = v.roundToInt()) } }
                                )
                            }
                            "SHUTTER" -> {
                                val presets = ShutterPresets.standardShutterNs
                                val currentIdx = manual.shutterSpeedNs?.let { cur ->
                                    presets.indices.minByOrNull { abs(presets[it].second - cur) }
                                } ?: 3
                                val chosen = presets[currentIdx.coerceIn(presets.indices)]
                                val angle = ShutterPresets.calculateShutterAngleDeg(chosen.second, state.videoConfig.targetFps)
                                CinemaVernierRuler(
                                    label = "SHUTTER SPEED / ANGLE",
                                    displayValue = "${chosen.first} (${String.format("%.0f°", angle ?: 180f)})",
                                    value = currentIdx.toFloat(),
                                    valueRange = 0f..(presets.size - 1).toFloat(),
                                    onValueChange = { idxF ->
                                        val p = presets[idxF.roundToInt().coerceIn(presets.indices)]
                                        onUpdateManual { it.copy(shutterSpeedNs = p.second, shutterAngleDeg = null) }
                                    }
                                )
                            }
                            "WB" -> {
                                CinemaVernierRuler(
                                    label = "KELVIN COLOR TEMP",
                                    displayValue = if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) "${manual.kelvinTemp}K" else manual.whiteBalanceMode.label,
                                    value = manual.kelvinTemp.toFloat(),
                                    valueRange = 2200f..9500f,
                                    onValueChange = { k ->
                                        onUpdateManual { it.copy(whiteBalanceMode = WhiteBalanceMode.CUSTOM_KELVIN, kelvinTemp = k.roundToInt()) }
                                    }
                                )
                            }
                            "FOCUS" -> {
                                val maxD = (profile?.minimumFocusDistanceDiopters ?: 5.0f).coerceAtLeast(0.5f)
                                CinemaVernierRuler(
                                    label = "MANUAL FOCUS RING",
                                    displayValue = if (manual.focusMode == FocusMode.MANUAL) String.format("%.2f D", manual.focusDistanceDiopters) else t.focusStateLabel,
                                    value = manual.focusDistanceDiopters.coerceIn(0f, maxD),
                                    valueRange = 0f..maxD,
                                    accentColor = OpticalCyan,
                                    onValueChange = { d ->
                                        onUpdateManual { it.copy(focusMode = FocusMode.MANUAL, focusDistanceDiopters = d) }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 3. 6-Cell Segmented Cinema Telemetry HUD Strip (RED / Blackmagic layout)
            val isoDisplay = when {
                t.requestedIso != null && t.currentIso != null && abs(t.requestedIso - t.currentIso) > 25 ->
                    "${t.requestedIso}→${t.currentIso}"
                manual.iso != null -> manual.iso.toString()
                else -> "A:${t.currentIso ?: "--"}"
            }
            val effectiveShutterNs = manual.shutterSpeedNs ?: t.currentShutterNs
            val shutterDisplay = when {
                t.requestedShutterNs != null && t.currentShutterNs != null &&
                    abs(t.requestedShutterNs - t.currentShutterNs) > (t.requestedShutterNs * 0.15) ->
                    "${ShutterPresets.formatShutter(t.requestedShutterNs)}→${ShutterPresets.formatShutter(t.currentShutterNs)}"
                else -> ShutterPresets.formatShutter(effectiveShutterNs)
            }
            val equivAngle = ShutterPresets.calculateShutterAngleDeg(effectiveShutterNs, state.videoConfig.targetFps)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CinemaHudTelemetryCell(
                    label = "FPS",
                    value = "${state.videoConfig.targetFps}",
                    subValue = state.videoConfig.resolution.label,
                    isActive = false,
                    accentColor = OpticalCyan,
                    onClick = onOpenVideoConfig,
                    modifier = Modifier.weight(1f)
                )
                CinemaHudTelemetryCell(
                    label = "SHUTTER",
                    value = shutterDisplay,
                    subValue = equivAngle?.let { String.format("%.0f°", it) },
                    isActive = manual.shutterSpeedNs != null || quickScrubParam == "SHUTTER",
                    onClick = { quickScrubParam = if (quickScrubParam == "SHUTTER") null else "SHUTTER" },
                    modifier = Modifier.weight(1.15f)
                )
                CinemaHudTelemetryCell(
                    label = "IRIS",
                    value = "f/${manual.aperture ?: profile?.lens?.maxAperture ?: 1.8f}",
                    isActive = false,
                    onClick = onOpenManual,
                    modifier = Modifier.weight(0.9f)
                )
                CinemaHudTelemetryCell(
                    label = "ISO",
                    value = isoDisplay,
                    isActive = manual.iso != null || quickScrubParam == "ISO",
                    onClick = { quickScrubParam = if (quickScrubParam == "ISO") null else "ISO" },
                    modifier = Modifier.weight(1f)
                )
                CinemaHudTelemetryCell(
                    label = "WB",
                    value = if (manual.whiteBalanceMode == WhiteBalanceMode.CUSTOM_KELVIN) "${manual.kelvinTemp}K" else manual.whiteBalanceMode.label,
                    isActive = manual.whiteBalanceMode != WhiteBalanceMode.AUTO || quickScrubParam == "WB",
                    onClick = { quickScrubParam = if (quickScrubParam == "WB") null else "WB" },
                    modifier = Modifier.weight(1f)
                )
                CinemaHudTelemetryCell(
                    label = "FOCUS",
                    value = t.focusStateLabel,
                    isActive = manual.focusMode == FocusMode.MANUAL || quickScrubParam == "FOCUS",
                    accentColor = OpticalCyan,
                    onClick = { quickScrubParam = if (quickScrubParam == "FOCUS") null else "FOCUS" },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4. Lens Switcher + Precision Optical Zoom Fader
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
                    CinemaHardwareButton(
                        label = lensProf.lens.displayFactor,
                        selected = selected,
                        accentColor = CinemaAmber,
                        onClick = { onSelectLens(lensProf) }
                    )
                }
            }

            if (profile != null && profile.zoomRange.endInclusive > profile.zoomRange.start) {
                Box(modifier = Modifier.weight(1f)) {
                    CinemaPrecisionFader(
                        label = "OPTICAL/DIGITAL ZOOM",
                        value = manual.zoomRatio.coerceIn(profile.zoomRange.start, profile.zoomRange.endInclusive),
                        valueRange = profile.zoomRange.start..profile.zoomRange.endInclusive.coerceAtMost(10f),
                        accentColor = OpticalCyan,
                        formatValue = { String.format("%.1fx", it) },
                        onValueChange = { z -> onUpdateManual { it.copy(zoomRatio = z) } }
                    )
                }
            }
        }

        // 5. Shooting Mode Hardware Keys Carousel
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
                CinemaHardwareButton(
                    label = mode.shortCode,
                    selected = state.shootingMode == mode,
                    accentColor = CinemaAmber,
                    onClick = { onSelectMode(mode) }
                )
            }
        }

        // 6. Primary Capture Transport Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = CinemaSlate,
                onClick = onOpenGallery,
                modifier = Modifier
                    .size(48.dp)
                    .border(1.dp, Color(0xFF2B3549), RoundedCornerShape(8.dp))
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

            // Machined Dual-Bezel Shutter / Tally Trigger
            val isVideoTrigger = state.shootingMode.isVideoBased || state.audioConfig.audioOnlyMode
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0A0D14))
                    .border(2.dp, Color(0xFF394661), CircleShape)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .border(2.5.dp, if (isVideoTrigger) TallyCrimson else TungstenWhite, CircleShape)
                    .clickable(onClick = onTriggerPrimary)
                    .testTag("primary_capture_button")
            ) {
                if (isVideoTrigger) {
                    Box(
                        modifier = Modifier
                            .size(if (t.isRecording) 24.dp else 48.dp)
                            .clip(if (t.isRecording) RoundedCornerShape(5.dp) else CircleShape)
                            .background(TallyCrimson)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(TungstenWhite)
                    )
                }
            }

            CinemaHardwareButton(
                label = "L${profile?.compatibilityTier?.levelNumber ?: 1} SLATE",
                selected = false,
                accentColor = OpticalCyan,
                onClick = onOpenSlate
            )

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

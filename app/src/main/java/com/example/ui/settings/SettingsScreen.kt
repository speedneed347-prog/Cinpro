package com.example.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.CineProApplication
import com.example.CineProViewModel
import com.example.R
import com.example.cameracore.*
import com.example.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: CineProViewModel,
    onOpenCompatibilityReport: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by viewModel.appPreferences.collectAsStateWithLifecycle()
    val uploadTasks by viewModel.uploadTasks.collectAsStateWithLifecycle()
    val container = remember(context) { (context.applicationContext as CineProApplication).container }
    val settingsRepo = container.settingsRepository
    val cloudManager = container.cloudSyncManager

    var cloudUrlInput by remember(prefs.cloudEndpointUrl) { mutableStateOf(prefs.cloudEndpointUrl) }
    var cloudTokenInput by remember { mutableStateOf("") }
    var maskedToken by remember { mutableStateOf(cloudManager.getMaskedToken()) }

    val camPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val micPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Scaffold(
        containerColor = CinemaObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CinemaCarbon)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsCard("Interface, Language & Performance") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Interface Mode", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = prefs.uiMode == UiMode.SIMPLE,
                            onClick = { scope.launch { settingsRepo.setUiMode(UiMode.SIMPLE) } },
                            label = { Text(stringResource(R.string.mode_simple)) }
                        )
                        FilterChip(
                            selected = prefs.uiMode == UiMode.PRO_CINEMA,
                            onClick = { scope.launch { settingsRepo.setUiMode(UiMode.PRO_CINEMA) } },
                            label = { Text(stringResource(R.string.mode_pro)) }
                        )
                    }
                }

                Text("Language", style = MaterialTheme.typography.bodyMedium, color = MistGrey)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = prefs.language == lang,
                            onClick = { scope.launch { settingsRepo.setLanguage(lang) } },
                            label = { Text(lang.label) }
                        )
                    }
                }

                Text("Performance Profile", style = MaterialTheme.typography.bodyMedium, color = MistGrey)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PerformanceProfile.entries.forEach { prof ->
                        FilterChip(
                            selected = prefs.performanceProfile == prof,
                            onClick = { scope.launch { settingsRepo.setPerformanceProfile(prof) } },
                            label = { Text(prof.label) }
                        )
                    }
                }

                SettingsSwitchRow("Keep Screen On During Camera", prefs.keepScreenOn) {
                    scope.launch { settingsRepo.setKeepScreenOn(it) }
                }
                SettingsSwitchRow("Dim Screen During Recording", prefs.screenDimmingEnabled) {
                    scope.launch { settingsRepo.setScreenDimming(it) }
                }
                SettingsSwitchRow("Haptic Control Feedback", prefs.hapticFeedback) {
                    scope.launch { settingsRepo.setHapticFeedback(it) }
                }
                SettingsSwitchRow("Recording Start/Stop Sound Cue", prefs.recordingSoundCue) {
                    scope.launch { settingsRepo.setRecordingSoundCue(it) }
                }
            }

            SettingsCard("Custom Function Keys & Hardware Shortcuts") {
                Text("Volume Key Shortcut", style = MaterialTheme.typography.bodyMedium, color = MistGrey)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VolumeKeyShortcut.entries.forEach { sc ->
                        FilterChip(
                            selected = prefs.volumeShortcut == sc,
                            onClick = { scope.launch { settingsRepo.setVolumeShortcut(sc) } },
                            label = { Text(sc.label) }
                        )
                    }
                }

                FunctionKeySlotPicker("F1 Key", prefs.f1Action) { act ->
                    scope.launch { settingsRepo.setFunctionKey(1, act) }
                }
                FunctionKeySlotPicker("F2 Key", prefs.f2Action) { act ->
                    scope.launch { settingsRepo.setFunctionKey(2, act) }
                }
                FunctionKeySlotPicker("F3 Key", prefs.f3Action) { act ->
                    scope.launch { settingsRepo.setFunctionKey(3, act) }
                }
            }

            SettingsCard("Video, Proxy & Storage Safety") {
                SettingsSwitchRow("Record Dual 480p Proxy MP4", prefs.proxyRecordingEnabled) {
                    scope.launch { settingsRepo.setProxyRecording(it) }
                }
                SettingsSwitchRow("Background Recording Service", prefs.backgroundRecording) {
                    scope.launch { settingsRepo.setBackgroundRecording(it) }
                }
                SettingsSwitchRow("Lock Video Orientation", prefs.orientationLocked) {
                    scope.launch { settingsRepo.setOrientationLocked(it) }
                }
                SettingsSwitchRow("Thermal Warning Alerts", prefs.thermalWarningEnabled) {
                    scope.launch { settingsRepo.setThermalWarning(it) }
                }
                SettingsSwitchRow("Low-Power Scope Throttle", prefs.lowPowerAnalysisThrottle) {
                    scope.launch { settingsRepo.setLowPowerThrottle(it) }
                }
                Text("Auto-Split Video File Limit", style = MaterialTheme.typography.bodyMedium, color = MistGrey)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0 to "Off", 1024 to "1 GB", 2048 to "2 GB", 3800 to "3.8 GB").forEach { (mb, label) ->
                        FilterChip(
                            selected = prefs.autoSplitMb == mb,
                            onClick = { scope.launch { settingsRepo.setAutoSplitMb(mb) } },
                            label = { Text(label) }
                        )
                    }
                }
                Text("MediaStore Output: ${prefs.defaultSaveFolder}", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
            }

            SettingsCard("Optional Cloud & Team Sync (Disabled by Default)") {
                val cloudStatus = cloudManager.getStatus(prefs.cloudEndpointUrl, prefs.cloudUploadConsent)
                Text(
                    text = "Status: ${cloudStatus.summary}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (cloudStatus.configured && cloudStatus.consentGranted) ScopeEmerald else CinemaAmber,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CinemaSlate, RoundedCornerShape(8.dp))
                        .padding(10.dp)
                )
                OutlinedTextField(
                    value = cloudUrlInput,
                    onValueChange = { cloudUrlInput = it },
                    label = { Text("Custom HTTPS Team Endpoint (Optional)") },
                    placeholder = { Text("https://studio.example.com/ingest") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cloudTokenInput,
                    onValueChange = { cloudTokenInput = it },
                    label = { Text("Bearer Token (Keystore AES-256: $maskedToken)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (cloudTokenInput.isNotBlank()) {
                                cloudManager.saveBearerToken(cloudTokenInput)
                                maskedToken = cloudManager.getMaskedToken()
                                cloudTokenInput = ""
                            }
                            scope.launch {
                                settingsRepo.setCloudSettings(
                                    endpoint = cloudUrlInput,
                                    consent = prefs.cloudUploadConsent,
                                    wifiOnly = prefs.cloudWifiOnly,
                                    proxyOnly = prefs.cloudProxyOnly
                                )
                            }
                            viewModel.refreshVerificationReport()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save Endpoint")
                    }
                    OutlinedButton(
                        onClick = {
                            cloudUrlInput = ""
                            cloudTokenInput = ""
                            cloudManager.saveBearerToken("")
                            maskedToken = cloudManager.getMaskedToken()
                            scope.launch { settingsRepo.setCloudSettings("", consent = false, wifiOnly = true, proxyOnly = true) }
                            viewModel.refreshVerificationReport()
                        }
                    ) {
                        Text("Clear")
                    }
                }
                SettingsSwitchRow("Explicit Upload Consent", prefs.cloudUploadConsent) { consent ->
                    scope.launch {
                        settingsRepo.setCloudSettings(cloudUrlInput, consent, prefs.cloudWifiOnly, prefs.cloudProxyOnly)
                    }
                }
                SettingsSwitchRow("Upload on Wi-Fi Only", prefs.cloudWifiOnly) { wifi ->
                    scope.launch {
                        settingsRepo.setCloudSettings(cloudUrlInput, prefs.cloudUploadConsent, wifi, prefs.cloudProxyOnly)
                    }
                }
                SettingsSwitchRow("Upload 480p Proxy Files Only", prefs.cloudProxyOnly) { proxyOnly ->
                    scope.launch {
                        settingsRepo.setCloudSettings(cloudUrlInput, prefs.cloudUploadConsent, prefs.cloudWifiOnly, proxyOnly)
                    }
                }
                if (uploadTasks.isNotEmpty()) {
                    Text(
                        text = "Upload Queue: ${uploadTasks.size} task(s) • Latest: ${uploadTasks.first().status}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpticalCyan
                    )
                }
            }

            SettingsCard("Permissions & Hardware Diagnostics") {
                Text("Camera Permission: ${if (camPerm) "Granted" else "Denied"}", style = MaterialTheme.typography.bodySmall, color = if (camPerm) ScopeEmerald else TallyCrimson)
                Text("Microphone Permission: ${if (micPerm) "Granted" else "Denied"}", style = MaterialTheme.typography.bodySmall, color = if (micPerm) ScopeEmerald else MistGrey)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("System Permissions")
                    }
                    Button(onClick = onOpenCompatibilityReport, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Hardware Report")
                    }
                }
            }

            SettingsCard("About CinePro") {
                Text("${stringResource(R.string.app_name)} – ${stringResource(R.string.app_subtitle)}", style = MaterialTheme.typography.titleSmall, color = CinemaAmber)
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall, color = MistGrey)
                Text(stringResource(R.string.status_offline_only), style = MaterialTheme.typography.bodySmall, color = SteelMuted)
            }
        }
    }
}

@Composable
private fun FunctionKeySlotPicker(
    title: String,
    current: FunctionKeyAction,
    onSelect: (FunctionKeyAction) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$title: ${current.label}", style = MaterialTheme.typography.bodySmall, color = MistGrey)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FunctionKeyAction.entries.forEach { act ->
                FilterChip(
                    selected = current == act,
                    onClick = { onSelect(act) },
                    label = { Text(act.label) }
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CinemaCarbon),
        modifier = Modifier.fillMaxWidth().border(1.dp, CinemaBorder, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = CinemaAmber)
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

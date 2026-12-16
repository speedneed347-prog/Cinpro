package com.example.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.CineProApplication
import com.example.CineProViewModel
import com.example.cameracore.UiMode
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
    val settingsRepo = (context.applicationContext as CineProApplication).container.settingsRepository

    val camPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val micPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Scaffold(
        containerColor = CinemaObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("CinePro Settings", style = MaterialTheme.typography.titleLarge) },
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
            SettingsCard("Interface & Usability") {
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
                            label = { Text("Simple") }
                        )
                        FilterChip(
                            selected = prefs.uiMode == UiMode.PRO_CINEMA,
                            onClick = { scope.launch { settingsRepo.setUiMode(UiMode.PRO_CINEMA) } },
                            label = { Text("Pro Cinema") }
                        )
                    }
                }
                SettingsSwitchRow("Keep Screen On During Camera", prefs.keepScreenOn) {
                    scope.launch { settingsRepo.setKeepScreenOn(it) }
                }
                SettingsSwitchRow("Haptic Control Feedback", prefs.hapticFeedback) {
                    scope.launch { settingsRepo.setHapticFeedback(it) }
                }
            }

            SettingsCard("Video, Storage & Safety") {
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

            SettingsCard("Permissions & Diagnostics") {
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
                Text("CinePro – Professional Cinema Camera", style = MaterialTheme.typography.titleSmall, color = CinemaAmber)
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall, color = MistGrey)
                Text("Offline-first, local MediaStore & Room storage. No cloud upload or mandatory account.", style = MaterialTheme.typography.bodySmall, color = SteelMuted)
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

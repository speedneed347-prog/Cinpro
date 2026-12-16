package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.cameracore.AppLanguage
import com.example.cameracore.FunctionKeyAction
import com.example.cameracore.PerformanceProfile
import com.example.cameracore.UiMode
import com.example.cameracore.VolumeKeyShortcut
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cineProDataStore: DataStore<Preferences> by preferencesDataStore(name = "cinepro_settings")

data class AppPreferencesState(
    val uiMode: UiMode = UiMode.PRO_CINEMA,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val performanceProfile: PerformanceProfile = PerformanceProfile.BALANCED,
    val keepScreenOn: Boolean = true,
    val screenDimmingEnabled: Boolean = false,
    val hapticFeedback: Boolean = true,
    val recordingSoundCue: Boolean = true,
    val thermalWarningEnabled: Boolean = true,
    val lowPowerAnalysisThrottle: Boolean = false,
    val defaultSaveFolder: String = "DCIM/CinePro & Movies/CinePro",
    val autoSplitMb: Int = 0,
    val proxyRecordingEnabled: Boolean = false,
    val backgroundRecording: Boolean = false,
    val orientationLocked: Boolean = false,
    val showTelemetryOverlay: Boolean = true,
    val volumeShortcut: VolumeKeyShortcut = VolumeKeyShortcut.SHUTTER_OR_RECORD,
    val f1Action: FunctionKeyAction = FunctionKeyAction.TOGGLE_PEAKING,
    val f2Action: FunctionKeyAction = FunctionKeyAction.TOGGLE_ZEBRA,
    val f3Action: FunctionKeyAction = FunctionKeyAction.TOGGLE_LUT,
    val scopeOpacity: Float = 0.86f,
    val cloudEndpointUrl: String = "",
    val cloudUploadConsent: Boolean = false,
    val cloudWifiOnly: Boolean = true,
    val cloudProxyOnly: Boolean = true
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val UI_MODE = stringPreferencesKey("ui_mode")
        val LANGUAGE = stringPreferencesKey("app_language")
        val PERFORMANCE_PROFILE = stringPreferencesKey("perf_profile")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val SCREEN_DIMMING = booleanPreferencesKey("screen_dimming")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val RECORDING_CUE = booleanPreferencesKey("recording_sound_cue")
        val THERMAL_WARNING = booleanPreferencesKey("thermal_warning")
        val LOW_POWER_THROTTLE = booleanPreferencesKey("low_power_throttle")
        val AUTO_SPLIT_MB = intPreferencesKey("auto_split_mb")
        val PROXY_RECORDING = booleanPreferencesKey("proxy_recording")
        val BACKGROUND_RECORDING = booleanPreferencesKey("background_recording")
        val ORIENTATION_LOCKED = booleanPreferencesKey("orientation_locked")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry")
        val VOLUME_SHORTCUT = stringPreferencesKey("volume_shortcut")
        val F1_ACTION = stringPreferencesKey("f1_action")
        val F2_ACTION = stringPreferencesKey("f2_action")
        val F3_ACTION = stringPreferencesKey("f3_action")
        val SCOPE_OPACITY = floatPreferencesKey("scope_opacity")
        val CLOUD_ENDPOINT = stringPreferencesKey("cloud_endpoint")
        val CLOUD_CONSENT = booleanPreferencesKey("cloud_consent")
        val CLOUD_WIFI_ONLY = booleanPreferencesKey("cloud_wifi_only")
        val CLOUD_PROXY_ONLY = booleanPreferencesKey("cloud_proxy_only")
    }

    val preferencesFlow: Flow<AppPreferencesState> = context.cineProDataStore.data.map { prefs ->
        AppPreferencesState(
            uiMode = prefs[Keys.UI_MODE]?.let { runCatching { UiMode.valueOf(it) }.getOrNull() } ?: UiMode.PRO_CINEMA,
            language = prefs[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() } ?: AppLanguage.ENGLISH,
            performanceProfile = prefs[Keys.PERFORMANCE_PROFILE]?.let { runCatching { PerformanceProfile.valueOf(it) }.getOrNull() } ?: PerformanceProfile.BALANCED,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            screenDimmingEnabled = prefs[Keys.SCREEN_DIMMING] ?: false,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            recordingSoundCue = prefs[Keys.RECORDING_CUE] ?: true,
            thermalWarningEnabled = prefs[Keys.THERMAL_WARNING] ?: true,
            lowPowerAnalysisThrottle = prefs[Keys.LOW_POWER_THROTTLE] ?: false,
            autoSplitMb = prefs[Keys.AUTO_SPLIT_MB] ?: 0,
            proxyRecordingEnabled = prefs[Keys.PROXY_RECORDING] ?: false,
            backgroundRecording = prefs[Keys.BACKGROUND_RECORDING] ?: false,
            orientationLocked = prefs[Keys.ORIENTATION_LOCKED] ?: false,
            showTelemetryOverlay = prefs[Keys.SHOW_TELEMETRY] ?: true,
            volumeShortcut = prefs[Keys.VOLUME_SHORTCUT]?.let { runCatching { VolumeKeyShortcut.valueOf(it) }.getOrNull() } ?: VolumeKeyShortcut.SHUTTER_OR_RECORD,
            f1Action = prefs[Keys.F1_ACTION]?.let { runCatching { FunctionKeyAction.valueOf(it) }.getOrNull() } ?: FunctionKeyAction.TOGGLE_PEAKING,
            f2Action = prefs[Keys.F2_ACTION]?.let { runCatching { FunctionKeyAction.valueOf(it) }.getOrNull() } ?: FunctionKeyAction.TOGGLE_ZEBRA,
            f3Action = prefs[Keys.F3_ACTION]?.let { runCatching { FunctionKeyAction.valueOf(it) }.getOrNull() } ?: FunctionKeyAction.TOGGLE_LUT,
            scopeOpacity = prefs[Keys.SCOPE_OPACITY] ?: 0.86f,
            cloudEndpointUrl = prefs[Keys.CLOUD_ENDPOINT] ?: "",
            cloudUploadConsent = prefs[Keys.CLOUD_CONSENT] ?: false,
            cloudWifiOnly = prefs[Keys.CLOUD_WIFI_ONLY] ?: true,
            cloudProxyOnly = prefs[Keys.CLOUD_PROXY_ONLY] ?: true
        )
    }

    suspend fun setUiMode(mode: UiMode) {
        context.cineProDataStore.edit { it[Keys.UI_MODE] = mode.name }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.cineProDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun setPerformanceProfile(profile: PerformanceProfile) {
        context.cineProDataStore.edit { it[Keys.PERFORMANCE_PROFILE] = profile.name }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setScreenDimming(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.SCREEN_DIMMING] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setRecordingSoundCue(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.RECORDING_CUE] = enabled }
    }

    suspend fun setThermalWarning(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.THERMAL_WARNING] = enabled }
    }

    suspend fun setLowPowerThrottle(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.LOW_POWER_THROTTLE] = enabled }
    }

    suspend fun setAutoSplitMb(mb: Int) {
        context.cineProDataStore.edit { it[Keys.AUTO_SPLIT_MB] = mb }
    }

    suspend fun setProxyRecording(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.PROXY_RECORDING] = enabled }
    }

    suspend fun setBackgroundRecording(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.BACKGROUND_RECORDING] = enabled }
    }

    suspend fun setOrientationLocked(locked: Boolean) {
        context.cineProDataStore.edit { it[Keys.ORIENTATION_LOCKED] = locked }
    }

    suspend fun setVolumeShortcut(shortcut: VolumeKeyShortcut) {
        context.cineProDataStore.edit { it[Keys.VOLUME_SHORTCUT] = shortcut.name }
    }

    suspend fun setFunctionKey(slot: Int, action: FunctionKeyAction) {
        context.cineProDataStore.edit {
            when (slot) {
                1 -> it[Keys.F1_ACTION] = action.name
                2 -> it[Keys.F2_ACTION] = action.name
                3 -> it[Keys.F3_ACTION] = action.name
            }
        }
    }

    suspend fun setScopeOpacity(opacity: Float) {
        context.cineProDataStore.edit { it[Keys.SCOPE_OPACITY] = opacity.coerceIn(0.35f, 1f) }
    }

    suspend fun setCloudSettings(endpoint: String, consent: Boolean, wifiOnly: Boolean, proxyOnly: Boolean) {
        context.cineProDataStore.edit {
            it[Keys.CLOUD_ENDPOINT] = endpoint.trim()
            it[Keys.CLOUD_CONSENT] = consent
            it[Keys.CLOUD_WIFI_ONLY] = wifiOnly
            it[Keys.CLOUD_PROXY_ONLY] = proxyOnly
        }
    }
}

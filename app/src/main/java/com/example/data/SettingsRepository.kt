package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.cameracore.UiMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cineProDataStore: DataStore<Preferences> by preferencesDataStore(name = "cinepro_settings")

data class AppPreferencesState(
    val uiMode: UiMode = UiMode.PRO_CINEMA,
    val keepScreenOn: Boolean = true,
    val hapticFeedback: Boolean = true,
    val thermalWarningEnabled: Boolean = true,
    val lowPowerAnalysisThrottle: Boolean = false,
    val defaultSaveFolder: String = "DCIM/CinePro & Movies/CinePro",
    val autoSplitMb: Int = 0,
    val backgroundRecording: Boolean = false,
    val orientationLocked: Boolean = false,
    val showTelemetryOverlay: Boolean = true
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val UI_MODE = stringPreferencesKey("ui_mode")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val THERMAL_WARNING = booleanPreferencesKey("thermal_warning")
        val LOW_POWER_THROTTLE = booleanPreferencesKey("low_power_throttle")
        val AUTO_SPLIT_MB = intPreferencesKey("auto_split_mb")
        val BACKGROUND_RECORDING = booleanPreferencesKey("background_recording")
        val ORIENTATION_LOCKED = booleanPreferencesKey("orientation_locked")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry")
    }

    val preferencesFlow: Flow<AppPreferencesState> = context.cineProDataStore.data.map { prefs ->
        AppPreferencesState(
            uiMode = prefs[Keys.UI_MODE]?.let { runCatching { UiMode.valueOf(it) }.getOrNull() } ?: UiMode.PRO_CINEMA,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            thermalWarningEnabled = prefs[Keys.THERMAL_WARNING] ?: true,
            lowPowerAnalysisThrottle = prefs[Keys.LOW_POWER_THROTTLE] ?: false,
            autoSplitMb = prefs[Keys.AUTO_SPLIT_MB] ?: 0,
            backgroundRecording = prefs[Keys.BACKGROUND_RECORDING] ?: false,
            orientationLocked = prefs[Keys.ORIENTATION_LOCKED] ?: false,
            showTelemetryOverlay = prefs[Keys.SHOW_TELEMETRY] ?: true
        )
    }

    suspend fun setUiMode(mode: UiMode) {
        context.cineProDataStore.edit { it[Keys.UI_MODE] = mode.name }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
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

    suspend fun setBackgroundRecording(enabled: Boolean) {
        context.cineProDataStore.edit { it[Keys.BACKGROUND_RECORDING] = enabled }
    }

    suspend fun setOrientationLocked(locked: Boolean) {
        context.cineProDataStore.edit { it[Keys.ORIENTATION_LOCKED] = locked }
    }
}

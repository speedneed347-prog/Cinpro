package com.example.hardware

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlin.math.atan2
import kotlin.math.sqrt

data class SystemHealthSnapshot(
    val batteryPercent: Int = 100,
    val thermalStatusLabel: String = "Nominal",
    val isThermalWarning: Boolean = false,
    val availableStorageBytes: Long = 0L
)

class DeviceTelemetryMonitor(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val _orientationDeg = MutableStateFlow(0f to 0f) // pitch to roll
    val orientationDeg: StateFlow<Pair<Float, Float>> = _orientationDeg.asStateFlow()

    fun startOrientationSensor() {
        accelerometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stopOrientationSensor() {
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val pitch = Math.toDegrees(atan2(y.toDouble(), sqrt((x * x + z * z).toDouble()))).toFloat()
        val roll = Math.toDegrees(atan2((-x).toDouble(), z.toDouble())).toFloat()
        _orientationDeg.value = pitch to roll
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun observeSystemHealth(intervalMs: Long = 3000L): Flow<SystemHealthSnapshot> = flow {
        while (true) {
            emit(readSystemHealth())
            delay(intervalMs)
        }
    }

    fun readSystemHealth(): SystemHealthSnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100

        var thermalLabel = "Nominal"
        var thermalWarning = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> thermalLabel = "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> thermalLabel = "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> {
                    thermalLabel = "Elevated"
                    thermalWarning = true
                }
                PowerManager.THERMAL_STATUS_SEVERE -> {
                    thermalLabel = "Hot — Throttle Risk"
                    thermalWarning = true
                }
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> {
                    thermalLabel = "CRITICAL THERMAL"
                    thermalWarning = true
                }
            }
        }

        val availBytes = try {
            val path = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
            val stat = StatFs(path.absolutePath)
            stat.availableBytes
        } catch (_: Exception) {
            0L
        }

        return SystemHealthSnapshot(
            batteryPercent = batteryPct,
            thermalStatusLabel = thermalLabel,
            isThermalWarning = thermalWarning,
            availableStorageBytes = availBytes
        )
    }
}

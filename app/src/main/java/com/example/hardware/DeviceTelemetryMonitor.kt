package com.example.hardware

import android.app.ActivityManager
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
    val availableStorageBytes: Long = 0L,
    val lowMemoryPressure: Boolean = false
)

data class MotionSensorSnapshot(
    val hasHardwareGyro: Boolean = false,
    val gyroXRadSec: Float = 0f,
    val gyroYRadSec: Float = 0f,
    val gyroZRadSec: Float = 0f,
    val shakeDeltaX: Float = 0f,
    val shakeDeltaY: Float = 0f,
    val shakeRollRad: Float = 0f,
    val timestampNs: Long = 0L
)

class DeviceTelemetryMonitor(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    private val _orientationDeg = MutableStateFlow(0f to 0f) // pitch to roll
    val orientationDeg: StateFlow<Pair<Float, Float>> = _orientationDeg.asStateFlow()

    private val _motionTelemetry = MutableStateFlow(
        MotionSensorSnapshot(hasHardwareGyro = gyroscope != null)
    )
    val motionTelemetry: StateFlow<MotionSensorSnapshot> = _motionTelemetry.asStateFlow()

    private var lastGyroTsNs: Long = 0L
    private var integratedX = 0f
    private var integratedY = 0f
    private var integratedRoll = 0f

    fun startOrientationSensor() {
        accelerometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        gyroscope?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stopOrientationSensor() {
        sensorManager?.unregisterListener(this)
        lastGyroTsNs = 0L
        integratedX = 0f
        integratedY = 0f
        integratedRoll = 0f
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val ev = event ?: return
        when (ev.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val x = ev.values[0]
                val y = ev.values[1]
                val z = ev.values[2]
                val pitch = Math.toDegrees(atan2(y.toDouble(), sqrt((x * x + z * z).toDouble()))).toFloat()
                val roll = Math.toDegrees(atan2((-x).toDouble(), z.toDouble())).toFloat()
                _orientationDeg.value = pitch to roll
            }
            Sensor.TYPE_GYROSCOPE -> {
                val gx = ev.values[0]
                val gy = ev.values[1]
                val gz = ev.values[2]
                val dt = if (lastGyroTsNs > 0L) {
                    ((ev.timestamp - lastGyroTsNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.08f)
                } else 0.016f
                lastGyroTsNs = ev.timestamp

                val (nextX, nextY, nextRoll) = stepGyroHighPass(
                    curX = integratedX,
                    curY = integratedY,
                    curRoll = integratedRoll,
                    gyroPitchRadSec = gx,
                    gyroYawRadSec = gy,
                    gyroRollRadSec = gz,
                    dtSec = dt
                )
                integratedX = nextX
                integratedY = nextY
                integratedRoll = nextRoll

                _motionTelemetry.value = MotionSensorSnapshot(
                    hasHardwareGyro = true,
                    gyroXRadSec = gx,
                    gyroYRadSec = gy,
                    gyroZRadSec = gz,
                    shakeDeltaX = nextX,
                    shakeDeltaY = nextY,
                    shakeRollRad = nextRoll,
                    timestampNs = ev.timestamp
                )
            }
        }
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

        val lowMem = runCatching {
            val info = ActivityManager.MemoryInfo()
            activityManager?.getMemoryInfo(info)
            info.lowMemory || (info.totalMem > 0L && info.availMem.toFloat() / info.totalMem.toFloat() < 0.14f)
        }.getOrDefault(false)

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
            availableStorageBytes = availBytes,
            lowMemoryPressure = lowMem
        )
    }

    companion object {
        /**
         * High-pass leaky integrator converting angular velocity into short-term shake cancellation
         * while allowing intentional slow pans to decay smoothly back to center.
         */
        fun stepGyroHighPass(
            curX: Float,
            curY: Float,
            curRoll: Float,
            gyroPitchRadSec: Float,
            gyroYawRadSec: Float,
            gyroRollRadSec: Float,
            dtSec: Float
        ): Triple<Float, Float, Float> {
            val leak = 0.86f
            val radToUvGain = 0.65f
            val nextX = ((curX - gyroYawRadSec * dtSec * radToUvGain) * leak).coerceIn(-0.08f, 0.08f)
            val nextY = ((curY + gyroPitchRadSec * dtSec * radToUvGain) * leak).coerceIn(-0.08f, 0.08f)
            val nextRoll = ((curRoll - gyroRollRadSec * dtSec) * 0.88f).coerceIn(-0.10f, 0.10f)
            return Triple(nextX, nextY, nextRoll)
        }
    }
}

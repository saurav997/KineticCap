package com.kineticcap.mocap.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import com.kineticcap.mocap.domain.model.Vec3

/**
 * Monitors:
 * 1) Hardware Gravity / Accelerometer sensor (`Vec3` in camera Y-up coordinates) for floor/vertical leveling
 * 2) Android `PowerManager` thermal status for automatic multi-minute session thermal protection
 */
class DeviceSensorAndThermalMonitor(
    context: Context,
    private val onGravityUpdated: (Vec3) -> Unit,
    private val onThermalChanged: (label: String, throttleLevel: Int) -> Unit
) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var thermalListener: Any? = null

    private var smoothedGravity = Vec3(0f, -9.81f, 0f)

    fun start() {
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gravitySensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                val (label, level) = mapThermalStatus(status)
                onThermalChanged(label, level)
            }
            thermalListener = listener
            runCatching {
                powerManager?.addThermalStatusListener(appContext.mainExecutor, listener)
            }
        } else {
            onThermalChanged("Nominal", 0)
        }
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            (thermalListener as? PowerManager.OnThermalStatusChangedListener)?.let {
                runCatching { powerManager?.removeThermalStatusListener(it) }
            }
        }
        thermalListener = null
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val values = event?.values ?: return
        if (values.size < 3) return
        // Android phone sensor frame: +X right, +Y up along screen, +Z out of screen;
        // acceleration due to gravity reads +9.81 on +Y when upright, so true gravity vector is -values
        val rawG = Vec3(x = -values[0], y = -values[1], z = -values[2])
        smoothedGravity = smoothedGravity.lerp(rawG, 0.18f)
        onGravityUpdated(smoothedGravity)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        fun mapThermalStatus(status: Int): Pair<String, Int> = when (status) {
            0 -> "Nominal" to 0 // THERMAL_STATUS_NONE
            1 -> "Cool / Light" to 0 // THERMAL_STATUS_LIGHT
            2 -> "Warm" to 1 // THERMAL_STATUS_MODERATE
            3 -> "Thermal Guard (15 fps)" to 2 // THERMAL_STATUS_SEVERE
            else -> "Critical Guard (10 fps)" to 3 // CRITICAL / EMERGENCY / SHUTDOWN
        }
    }
}

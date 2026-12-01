package com.kineticcap.mocap.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.view.Surface
import android.view.WindowManager
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.domain.model.Vec3

/**
 * Monitors:
 * 1) Hardware Gravity / Accelerometer sensor mapped into camera OpenSim coordinates
 *    (`+X` anterior, `+Y` up, `+Z` subject right) across Portrait & Landscape rotations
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
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private var thermalListener: Any? = null

    @Volatile
    var isFrontCameraActive: Boolean = false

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
        val rawG = GravityAligner.mapDeviceSensorToCameraGravity(
            sensorX = values[0],
            sensorY = values[1],
            sensorZ = values[2],
            displayRotationDeg = getDisplayRotationDegrees(),
            isFrontCamera = isFrontCameraActive
        )
        // Guard against flat-on-desk placement (>52° pitch) inverting upright camera-plane poses by 90°
        val (pitchDeg, _) = GravityAligner.computeTiltAnglesDeg(rawG)
        val clampedG = if (kotlin.math.abs(pitchDeg) > 52f) {
            Vec3(x = rawG.x * 0.25f, y = -9.5f, z = rawG.z * 0.25f)
        } else {
            rawG
        }
        smoothedGravity = smoothedGravity.lerp(clampedG, 0.22f)
        onGravityUpdated(smoothedGravity)
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotationDegrees(): Int {
        return when (windowManager?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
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

package com.kineticcap.mocap.lab

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper

data class LabReading(
    val lines: List<Pair<String, String>>,
    val trace: Float = Float.NaN,
    val missing: String? = null
)

/**
 * One sensor at a time, on its own thread. The camera thread is never used.
 * The listener copies into fields that already exist. It does not allocate a sample object per event.
 */
class LabSensorHub(context: Context) {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var referencePressure = Float.NaN
    private var lastUiNs = 0L
    private val values = FloatArray(5)
    private var valueCount = 0
    @Volatile private var latest: LabReading = LabReading(emptyList(), missing = "Choose a measurement.")

    fun current(): LabReading = latest

    fun start(project: LabProject, onUpdate: (LabReading) -> Unit) {
        stop()
        val sensor = sensors.getDefaultSensor(project.input.sensorType)
        if (sensor == null) {
            val name = if (project.id == "attitude") "rotation sensor" else project.input.name.lowercase().replace('_', ' ')
            val reading = LabReading(emptyList(), missing = "This phone has no $name.")
            latest = reading
            onUpdate(reading)
            return
        }
        referencePressure = Float.NaN
        val worker = HandlerThread("kineticcap-lab").also { it.start() }
        thread = worker
        val loop = Handler(worker.looper)
        handler = loop
        val periodUs = (1_000_000 / project.rateHz.coerceIn(1, 100))
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                valueCount = minOf(values.size, event.values.size)
                for (i in 0 until valueCount) values[i] = event.values[i]
                val reading = format(project)
                latest = reading
                val now = System.nanoTime()
                if (now - lastUiNs > 66_000_000L) {
                    lastUiNs = now
                    main.post { onUpdate(reading) }
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensors.registerListener(listener, sensor, periodUs, periodUs * 2, loop)
        this.listener = listener
    }

    fun stop() {
        listener?.let { sensors.unregisterListener(it) }
        listener = null
        thread?.quitSafely()
        thread = null
        handler = null
    }

    private var listener: SensorEventListener? = null

    private fun format(project: LabProject): LabReading {
        val x = values[0]
        val y = if (valueCount > 1) values[1] else 0f
        val z = if (valueCount > 2) values[2] else 0f
        val unit = project.input.unit
        val abs = LabMath.magnitude(x, y, z)
        val lines: List<Pair<String, String>>
        val trace: Float
        when (project.id) {
            "pressure" -> {
                if (referencePressure.isNaN()) referencePressure = x
                val height = LabMath.barometricHeightM(x, referencePressure)
                lines = listOf(
                    "Pressure" to "${fmt(x)} hPa",
                    "Height change" to "${fmt(height)} m"
                )
                trace = x
            }
            "light" -> {
                lines = listOf("Illuminance" to "${fmt(x)} lx")
                trace = x
            }
            "proximity" -> {
                lines = listOf("Proximity" to "${fmt(x)} cm")
                trace = x
            }
            "inclination" -> {
                val (pitch, roll) = LabMath.inclinationDegrees(x, y, z)
                lines = listOf("Pitch" to "${fmt(pitch)} °", "Roll" to "${fmt(roll)} °")
                trace = pitch
            }
            "attitude" -> {
                val w = if (valueCount > 3) values[3] else {
                    val spare = 1f - x * x - y * y - z * z
                    if (spare > 0f) kotlin.math.sqrt(spare) else 0f
                }
                val (yaw, pitch, roll) = LabMath.attitudeDegrees(x, y, z, w)
                lines = listOf(
                    "Yaw" to "${fmt(yaw)} °",
                    "Pitch" to "${fmt(pitch)} °",
                    "Roll" to "${fmt(roll)} °"
                )
                trace = yaw
            }
            else -> {
                lines = listOf(
                    "x" to "${fmt(x)} $unit",
                    "y" to "${fmt(y)} $unit",
                    "z" to "${fmt(z)} $unit",
                    "Absolute" to "${fmt(abs)} $unit"
                )
                trace = abs
            }
        }
        return LabReading(lines, trace)
    }

    private fun fmt(value: Float): String = if (value.isNaN()) "—" else "%.3f".format(value)
}

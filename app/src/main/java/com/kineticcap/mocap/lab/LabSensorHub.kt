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
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val w: Float = 1f,
    val missing: String? = null
)

/**
 * One sensor at a time, on its own thread. The camera thread is never used.
 * Samples belong to one registration. A queued event from the previous sensor cannot fill the next one.
 */
class LabSensorHub(context: Context) {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val main = Handler(Looper.getMainLooper())
    private val buffer = LabSampleBuffer()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var referencePressure = Float.NaN
    private var ticker: Runnable? = null
    @Volatile private var latest: LabReading = LabReading(emptyList(), missing = "Choose a measurement.")

    fun current(): LabReading = latest

    fun start(project: LabProject, onUpdate: (LabReading) -> Unit) {
        stop()
        val generation = buffer.open()
        latest = LabReading(emptyList())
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
                buffer.write(generation, event.values, event.values.size)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensors.registerListener(listener, sensor, periodUs, periodUs * 2, loop)
        this.listener = listener
        val delayMs = (1000L / project.rateHz.coerceIn(1, 100)).coerceAtLeast(1L)
        val tick = object : Runnable {
            override fun run() {
                if (this@LabSensorHub.listener == null) return
                val sample = buffer.read(generation)
                if (sample != null) {
                    val reading = format(project, sample)
                    latest = reading
                    main.post { onUpdate(reading) }
                }
                loop.postDelayed(this, delayMs)
            }
        }
        ticker = tick
        loop.post(tick)
    }

    fun stop() {
        val oldListener = listener
        val oldHandler = handler
        val oldThread = thread
        listener = null
        ticker?.let { oldHandler?.removeCallbacks(it) }
        ticker = null
        oldListener?.let { sensors.unregisterListener(it) }
        oldThread?.quitSafely()
        if (oldThread != null) {
            try {
                oldThread.join(2_000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        thread = null
        handler = null
        buffer.close()
    }

    private var listener: SensorEventListener? = null

    private fun format(project: LabProject, sample: FloatArray): LabReading {
        val count = sample.size
        val x = sample[0]
        val y = if (count > 1) sample[1] else 0f
        val z = if (count > 2) sample[2] else 0f
        val w = LabMath.rotationVectorW(x, y, z, if (count > 3) sample[3] else null)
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
        return LabReading(lines, trace, x, y, z, w)
    }

    private fun fmt(value: Float): String = if (value.isNaN()) "—" else "%.3f".format(value)
}

/**
 * Samples for one sensor registration. A write from an older registration is ignored.
 * [read] uses that same check, so the ticker cannot publish a sample that was just rejected.
 */
internal class LabSampleBuffer {
    private val lock = Any()
    private val values = FloatArray(5)
    private var valueCount = 0
    private var session = 0

    fun open(): Int = synchronized(lock) {
        session += 1
        valueCount = 0
        values.fill(0f)
        session
    }

    fun close() {
        synchronized(lock) {
            session += 1
            valueCount = 0
            values.fill(0f)
        }
    }

    fun write(generation: Int, incoming: FloatArray, count: Int): Boolean = synchronized(lock) {
        if (generation != session) return false
        val n = minOf(values.size, count, incoming.size)
        for (index in 0 until n) values[index] = incoming[index]
        valueCount = n
        n > 0
    }

    fun read(generation: Int): FloatArray? = synchronized(lock) {
        if (generation != session || valueCount == 0) return null
        values.copyOf(valueCount)
    }
}

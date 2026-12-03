package com.kineticcap.mocap.capture

import kotlin.math.sqrt

data class GyroSample(val tNs: Long, val x: Float, val y: Float, val z: Float)

data class CameraStill(
    val status: String,
    val reasons: List<String>,
    val sentence: String,
    val windowDeg: Float
)

private const val MOVE_DEG = 2f
private const val GRAVITY_MOVE_DEG = 5f
private const val WINDOW_NS = 1_000_000_000L

/**
 * Degrees the gyroscope turned inside the last [windowNs], from the magnitude of the rate.
 * A steady bias of a few tenths of a degree stays under the move line. A real pan does not.
 */
fun rotationWindowDeg(samples: List<GyroSample>, nowNs: Long, windowNs: Long = WINDOW_NS): Float {
    if (samples.size < 2) return 0f
    val start = nowNs - windowNs
    var radians = 0.0
    var previous: GyroSample? = null
    for (sample in samples) {
        val prior = previous
        previous = sample
        if (prior == null || sample.tNs < start) continue
        val dt = (sample.tNs - prior.tNs).coerceAtLeast(0L) / 1_000_000_000.0
        val rate = sqrt((sample.x * sample.x + sample.y * sample.y + sample.z * sample.z).toDouble())
        radians += rate * dt
    }
    return Math.toDegrees(radians).toFloat()
}

/** Live sentence for the Record corner. [peakMoved] stays true after a pan during this take. */
fun cameraStillSentence(windowDeg: Float, hasGyro: Boolean, peakMoved: Boolean): String = when {
    !hasGyro -> "Camera still. Gravity only."
    windowDeg >= MOVE_DEG -> "Hold the phone still."
    peakMoved -> "Camera moved. Keep it still."
    else -> "Camera still."
}

/**
 * Verdict stored with the session. A missing gyroscope is a warning, not a fake "still".
 * Gravity catches tilt. The gyroscope window catches a pan that gravity cannot see.
 */
fun cameraStill(peakWindowDeg: Float, gravityDriftDeg: Float, hasGyro: Boolean): CameraStill {
    val reasons = ArrayList<String>(2)
    if (!hasGyro) reasons += "Reduced static check"
    if (hasGyro && peakWindowDeg >= MOVE_DEG) reasons += "Camera moved"
    if (!hasGyro && gravityDriftDeg > GRAVITY_MOVE_DEG) reasons += "Camera tilted"
    val status = if (reasons.isEmpty()) "PASS" else "WARN"
    return CameraStill(
        status = status,
        reasons = reasons,
        sentence = cameraStillSentence(peakWindowDeg, hasGyro, peakWindowDeg >= MOVE_DEG),
        windowDeg = peakWindowDeg
    )
}

/**
 * A two-phone solve should stop when either phone tilted or the gyroscope saw a pan.
 * A phone with no gyroscope and a level rig is still allowed to solve.
 */
fun camerasMovedForSolve(gravityDriftDeg: Float, still: CameraStill): Boolean =
    gravityDriftDeg > GRAVITY_MOVE_DEG || still.reasons.contains("Camera moved")

/** One-second gyroscope window. The Record screen draws [cameraStill] from these degrees. */
class RotationWindow(private val windowNs: Long = WINDOW_NS) {
    private val samples = ArrayDeque<GyroSample>()

    fun clear() {
        samples.clear()
    }

    fun add(tNs: Long, x: Float, y: Float, z: Float): Float {
        samples.addLast(GyroSample(tNs, x, y, z))
        val cutoff = tNs - windowNs
        while (samples.size > 2 && samples.first().tNs < cutoff) samples.removeFirst()
        return rotationWindowDeg(samples, tNs, windowNs)
    }
}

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

/**
 * One-second gyroscope window. The Record screen draws [cameraStill] from these degrees.
 *
 * Same result as [rotationWindowDeg] over the retained samples, kept as a running sum so each
 * sample costs O(1) and allocates nothing (the gyroscope reports 50 times a second).
 */
class RotationWindow(private val windowNs: Long = WINDOW_NS) {
    private var times = LongArray(128)
    private var contributions = DoubleArray(128)
    private var head = 0
    private var size = 0
    private var radians = 0.0

    fun clear() {
        head = 0
        size = 0
        radians = 0.0
    }

    fun add(tNs: Long, x: Float, y: Float, z: Float): Float {
        val contribution = if (size == 0) {
            0.0
        } else {
            val dt = (tNs - times[slot(size - 1)]).coerceAtLeast(0L) / 1_000_000_000.0
            sqrt((x * x + y * y + z * z).toDouble()) * dt
        }
        if (size == times.size) grow()
        val at = slot(size)
        times[at] = tNs
        contributions[at] = contribution
        size += 1
        radians += contribution
        // The first retained sample contributes nothing, so evicting it removes the next one's share.
        val cutoff = tNs - windowNs
        while (size > 2 && times[head] < cutoff) {
            head = (head + 1) % times.size
            size -= 1
            radians -= contributions[head]
            contributions[head] = 0.0
        }
        if (size < 2) radians = 0.0
        return Math.toDegrees(radians.coerceAtLeast(0.0)).toFloat()
    }

    private fun slot(offset: Int) = (head + offset) % times.size

    private fun grow() {
        val newTimes = LongArray(times.size * 2)
        val newContributions = DoubleArray(times.size * 2)
        for (i in 0 until size) {
            newTimes[i] = times[slot(i)]
            newContributions[i] = contributions[slot(i)]
        }
        times = newTimes
        contributions = newContributions
        head = 0
    }
}

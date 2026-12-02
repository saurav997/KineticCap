package com.kineticcap.mocap.camera

/**
 * One zoom reading for the camera that is actually open.
 * [linear] 0 is the widest field of view that camera can deliver. 1 is the tightest.
 */
data class CameraZoom(
    val ratio: Float = 1f,
    val minRatio: Float = 1f,
    val maxRatio: Float = 1f,
    val linear: Float = 0f
) {
    val canZoom: Boolean
        get() = maxRatio > minRatio + 0.02f

    val isWidest: Boolean
        get() = linear <= 0.02f
}

object CameraZoomMath {
    fun pinch(currentRatio: Float, scaleFactor: Float, minRatio: Float, maxRatio: Float): Float {
        if (!currentRatio.isFinite() || !scaleFactor.isFinite() || scaleFactor <= 0f) {
            return minRatio.coerceAtLeast(0.1f)
        }
        val min = minOf(minRatio, maxRatio).coerceAtLeast(0.1f)
        val max = maxOf(minRatio, maxRatio).coerceAtLeast(min)
        return (currentRatio * scaleFactor).coerceIn(min, max)
    }
}

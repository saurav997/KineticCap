package com.kineticcap.mocap.biomechanics

import com.kineticcap.mocap.domain.model.AnatomicalMarker
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseFrame
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Zero-lag 4th-order Butterworth low-pass filter (cascaded forward-backward 2nd-order IIR biquad)
 * following Winter (2009) & OpenCap/Pose2Sim trajectory smoothing conventions (default 6 Hz).
 */
object ButterworthFilter {

    fun filtfilt1D(signal: FloatArray, sampleRateHz: Float, cutoffHz: Float = 6.0f): FloatArray {
        val n = signal.size
        if (n < 4 || !sampleRateHz.isFinite() || sampleRateHz <= 1f) {
            return signal.map { if (it.isFinite()) it else 0f }.toFloatArray()
        }

        val clean = FloatArray(n) { i -> if (signal[i].isFinite()) signal[i] else 0f }
        val nyquist = sampleRateHz * 0.5f
        val safeCutoff = cutoffHz.coerceIn(0.2f, (nyquist * 0.85f).coerceAtLeast(0.25f))

        // Bilinear transform pre-warping with dual-pass 4th-order correction factor (c = (sqrt(2)-1)^0.25 ≈ 0.8022)
        val dualPassCorrection = 0.8022f
        val wc = tan(PI * (safeCutoff / dualPassCorrection).coerceAtMost(nyquist * 0.92f) / sampleRateHz)
        val k1 = sqrt(2.0) * wc
        val k2 = wc * wc

        val a0 = k2 / (1.0 + k1 + k2)
        val a1 = 2.0 * a0
        val a2 = a0
        val b1 = 2.0 * a0 * (1.0 / k2 - 1.0)
        val b2 = 1.0 - (a0 + a1 + a2 + b1)

        // Frequency-adaptive odd-symmetric boundary reflection to suppress endpoint transients even at low cutoffs
        val desiredPad = maxOf(15, (2.5f * sampleRateHz / safeCutoff).toInt())
        val pad = minOf(desiredPad, n - 1)
        val paddedLen = n + 2 * pad
        val padded = DoubleArray(paddedLen)
        for (i in 0 until pad) {
            padded[i] = 2.0 * clean[0] - clean[pad - i]
        }
        for (i in 0 until n) {
            padded[pad + i] = clean[i].toDouble()
        }
        for (i in 0 until pad) {
            padded[pad + n + i] = 2.0 * clean[n - 1] - clean[n - 2 - i]
        }

        val forward = applyBiquad(padded, a0, a1, a2, b1, b2)
        forward.reverse()
        val backward = applyBiquad(forward, a0, a1, a2, b1, b2)
        backward.reverse()

        return FloatArray(n) { i -> backward[pad + i].toFloat() }
    }

    private fun applyBiquad(
        x: DoubleArray,
        a0: Double,
        a1: Double,
        a2: Double,
        b1: Double,
        b2: Double
    ): DoubleArray {
        val y = DoubleArray(x.size)
        val init = x[0]
        var x1 = init
        var x2 = init
        var y1 = init
        var y2 = init
        for (i in x.indices) {
            val xi = x[i]
            val yi = a0 * xi + a1 * x1 + a2 * x2 + b1 * y1 + b2 * y2
            y[i] = yi
            x2 = x1
            x1 = xi
            y2 = y1
            y1 = yi
        }
        return y
    }

    fun smoothSessionFrames(
        frames: List<PoseFrame>,
        sampleRateHz: Float,
        cutoffHz: Float,
        recalculateKinematics: (List<LandmarkPoint>, Int, Long, Float) -> PoseFrame
    ): List<PoseFrame> {
        if (frames.size < 4) return frames
        val n = frames.size
        val landmarkCount = frames.minOf { it.landmarks.size }
        if (landmarkCount == 0) return frames

        val smoothedNx = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].normX }, sampleRateHz, cutoffHz)
        }
        val smoothedNy = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].normY }, sampleRateHz, cutoffHz)
        }
        val smoothedNz = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].normZ }, sampleRateHz, cutoffHz)
        }
        val smoothedWx = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].worldX }, sampleRateHz, cutoffHz)
        }
        val smoothedWy = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].worldY }, sampleRateHz, cutoffHz)
        }
        val smoothedWz = Array(landmarkCount) { lmIdx ->
            filtfilt1D(FloatArray(n) { f -> frames[f].landmarks[lmIdx].worldZ }, sampleRateHz, cutoffHz)
        }

        return frames.mapIndexed { fIdx, origFrame ->
            val updatedLandmarks = origFrame.landmarks.take(landmarkCount).mapIndexed { lmIdx, lm ->
                lm.copy(
                    normX = smoothedNx[lmIdx][fIdx].coerceIn(-0.2f, 1.2f),
                    normY = smoothedNy[lmIdx][fIdx].coerceIn(-0.2f, 1.2f),
                    normZ = smoothedNz[lmIdx][fIdx],
                    worldX = smoothedWx[lmIdx][fIdx],
                    worldY = smoothedWy[lmIdx][fIdx],
                    worldZ = smoothedWz[lmIdx][fIdx]
                )
            }
            recalculateKinematics(
                updatedLandmarks,
                origFrame.frameIndex,
                origFrame.timestampMs,
                origFrame.inferenceLatencyMs
            )
        }
    }

    fun smoothMarkerTrajectories(
        markerFrames: List<List<AnatomicalMarker>>,
        sampleRateHz: Float,
        cutoffHz: Float = 6.0f
    ): List<List<AnatomicalMarker>> {
        if (markerFrames.size < 4) return markerFrames
        val mCount = markerFrames.minOf { it.size }
        if (mCount == 0) return markerFrames
        val n = markerFrames.size
        val sx = Array(mCount) { m -> filtfilt1D(FloatArray(n) { f -> markerFrames[f][m].x }, sampleRateHz, cutoffHz) }
        val sy = Array(mCount) { m -> filtfilt1D(FloatArray(n) { f -> markerFrames[f][m].y }, sampleRateHz, cutoffHz) }
        val sz = Array(mCount) { m -> filtfilt1D(FloatArray(n) { f -> markerFrames[f][m].z }, sampleRateHz, cutoffHz) }

        return List(n) { f ->
            List(mCount) { m ->
                val base = markerFrames[f][m]
                base.copy(x = sx[m][f], y = sy[m][f], z = sz[m][f])
            }
        }
    }
}

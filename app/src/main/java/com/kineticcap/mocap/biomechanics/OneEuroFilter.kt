package com.kineticcap.mocap.biomechanics

import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.PI
import kotlin.math.abs

/**
 * Speed-adaptive low-pass 1€ Filter (Casiez, Roussel, & Vogel, CHI 2012).
 * Minimizes jitter at rest while preserving sub-frame responsiveness during rapid motion.
 */
class OneEuroFilter1D(
    private var minCutoffHz: Float = 1.4f,
    private var beta: Float = 0.04f,
    private val derivativeCutoffHz: Float = 1.0f
) {
    private var initialized = false
    private var prevValue = 0f
    private var prevDerivative = 0f

    fun updateParams(minCutoffHz: Float, beta: Float) {
        this.minCutoffHz = minCutoffHz.coerceAtLeast(0.05f)
        this.beta = beta.coerceAtLeast(0f)
    }

    fun reset() {
        initialized = false
        prevValue = 0f
        prevDerivative = 0f
    }

    fun filter(value: Float, dtSeconds: Float, confidence: Float = 1.0f): Float {
        if (!value.isFinite()) return prevValue
        if (!initialized) {
            initialized = true
            prevValue = value
            prevDerivative = 0f
            return value
        }

        val dt = if (dtSeconds.isFinite() && dtSeconds > 1e-4f) {
            dtSeconds.coerceAtMost(0.25f)
        } else {
            1f / 30f
        }

        val rawDerivative = (value - prevValue) / dt
        val alphaD = smoothingFactor(dt, derivativeCutoffHz)
        val filteredDerivative = exponentialSmooth(alphaD, rawDerivative, prevDerivative)

        // Dampen cutoff during low-confidence partial occlusion to prevent landmark popping
        val confWeight = confidence.coerceIn(0.15f, 1.0f)
        val effectiveMinCutoff = minCutoffHz * confWeight
        val cutoff = effectiveMinCutoff + beta * abs(filteredDerivative)
        val alpha = smoothingFactor(dt, cutoff)
        val filteredValue = exponentialSmooth(alpha, value, prevValue)

        prevValue = filteredValue
        prevDerivative = filteredDerivative
        return filteredValue
    }

    private fun smoothingFactor(dt: Float, cutoffHz: Float): Float {
        val safeCutoff = cutoffHz.coerceAtLeast(0.01f)
        val tau = (1.0 / (2.0 * PI * safeCutoff)).toFloat()
        return 1f / (1f + tau / dt)
    }

    private fun exponentialSmooth(alpha: Float, current: Float, previous: Float): Float {
        val a = alpha.coerceIn(0f, 1f)
        return a * current + (1f - a) * previous
    }
}

class OneEuroFilter3D(
    minCutoffHz: Float = 1.4f,
    beta: Float = 0.04f
) {
    private val fx = OneEuroFilter1D(minCutoffHz, beta)
    private val fy = OneEuroFilter1D(minCutoffHz, beta)
    private val fz = OneEuroFilter1D(minCutoffHz, beta)
    private var lastVec: Vec3? = null

    fun updateParams(minCutoffHz: Float, beta: Float) {
        fx.updateParams(minCutoffHz, beta)
        fy.updateParams(minCutoffHz, beta)
        fz.updateParams(minCutoffHz, beta)
    }

    fun reset() {
        fx.reset()
        fy.reset()
        fz.reset()
        lastVec = null
    }

    fun filter(vec: Vec3, dtSeconds: Float, confidence: Float = 1.0f, maxJumpMeters: Float = 0.65f): Vec3 {
        val clampedInput = lastVec?.let { prev ->
            val jump = vec.distanceTo(prev)
            if (jump > maxJumpMeters && confidence < 0.75f && dtSeconds < 0.08f) {
                // Guard against single-frame left/right limb swap spikes
                prev.lerp(vec, (maxJumpMeters / jump) * 0.35f)
            } else {
                vec
            }
        } ?: vec

        val out = Vec3(
            x = fx.filter(clampedInput.x, dtSeconds, confidence),
            y = fy.filter(clampedInput.y, dtSeconds, confidence),
            z = fz.filter(clampedInput.z, dtSeconds, confidence)
        )
        lastVec = out
        return out
    }
}

/**
 * Full 33-landmark temporal smoother filtering both normalized 2D overlay coordinates
 * and metric 3D world coordinates.
 */
class SkeletonOneEuroSmoother(
    minCutoffHz: Float = 1.4f,
    beta: Float = 0.04f
) {
    private val worldFilters = Array(33) { OneEuroFilter3D(minCutoffHz, beta) }
    private val normFilters = Array(33) { OneEuroFilter3D(minCutoffHz * 1.25f, beta * 1.2f) }
    private var prevTimestampMs: Long? = null

    fun updateParams(minCutoffHz: Float, beta: Float) {
        worldFilters.forEach { it.updateParams(minCutoffHz, beta) }
        normFilters.forEach { it.updateParams(minCutoffHz * 1.25f, beta * 1.2f) }
    }

    fun reset() {
        worldFilters.forEach { it.reset() }
        normFilters.forEach { it.reset() }
        prevTimestampMs = null
    }

    fun smooth(landmarks: List<LandmarkPoint>, timestampMs: Long): List<LandmarkPoint> {
        if (landmarks.isEmpty()) return emptyList()
        val dtSeconds = prevTimestampMs?.let { prev ->
            ((timestampMs - prev).coerceAtLeast(1L)) / 1000f
        } ?: (1f / 30f)
        prevTimestampMs = timestampMs

        return landmarks.map { lm ->
            val idx = lm.index.coerceIn(0, 32)
            val normSmoothed = normFilters[idx].filter(
                Vec3(lm.normX, lm.normY, lm.normZ),
                dtSeconds,
                lm.confidence,
                maxJumpMeters = 0.45f
            )
            val worldSmoothed = worldFilters[idx].filter(
                Vec3(lm.worldX, lm.worldY, lm.worldZ),
                dtSeconds,
                lm.confidence,
                maxJumpMeters = 0.65f
            )
            lm.copy(
                normX = normSmoothed.x.coerceIn(-0.2f, 1.2f),
                normY = normSmoothed.y.coerceIn(-0.2f, 1.2f),
                normZ = normSmoothed.z,
                worldX = worldSmoothed.x,
                worldY = worldSmoothed.y,
                worldZ = worldSmoothed.z
            )
        }
    }
}

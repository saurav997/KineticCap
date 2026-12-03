package com.kineticcap.mocap.lab

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The same quantities phyphox shows, from the same Android sensor units.
 * Device axes: +Z out of the screen, +X to the right in the natural orientation, +Y along the long side.
 */
object LabMath {
    fun magnitude(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)

    fun barometricHeightM(pressureHpa: Float, referenceHpa: Float): Float {
        if (pressureHpa <= 0f || referenceHpa <= 0f) return Float.NaN
        val ratio = (pressureHpa / referenceHpa).toDouble()
        return (44330.0 * (1.0 - ratio.pow(0.1903))).toFloat()
    }

    fun pendulumG(lengthM: Float, periodS: Float): Float {
        if (lengthM <= 0f || periodS <= 0f) return Float.NaN
        return (4.0 * PI * PI * lengthM / (periodS * periodS)).toFloat()
    }

    fun rollSpeedMs(omegaRadS: Float, radiusM: Float): Float = omegaRadS * radiusM

    fun springConstant(massKg: Float, periodS: Float): Float {
        if (massKg <= 0f || periodS <= 0f) return Float.NaN
        val omega = 2.0 * PI / periodS
        return (massKg * omega * omega).toFloat()
    }

    fun amplitudeDb(rms: Float): Float {
        if (rms <= 1e-9f) return -120f
        return (20.0 * ln(rms.toDouble()) / ln(10.0)).toFloat()
    }

    /**
     * Yaw, pitch, and roll in degrees from an Android rotation vector.
     * x, y, z are the vector part. w is the scalar. A level phone facing north is about 0, 0, 0.
     */
    /**
     * Quaternion w for a rotation vector. A reported w is kept.
     * Otherwise w is sqrt(1-x²-y²-z²), or 0 when that square is not positive.
     */
    fun rotationVectorW(x: Float, y: Float, z: Float, reported: Float?): Float {
        reported?.let { return it }
        val spare = 1f - x * x - y * y - z * z
        return if (spare > 0f) sqrt(spare) else 0f
    }

    fun attitudeDegrees(x: Float, y: Float, z: Float, w: Float): Triple<Float, Float, Float> {
        val r1 = 2f * (x * y - w * z)
        val r4 = 1f - 2f * (x * x + z * z)
        val r6 = 2f * (x * z - w * y)
        val r7 = 2f * (y * z + w * x)
        val r8 = 1f - 2f * (x * x + y * y)
        val yaw = Math.toDegrees(atan2(r1.toDouble(), r4.toDouble())).toFloat()
        val pitch = Math.toDegrees(asin((-r7).toDouble().coerceIn(-1.0, 1.0))).toFloat()
        val roll = Math.toDegrees(atan2((-r6).toDouble(), r8.toDouble())).toFloat()
        return Triple(yaw, pitch, roll)
    }

    /** Pitch and roll in degrees from acceleration that still includes gravity. */
    fun inclinationDegrees(ax: Float, ay: Float, az: Float): Pair<Float, Float> {
        val pitch = Math.toDegrees(atan2(-ax.toDouble(), sqrt((ay * ay + az * az).toDouble()))).toFloat()
        val roll = Math.toDegrees(atan2(ay.toDouble(), az.toDouble())).toFloat()
        return pitch to roll
    }

    fun peakFrequencyHz(samples: FloatArray, sampleRateHz: Float): Float {
        if (samples.size < 8 || sampleRateHz <= 0f) return Float.NaN
        val n = samples.size
        var best = 1
        var bestPower = 0.0
        val mean = samples.average()
        for (k in 1 until n / 2) {
            var re = 0.0
            var im = 0.0
            val angle = -2.0 * PI * k / n
            for (i in 0 until n) {
                val w = samples[i] - mean
                re += w * kotlin.math.cos(angle * i)
                im += w * kotlin.math.sin(angle * i)
            }
            val power = re * re + im * im
            if (power > bestPower) {
                bestPower = power
                best = k
            }
        }
        return best * sampleRateHz / n
    }
}

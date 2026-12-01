package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.biomechanics.OneEuroFilter1D
import com.kineticcap.mocap.biomechanics.OneEuroFilter3D
import com.kineticcap.mocap.camera.ViewportCoordinateMapper
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SignalFilteringAndOverlayTest {

    @Test
    fun oneEuroFilterSuppressesStaticJitterWhileTrackingRapidMotionAndGuardingSpikes() {
        val filter = OneEuroFilter1D(minCutoffHz = 1.2f, beta = 0.05f)
        val dt = 1f / 30f

        val rawJitter = FloatArray(60) { i -> 1.0f + if (i % 2 == 0) 0.05f else -0.05f }
        val filtered = FloatArray(60) { i -> filter.filter(rawJitter[i], dt, confidence = 0.9f) }

        val steadyRmsRaw = rmsAround(rawJitter.sliceArray(20 until 60), 1.0f)
        val steadyRmsFiltered = rmsAround(filtered.sliceArray(20 until 60), 1.0f)
        assertTrue(
            "1€ filter must attenuate static jitter significantly ($steadyRmsFiltered < ${steadyRmsRaw * 0.4f})",
            steadyRmsFiltered < steadyRmsRaw * 0.4f
        )

        val afterNan = filter.filter(Float.NaN, 0f, confidence = 0.5f)
        assertTrue(afterNan.isFinite())

        val f3 = OneEuroFilter3D()
        f3.filter(Vec3(0f, 0.5f, 0.1f), dt, confidence = 0.95f)
        val guarded = f3.filter(Vec3(0f, 0.5f, -1.8f), dt, confidence = 0.35f)
        assertTrue("Low-confidence >0.65m jump must be damped, got z=${guarded.z}", guarded.z > -0.6f)
    }

    @Test
    fun butterworthZeroLagFilterRemovesHighFrequencyNoiseAndPreservesLinearRamps() {
        val fs = 60f
        val n = 180
        val clean = FloatArray(n) { i ->
            val t = i / fs
            sin(2.0 * PI * 0.5 * t).toFloat()
        }
        val noisy = FloatArray(n) { i ->
            val t = i / fs
            clean[i] + 0.35f * sin(2.0 * PI * 18.0 * t).toFloat()
        }

        val smoothed = ButterworthFilter.filtfilt1D(noisy, sampleRateHz = fs, cutoffHz = 4.0f)

        var errNoisy = 0.0
        var errSmoothed = 0.0
        for (i in 15 until n - 15) {
            val dn = noisy[i] - clean[i]
            val ds = smoothed[i] - clean[i]
            errNoisy += dn * dn
            errSmoothed += ds * ds
        }
        val rmseNoisy = sqrt(errNoisy / (n - 30))
        val rmseSmoothed = sqrt(errSmoothed / (n - 30))
        assertTrue("Butterworth RMSE ($rmseSmoothed) must be <20% of noisy RMSE ($rmseNoisy)", rmseSmoothed < rmseNoisy * 0.20)

        val cleanPeakIdx = clean.indices.maxByOrNull { clean[it] }!!
        val smoothPeakIdx = smoothed.indices.maxByOrNull { smoothed[it] }!!
        assertTrue("Zero-lag filtfilt peak shift must be <= 1 sample", abs(cleanPeakIdx - smoothPeakIdx) <= 1)

        // Low-cutoff linear ramp endpoint fidelity check (walking translation across room)
        val linearRamp = FloatArray(90) { i -> -1.2f + i * 0.03f }
        val smoothedRamp = ButterworthFilter.filtfilt1D(linearRamp, sampleRateHz = 30f, cutoffHz = 1.0f)
        assertEquals("Linear ramp start must not ring at low cutoff", linearRamp.first(), smoothedRamp.first(), 0.02f)
        assertEquals("Linear ramp end must not ring at low cutoff", linearRamp.last(), smoothedRamp.last(), 0.02f)

        // Variable landmark length & 2D+3D session smoothing check
        val sessionFrames = List(10) { f ->
            val count = if (f == 5) 33 else 34
            val lms = List(count) { idx ->
                val jitter = if (f % 2 == 0) 0.04f else -0.04f
                LandmarkPoint(idx, "lm$idx", 0.5f + jitter, 0.5f - jitter, 0f, jitter, 1.0f, 0f, 0.9f)
            }
            PoseFrame(f, f * 33L, lms)
        }
        val smoothedFrames = ButterworthFilter.smoothSessionFrames(sessionFrames, 30f, 4f) { lms, idx, ts, lat ->
            PoseFrame(idx, ts, lms, inferenceLatencyMs = lat)
        }
        assertEquals(10, smoothedFrames.size)
        assertTrue(smoothedFrames.all { it.landmarks.size == 33 })
        assertTrue("2D normX jitter must also be smoothed", abs(smoothedFrames[4].landmarks[0].normX - 0.5f) < 0.02f)
    }

    @Test
    fun textureViewTransformMatchesViewportMapperAcrossAllRotationsAndTabletSensors() {
        val testConfigs = listOf(
            // (sensorOrientation, displayRotation, viewW, viewH)
            intArrayOf(90, 0, 1080, 2400),     // Phone Portrait
            intArrayOf(90, 90, 2400, 1080),    // Phone Landscape-Left
            intArrayOf(90, 270, 2400, 1080),   // Phone Landscape-Right
            intArrayOf(90, 180, 1080, 2400),   // Phone Upside-Down
            intArrayOf(270, 90, 2200, 1080),   // Front sensor Landscape
            intArrayOf(0, 0, 2560, 1600),      // Landscape-native Tablet at ROTATION_0
            intArrayOf(0, 90, 1600, 2560)      // Landscape-native Tablet rotated to Portrait
        )

        for (cfg in testConfigs) {
            val sensorRot = cfg[0]
            val dispRot = cfg[1]
            val viewW = cfg[2].toFloat()
            val viewH = cfg[3].toFloat()

            val spec = ViewportCoordinateMapper.computeTextureViewTransform(
                rawBufferWidth = 1280,
                rawBufferHeight = 720,
                viewWidth = viewW,
                viewHeight = viewH,
                sensorOrientationDeg = sensorRot,
                displayRotationDeg = dispRot,
                isFrontFacing = false
            )

            // Test non-central image point (normX = 0.28, normY = 0.74) in current upright frame
            val normX = 0.28f
            val normY = 0.74f
            // Corresponding point (u0, v0) in SurfaceTexture's ROTATION_0 buffer
            val (u0, v0) = when (dispRot) {
                90 -> (1f - normY) to normX
                180 -> (1f - normX) to (1f - normY)
                270 -> normY to (1f - normX)
                else -> normX to normY
            }

            val texPx = spec.transformNaturalBufferPoint(u0, v0, viewW, viewH)
            val overlayPx = ViewportCoordinateMapper.mapNormalizedToCanvas(
                normX = normX,
                normY = normY,
                frameWidth = spec.uprightWidth,
                frameHeight = spec.uprightHeight,
                canvasWidth = viewW,
                canvasHeight = viewH,
                mirrorHorizontally = false
            )

            assertEquals("X alignment mismatch for sensor=$sensorRot disp=$dispRot", overlayPx.xPx, texPx.xPx, 0.05f)
            assertEquals("Y alignment mismatch for sensor=$sensorRot disp=$dispRot", overlayPx.yPx, texPx.yPx, 0.05f)
        }
    }

    @Test
    fun viewportMapperMirrorsFrontCameraCleanly() {
        val left = ViewportCoordinateMapper.mapNormalizedToCanvas(0.25f, 0.5f, 640, 480, 1920f, 1080f, mirrorHorizontally = false)
        val mirrored = ViewportCoordinateMapper.mapNormalizedToCanvas(0.75f, 0.5f, 640, 480, 1920f, 1080f, mirrorHorizontally = true)
        assertEquals(left.xPx, mirrored.xPx, 0.01f)
    }

    private fun rmsAround(values: FloatArray, center: Float): Float {
        val sq = values.sumOf { ((it - center) * (it - center)).toDouble() }
        return sqrt(sq / values.size).toFloat()
    }
}

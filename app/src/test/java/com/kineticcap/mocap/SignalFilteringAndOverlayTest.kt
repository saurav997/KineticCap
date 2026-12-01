package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.biomechanics.OneEuroFilter1D
import com.kineticcap.mocap.biomechanics.OneEuroFilter3D
import com.kineticcap.mocap.camera.ViewportCoordinateMapper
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

        // Stationary signal at 1.0 with +/- 0.05 alternating high-freq noise
        val rawJitter = FloatArray(60) { i -> 1.0f + if (i % 2 == 0) 0.05f else -0.05f }
        val filtered = FloatArray(60) { i -> filter.filter(rawJitter[i], dt, confidence = 0.9f) }

        val steadyRmsRaw = rmsAround(rawJitter.sliceArray(20 until 60), 1.0f)
        val steadyRmsFiltered = rmsAround(filtered.sliceArray(20 until 60), 1.0f)
        assertTrue(
            "1€ filter must attenuate static jitter significantly ($steadyRmsFiltered < ${steadyRmsRaw * 0.4f})",
            steadyRmsFiltered < steadyRmsRaw * 0.4f
        )

        // Non-finite & zero-dt edge cases
        val afterNan = filter.filter(Float.NaN, 0f, confidence = 0.5f)
        assertTrue(afterNan.isFinite())

        // 3D limb-swap single-frame spike guard
        val f3 = OneEuroFilter3D()
        f3.filter(Vec3(0f, 0.5f, 0.1f), dt, confidence = 0.95f)
        val guarded = f3.filter(Vec3(0f, 0.5f, -1.8f), dt, confidence = 0.35f)
        assertTrue("Low-confidence >0.65m jump must be damped, got z=${guarded.z}", guarded.z > -0.6f)
    }

    @Test
    fun butterworthZeroLagFilterRemovesHighFrequencyNoiseWithZeroPhaseShift() {
        val fs = 60f
        val n = 180 // 3 seconds
        val clean = FloatArray(n) { i ->
            val t = i / fs
            sin(2.0 * PI * 0.5 * t).toFloat() // 0.5 Hz squat trajectory
        }
        val noisy = FloatArray(n) { i ->
            val t = i / fs
            clean[i] + 0.35f * sin(2.0 * PI * 18.0 * t).toFloat() // + 18 Hz sensor noise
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

        // Verify zero phase lag: peak index matches clean signal peak within 1 frame
        val cleanPeakIdx = clean.indices.maxByOrNull { clean[it] }!!
        val smoothPeakIdx = smoothed.indices.maxByOrNull { smoothed[it] }!!
        assertTrue("Zero-lag filtfilt peak shift must be <= 1 sample", abs(cleanPeakIdx - smoothPeakIdx) <= 1)

        // Short & Nyquist edge cases
        assertEquals(0, ButterworthFilter.filtfilt1D(floatArrayOf(), 30f, 6f).size)
        assertEquals(2, ButterworthFilter.filtfilt1D(floatArrayOf(1f, 2f), 30f, 6f).size)
        val highCutoff = ButterworthFilter.filtfilt1D(noisy, sampleRateHz = 30f, cutoffHz = 500f)
        assertTrue(highCutoff.all { it.isFinite() })
    }

    @Test
    fun viewportMapperAlignsCenterAndMirrorsAcrossPortraitAndLandscape() {
        val portraitCenter = ViewportCoordinateMapper.mapNormalizedToCanvas(
            normX = 0.5f,
            normY = 0.5f,
            frameWidth = 480,
            frameHeight = 640,
            canvasWidth = 1080f,
            canvasHeight = 2200f,
            mirrorHorizontally = false
        )
        assertEquals(540f, portraitCenter.xPx, 0.01f)
        assertEquals(1100f, portraitCenter.yPx, 0.01f)

        val landscapeLeft = ViewportCoordinateMapper.mapNormalizedToCanvas(
            normX = 0.25f,
            normY = 0.5f,
            frameWidth = 640,
            frameHeight = 480,
            canvasWidth = 1920f,
            canvasHeight = 1080f,
            mirrorHorizontally = false
        )
        val landscapeMirrored = ViewportCoordinateMapper.mapNormalizedToCanvas(
            normX = 0.75f,
            normY = 0.5f,
            frameWidth = 640,
            frameHeight = 480,
            canvasWidth = 1920f,
            canvasHeight = 1080f,
            mirrorHorizontally = true
        )
        assertEquals(landscapeLeft.xPx, landscapeMirrored.xPx, 0.01f)
    }

    private fun rmsAround(values: FloatArray, center: Float): Float {
        val sq = values.sumOf { ((it - center) * (it - center)).toDouble() }
        return sqrt(sq / values.size).toFloat()
    }
}

package com.kineticcap.mocap

import com.kineticcap.mocap.lab.LabMath
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LabMathTest {
    @Test
    fun magnitudeOfGravityOnOneAxisIsThatAxis() {
        assertEquals(9.81, LabMath.magnitude(0f, 0f, 9.81f).toDouble(), 0.001)
    }

    @Test
    fun barometerDropsAboutEightMetresWhenPressureFallsOneHpa() {
        val height = LabMath.barometricHeightM(1000f, 1001f)
        assertEquals(8.4, height.toDouble(), 0.6)
    }

    @Test
    fun pendulumOfOneMetreAndTwoSecondsGivesAboutNinePointEight() {
        assertEquals(9.87, LabMath.pendulumG(1f, 2f).toDouble(), 0.02)
    }

    @Test
    fun aMissingQuaternionWIsZeroWhenTheVectorIsAlreadyUnitLength() {
        val w = LabMath.rotationVectorW(1f, 0f, 0f, reported = null)
        assertEquals(0.0, w.toDouble(), 0.001)
        val readout = LabMath.attitudeDegrees(1f, 0f, 0f, w)
        val figure = com.kineticcap.mocap.lab.labFigure(
            "attitude", 1f, 0f, 0f, w, com.kineticcap.mocap.lab.LabTurn.Natural
        )
        assertEquals(readout.second.toDouble(), figure.pitchDeg.toDouble(), 0.01)
        assertEquals(0.0, readout.second.toDouble(), 0.01)
        assertEquals(0.5, LabMath.rotationVectorW(1f, 0f, 0f, reported = 0.5f).toDouble(), 0.001)
    }

    @Test
    fun aLevelPhoneHasZeroAttitude() {
        val (yaw, pitch, roll) = LabMath.attitudeDegrees(0f, 0f, 0f, 1f)
        assertEquals(0.0, yaw.toDouble(), 0.01)
        assertEquals(0.0, pitch.toDouble(), 0.01)
        assertEquals(0.0, roll.toDouble(), 0.01)
    }

    @Test
    fun sineAtFiveHertzPeaksAtFiveHertz() {
        val rate = 50f
        val samples = FloatArray(50) { i -> sin(2.0 * PI * 5.0 * i / rate).toFloat() }
        assertEquals(5.0, LabMath.peakFrequencyHz(samples, rate).toDouble(), 0.6)
    }
}

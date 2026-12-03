package com.kineticcap.mocap

import com.kineticcap.mocap.capture.TakeTally
import com.kineticcap.mocap.capture.bodyFrame
import com.kineticcap.mocap.capture.cameraAimedAway
import com.kineticcap.mocap.capture.frameGap
import com.kineticcap.mocap.capture.maxFrameGapMs
import com.kineticcap.mocap.capture.moreSentences
import com.kineticcap.mocap.capture.phoneTilted
import com.kineticcap.mocap.capture.preRollIndexes
import com.kineticcap.mocap.capture.readySentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMoreTest {
    private fun body(span: Float = 0.6f): Triple<FloatArray, FloatArray, FloatArray> {
        val x = FloatArray(33) { 0.5f }
        val y = FloatArray(33) { 0.5f }
        val c = FloatArray(33) { 0.9f }
        y[0] = 0.04f
        y[27] = 0.04f + span
        y[28] = 0.04f + span
        return Triple(x, y, c)
    }

    @Test
    fun shouldersKneesDistanceAndABlockedLegAreNamed() {
        val (x, y, c) = body()
        y[11] = 0.01f
        val shoulders = bodyFrame(x, y, c)
        assertTrue(shoulders.shouldersOut)
        assertEquals("Shoulders out of view.", moreSentences(shoulders, 0f, 0f, 0L))
        y[11] = 0.4f
        y[25] = 0.99f
        assertTrue(bodyFrame(x, y, c).kneesOut)
        val (fx, fy, fc) = body(span = 0.2f)
        assertTrue(bodyFrame(fx, fy, fc).tooFar)
        val (cx, cy, cc) = body(span = 0.91f)
        assertTrue(bodyFrame(cx, cy, cc).tooClose)
        c[25] = 0.1f
        assertTrue(bodyFrame(x, y, c).legBlocked)
        c.fill(0.1f)
        assertFalse(bodyFrame(x, y, c).shouldersOut)
    }

    @Test
    fun tiltAimGapPreRollAndReadyUseTheShippedLines() {
        assertTrue(phoneTilted(25f))
        assertFalse(phoneTilted(5f))
        assertTrue(cameraAimedAway(70f))
        assertFalse(cameraAimedAway(20f))
        val stamps = listOf(0L, 40L, 80L, 400L)
        assertEquals(320L, maxFrameGapMs(stamps))
        assertTrue(frameGap(maxFrameGapMs(stamps)))
        assertFalse(frameGap(40L))
        assertEquals(listOf(2, 3), preRollIndexes(listOf(0L, 500L, 1200L, 1800L), windowMs = 1_000L))
        assertEquals("", readySentence(400L))
        assertEquals("Ready.", readySentence(1_000L))
    }

    @Test
    fun theTakeTallyResetsAndNamesAMissingNeutralPoseOnce() {
        val tally = TakeTally()
        tally.posed = 10
        tally.feet = 4
        val reasons = tally.reasons(emptyList(), rawFps = 30f, timeLimitHit = false, neutralMissing = true)
        assertTrue(reasons.contains("Feet out of view"))
        assertTrue(reasons.contains("Neutral pose not calibrated"))
        tally.reset()
        assertEquals(0, tally.posed)
        assertTrue(tally.reasons(emptyList(), 30f, false, false).isEmpty())
    }
}

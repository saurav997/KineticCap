package com.kineticcap.mocap

import com.kineticcap.mocap.capture.FEET_OUT_REASON
import com.kineticcap.mocap.capture.feetOutOfView
import com.kineticcap.mocap.capture.feetWarnForSession
import com.kineticcap.mocap.capture.framingSentence
import com.kineticcap.mocap.capture.headOutOfView
import com.kineticcap.mocap.capture.headSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramingTest {
    private fun body(ankleY: Float = 0.8f, ankleConfidence: Float = 0.9f): Triple<FloatArray, FloatArray, FloatArray> {
        val x = FloatArray(33) { 0.5f }
        val y = FloatArray(33) { 0.5f }
        val c = FloatArray(33) { 0.1f }
        listOf(11, 12, 23, 24).forEach { c[it] = 0.9f }
        listOf(27, 28, 29, 30).forEach {
            y[it] = ankleY
            c[it] = ankleConfidence
        }
        return Triple(x, y, c)
    }

    @Test
    fun feetBelowTheMarginSayStepBackAndAnEmptyPreviewStaysQuiet() {
        val (x, y, c) = body(ankleY = 0.99f)
        assertTrue(feetOutOfView(x, y, c))
        assertEquals("Feet out of view.", framingSentence(true))
        c.fill(0.1f)
        assertFalse(feetOutOfView(x, y, c))
    }

    @Test
    fun feetInsideTheMarginAreFineAndAShortSlipDoesNotWarnTheSession() {
        val (x, y, c) = body(ankleY = 0.8f)
        assertFalse(feetOutOfView(x, y, c))
        assertEquals("", framingSentence(false))
        assertFalse(feetWarnForSession(feetOutFrames = 2, posedFrames = 50))
        assertTrue(feetWarnForSession(feetOutFrames = 5, posedFrames = 50))
        assertEquals("Feet out of view", FEET_OUT_REASON)
    }

    @Test
    fun aNoseAboveTheMarginSaysStepBackAndAFullBodyStaysQuiet() {
        val (x, y, c) = body()
        c[0] = 0.9f
        y[0] = 0.2f
        assertFalse(headOutOfView(x, y, c))
        y[0] = 0.01f
        assertTrue(headOutOfView(x, y, c))
        assertEquals("Head out of view.", headSentence(true))
        c[0] = 0.1f
        assertTrue(headOutOfView(x, y, c))
        c.fill(0.1f)
        assertFalse(headOutOfView(x, y, c))
    }
}

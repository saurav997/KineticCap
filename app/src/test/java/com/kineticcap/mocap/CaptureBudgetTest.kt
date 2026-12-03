package com.kineticcap.mocap

import com.kineticcap.mocap.capture.LOW_FPS_REASON
import com.kineticcap.mocap.capture.TIME_LIMIT_MS
import com.kineticcap.mocap.capture.TOO_DARK_REASON
import com.kineticcap.mocap.capture.lowFrameRate
import com.kineticcap.mocap.capture.lowFrameRateSentence
import com.kineticcap.mocap.capture.timeLimitReached
import com.kineticcap.mocap.capture.tooDark
import com.kineticcap.mocap.capture.tooDarkSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureBudgetTest {
    @Test
    fun aSlowTakeSaysSoAndANormalRateStaysQuiet() {
        assertTrue(lowFrameRate(12f))
        assertEquals("Low frame rate.", lowFrameRateSentence(12f))
        assertFalse(lowFrameRate(24f))
        assertFalse(lowFrameRate(0f))
        assertEquals("Low frame rate", LOW_FPS_REASON)
    }

    @Test
    fun fiveMinutesEndsTheTake() {
        assertFalse(timeLimitReached(TIME_LIMIT_MS - 1))
        assertTrue(timeLimitReached(TIME_LIMIT_MS))
        assertEquals(300_000L, TIME_LIMIT_MS)
    }

    @Test
    fun aDimRoomSaysTooDarkAndAMissingSensorDoesNot() {
        assertTrue(tooDark(8f))
        assertEquals("Too dark.", tooDarkSentence(8f))
        assertFalse(tooDark(80f))
        assertFalse(tooDark(Float.NaN))
        assertEquals("Too dark", TOO_DARK_REASON)
    }
}

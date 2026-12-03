package com.kineticcap.mocap

import com.kineticcap.mocap.capture.DEVICE_HOT_REASON
import com.kineticcap.mocap.capture.deviceHot
import com.kineticcap.mocap.capture.deviceHotForSession
import com.kineticcap.mocap.capture.deviceHotSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHeatTest {
    @Test
    fun aForecastNearSevereSaysTheDeviceIsHot() {
        assertTrue(deviceHot(headroom = 0.9f, throttleLevel = 0))
        assertEquals("Device hot. Expect a lower frame rate.", deviceHotSentence(0.9f, 0))
        assertTrue(deviceHotForSession(peakHeadroom = 0.9f, severeDuringTake = false))
        assertEquals("Device hot", DEVICE_HOT_REASON)
    }

    @Test
    fun aCoolPhoneStaysQuietAndAMissingForecastDoesNotInventHeat() {
        assertFalse(deviceHot(headroom = 0.2f, throttleLevel = 0))
        assertEquals("", deviceHotSentence(0.2f, 0))
        assertFalse(deviceHot(headroom = Float.NaN, throttleLevel = 0))
        assertFalse(deviceHotForSession(peakHeadroom = Float.NaN, severeDuringTake = false))
        assertTrue(deviceHot(headroom = Float.NaN, throttleLevel = 2))
        assertTrue(deviceHotForSession(peakHeadroom = Float.NaN, severeDuringTake = true))
    }
}

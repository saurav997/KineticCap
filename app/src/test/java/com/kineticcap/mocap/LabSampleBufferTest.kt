package com.kineticcap.mocap

import com.kineticcap.mocap.lab.LabSampleBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabSampleBufferTest {
    @Test
    fun aQueuedSampleFromThePreviousRegistrationCannotFillTheNextOne() {
        val buffer = LabSampleBuffer()
        val acceleration = buffer.open()
        assertTrue(buffer.write(acceleration, floatArrayOf(9.81f, 0.2f, 0.1f), 3))
        assertEquals(9.81f, buffer.read(acceleration)!![0], 0.001f)

        buffer.close()
        val light = buffer.open()
        assertFalse(buffer.write(acceleration, floatArrayOf(9.81f, 0.2f, 0.1f), 3))
        assertNull(buffer.read(light))
        assertNull(buffer.read(acceleration))

        assertTrue(buffer.write(light, floatArrayOf(12f), 1))
        val sample = buffer.read(light)
        assertEquals(1, sample!!.size)
        assertEquals(12f, sample[0], 0.001f)
    }
}

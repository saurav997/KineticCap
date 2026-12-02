package com.kineticcap.mocap

import com.kineticcap.mocap.camera.CameraZoomMath
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraZoomMathTest {

    @Test
    fun pinchStaysInsideTheWidestAndTightestRatios() {
        assertEquals(1f, CameraZoomMath.pinch(1f, 0.4f, 1f, 4f), 0.001f)
        assertEquals(4f, CameraZoomMath.pinch(3f, 2f, 1f, 4f), 0.001f)
        assertEquals(0.6f, CameraZoomMath.pinch(0.6f, 0.5f, 0.6f, 4f), 0.001f)
        assertEquals(2f, CameraZoomMath.pinch(1f, 2f, 0.5f, 8f), 0.001f)
    }

    @Test
    fun aBadPinchFallsBackToTheWidestRatio() {
        assertEquals(0.7f, CameraZoomMath.pinch(Float.NaN, 1f, 0.7f, 3f), 0.001f)
    }
}

package com.kineticcap.mocap

import com.kineticcap.mocap.capture.GyroSample
import com.kineticcap.mocap.capture.RotationWindow
import com.kineticcap.mocap.capture.cameraStill
import com.kineticcap.mocap.capture.cameraStillSentence
import com.kineticcap.mocap.capture.camerasMovedForSolve
import com.kineticcap.mocap.capture.rotationWindowDeg
import com.kineticcap.mocap.data.sync.SessionSyncRecord
import com.kineticcap.mocap.data.sync.sessionCloudExtras
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraStillTest {
    @Test
    fun aOneSecondPanOfTwoDegreesSaysHoldStill() {
        val start = 1_000_000_000L
        val samples = ArrayList<GyroSample>()
        val rate = Math.toRadians(2.0).toFloat()
        for (step in 0..10) {
            val t = start + step * 100_000_000L
            samples += GyroSample(t, rate, 0f, 0f)
        }
        val turned = rotationWindowDeg(samples, start + 1_000_000_000L)
        assertEquals(2.0, turned.toDouble(), 0.15)
        assertEquals("Hold the phone still.", cameraStillSentence(turned, hasGyro = true, peakMoved = false))
        val saved = cameraStill(peakWindowDeg = turned, gravityDriftDeg = 0.2f, hasGyro = true)
        assertEquals("WARN", saved.status)
        assertTrue(saved.reasons.contains("Camera moved"))
    }

    @Test
    fun aSmallGyroBiasStaysStillAndAPanGravityCannotSeeIsStillCaught() {
        val window = RotationWindow()
        val bias = Math.toRadians(0.3).toFloat()
        var deg = 0f
        val start = 5_000_000_000L
        for (step in 0..20) {
            deg = window.add(start + step * 50_000_000L, 0f, bias, 0f)
        }
        assertTrue(deg < 2f)
        val still = cameraStill(deg, gravityDriftDeg = 0.4f, hasGyro = true)
        assertEquals("PASS", still.status)
        assertTrue(still.reasons.isEmpty())
        val pan = cameraStill(peakWindowDeg = 2.4f, gravityDriftDeg = 0.1f, hasGyro = true)
        assertEquals("WARN", pan.status)
        assertTrue(pan.reasons.contains("Camera moved"))
        assertTrue(camerasMovedForSolve(0.1f, pan))
        val level = cameraStill(peakWindowDeg = 0.2f, gravityDriftDeg = 0.4f, hasGyro = true)
        assertTrue(!camerasMovedForSolve(0.4f, level))
        val reduced = cameraStill(peakWindowDeg = 0f, gravityDriftDeg = 1f, hasGyro = false)
        assertTrue(!camerasMovedForSolve(1f, reduced))
    }

    @Test
    fun withoutAGyroscopeTheCheckSaysSoAndStillUsesGravityTilt() {
        val reduced = cameraStill(peakWindowDeg = 0f, gravityDriftDeg = 1f, hasGyro = false)
        assertEquals("WARN", reduced.status)
        assertEquals(listOf("Reduced static check"), reduced.reasons)
        assertEquals("Camera still. Gravity only.", reduced.sentence)
        val tilted = cameraStill(peakWindowDeg = 0f, gravityDriftDeg = 6f, hasGyro = false)
        assertTrue(tilted.reasons.contains("Camera tilted"))
        assertTrue(tilted.reasons.contains("Reduced static check"))
    }

    @Test
    fun theSessionPayloadPublishesTheVerdictForFirestore() {
        val record = SessionSyncRecord(
            id = "s1",
            title = "Squat",
            activityTag = "Squat",
            createdAtEpochMs = 1L,
            durationMs = 2000L,
            fps = 30f,
            frameCount = 60,
            modelName = "MediaPipe",
            peakKneeFlexionRight = 80f,
            peakKneeFlexionLeft = 78f,
            updatedAtEpochMs = 2L,
            qcStatus = "WARN",
            qcReasons = listOf("Camera moved")
        )
        val payload = Json { encodeDefaults = true }.encodeToString(record)
        val extras = sessionCloudExtras(payload)
        assertEquals("WARN", extras["qcStatus"])
        assertEquals(listOf("Camera moved"), extras["qcReasons"])
        val older = payload.replace(",\"qcStatus\":\"WARN\",\"qcReasons\":[\"Camera moved\"]", "")
        val legacy = sessionCloudExtras(older)
        assertEquals("PASS", legacy["qcStatus"])
    }
}

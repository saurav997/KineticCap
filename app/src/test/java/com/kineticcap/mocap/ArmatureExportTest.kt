package com.kineticcap.mocap

import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.export.ArmatureExportConfig
import com.kineticcap.mocap.export.ArmatureHierarchy
import com.kineticcap.mocap.export.BvhExporter
import com.kineticcap.mocap.export.GlbArmatureExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class ArmatureExportTest {
    @Test
    fun glbIsValidAndQuaternionsStayOnOneHemisphere() {
        val bytes = GlbArmatureExporter.export(session(30, 175f), ArmatureExportConfig(175f, applyButterworthFilter = false))
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, buf.int)
        assertEquals(2, buf.int)
        assertEquals(bytes.size, buf.int)
        val jsonLen = buf.int
        assertEquals(0x4E4F534A, buf.int)
        val jsonBytes = ByteArray(jsonLen)
        buf.get(jsonBytes)
        val root = Json.parseToJsonElement(jsonBytes.toString(Charsets.UTF_8).trim()).jsonObject
        assertEquals(18, root["skins"]!!.jsonArray[0].jsonObject["joints"]!!.jsonArray.size)
        val ibm = root["accessors"]!!.jsonArray[0].jsonObject
        assertEquals("MAT4", ibm["type"]!!.jsonPrimitive.content)
        assertEquals(18, ibm["count"]!!.jsonPrimitive.content.toInt())
        val nodes = root["nodes"]!!.jsonArray
        assertEquals("Hips", nodes[0].jsonObject["name"]!!.jsonPrimitive.content)
        val binLen = buf.int
        assertEquals(0x004E4942, buf.int)
        val bin = ByteArray(binLen)
        buf.get(bin)
        val quats = readQuats(bin, frames = 30)
        quats.forEach { q ->
            val n = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
            assertTrue(abs(n - 1.0) < 1e-3)
        }
        for (j in 0 until 18) {
            for (f in 1 until 30) {
                val a = quats[j * 30 + f - 1]
                val b = quats[j * 30 + f]
                val dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
                assertTrue(dot >= -1e-3)
            }
        }
    }

    @Test
    fun restOffsetsScaleWithConfirmedHeight() {
        val short = GlbArmatureExporter.export(session(8, 150f), ArmatureExportConfig(150f, applyButterworthFilter = false))
        val tall = GlbArmatureExporter.export(session(8, 195f), ArmatureExportConfig(195f, applyButterworthFilter = false))
        val shortY = chestY(short)
        val tallY = chestY(tall)
        assertEquals(1.3, (tallY / shortY).toDouble(), 0.002)
        val fromHelper = ArmatureHierarchy.restOffsetsMeters(195f)[1][1] / ArmatureHierarchy.restOffsetsMeters(150f)[1][1]
        assertEquals(1.3, fromHelper.toDouble(), 0.002)
    }

    @Test
    fun bvhCarriesFullBodyMotionOnFiftySevenChannels() {
        val bvh = BvhExporter.export(session(20, 175f), applyButterworthFilter = false)
        val rows = bvh.substringAfter("Frame Time:").lines().drop(1).filter { it.isNotBlank() }
        assertEquals(20, rows.size)
        val cols = rows.map { it.trim().split(" ") }
        cols.forEach { assertEquals(BvhExporter.EXPECTED_CHANNEL_COUNT, it.size) }
        fun column(index: Int) = cols.map { it[index].toFloat() }
        // Head is joint 3: channels 3 + 3*3 = 12..14. LeftUpArm joint 5 starts at 3+15=18.
        assertTrue(column(13).any { abs(it) > 0.5f })
        assertTrue(column(18).any { abs(it) > 0.5f } || column(19).any { abs(it) > 0.5f })
        assertTrue(column(39).any { abs(it) > 0.5f } || column(40).any { abs(it) > 0.5f })
    }

    @Test
    fun threeHundredFrameGlbStaysInsideTheCpuBudget() {
        val session = session(300, 175f)
        val start = System.nanoTime()
        val bytes = GlbArmatureExporter.export(session, ArmatureExportConfig(175f))
        val ms = (System.nanoTime() - start) / 1_000_000.0
        assertTrue("glb export took $ms ms", ms < 50.0)
        assertTrue(bytes.size > 1000)
    }

    private fun chestY(bytes: ByteArray): Float {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.int; buf.int; buf.int
        val jsonLen = buf.int
        buf.int
        val jsonBytes = ByteArray(jsonLen)
        buf.get(jsonBytes)
        val nodes = Json.parseToJsonElement(jsonBytes.toString(Charsets.UTF_8).trim()).jsonObject["nodes"]!!.jsonArray
        return nodes[1].jsonObject["translation"]!!.jsonArray[1].jsonPrimitive.content.toFloat()
    }

    private fun readQuats(bin: ByteArray, frames: Int): List<FloatArray> {
        val ibm = 18 * 16 * 4
        val times = frames * 4
        val trans = frames * 3 * 4
        val start = ibm + times + trans
        val out = ArrayList<FloatArray>()
        val bb = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
        for (j in 0 until 18) {
            for (f in 0 until frames) {
                val at = start + (j * frames + f) * 16
                out.add(floatArrayOf(bb.getFloat(at), bb.getFloat(at + 4), bb.getFloat(at + 8), bb.getFloat(at + 12)))
            }
        }
        return out
    }

    private fun session(frameCount: Int, heightCm: Float): CaptureSession {
        val fps = 30f
        val cal = CalibrationProfile(subjectHeightCm = heightCm, subjectMassKg = 72f, isCalibrated = true)
        val frames = List(frameCount) { i ->
            val t = i / fps
            val raw = BiomechanicalReferenceSimulator.generateFrame(t, SimulatedMovementPreset.DEEP_SQUAT, heightCm / 100f)
            val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, false)
            val angles = JointAngleCalculator.calculate(aligned, cal)
            PoseFrame(
                frameIndex = i + 1,
                timestampMs = (t * 1000f).toLong(),
                landmarks = aligned,
                openCapMarkers43 = OpenCapMarkerAugmenter43.augment(aligned, cal),
                jointAngles = angles,
                meanConfidence = 0.96f,
                inferenceLatencyMs = 3f
            )
        }
        return CaptureSession(
            id = "armature-test",
            title = "Squat",
            activityTag = "Deep Squat",
            createdAtEpochMs = 1L,
            durationMs = (frameCount / fps * 1000f).toLong(),
            fps = fps,
            frameCount = frames.size,
            modelName = "Reference",
            calibration = cal,
            summaryMetrics = JointAngleCalculator.summarizeSession(frames, fps),
            frames = frames
        )
    }
}

package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.export.BvhExporter
import com.kineticcap.mocap.export.JsonSessionExporter
import com.kineticcap.mocap.export.MotExporter
import com.kineticcap.mocap.export.TrcExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import com.kineticcap.mocap.ml.OnnxRtmPoseEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportersAndOnnxPipelineTest {

    private fun buildTestSession(frameCount: Int = 30): CaptureSession {
        val fps = 30f
        val cal = CalibrationProfile(subjectHeightCm = 175f, subjectMassKg = 72f, isCalibrated = true)
        val frames = List(frameCount) { i ->
            val t = i / fps
            val raw = BiomechanicalReferenceSimulator.generateFrame(t, SimulatedMovementPreset.DEEP_SQUAT, 1.75f)
            val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, false)
            val angles = JointAngleCalculator.calculate(aligned, cal)
            val markers = OpenCapMarkerAugmenter43.augment(aligned, cal)
            PoseFrame(
                frameIndex = i + 1,
                timestampMs = (t * 1000f).toLong(),
                landmarks = aligned,
                openCapMarkers43 = markers,
                jointAngles = angles,
                meanConfidence = 0.96f,
                inferenceLatencyMs = 4.0f
            )
        }
        return CaptureSession(
            id = "session-test-001",
            title = "Deep Squat Verification",
            activityTag = "Deep Squat",
            createdAtEpochMs = 1_764_590_000_000L,
            durationMs = 1000L,
            fps = fps,
            frameCount = frames.size,
            modelName = "RTMPose-m (ONNX Runtime)",
            calibration = cal,
            summaryMetrics = JointAngleCalculator.summarizeSession(frames, fps),
            frames = frames
        )
    }

    @Test
    fun trcExporterProducesValidOpenSim43MarkerFormat() {
        val session = buildTestSession(frameCount = 24)
        val trc = TrcExporter.export(session, fileName = "squat.trc")
        val lines = trc.trimEnd().lines()

        assertEquals("Header + 24 data rows = 29 lines", 5 + 24, lines.size)
        assertTrue(lines[0].startsWith("PathFileType\t4\t(X/Y/Z)\tsquat.trc"))
        assertTrue(lines[3].contains("C7") && lines[3].contains("r.ASIS") && lines[3].contains("L_mwrist"))
        assertTrue(lines[4].contains("X1\tY1\tZ1") && lines[4].contains("X43\tY43\tZ43"))
        assertFalse(trc.contains("NaN") || trc.contains("Infinity"))

        // Each data row must have Frame# + Time + 43 * 3 = 131 tab-delimited columns
        for (rowIdx in 5 until lines.size) {
            val cols = lines[rowIdx].split('\t')
            assertEquals("Row $rowIdx column count", 2 + 43 * 3, cols.size)
        }
    }

    @Test
    fun motExporterProducesValidOpenSimLaiUhlrich2022Coordinates() {
        val session = buildTestSession(frameCount = 20)
        val mot = MotExporter.export(session)
        assertTrue(mot.startsWith("Coordinates\nversion=1\nnRows=20\nnColumns=26\ninDegrees=yes"))
        assertTrue(mot.contains("endheader\n"))

        val afterHeader = mot.substringAfter("endheader\n").trimEnd().lines()
        assertEquals(1 + 20, afterHeader.size)
        val colHeaders = afterHeader[0].split('\t')
        assertEquals(26, colHeaders.size)
        assertTrue(colHeaders.contains("knee_angle_r") && colHeaders.contains("hip_flexion_l"))

        for (i in 1 until afterHeader.size) {
            val cols = afterHeader[i].split('\t')
            assertEquals(26, cols.size)
            cols.forEach { token -> assertTrue(token.toDouble().isFinite()) }
        }
    }

    @Test
    fun bvhAndJsonExportersProduceValidHierarchicalAndRoundTripOutputs() {
        val session = buildTestSession(frameCount = 15)
        val bvh = BvhExporter.export(session)
        assertTrue(bvh.contains("HIERARCHY") && bvh.contains("ROOT Hips") && bvh.contains("MOTION"))
        val motionDataLines = bvh.substringAfter("Frame Time:").lines().drop(1).filter { it.isNotBlank() }
        assertEquals(15, motionDataLines.size)
        motionDataLines.forEach { row ->
            val tokens = row.trim().split(' ')
            assertEquals(BvhExporter.EXPECTED_CHANNEL_COUNT, tokens.size)
        }

        val jsonText = JsonSessionExporter.export(session, pretty = false)
        val decoded = JsonSessionExporter.decode(jsonText)
        assertEquals("2.0", decoded.schemaVersion)
        assertEquals(session.id, decoded.session.id)
        assertEquals(15, decoded.session.frames.size)
        assertEquals(43, decoded.session.frames.first().openCapMarkers43.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptySessionExportThrowsCleanIllegalArgumentException() {
        val empty = buildTestSession(frameCount = 1).copy(frames = emptyList(), frameCount = 0)
        TrcExporter.export(empty)
    }

    @Test
    fun onnxPreprocessingSimCcDecoderAndCoco17LifterProduce33ValidLandmarks() {
        val engine = OnnxRtmPoseEngine()

        // 1. Verify CHW ImageNet normalization buffer kernel
        val dummyRgba = IntArray(64 * 48) { 0xFF808080.toInt() }
        val dstChw = FloatArray(3 * 256 * 192)
        engine.preprocessBilinearNormalized(dummyRgba, 48, 64, dstChw, 192, 256)
        assertTrue("Normalized CHW tensor must contain finite non-zero values", dstChw.all { it.isFinite() } && dstChw.any { it != 0f })

        // 2. Verify RTMPose SimCC dual-axis Gaussian peak decoding -> 33 anatomical landmarks
        val simX = Array(17) { k ->
            FloatArray(384) { bin -> if (bin == 192 + (k % 3 - 1) * 20) 9.0f else 0.0f }
        }
        val simY = Array(17) { k ->
            val peakBin = (80 + k * 22).coerceIn(0, 511)
            FloatArray(512) { bin -> if (bin == peakBin) 9.0f else 0.0f }
        }
        val decoded33 = engine.decodeSimCcLogits(simX, simY)
        assertEquals(33, decoded33.size)
        // k=0 (nose) has peak at 192 - 20 = 172; k=1 (left eye) has peak at 192 (0.50)
        assertEquals(172f / 384f, decoded33[0].normX, 0.01f)
        assertEquals(0.50f, decoded33[1].normX, 0.01f)
        assertEquals(80f / 512f, decoded33[0].normY, 0.01f)
        assertTrue(decoded33.all { it.worldVec().isFiniteVector() && it.confidence > 0.5f })

        // 3. Verify staged ONNX test graph artifact integrity when generated locally
        javaClass.classLoader?.getResourceAsStream("models/tiny_rtmpose_simcc.onnx")?.use { stream ->
            val modelBytes = stream.readBytes()
            assertTrue("ONNX ModelProto should be non-empty", modelBytes.size > 1024)
        }
    }
}

package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.export.BvhExporter
import com.kineticcap.mocap.export.CsvExporter
import com.kineticcap.mocap.export.JsonSessionExporter
import com.kineticcap.mocap.export.MotExporter
import com.kineticcap.mocap.export.TrcExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import com.kineticcap.mocap.ml.NormalizedCropWindow
import com.kineticcap.mocap.ml.OnnxRtmPoseEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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
            frames = frames,
            frameWidth = 640,
            frameHeight = 480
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
        assertTrue(colHeaders.contains("knee_angle_r") && colHeaders.contains("lumbar_extension"))

        for (i in 1 until afterHeader.size) {
            val cols = afterHeader[i].split('\t')
            assertEquals(26, cols.size)
            cols.forEach { token -> assertTrue(token.toDouble().isFinite()) }
        }
    }

    @Test
    fun bvhCsvAndJsonExportersProduceValidOutputsAndRoundTrip() {
        val session = buildTestSession(frameCount = 15)
        val bvh = BvhExporter.export(session)
        assertTrue(bvh.contains("HIERARCHY") && bvh.contains("ROOT Hips") && bvh.contains("MOTION"))
        val motionDataLines = bvh.substringAfter("Frame Time:").lines().drop(1).filter { it.isNotBlank() }
        assertEquals(15, motionDataLines.size)
        motionDataLines.forEach { row ->
            val tokens = row.trim().split(' ')
            assertEquals(BvhExporter.EXPECTED_CHANNEL_COUNT, tokens.size)
        }

        val csv = CsvExporter.export(session)
        val csvLines = csv.trimEnd().lines()
        assertEquals(1 + 15, csvLines.size)
        assertEquals(CsvExporter.HEADER_COLUMNS.size, csvLines.first().split(',').size)
        assertEquals(CsvExporter.HEADER_COLUMNS.size, csvLines.last().split(',').size)

        val jsonText = JsonSessionExporter.export(session, pretty = false)
        val decoded = JsonSessionExporter.decode(jsonText)
        assertEquals("2.0", decoded.schemaVersion)
        assertEquals(session.id, decoded.session.id)
        assertEquals(640, decoded.session.frameWidth)
        assertEquals(480, decoded.session.frameHeight)
        assertEquals(15, decoded.session.frames.size)
        assertEquals(43, decoded.session.frames.first().openCapMarkers43.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptySessionExportThrowsCleanIllegalArgumentException() {
        val empty = buildTestSession(frameCount = 1).copy(frames = emptyList(), frameCount = 0)
        TrcExporter.export(empty)
    }

    @Test
    fun onnxBilinearLetterboxSimCcAndCoco17ChiralityProduceAnatomicallyValid3DKinematics() {
        val engine = OnnxRtmPoseEngine()

        // 1. Verify true 4-tap bilinear interpolation (smooth monotone ramp, not staircase nearest-neighbor)
        val gradW = 4
        val gradH = 4
        val gradRgba = IntArray(gradW * gradH) { idx ->
            val x = idx % gradW
            val gray = x * 80 // 0, 80, 160, 240
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
        val dstChw = FloatArray(3 * 16 * 16)
        engine.preprocessBilinearNormalized(gradRgba, gradW, gradH, dstChw, 16, 16)
        val midRow = (8 * 16 until 9 * 16).map { dstChw[it] }
        val distinctValues = midRow.map { (it * 1000).toInt() }.distinct().size
        assertTrue("True bilinear upsampling of 4px gradient to 16px must yield >8 distinct values, got $distinctValues", distinctValues > 8)

        // 2. Verify 16:9 letterbox & zoomed person-ROI coordinate round-trip un-mapping
        val letterbox16x9 = engine.computeFullFrameLetterboxWindow(srcW = 1280, srcH = 720, dstW = 192, dstH = 256)
        assertEquals(0.5f, letterbox16x9.mapCropNormToFrameNormX(0.5f), 1e-4f)
        assertEquals(0.5f, letterbox16x9.mapCropNormToFrameNormY(0.5f), 1e-4f)

        val zoomedRoi = NormalizedCropWindow(centerX = 0.62f, centerY = 0.48f, widthNorm = 0.40f, heightNorm = 0.55f)
        val simX = Array(17) { FloatArray(384) { bin -> if (bin == 192) 10f else 0f } }
        val simY = Array(17) { FloatArray(512) { bin -> if (bin == 256) 10f else 0f } }
        val roiDecoded = engine.decodeSimCcLogits(simX, simY, zoomedRoi, 1280, 720)
        assertEquals("Zoomed ROI center must un-map to 0.62", 0.62f, roiDecoded[0].normX, 0.01f)
        assertEquals("Zoomed ROI center must un-map to 0.48", 0.48f, roiDecoded[0].normY, 0.01f)

        // 3. Verify COCO-17 person facing camera preserves Right-Handed OpenSim chirality (+Z = Subject Right)
        val standingCoco = arrayOf(
            Triple(0.50f, 0.16f, 0.95f), // 0 nose
            Triple(0.52f, 0.14f, 0.95f), Triple(0.48f, 0.14f, 0.95f), // 1,2 l_eye, r_eye
            Triple(0.54f, 0.16f, 0.92f), Triple(0.46f, 0.16f, 0.92f), // 3,4 l_ear, r_ear
            Triple(0.59f, 0.28f, 0.96f), Triple(0.41f, 0.28f, 0.96f), // 5,6 l_sh, r_sh
            Triple(0.72f, 0.28f, 0.95f), Triple(0.28f, 0.28f, 0.95f), // 7,8 l_elb, r_elb
            Triple(0.84f, 0.28f, 0.94f), Triple(0.16f, 0.28f, 0.94f), // 9,10 l_wri, r_wri
            Triple(0.55f, 0.53f, 0.97f), Triple(0.45f, 0.53f, 0.97f), // 11,12 l_hip, r_hip
            Triple(0.56f, 0.73f, 0.96f), Triple(0.44f, 0.73f, 0.96f), // 13,14 l_knee, r_knee
            Triple(0.56f, 0.92f, 0.95f), Triple(0.44f, 0.92f, 0.95f)  // 15,16 l_ank, r_ank
        )
        val liftedStanding = engine.liftCoco17ToBlazePose33(standingCoco, 192, 256)
        assertTrue(
            "Facing camera: RIGHT_HIP.worldZ must exceed LEFT_HIP.worldZ",
            liftedStanding[BodyLandmarkIndex.RIGHT_HIP.id].worldZ > liftedStanding[BodyLandmarkIndex.LEFT_HIP.id].worldZ
        )
        val standingAngles = JointAngleCalculator.calculate(liftedStanding)
        assertTrue("Facing camera pelvisRotation must be ~0° (not 180° inverted), got ${standingAngles.pelvisRotation}", abs(standingAngles.pelvisRotation) < 8f)
        assertTrue("Facing camera hipRotationRight must stay neutral, got ${standingAngles.hipRotationRight}", abs(standingAngles.hipRotationRight) < 12f)
        val markers43 = OpenCapMarkerAugmenter43.augment(liftedStanding, CalibrationProfile())
        val byName = markers43.associateBy { it.name }
        assertTrue("Facing camera r.ASIS must sit anterior (+X) to r.PSIS", byName.getValue("r.ASIS").x > byName.getValue("r.PSIS").x)

        // 4. Verify frontal squat COCO-17 foreshortening reconstructs deep 3D knee flexion (>75°)
        val squatCoco = standingCoco.clone().apply {
            this[11] = Triple(0.56f, 0.68f, 0.97f) // hips dropped near knees!
            this[12] = Triple(0.44f, 0.68f, 0.97f)
            this[5] = Triple(0.59f, 0.43f, 0.96f)  // shoulders dropped with hips
            this[6] = Triple(0.41f, 0.43f, 0.96f)
        }
        val liftedSquat = engine.liftCoco17ToBlazePose33(squatCoco, 192, 256)
        val squatAngles = JointAngleCalculator.calculate(liftedSquat)
        assertTrue(
            "Foreshortened frontal squat must reconstruct >75° 3D knee flexion, got ${squatAngles.kneeFlexionRight}",
            squatAngles.kneeFlexionRight > 75f
        )

        // 5. Verify SimCC Gaussian (σ = 5.66) high confidence vs blank-wall rejection (<10% conf)
        val gaussianX = Array(17) {
            FloatArray(384) { bin ->
                val d = (bin - 192f) / 5.66f
                (6.0 * kotlin.math.exp((-0.5f * d * d).toDouble())).toFloat()
            }
        }
        val gaussianY = Array(17) {
            FloatArray(512) { bin ->
                val d = (bin - 256f) / 5.66f
                (6.0 * kotlin.math.exp((-0.5f * d * d).toDouble())).toFloat()
            }
        }
        val gaussianDecoded = engine.decodeSimCcLogits(gaussianX, gaussianY)
        assertTrue(
            "Real RTMPose σ=5.66 Gaussian peak must yield >90% confidence, got ${gaussianDecoded[0].confidence}",
            gaussianDecoded[0].confidence > 0.90f
        )

        val blankX = Array(17) { FloatArray(384) { bin -> (bin % 3) * 0.03f } }
        val blankY = Array(17) { FloatArray(512) { bin -> (bin % 3) * 0.03f } }
        val blankDecoded = engine.decodeSimCcLogits(blankX, blankY)
        assertTrue(
            "Blank-wall flat SimCC logits must be gated to <10% confidence, got ${blankDecoded[0].confidence}",
            blankDecoded[0].confidence < 0.10f
        )

        // 5b. Verify real MMPose RTMPose-m SimCC logit scale (max ~0.86, negative lobe ~-0.25, Z ~3.4)
        // stays confident (>80%) while low-amplitude edge spike on blank gray (max ~0.15, Z ~5.5) is rejected (<10%)
        val mmposeX = Array(17) {
            FloatArray(384) { bin ->
                val d = (bin - 180f) / 6.0f
                (0.95 * kotlin.math.exp((-0.5f * d * d).toDouble()) - 0.18 * kotlin.math.sin(bin * 0.07)).toFloat()
            }
        }
        val mmposeY = Array(17) {
            FloatArray(512) { bin ->
                val d = (bin - 240f) / 6.0f
                (0.95 * kotlin.math.exp((-0.5f * d * d).toDouble()) - 0.18 * kotlin.math.cos(bin * 0.05)).toFloat()
            }
        }
        val mmposeDecoded = engine.decodeSimCcLogits(mmposeX, mmposeY)
        assertTrue(
            "MMPose RTMPose-m SimCC profile (prominence ~0.95, Z ~3.4) must yield >80% confidence, got ${mmposeDecoded[0].confidence}",
            mmposeDecoded[0].confidence > 0.80f
        )

        val edgeArtifactX = Array(17) { FloatArray(384) { bin -> if (bin == 383) 0.14f else 0.0f } }
        val edgeArtifactY = Array(17) { FloatArray(512) { bin -> if (bin == 511) 0.15f else 0.0f } }
        val edgeDecoded = engine.decodeSimCcLogits(edgeArtifactX, edgeArtifactY)
        assertTrue(
            "Blank-frame corner spike (prominence ~0.14, high Z) must be rejected (<10%), got ${edgeDecoded[0].confidence}",
            edgeDecoded[0].confidence < 0.10f
        )

        // 6. Verify MediaPipe World Landmark convention (+X image-right/subject-left, +Y down, -Z toward camera)
        val mpStanding = BodyLandmarkIndex.ALL.map { idx ->
            val ref = liftedStanding[idx.id]
            // Inverse of (-raw.z, -raw.y, -raw.x): raw = (-worldZ, -worldY, -worldX)
            ref.copy(worldX = -ref.worldZ, worldY = -ref.worldY, worldZ = -ref.worldX)
        }
        val mpAligned = GravityAligner.toOpenSimWorldLandmarks(
            rawLandmarks = mpStanding,
            calibration = CalibrationProfile(),
            inputIsMediaPipeConvention = true
        )
        val mpAngles = JointAngleCalculator.calculate(mpAligned)
        assertTrue(
            "MediaPipe world transform must preserve right-handedhip chirality",
            mpAligned[BodyLandmarkIndex.RIGHT_HIP.id].worldZ > mpAligned[BodyLandmarkIndex.LEFT_HIP.id].worldZ
        )
        assertTrue(
            "MediaPipe world transform facing camera must yield ~0° pelvisRotation, got ${mpAngles.pelvisRotation}",
            abs(mpAngles.pelvisRotation) < 8f
        )

        // 7. Verify staged ONNX test graph artifact is non-null & non-empty
        val stream = javaClass.classLoader?.getResourceAsStream("models/tiny_rtmpose_simcc.onnx")
        assertNotNull("Test resource models/tiny_rtmpose_simcc.onnx must exist", stream)
        stream!!.use {
            val modelBytes = it.readBytes()
            assertTrue("ONNX ModelProto should be non-empty", modelBytes.size > 1024)
        }
    }
}

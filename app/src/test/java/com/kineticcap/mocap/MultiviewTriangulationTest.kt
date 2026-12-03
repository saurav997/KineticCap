package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.Reconstruction
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.Vec3
import com.kineticcap.mocap.export.JsonSessionExporter
import com.kineticcap.mocap.export.TrcExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import com.kineticcap.mocap.multiview.JoinQrCodec
import com.kineticcap.mocap.multiview.Kc2vCodec
import com.kineticcap.mocap.multiview.MultiviewSolveOutcome
import com.kineticcap.mocap.multiview.MultiviewTriangulator
import com.kineticcap.mocap.multiview.PoseStreamSoA
import com.kineticcap.mocap.multiview.QrPairingHelper
import com.kineticcap.mocap.multiview.TwoPhoneCoordinator
import com.kineticcap.mocap.multiview.TwoPhoneStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Code-gate test suite implementing Tests 1–8 from `docs/triangulation_spec.md` §9
 * plus on-device ZXing QR encode/decode and TCP `KC2V` loopback transfer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MultiviewTriangulationTest {

    // Spec §9 Test 1: Known focal length, sensor size, and crop produce fx and fy within 1 percent.
    @Test
    fun knownFocalLengthSensorSizeAndCropProduceFxAndFyWithinOnePercent() {
        val focalMm = 4.25f
        val sensorWMm = 5.60f
        val sensorHMm = 4.20f
        val frameW = 1280
        val frameH = 720
        val cropW = 0.80f // 80% horizontal crop -> effective sensor width = 4.48 mm
        val cropH = 0.75f // 75% vertical crop -> effective sensor height = 3.15 mm

        val expectedFx = (focalMm / (sensorWMm * cropW)) * frameW // 1214.2857
        val expectedFy = (focalMm / (sensorHMm * cropH)) * frameH // 971.4286

        val kCropped = MultiviewTriangulator.computeCameraIntrinsics(
            focalLengthMm = focalMm,
            sensorWidthMm = sensorWMm,
            sensorHeightMm = sensorHMm,
            frameWidth = frameW,
            frameHeight = frameH,
            cropWidth = cropW,
            cropHeight = cropH
        )
        assertFalse(kCropped.intrinsicsApproximate)
        assertTrue(abs(kCropped.fx - expectedFx) / expectedFx < 0.01)
        assertTrue(abs(kCropped.fy - expectedFy) / expectedFy < 0.01)
        assertEquals(frameW * 0.5, kCropped.cx, 1e-6)
        assertEquals(frameH * 0.5, kCropped.cy, 1e-6)

        val kApprox = MultiviewTriangulator.computeCameraIntrinsics(
            focalLengthMm = focalMm,
            sensorWidthMm = sensorWMm,
            sensorHeightMm = sensorHMm,
            frameWidth = frameW,
            frameHeight = frameH,
            cropWidth = Float.NaN,
            cropHeight = Float.NaN
        )
        assertTrue(kApprox.intrinsicsApproximate)
        val expectedUncroppedFx = (focalMm / sensorWMm) * frameW
        assertTrue(abs(kApprox.fx - expectedUncroppedFx) / expectedUncroppedFx < 0.01)
    }

    // Spec §9 Test 2: Planted sub-frame lag of 7.4 frames recovered within 0.5 frame; unrelated signals < 0.4 rejected.
    @Test
    fun plantedSubframeLagRecoveredWithinHalfFrameAndUnrelatedSignalsRejected() {
        val fps = 30f
        val n = 150
        val plantedLag = 7.4f

        fun continuousSquat(frameIdx: Float): Float {
            val t = frameIdx / fps
            val armPulse = 95f * exp(-((t - 1.1f) * (t - 1.1f) / 0.045f).toDouble()).toFloat()
            val squatWave = 60f * sin((2.0 * PI * 0.55 * (t - 1.6f).coerceAtLeast(0f)).toDouble()).toFloat()
            return 320f - armPulse + squatWave
        }

        val ref = FloatArray(n) { f -> continuousSquat(f.toFloat()) }
        // Positive lag = 7.4 means the same physical motion occurs 7.4 samples later in guest array: guest[k] = ref(k - 7.4)
        val guest = FloatArray(n) { f -> continuousSquat(f.toFloat() - plantedLag) }

        val sync = MultiviewTriangulator.estimateSingleSeriesLag(ref, guest, fps = fps, maxLagFrames = 60)
        assertTrue("Expected sync lock on arm-raise + squat", sync.locked)
        assertTrue(
            "Expected lag within 0.5 frame of $plantedLag, got ${sync.lagFrames}",
            abs(sync.lagFrames - plantedLag) <= 0.5f
        )

        // Two unrelated signals must score < 0.4 and fail to lock
        val unrelatedA = FloatArray(n) { f -> 200f + 40f * sin(f * 0.13) .toFloat() }
        val unrelatedB = FloatArray(n) { f ->
            val u = (f * 37 % 29) / 29f
            200f + 40f * cos(f * 0.47 + u * 2.1).toFloat()
        }
        val badSync = MultiviewTriangulator.estimateSingleSeriesLag(unrelatedA, unrelatedB, fps = fps, maxLagFrames = 40)
        assertTrue("Unrelated signals must score < 0.4, got ${badSync.winningScore}", badSync.winningScore < 0.4f)
        assertFalse(badSync.locked)
    }

    // Spec §9 Test 3 & Test 4 & Test 8:
    // - Two synthetic cameras 30 degrees apart reconstruct knee within 15 mm and knee flexion within 3 deg after height scale.
    // - Confidence 0.05 is dropped -> non-finite (NaN), confidence 0, NOT (0, 0, 0).
    // - Gravity drift > 5 deg rejects TwoPhoneDlt with "The cameras moved. Calibrate again."
    @Test
    fun twoCameras30DegreesApartReconstructKneeWithin15mmAnd3DegreesAndDropLowConfidenceToNaN() {
        val fixture = buildSyntheticTwoCameraSquatFixture(angleSeparationDeg = 30.0, frameCount = 60)

        // Drop landmark 19 (left index finger) on frame 0 to confidence 0.05 to verify Test 4 simultaneously
        fixture.guest.confidence[0 * 33 + 19] = 0.05f

        val outcome = MultiviewTriangulator.solveTwoPhoneTrial(
            trialId = fixture.trialId,
            title = "Synthetic Stereo Squat",
            activityTag = "Deep Squat",
            hub = fixture.hub,
            guest = fixture.guest,
            hubCalibration = fixture.calibration
        )
        assertTrue("Expected TwoPhoneDlt solve success, got $outcome", outcome is MultiviewSolveOutcome.Success)
        val solved = (outcome as MultiviewSolveOutcome.Success).session
        assertEquals(Reconstruction.TwoPhoneDlt, solved.reconstruction)
        assertEquals("Two-phone DLT", solved.modelName)
        assertEquals(fixture.trialId, solved.id)
        assertEquals(fixture.trialId, solved.trialId)

        // Test 4 check: frame 0 landmark 19 had confidence 0.05 -> must be non-finite & conf 0, NEVER (0,0,0)
        val droppedLm = solved.frames[0].landmarks[19]
        assertEquals(0f, droppedLm.confidence, 1e-6f)
        assertTrue("Dropped point worldX must be non-finite (NaN)", !droppedLm.worldX.isFinite())
        assertTrue("Dropped point worldY must be non-finite (NaN)", !droppedLm.worldY.isFinite())
        assertTrue("Dropped point worldZ must be non-finite (NaN)", !droppedLm.worldZ.isFinite())

        // Test 3 check: compare reconstructed right knee position & knee flexion at peak squat frame against ground truth
        val peakIdx = 32
        val gtLandmarks = fixture.groundTruthFrames[peakIdx]
        val recLandmarks = solved.frames[peakIdx].landmarks

        val gtKnee = gtLandmarks[BodyLandmarkIndex.RIGHT_KNEE.id].worldVec()
        val recKnee = recLandmarks[BodyLandmarkIndex.RIGHT_KNEE.id].worldVec()
        val kneePosErrMeters = gtKnee.distanceTo(recKnee)
        assertTrue(
            "Right knee 3D error must be <= 0.015 m (15 mm), got ${kneePosErrMeters * 1000f} mm",
            kneePosErrMeters <= 0.015f
        )

        val gtAngles = JointAngleCalculator.calculate(gtLandmarks, fixture.calibration)
        val recAngles = solved.frames[peakIdx].jointAngles
        val kneeAngleErrDeg = abs(recAngles.kneeFlexionRight - gtAngles.kneeFlexionRight)
        assertTrue(
            "Knee flexion error must be <= 3.0 deg, got $kneeAngleErrDeg deg (gt=${gtAngles.kneeFlexionRight}, rec=${recAngles.kneeFlexionRight})",
            kneeAngleErrDeg <= 3.0f
        )

        // Test 8 check: Gravity drift > 5 degrees must fail and not produce TwoPhoneDlt
        val tiltedStopGravity = Vec3(1.45f, -9.70f, 0f) // ~8.5 deg tilt (> 5 deg threshold)
        val movedOutcome = MultiviewTriangulator.solveTwoPhoneTrial(
            trialId = fixture.trialId,
            title = "Moved Rig",
            activityTag = "Deep Squat",
            hub = fixture.hub,
            guest = fixture.guest,
            hubCalibration = fixture.calibration,
            hubStopGravity = tiltedStopGravity
        )
        assertTrue(movedOutcome is MultiviewSolveOutcome.Failure)
        assertEquals(
            MultiviewTriangulator.ERR_CAMERAS_MOVED,
            (movedOutcome as MultiviewSolveOutcome.Failure).message
        )

        val pannedHub = streamWithGravity(fixture.hub, Vec3(Float.NaN, Float.NaN, Float.NaN))
        val panned = MultiviewTriangulator.solveTwoPhoneTrial(
            trialId = fixture.trialId,
            title = "Panned Rig",
            activityTag = "Deep Squat",
            hub = pannedHub,
            guest = fixture.guest,
            hubCalibration = fixture.calibration
        )
        assertTrue(panned is MultiviewSolveOutcome.Failure)
        assertEquals(
            MultiviewTriangulator.ERR_CAMERAS_MOVED,
            (panned as MultiviewSolveOutcome.Failure).message
        )
    }

    private fun streamWithGravity(source: com.kineticcap.mocap.multiview.PoseStreamSoA, gravity: Vec3) =
        com.kineticcap.mocap.multiview.PoseStreamSoA(
            frameCount = source.frameCount,
            landmarkCount = source.landmarkCount,
            frameWidth = source.frameWidth,
            frameHeight = source.frameHeight,
            focalLengthMm = source.focalLengthMm,
            sensorWidthMm = source.sensorWidthMm,
            sensorHeightMm = source.sensorHeightMm,
            cropLeft = source.cropLeft,
            cropTop = source.cropTop,
            cropWidth = source.cropWidth,
            cropHeight = source.cropHeight,
            gravityX = gravity.x,
            gravityY = gravity.y,
            gravityZ = gravity.z,
            subjectHeightM = source.subjectHeightM,
            modelName = source.modelName,
            timeNs = source.timeNs,
            normX = source.normX,
            normY = source.normY,
            confidence = source.confidence
        )

    // Spec §9 Test 5: KC2V little-endian binary wire round-trip with zero JSON step.
    @Test
    fun kc2vLittleEndianBinaryRoundTripsExactSoAArrays() {
        val fixture = buildSyntheticTwoCameraSquatFixture(angleSeparationDeg = 30.0, frameCount = 12)
        val original = fixture.guest
        val blob = Kc2vCodec.encode(original)

        // Verify magic 'K','C','2','V' and little-endian uint16 version = 1
        assertEquals('K'.code.toByte(), blob[0])
        assertEquals('C'.code.toByte(), blob[1])
        assertEquals('2'.code.toByte(), blob[2])
        assertEquals('V'.code.toByte(), blob[3])
        val leVersion = ByteBuffer.wrap(blob, 4, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
        assertEquals(1, leVersion)

        val decoded = Kc2vCodec.decode(blob)
        assertEquals(original.frameCount, decoded.frameCount)
        assertEquals(original.landmarkCount, decoded.landmarkCount)
        assertEquals(original.frameWidth, decoded.frameWidth)
        assertEquals(original.frameHeight, decoded.frameHeight)
        assertEquals(original.focalLengthMm, decoded.focalLengthMm, 1e-6f)
        assertEquals(original.modelName, decoded.modelName)
        assertArrayEquals(original.timeNs, decoded.timeNs)
        assertArrayEquals(original.normX, decoded.normX, 1e-6f)
        assertArrayEquals(original.normY, decoded.normY, 1e-6f)
        assertArrayEquals(original.confidence, decoded.confidence, 1e-6f)
    }

    // Spec §9 Test 6 + Phase B Gate: Join QR URI strict validation, ZXing bitmap round-trip, and TCP KC2V transfer.
    @Test
    fun joinQrUriRejectsExtraAccountParametersAndTwoSocketKc2vTransferCompletes() = runBlocking {
        val validUuid = "550e8400-e29b-41d4-a716-446655440000"
        val encoded = JoinQrCodec.encode(validUuid)
        assertEquals("kineticcap://join?v=1&trialId=$validUuid", encoded)
        assertEquals(validUuid, JoinQrCodec.parseTrialId(encoded))

        // Reject extra account id, second uid, wrong version, or extra params
        assertNull(JoinQrCodec.parseTrialId("kineticcap://join?v=1&trialId=$validUuid&accountId=abc"))
        assertNull(JoinQrCodec.parseTrialId("kineticcap://join?v=1&trialId=$validUuid&uid=user2"))
        assertNull(JoinQrCodec.parseTrialId("kineticcap://join?v=2&trialId=$validUuid"))
        assertNull(JoinQrCodec.parseTrialId("https://join?v=1&trialId=$validUuid"))
        assertNull(JoinQrCodec.parseTrialId("kineticcap://join?v=1&trialId=not-a-uuid"))

        // On-device ZXing QR bitmap encode -> RGBA decode round-trip
        val qrBmp = QrPairingHelper.generateJoinQrBitmap(validUuid, sizePx = 320)
        val pixels = IntArray(qrBmp.width * qrBmp.height)
        qrBmp.getPixels(pixels, 0, qrBmp.width, 0, 0, qrBmp.width, qrBmp.height)
        assertEquals(validUuid, QrPairingHelper.decodeJoinTrialIdFromRgba(pixels, qrBmp.width, qrBmp.height))

        // Phase B TCP loopback: Hub listener + Guest socket handshake + KC2V binary send
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receivedLatch = CountDownLatch(1)
        val receivedSoA = AtomicReference<PoseStreamSoA?>(null)

        val hubCoord = TwoPhoneCoordinator(
            context = null,
            scope = scope,
            onSyncedRecordingStart = { _, _ -> },
            onRemoteStopRequested = {},
            onGuestKc2vReceivedOnHub = { _, guestSoA ->
                receivedSoA.set(guestSoA)
                receivedLatch.countDown()
            },
            onPeerDisconnectedDuringTrial = {}
        )
        val guestCoord = TwoPhoneCoordinator(
            context = null,
            scope = scope,
            onSyncedRecordingStart = { _, _ -> },
            onRemoteStopRequested = {},
            onGuestKc2vReceivedOnHub = { _, _ -> },
            onPeerDisconnectedDuringTrial = {}
        )

        try {
            val port = hubCoord.startAsHub(customTrialId = validUuid)
            guestCoord.connectGuestToHubEndpoint(InetAddress.getByName("127.0.0.1"), port, validUuid)

            var waitMs = 0
            while (guestCoord.state.value.stage != TwoPhoneStage.PAIRED_READY && waitMs < 3000) {
                delay(40)
                waitMs += 40
            }
            assertEquals(TwoPhoneStage.PAIRED_READY, guestCoord.state.value.stage)
            assertEquals(TwoPhoneStage.PAIRED_READY, hubCoord.state.value.stage)

            val sampleFixture = buildSyntheticTwoCameraSquatFixture(30.0, 10)
            assertTrue(guestCoord.sendGuestKc2vStream(sampleFixture.guest))
            assertTrue(receivedLatch.await(3, TimeUnit.SECONDS))
            assertEquals(10, receivedSoA.get()?.frameCount)
        } finally {
            hubCoord.teardownNetwork()
            guestCoord.teardownNetwork()
            scope.cancel()
        }
    }

    // Spec §9 Test 7: Legacy session JSON without `reconstruction` loads as Monocular, exports, and keeps monocular scaler.
    @Test
    fun legacySessionJsonWithoutReconstructionLoadsAsMonocularAndExports() {
        val raw = BiomechanicalReferenceSimulator.generateFrame(0.5f, SimulatedMovementPreset.DEEP_SQUAT, 1.75f)
        val cal = CalibrationProfile(subjectHeightCm = 180f, metricScaleFactor = 1.20f, isCalibrated = true)
        val monocularScaled = GravityAligner.toOpenSimWorldLandmarks(
            rawLandmarks = raw.landmarks,
            calibration = cal,
            inputIsMediaPipeConvention = false,
            reconstruction = Reconstruction.Monocular
        )
        val twoPhoneUnscaled = GravityAligner.toOpenSimWorldLandmarks(
            rawLandmarks = raw.landmarks,
            calibration = cal,
            inputIsMediaPipeConvention = false,
            reconstruction = Reconstruction.TwoPhoneDlt
        )
        // Monocular applies 1.20x metricScaleFactor + floor shift; TwoPhoneDlt leaves world coordinates untouched!
        val monoSpan = monocularScaled[0].worldY - monocularScaled[27].worldY
        val rawSpan = twoPhoneUnscaled[0].worldY - twoPhoneUnscaled[27].worldY
        assertEquals(rawSpan * 1.20f, monoSpan, 1e-3f)

        val jsonCodec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacySession = CaptureSession(
            id = "legacy-001",
            title = "Old Monocular Trial",
            activityTag = "Deep Squat",
            createdAtEpochMs = 1_700_000_000L,
            durationMs = 1000L,
            fps = 30f,
            frameCount = 1,
            modelName = "MediaPipe Pose Lite",
            calibration = cal,
            summaryMetrics = JointAngleCalculator.summarizeSession(emptyList(), 30f),
            frames = listOf(
                com.kineticcap.mocap.domain.model.PoseFrame(
                    frameIndex = 1,
                    timestampMs = 0L,
                    landmarks = monocularScaled,
                    jointAngles = JointAngleCalculator.calculate(monocularScaled, cal)
                )
            )
        )
        // Strip "reconstruction" and "trialId" keys to simulate pre-multiview JSON on disk
        val strippedJson = jsonCodec.encodeToString(CaptureSession.serializer(), legacySession)
            .replace(Regex(""""reconstruction"\s*:\s*"[^"]+",?"""), "")
            .replace(Regex(""",?\s*"trialId"\s*:\s*null"""), "")

        val decoded = jsonCodec.decodeFromString(CaptureSession.serializer(), strippedJson)
        assertEquals(Reconstruction.Monocular, decoded.reconstruction)
        assertNull(decoded.trialId)

        val trc = TrcExporter.export(decoded, applyButterworthFilter = false)
        assertTrue(trc.startsWith("PathFileType\t4\t(X/Y/Z)"))
        val archive = JsonSessionExporter.export(decoded, pretty = false)
        assertEquals(Reconstruction.Monocular, JsonSessionExporter.decode(archive).session.reconstruction)
    }

    private data class SyntheticStereoFixture(
        val trialId: String,
        val hub: PoseStreamSoA,
        val guest: PoseStreamSoA,
        val calibration: CalibrationProfile,
        val groundTruthFrames: List<List<com.kineticcap.mocap.domain.model.LandmarkPoint>>
    )

    /**
     * Generates a synthetic 3D human squat + arm-raise trial observed by two calibrated pinhole cameras
     * separated by [angleSeparationDeg] around the subject at 3.0 m radius.
     */
    private fun buildSyntheticTwoCameraSquatFixture(
        angleSeparationDeg: Double,
        frameCount: Int
    ): SyntheticStereoFixture {
        val trialId = UUID.randomUUID().toString()
        val fps = 30f
        val frameW = 1280
        val frameH = 720
        val focalMm = 4.25f
        val sensorWMm = 5.60f
        val sensorHMm = 3.15f
        val k = MultiviewTriangulator.computeCameraIntrinsics(
            focalMm, sensorWMm, sensorHMm, frameW, frameH, 1.0f, 1.0f
        )

        val rawFrame0 = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.DEEP_SQUAT, 1.75f)
        val rawMinY0 = rawFrame0.landmarks.minOf { it.worldY }
        val rawMaxY0 = rawFrame0.landmarks.maxOf { it.worldY }
        val exactSubjectSpanM = rawMaxY0 - rawMinY0
        val cal = CalibrationProfile(
            subjectHeightCm = exactSubjectSpanM * 100f,
            subjectMassKg = 72f,
            focalLengthMm = focalMm,
            sensorWidthMm = sensorWMm,
            sensorHeightMm = sensorHMm,
            gravityVectorCam = Vec3(0f, -9.81f, 0f),
            isCalibrated = true
        )

        val gtFrames = ArrayList<List<com.kineticcap.mocap.domain.model.LandmarkPoint>>(frameCount)
        val hubNx = FloatArray(frameCount * 33)
        val hubNy = FloatArray(frameCount * 33)
        val hubConf = FloatArray(frameCount * 33) { 0.96f }
        val guestNx = FloatArray(frameCount * 33)
        val guestNy = FloatArray(frameCount * 33)
        val guestConf = FloatArray(frameCount * 33) { 0.96f }
        val timeNs = LongArray(frameCount) { f -> (f * 1_000_000_000L) / 30L }

        val dist = 3.0
        val theta = Math.toRadians(angleSeparationDeg)
        val cosT = cos(theta)
        val sinT = sin(theta)

        // Subject in OpenSim world: centered at (0, Y, 0), lower ankle on frame 0 at Y = 0, facing +X (toward Hub at (+dist, 0.9, 0)).
        val rawLowerAnkleY0 = minOf(rawFrame0.landmarks[27].worldY, rawFrame0.landmarks[28].worldY)
        val rawMidHipX0 = (rawFrame0.landmarks[23].worldX + rawFrame0.landmarks[24].worldX) * 0.5f
        val rawMidHipZ0 = (rawFrame0.landmarks[23].worldZ + rawFrame0.landmarks[24].worldZ) * 0.5f

        for (f in 0 until frameCount) {
            val tSec = f / fps
            val sim = BiomechanicalReferenceSimulator.generateFrame(tSec, SimulatedMovementPreset.DEEP_SQUAT, 1.75f)
            // Add brisk arm-raise impulse on wrists (15, 16) in early frames so velocity sync locks cleanly
            val armRaiseM = (0.35 * exp(-((tSec - 0.35) * (tSec - 0.35)) / 0.025)).toFloat()

            val worldPts = sim.landmarks.map { lm ->
                val extraY = if (lm.index == 15 || lm.index == 16) armRaiseM else 0f
                lm.copy(
                    worldX = lm.worldX - rawMidHipX0,
                    worldY = (lm.worldY - rawLowerAnkleY0) + extraY,
                    worldZ = lm.worldZ - rawMidHipZ0
                )
            }
            gtFrames += worldPts

            val base = f * 33
            for (lm in worldPts) {
                val wx = lm.worldX.toDouble()
                val wy = lm.worldY.toDouble() - 0.90 // camera optical height = 0.90 m
                val wz = lm.worldZ.toDouble()

                // Hub camera at (+dist, 0.90, 0) looking toward origin (-X_world):
                // Pinhole axes: Z_h = dist - wx, Y_h = -wy, X_h = -wz
                val xh = -wz
                val yh = -wy
                val zh = dist - wx
                hubNx[base + lm.index] = ((k.fx * (xh / zh) + k.cx) / frameW).toFloat()
                hubNy[base + lm.index] = ((k.fy * (yh / zh) + k.cy) / frameH).toFloat()

                // Guest camera rotated by +theta around world Y at (dist*cosT, 0.90, dist*sinT) looking at origin:
                // Rotate (wx, wz) by -theta so Guest optical axis aligns with origin
                val wxRot = wx * cosT + wz * sinT
                val wzRot = -wx * sinT + wz * cosT
                val xg = -wzRot
                val yg = -wy
                val zg = dist - wxRot
                guestNx[base + lm.index] = ((k.fx * (xg / zg) + k.cx) / frameW).toFloat()
                guestNy[base + lm.index] = ((k.fy * (yg / zg) + k.cy) / frameH).toFloat()
            }
        }

        val hubSoA = PoseStreamSoA(
            frameCount = frameCount,
            frameWidth = frameW,
            frameHeight = frameH,
            focalLengthMm = focalMm,
            sensorWidthMm = sensorWMm,
            sensorHeightMm = sensorHMm,
            cropLeft = 0f, cropTop = 0f, cropWidth = 1f, cropHeight = 1f,
            gravityX = 0f, gravityY = -9.81f, gravityZ = 0f,
            subjectHeightM = exactSubjectSpanM,
            modelName = "MediaPipe Pose Lite",
            timeNs = timeNs,
            normX = hubNx,
            normY = hubNy,
            confidence = hubConf
        )
        val guestSoA = PoseStreamSoA(
            frameCount = frameCount,
            frameWidth = frameW,
            frameHeight = frameH,
            focalLengthMm = focalMm,
            sensorWidthMm = sensorWMm,
            sensorHeightMm = sensorHMm,
            cropLeft = 0f, cropTop = 0f, cropWidth = 1f, cropHeight = 1f,
            gravityX = 0f, gravityY = -9.81f, gravityZ = 0f,
            subjectHeightM = exactSubjectSpanM,
            modelName = "MediaPipe Pose Lite",
            timeNs = timeNs.clone(),
            normX = guestNx,
            normY = guestNy,
            confidence = guestConf
        )

        return SyntheticStereoFixture(trialId, hubSoA, guestSoA, cal, gtFrames)
    }
}

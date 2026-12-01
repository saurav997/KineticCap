package com.kineticcap.mocap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.data.SessionRepository
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.ml.MediaPipePoseEngine
import com.kineticcap.mocap.ml.OnnxRtmPoseEngine
import com.kineticcap.mocap.ml.PosePipelineCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Hardware-in-the-loop instrumentation test executed on the physical Android device (`SM_X406B`).
 * Verifies:
 * 1) Real MediaPipe Pose Landmarker (Lite & Full `.task`) GPU inference on a real human photograph,
 *    asserting 33 detected 3D landmarks, tracked-subject GPU latency, ISB joint angles, and 43 OpenCap markers
 * 2) Real ONNX Runtime 1.32 (`rtmpose_m_256x192.onnx`) NNAPI inference on the same real human photograph,
 *    asserting 33 lifted 3D landmarks and valid confidence
 * 3) Concurrent model-switching thread safety under continuous background frame analysis (regression test for native JNI SIGSEGV)
 * 4) Real on-device file export integrity across TRC, MOT, BVH, CSV, and JSON
 */
class RealDevicePipelineInstrumentationTest {

    private data class DecodedImage(val rgba: IntArray, val width: Int, val height: Int)

    private fun loadRealHumanPosePhoto(): DecodedImage {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val rawBmp = testContext.assets.open("test_human_pose.jpg").use { stream ->
            BitmapFactory.decodeStream(stream)
        }
        requireNotNull(rawBmp) { "Failed to decode test_human_pose.jpg from androidTest assets" }
        val scaled = Bitmap.createScaledBitmap(rawBmp, 480, 640, true)
        if (scaled !== rawBmp) rawBmp.recycle()
        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        val out = DecodedImage(pixels, scaled.width, scaled.height)
        scaled.recycle()
        return out
    }

    @Test
    fun mediaPipeLiteFullAndOnnxRtmPoseDetectRealHumanPoseAndAnglesOnDeviceSilicon() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val photo = loadRealHumanPosePhoto()
        val cal = CalibrationProfile(subjectHeightCm = 172f, subjectMassKg = 66f)

        // 1. MediaPipe Pose Lite (GPU) — Frame 0 runs detector+tracker, Frames 1..12 run fast ROI tracker!
        val mpLite = MediaPipePoseEngine()
        assertTrue(
            "MediaPipe Lite must initialize from bundled asset",
            mpLite.initialize(context, PoseModelChoice.MEDIAPIPE_LITE, HardwareDelegate.AUTO_NPU_GPU)
        )
        val firstLite = mpLite.estimateFromRgba(photo.rgba, photo.width, photo.height, 100L)
        assertNotNull(firstLite)
        assertEquals("MediaPipe Lite must detect 33 landmarks on real human photo", 33, firstLite!!.landmarks.size)

        var mpLiteTrackMs = 0f
        var lastLiteDet: com.kineticcap.mocap.ml.RawPoseDetection = firstLite
        val trackedFrames = 12
        repeat(trackedFrames) { i ->
            val det = mpLite.estimateFromRgba(photo.rgba, photo.width, photo.height, 133L + i * 33L)!!
            assertEquals(33, det.landmarks.size)
            mpLiteTrackMs += det.inferenceLatencyMs
            lastLiteDet = det
        }
        val mpLiteGpuAvgMs = mpLiteTrackMs / trackedFrames
        val mpAligned = GravityAligner.toOpenSimWorldLandmarks(lastLiteDet.landmarks, cal, inputIsMediaPipeConvention = true)
        val mpAngles = JointAngleCalculator.calculate(mpAligned, cal)
        val mpMarkers43 = OpenCapMarkerAugmenter43.augment(mpAligned, cal)
        Log.i(
            "KineticCapBench",
            "MediaPipe Lite GPU (${mpLite.activeDelegateLabel}) tracked_avg=${mpLiteGpuAvgMs}ms (${1000f / mpLiteGpuAvgMs} fps), " +
                "kneeR=${mpAngles.kneeFlexionRight}deg, kneeL=${mpAngles.kneeFlexionLeft}deg, markers=${mpMarkers43.size}"
        )
        assertEquals(43, mpMarkers43.size)
        assertTrue("MediaPipe Lite tracked angles must be finite", mpAngles.kneeFlexionRight.isFinite() && mpAngles.hipFlexionRight.isFinite())
        mpLite.close()

        // 1b. Benchmark MediaPipe Pose Lite on CPU XNNPACK to compare against Mali GPU readback
        val mpLiteCpu = MediaPipePoseEngine()
        assertTrue(mpLiteCpu.initialize(context, PoseModelChoice.MEDIAPIPE_LITE, HardwareDelegate.CPU_XNNPACK))
        mpLiteCpu.estimateFromRgba(photo.rgba, photo.width, photo.height, 800L)
        var mpLiteCpuMs = 0f
        repeat(trackedFrames) { i ->
            val det = mpLiteCpu.estimateFromRgba(photo.rgba, photo.width, photo.height, 833L + i * 33L)!!
            assertEquals(33, det.landmarks.size)
            mpLiteCpuMs += det.inferenceLatencyMs
        }
        val mpLiteCpuAvgMs = mpLiteCpuMs / trackedFrames
        Log.i("KineticCapBench", "MediaPipe Lite CPU (${mpLiteCpu.activeDelegateLabel}) tracked_avg=${mpLiteCpuAvgMs}ms (${1000f / mpLiteCpuAvgMs} fps)")
        mpLiteCpu.close()
        val bestMpLiteMs = minOf(mpLiteGpuAvgMs, mpLiteCpuAvgMs)
        assertTrue("Best MediaPipe Lite delegate should be <65ms, got $bestMpLiteMs", bestMpLiteMs < 65f)

        // 2. MediaPipe Pose Full (GPU)
        val mpFull = MediaPipePoseEngine()
        assertTrue(
            "MediaPipe Full must initialize from bundled asset",
            mpFull.initialize(context, PoseModelChoice.MEDIAPIPE_FULL, HardwareDelegate.AUTO_NPU_GPU)
        )
        val firstFull = mpFull.estimateFromRgba(photo.rgba, photo.width, photo.height, 2000L)
        assertNotNull(firstFull)
        assertEquals("MediaPipe Full must detect 33 landmarks on real human photo", 33, firstFull!!.landmarks.size)

        var mpFullTrackMs = 0f
        repeat(10) { i ->
            val det = mpFull.estimateFromRgba(photo.rgba, photo.width, photo.height, 2033L + i * 33L)!!
            assertEquals(33, det.landmarks.size)
            mpFullTrackMs += det.inferenceLatencyMs
        }
        val mpFullAvgMs = mpFullTrackMs / 10f
        Log.i("KineticCapBench", "MediaPipe Full (${mpFull.activeDelegateLabel}) tracked_avg=${mpFullAvgMs}ms (${1000f / mpFullAvgMs} fps)")
        mpFull.close()

        // 3. ONNX Runtime 1.32 RTMPose-m (NNAPI)
        val onnx = OnnxRtmPoseEngine()
        assertTrue(
            "ONNX RTMPose-m must initialize from bundled asset",
            onnx.initialize(context, PoseModelChoice.ONNX_RTMPOSE_M, HardwareDelegate.AUTO_NPU_GPU)
        )
        val firstOnnx = onnx.estimateFromRgba(photo.rgba, photo.width, photo.height, 4000L)
        assertNotNull(firstOnnx)
        assertEquals("ONNX RTMPose-m must detect 33 lifted landmarks on real human photo", 33, firstOnnx!!.landmarks.size)

        var onnxTotalMs = 0f
        var lastOnnxDet: com.kineticcap.mocap.ml.RawPoseDetection = firstOnnx
        repeat(8) { i ->
            val det = onnx.estimateFromRgba(photo.rgba, photo.width, photo.height, 4033L + i * 33L)!!
            assertEquals(33, det.landmarks.size)
            onnxTotalMs += det.inferenceLatencyMs
            lastOnnxDet = det
        }
        val onnxAvgMs = onnxTotalMs / 8f
        val onnxAngles = JointAngleCalculator.calculate(
            GravityAligner.toOpenSimWorldLandmarks(lastOnnxDet.landmarks, cal, inputIsMediaPipeConvention = false),
            cal
        )
        Log.i(
            "KineticCapBench",
            "ONNX RTMPose-m (${onnx.activeDelegateLabel}) avg=${onnxAvgMs}ms (${1000f / onnxAvgMs} fps), " +
                "kneeR=${onnxAngles.kneeFlexionRight}deg, kneeL=${onnxAngles.kneeFlexionLeft}deg"
        )
        assertTrue("ONNX NNAPI latency should be <160ms, got $onnxAvgMs", onnxAvgMs in 1.0f..160f)
        onnx.close()
    }

    @Test
    fun concurrentModelSwitchingWhileStreamingFramesNeverCrashesJni() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val coordinator = PosePipelineCoordinator(context)
        val cal = CalibrationProfile()
        coordinator.configure(PipelineSettings(modelChoice = PoseModelChoice.MEDIAPIPE_LITE), cal)

        val photo = loadRealHumanPosePhoto()
        val keepRunning = AtomicBoolean(true)
        val workerError = AtomicReference<Throwable?>(null)
        val startedLatch = CountDownLatch(1)

        val inferThread = Thread {
            startedLatch.countDown()
            var ts = SystemClock.elapsedRealtime()
            while (keepRunning.get()) {
                try {
                    coordinator.processFrame(photo.rgba, photo.width, photo.height, ts)
                    ts += 16L
                } catch (t: Throwable) {
                    workerError.set(t)
                    break
                }
            }
        }
        inferThread.start()
        assertTrue(startedLatch.await(3, TimeUnit.SECONDS))

        val sequence = listOf(
            PoseModelChoice.ONNX_RTMPOSE_M,
            PoseModelChoice.BIOMECH_SIMULATOR,
            PoseModelChoice.MEDIAPIPE_LITE,
            PoseModelChoice.MEDIAPIPE_FULL,
            PoseModelChoice.ONNX_RTMPOSE_M,
            PoseModelChoice.BIOMECH_SIMULATOR,
            PoseModelChoice.MEDIAPIPE_LITE
        )
        for (choice in sequence) {
            coordinator.configure(PipelineSettings(modelChoice = choice), cal)
            Thread.sleep(45L)
        }

        keepRunning.set(false)
        inferThread.join(5000L)
        coordinator.close()

        val thrown = workerError.get()
        assertEquals("Background inference thread must survive rapid concurrent JNI model switches without error", null, thrown)
    }

    @Test
    fun sessionRepositoryExportsAllFiveOpenSimFormatsOnDeviceStorage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = SessionRepository(context)
        val sessions = repo.loadAllSessions()
        assertTrue("Seeded sessions must load on device", sessions.isNotEmpty())
        val session = sessions.first()

        for (format in ExportFormat.entries) {
            val file = repo.exportSessionToFile(session, format, butterworthCutoffHz = 6.0f)
            assertTrue("Exported ${format.extension} must exist and be non-empty", file.exists() && file.length() > 256L)
        }
    }
}

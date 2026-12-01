package com.kineticcap.mocap.ml

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseModelChoice
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * On-device MediaPipe Tasks Vision Pose Landmarker engine (`tasks-vision:0.10.21`).
 *
 * Delivers native 33 normalized image landmarks AND 33 metric 3D world landmarks (meters,
 * hip-centered) with GPU delegate acceleration and automatic CPU XNNPACK fallback.
 */
class MediaPipePoseEngine : PoseEstimatorEngine {

    override val engineName: String = "MediaPipe Pose Landmarker"
    override var activeDelegateLabel: String = "Uninitialized"
        private set
    override var isReady: Boolean = false
        private set

    private var poseLandmarker: PoseLandmarker? = null
    private var reusableBitmap: Bitmap? = null
    private var reusableScaledRgba = IntArray(320 * 320)
    private var lastVideoTimestampMs: Long = 0L

    companion object {
        val REGISTRY: Map<PoseModelChoice, ModelVersionManifest> = mapOf(
            PoseModelChoice.MEDIAPIPE_LITE to ModelVersionManifest(
                modelId = "mediapipe-pose-lite",
                version = "0.10.21",
                expectedAssetFileName = "models/pose_landmarker_lite.task",
                inputWidth = 256,
                inputHeight = 256,
                keypointCount = 33
            ),
            PoseModelChoice.MEDIAPIPE_FULL to ModelVersionManifest(
                modelId = "mediapipe-pose-full",
                version = "0.10.21",
                expectedAssetFileName = "models/pose_landmarker_full.task",
                inputWidth = 256,
                inputHeight = 256,
                keypointCount = 33
            ),
            PoseModelChoice.MEDIAPIPE_HEAVY to ModelVersionManifest(
                modelId = "mediapipe-pose-heavy",
                version = "0.10.21",
                expectedAssetFileName = "models/pose_landmarker_heavy.task",
                inputWidth = 256,
                inputHeight = 256,
                keypointCount = 33
            )
        )
    }

    override fun initialize(
        context: Context,
        modelChoice: PoseModelChoice,
        delegate: HardwareDelegate
    ): Boolean {
        close()
        val requestedManifest = REGISTRY[modelChoice] ?: REGISTRY.getValue(PoseModelChoice.MEDIAPIPE_FULL)
        val (resolvedAssetPath, variantTag) = resolveAvailableTaskPath(context, modelChoice, requestedManifest.expectedAssetFileName)
            ?: run {
                activeDelegateLabel = "Task bundle missing (${requestedManifest.expectedAssetFileName})"
                isReady = false
                return false
            }

        val preferGpu = delegate != HardwareDelegate.CPU_XNNPACK
        if (preferGpu) {
            val gpuOk = tryCreateLandmarker(context, resolvedAssetPath, Delegate.GPU)
            if (gpuOk) {
                activeDelegateLabel = "MediaPipe GPU ($variantTag)"
                isReady = true
                return true
            }
        }

        val cpuOk = tryCreateLandmarker(context, resolvedAssetPath, Delegate.CPU)
        if (cpuOk) {
            activeDelegateLabel = "MediaPipe CPU XNNPACK ($variantTag)"
            isReady = true
            return true
        }

        activeDelegateLabel = "MediaPipe init failed"
        isReady = false
        return false
    }

    private fun resolveAvailableTaskPath(
        context: Context,
        choice: PoseModelChoice,
        preferredPath: String
    ): Pair<String, String>? {
        val shortLabel = when (choice) {
            PoseModelChoice.MEDIAPIPE_LITE -> "Lite"
            PoseModelChoice.MEDIAPIPE_FULL -> "Full"
            PoseModelChoice.MEDIAPIPE_HEAVY -> "Heavy"
            else -> "Full"
        }
        if (assetOrLocalExists(context, preferredPath)) {
            return preferredPath to shortLabel
        }
        // Automatic fallback from Heavy -> Full -> Lite when Heavy binary is not staged
        val fullPath = "models/pose_landmarker_full.task"
        if (preferredPath != fullPath && assetOrLocalExists(context, fullPath)) {
            return fullPath to "Full · Heavy fallback"
        }
        val litePath = "models/pose_landmarker_lite.task"
        if (preferredPath != litePath && assetOrLocalExists(context, litePath)) {
            return litePath to "Lite fallback"
        }
        return null
    }

    private fun assetOrLocalExists(context: Context, relativePath: String): Boolean {
        val localFile = File(context.filesDir, relativePath)
        if (localFile.exists() && localFile.length() > 1024L) return true
        return runCatching {
            context.assets.open(relativePath).use { it.available() > 0 }
        }.getOrDefault(false)
    }

    private fun tryCreateLandmarker(
        context: Context,
        relativePath: String,
        mpDelegate: Delegate
    ): Boolean {
        return runCatching {
            val localFile = File(context.filesDir, relativePath)
            val baseBuilder = BaseOptions.builder().setDelegate(mpDelegate)
            if (localFile.exists() && localFile.length() > 1024L) {
                val bytes = localFile.readBytes()
                val directBuf = ByteBuffer.allocateDirect(bytes.size)
                    .order(ByteOrder.nativeOrder())
                    .apply {
                        put(bytes)
                        rewind()
                    }
                baseBuilder.setModelAssetBuffer(directBuf)
            } else {
                baseBuilder.setModelAssetPath(relativePath)
            }

            val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(baseBuilder.build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .setMinPoseDetectionConfidence(0.45f)
                .setMinPosePresenceConfidence(0.45f)
                .setMinTrackingConfidence(0.45f)
                .build()

            poseLandmarker = PoseLandmarker.createFromOptions(context, options)
            lastVideoTimestampMs = 0L
            true
        }.getOrDefault(false)
    }

    override fun estimateFromRgba(
        rgbaBuffer: IntArray,
        width: Int,
        height: Int,
        timestampMs: Long
    ): RawPoseDetection? {
        val landmarker = poseLandmarker ?: return null
        if (!isReady || width <= 0 || height <= 0 || rgbaBuffer.size < width * height) return null

        val tStartNs = SystemClock.elapsedRealtimeNanos()
        // BlazePose detector/landmarker operates at 224x224 / 256x256 internally; pre-scaling >360px
        // inputs by 2x cuts CPU->GPU/XNNPACK pixel transfer 4x with zero normalized coordinate loss.
        val step = if (max(width, height) > 360) 2 else 1
        val inferW = width / step
        val inferH = height / step
        val srcPixels = if (step == 1) {
            rgbaBuffer
        } else {
            val needed = inferW * inferH
            if (reusableScaledRgba.size < needed) {
                reusableScaledRgba = IntArray(needed)
            }
            var dst = 0
            for (y in 0 until inferH) {
                val rowOff = (y * step) * width
                for (x in 0 until inferW) {
                    reusableScaledRgba[dst++] = rgbaBuffer[rowOff + x * step]
                }
            }
            reusableScaledRgba
        }
        val bitmap = obtainBitmap(inferW, inferH)
        bitmap.setPixels(srcPixels, 0, inferW, 0, 0, inferW, inferH)

        // MediaPipe VIDEO mode requires strictly monotonically increasing timestamps
        val safeTimestampMs = max(timestampMs, lastVideoTimestampMs + 1L)
        lastVideoTimestampMs = safeTimestampMs

        return runCatching {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = try {
                landmarker.detectForVideo(mpImage, safeTimestampMs)
            } finally {
                mpImage.close()
            }
            val latencyMs = (SystemClock.elapsedRealtimeNanos() - tStartNs) / 1_000_000f

            val normPoses = result.landmarks()
            val worldPoses = result.worldLandmarks()
            if (normPoses.isEmpty() || worldPoses.isEmpty()) {
                return RawPoseDetection(
                    landmarks = emptyList(),
                    isMediaPipeWorldConvention = true,
                    inferenceLatencyMs = latencyMs
                )
            }

            val normList = normPoses[0]
            val worldList = worldPoses[0]
            if (normList.size < 33 || worldList.size < 33) {
                return RawPoseDetection(
                    landmarks = emptyList(),
                    isMediaPipeWorldConvention = true,
                    inferenceLatencyMs = latencyMs
                )
            }

            val points = BodyLandmarkIndex.ALL.map { idx ->
                val n = normList[idx.id]
                val w = worldList[idx.id]
                val vis = n.visibility().orElse(0.85f)
                val pres = n.presence().orElse(0.85f)
                val conf = min(vis, pres).coerceIn(0f, 1f)
                LandmarkPoint(
                    index = idx.id,
                    name = idx.label,
                    normX = n.x().coerceIn(-0.15f, 1.15f),
                    normY = n.y().coerceIn(-0.15f, 1.15f),
                    normZ = n.z(),
                    worldX = w.x(),
                    worldY = w.y(),
                    worldZ = w.z(),
                    confidence = conf
                )
            }

            RawPoseDetection(
                landmarks = points,
                isMediaPipeWorldConvention = true,
                inferenceLatencyMs = latencyMs
            )
        }.getOrNull()
    }

    private fun obtainBitmap(width: Int, height: Int): Bitmap {
        val current = reusableBitmap
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        reusableBitmap = created
        return created
    }

    override fun close() {
        runCatching { poseLandmarker?.close() }
        poseLandmarker = null
        reusableBitmap?.recycle()
        reusableBitmap = null
        lastVideoTimestampMs = 0L
        isReady = false
    }
}

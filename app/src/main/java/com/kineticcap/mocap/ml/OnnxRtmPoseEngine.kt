package com.kineticcap.mocap.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseModelChoice
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Normalized crop / letterbox window inside the upright `[0..1] x [0..1]` camera frame
 * mapped onto the `(dstW, dstH)` neural input tensor without aspect distortion.
 */
data class NormalizedCropWindow(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val widthNorm: Float = 1.0f,
    val heightNorm: Float = 1.0f
) {
    fun mapCropNormToFrameNormX(cropNormX: Float): Float =
        centerX + (cropNormX - 0.5f) * widthNorm

    fun mapCropNormToFrameNormY(cropNormY: Float): Float =
        centerY + (cropNormY - 0.5f) * heightNorm
}

/**
 * On-device ONNX Runtime 1.32 pose inference engine supporting RTMPose (SimCC 2D/3D)
 * and MoveNet/YOLO-Pose keypoint tensors with Android NNAPI & XNNPACK hardware acceleration,
 * true 4-tap bilinear aspect-preserving letterbox / temporal person-ROI cropping,
 * and anthropometric foreshortening 3D reconstruction.
 */
class OnnxRtmPoseEngine : PoseEstimatorEngine {

    override val engineName: String = "ONNX Runtime 1.32 (RTMPose)"
    override var activeDelegateLabel: String = "Uninitialized"
        private set
    override var isReady: Boolean = false
        private set

    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var inputName: String = "input"
    private var inputWidth: Int = 192
    private var inputHeight: Int = 256
    private var reusableInputFloats = FloatArray(3 * inputHeight * inputWidth)
    private var reusableArgb = IntArray(0)
    private var inputBuffer: FloatBuffer? = null
    private var inputTensor: OnnxTensor? = null
    private var inputs: Map<String, OnnxTensor>? = null

    // Temporal person ROI tracker (improves far-field >3m accuracy without a 2nd detector network)
    private var trackedPersonRoi: NormalizedCropWindow? = null

    companion object {
        val REGISTRY: Map<PoseModelChoice, ModelVersionManifest> = mapOf(
            PoseModelChoice.ONNX_RTMPOSE_M to ModelVersionManifest(
                modelId = "rtmpose-m-simcc",
                version = "1.2.0",
                expectedAssetFileName = "models/rtmpose_m_256x192.onnx",
                inputWidth = 192,
                inputHeight = 256,
                keypointCount = 17
            )
        )
    }

    override fun initialize(
        context: Context,
        modelChoice: PoseModelChoice,
        delegate: HardwareDelegate
    ): Boolean {
        close()
        val manifest = REGISTRY[modelChoice] ?: REGISTRY.getValue(PoseModelChoice.ONNX_RTMPOSE_M)
        inputWidth = manifest.inputWidth
        inputHeight = manifest.inputHeight
        val relativePath = manifest.expectedAssetFileName
        val localOverride = File(context.filesDir, relativePath)
        // The model is memory-mapped, never read into the Java heap (it is tens of MB).
        val ready = when {
            localOverride.isFile && localOverride.length() > 128L ->
                initializeSession(delegate) { env, opts -> env.createSession(localOverride.absolutePath, opts) }
            else -> {
                val mapped = runCatching { mapAsset(context, relativePath) }.getOrNull()
                if (mapped == null) {
                    activeDelegateLabel = "Model binary not staged ($relativePath)"
                    isReady = false
                    return false
                }
                initializeSession(delegate) { env, opts -> env.createSession(mapped, opts) }
            }
        }
        return ready
    }

    /** Test entry point: a model held in memory. */
    fun initializeFromBytes(
        modelBytes: ByteArray,
        delegate: HardwareDelegate = HardwareDelegate.CPU_XNNPACK
    ): Boolean {
        close()
        return initializeSession(delegate) { env, opts -> env.createSession(modelBytes, opts) }
    }

    private fun initializeSession(
        delegate: HardwareDelegate,
        create: (OrtEnvironment, OrtSession.SessionOptions) -> OrtSession
    ): Boolean = runCatching {
        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Idle worker threads must sleep between frames instead of spinning on a core.
            addConfigEntry("session.intra_op.allow_spinning", "0")
            if (delegate == HardwareDelegate.NNAPI) {
                // NNAPI is deprecated since Android 15 and often slower than XNNPACK on vendor drivers,
                // so it runs only when chosen explicitly.
                setIntraOpNumThreads(threads)
                val nnapiOk = runCatching { addNnapi(); true }.getOrDefault(false)
                activeDelegateLabel = if (nnapiOk) "ONNX NNAPI" else "ONNX CPU (${threads}T)"
            } else {
                // With XNNPACK the session pool stays at one thread and XNNPACK owns the cores (ORT guidance).
                setIntraOpNumThreads(1)
                val xnnOk = runCatching { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())); true }
                    .getOrDefault(false)
                if (!xnnOk) setIntraOpNumThreads(threads)
                activeDelegateLabel = if (xnnOk) "ONNX XNNPACK (${threads}T)" else "ONNX CPU (${threads}T)"
            }
        }
        val session = create(env, opts)
        inputName = session.inputNames.firstOrNull() ?: "input"

        session.inputInfo[inputName]?.info?.let { info ->
            if (info is ai.onnxruntime.TensorInfo && info.shape.size == 4) {
                val h = info.shape[2].toInt()
                val w = info.shape[3].toInt()
                if (h > 32 && w > 32) {
                    inputHeight = h
                    inputWidth = w
                }
            }
        }
        reusableInputFloats = FloatArray(3 * inputHeight * inputWidth)
        // One direct input buffer and tensor for the session's life: ORT reads it in place each frame.
        val direct = ByteBuffer.allocateDirect(reusableInputFloats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        inputBuffer = direct
        inputTensor = OnnxTensor.createTensor(env, direct, longArrayOf(1L, 3L, inputHeight.toLong(), inputWidth.toLong()))
        inputs = mapOf(inputName to inputTensor!!)

        ortEnv = env
        ortSession = session
        trackedPersonRoi = null
        isReady = true
        true
    }.getOrElse {
        activeDelegateLabel = "ONNX init fallback (${it.javaClass.simpleName})"
        isReady = false
        false
    }

    private fun mapAsset(context: Context, relativePath: String): ByteBuffer =
        context.assets.openFd(relativePath).use { afd ->
            FileInputStream(afd.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }

    /**
     * Computes an aspect-preserving letterbox crop window covering the full `[0..1] x [0..1]`
     * source image while matching the target `(dstW : dstH)` aspect ratio in pixel space.
     */
    internal fun computeFullFrameLetterboxWindow(
        srcW: Int,
        srcH: Int,
        dstW: Int = inputWidth,
        dstH: Int = inputHeight
    ): NormalizedCropWindow {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return NormalizedCropWindow()
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val dstAspect = dstW.toFloat() / dstH.toFloat()
        return if (srcAspect > dstAspect) {
            // Source is wider than target (e.g. 16:9 landscape -> 3:4 model): pad top/bottom (heightNorm > 1)
            NormalizedCropWindow(centerX = 0.5f, centerY = 0.5f, widthNorm = 1.0f, heightNorm = srcAspect / dstAspect)
        } else {
            // Source is narrower than target: pad left/right (widthNorm > 1)
            NormalizedCropWindow(centerX = 0.5f, centerY = 0.5f, widthNorm = dstAspect / srcAspect, heightNorm = 1.0f)
        }
    }

    /**
     * Updates the temporal person ROI window from confident landmarks, expanding by 1.45x
     * while preserving exact `(dstW : dstH)` pixel aspect ratio so small/distant subjects stay sharp.
     */
    internal fun updateTemporalRoiFromLandmarks(
        landmarks: List<LandmarkPoint>,
        srcW: Int,
        srcH: Int,
        dstW: Int = inputWidth,
        dstH: Int = inputHeight
    ): NormalizedCropWindow? {
        val confident = landmarks.filter { it.confidence >= 0.35f }
        if (confident.size < 8 || srcW <= 0 || srcH <= 0) return null

        val minX = confident.minOf { it.normX }
        val maxX = confident.maxOf { it.normX }
        val minY = confident.minOf { it.normY }
        val maxY = confident.maxOf { it.normY }

        val cx = ((minX + maxX) * 0.5f).coerceIn(0.08f, 0.92f)
        val cy = ((minY + maxY) * 0.5f).coerceIn(0.08f, 0.92f)
        val rawSpanPxW = (maxX - minX).coerceAtLeast(0.18f) * srcW * 1.48f
        val rawSpanPxH = (maxY - minY).coerceAtLeast(0.28f) * srcH * 1.38f

        val dstAspect = dstW.toFloat() / dstH.toFloat()
        val boxPxH = max(rawSpanPxH, rawSpanPxW / dstAspect).coerceAtMost(max(srcH.toFloat(), srcW.toFloat() / dstAspect))
        val boxPxW = boxPxH * dstAspect

        val nextWindow = NormalizedCropWindow(
            centerX = cx,
            centerY = cy,
            widthNorm = (boxPxW / srcW.toFloat()).coerceIn(0.25f, 2.5f),
            heightNorm = (boxPxH / srcH.toFloat()).coerceIn(0.25f, 2.5f)
        )

        val prev = trackedPersonRoi ?: return nextWindow
        // Smooth crop center & scale slightly (alpha=0.45) to prevent bounding-box breathing jitter
        return NormalizedCropWindow(
            centerX = prev.centerX + (nextWindow.centerX - prev.centerX) * 0.45f,
            centerY = prev.centerY + (nextWindow.centerY - prev.centerY) * 0.45f,
            widthNorm = prev.widthNorm + (nextWindow.widthNorm - prev.widthNorm) * 0.40f,
            heightNorm = prev.heightNorm + (nextWindow.heightNorm - prev.heightNorm) * 0.40f
        )
    }

    override fun estimate(frame: Bitmap, timestampMs: Long): RawPoseDetection? {
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return null
        if (reusableArgb.size < width * height) reusableArgb = IntArray(width * height)
        frame.getPixels(reusableArgb, 0, width, 0, 0, width, height)
        return estimateFromArgb(reusableArgb, width, height)
    }

    internal fun estimateFromArgb(rgbaBuffer: IntArray, width: Int, height: Int): RawPoseDetection? {
        val session = ortSession ?: return null
        val buffer = inputBuffer ?: return null
        val feeds = inputs ?: return null
        if (!isReady || width <= 0 || height <= 0 || rgbaBuffer.size < width * height) return null

        val tStartNs = SystemClock.elapsedRealtimeNanos()
        val fullLetterbox = computeFullFrameLetterboxWindow(width, height, inputWidth, inputHeight)
        val activeWindow = trackedPersonRoi ?: fullLetterbox

        preprocessBilinearNormalized(
            rgba = rgbaBuffer,
            srcW = width,
            srcH = height,
            dstChw = reusableInputFloats,
            dstW = inputWidth,
            dstH = inputHeight,
            cropWindow = activeWindow
        )

        buffer.clear()
        buffer.put(reusableInputFloats)
        buffer.rewind()
        return runCatching {
            session.run(feeds).use { result ->
                val latencyMs = (SystemClock.elapsedRealtimeNanos() - tStartNs) / 1_000_000f
                val landmarks = decodeOutputsTo33Landmarks(result, activeWindow, width, height)
                val confidentJointCount = landmarks.count { it.confidence >= 0.30f }
                val meanConf = if (landmarks.isNotEmpty()) {
                    landmarks.sumOf { it.confidence.toDouble() }.toFloat() / landmarks.size
                } else 0f

                // Reject blank-background frames where SimCC has no confident human peaks
                if (confidentJointCount < 6 || meanConf < 0.24f) {
                    trackedPersonRoi = null
                    return@use RawPoseDetection(
                        landmarks = emptyList(),
                        isMediaPipeWorldConvention = false,
                        inferenceLatencyMs = latencyMs
                    )
                }

                // Maintain or reset temporal ROI lock
                trackedPersonRoi = if (meanConf >= 0.38f) {
                    updateTemporalRoiFromLandmarks(landmarks, width, height, inputWidth, inputHeight)
                } else {
                    null
                }

                RawPoseDetection(
                    landmarks = landmarks,
                    isMediaPipeWorldConvention = false,
                    inferenceLatencyMs = latencyMs
                )
            }
        }.getOrNull()
    }

    /**
     * True 4-tap bilinear resize + aspect-preserving crop/letterbox + ImageNet mean/std CHW normalization
     * into pre-allocated float buffer (zero heap allocations per frame).
     * Out-of-frame letterbox borders are filled with neutral ImageNet zero (`0f` normalized).
     */
    internal fun preprocessBilinearNormalized(
        rgba: IntArray,
        srcW: Int,
        srcH: Int,
        dstChw: FloatArray,
        dstW: Int,
        dstH: Int,
        cropWindow: NormalizedCropWindow = NormalizedCropWindow()
    ) {
        val planeSize = dstW * dstH
        val maxX = srcW - 1
        val maxY = srcH - 1

        var idx = 0
        for (y in 0 until dstH) {
            val cropV = (y + 0.5f) / dstH.toFloat()
            val frameNormY = cropWindow.mapCropNormToFrameNormY(cropV)
            val sy = frameNormY * srcH - 0.5f
            val yOutOfBounds = frameNormY < 0f || frameNormY > 1f

            val y0 = sy.toInt().coerceIn(0, maxY)
            val y1 = (y0 + 1).coerceAtMost(maxY)
            val wy = (sy - y0).coerceIn(0f, 1f)
            val invWy = 1f - wy
            val row0 = y0 * srcW
            val row1 = y1 * srcW

            for (x in 0 until dstW) {
                val cropU = (x + 0.5f) / dstW.toFloat()
                val frameNormX = cropWindow.mapCropNormToFrameNormX(cropU)
                if (yOutOfBounds || frameNormX < 0f || frameNormX > 1f) {
                    // Neutral gray border in normalized ImageNet space
                    dstChw[idx] = 0f
                    dstChw[planeSize + idx] = 0f
                    dstChw[2 * planeSize + idx] = 0f
                    idx++
                    continue
                }

                val sx = frameNormX * srcW - 0.5f
                val x0 = sx.toInt().coerceIn(0, maxX)
                val x1 = (x0 + 1).coerceAtMost(maxX)
                val wx = (sx - x0).coerceIn(0f, 1f)
                val invWx = 1f - wx

                val w00 = invWx * invWy
                val w10 = wx * invWy
                val w01 = invWx * wy
                val w11 = wx * wy

                val p00 = rgba[row0 + x0]
                val p10 = rgba[row0 + x1]
                val p01 = rgba[row1 + x0]
                val p11 = rgba[row1 + x1]

                val r = (
                    ((p00 shr 16) and 0xFF) * w00 +
                        ((p10 shr 16) and 0xFF) * w10 +
                        ((p01 shr 16) and 0xFF) * w01 +
                        ((p11 shr 16) and 0xFF) * w11
                    ) * (1f / 255f)
                val g = (
                    ((p00 shr 8) and 0xFF) * w00 +
                        ((p10 shr 8) and 0xFF) * w10 +
                        ((p01 shr 8) and 0xFF) * w01 +
                        ((p11 shr 8) and 0xFF) * w11
                    ) * (1f / 255f)
                val b = (
                    (p00 and 0xFF) * w00 +
                        (p10 and 0xFF) * w10 +
                        (p01 and 0xFF) * w01 +
                        (p11 and 0xFF) * w11
                    ) * (1f / 255f)

                dstChw[idx] = (r - 0.485f) * (1f / 0.229f)
                dstChw[planeSize + idx] = (g - 0.456f) * (1f / 0.224f)
                dstChw[2 * planeSize + idx] = (b - 0.406f) * (1f / 0.225f)
                idx++
            }
        }
    }

    private fun decodeOutputsTo33Landmarks(
        result: OrtSession.Result,
        cropWindow: NormalizedCropWindow,
        frameWidth: Int,
        frameHeight: Int
    ): List<LandmarkPoint> {
        // Case A: RTMPose SimCC dual-axis logits: output[0] = simcc_x [1, K, W*2], output[1] = simcc_y [1, K, H*2]
        if (result.size() >= 2) {
            val v0 = result[0].value
            val v1 = result[1].value
            if (v0 is Array<*> && v1 is Array<*>) {
                @Suppress("UNCHECKED_CAST")
                val simX = (v0 as? Array<Array<FloatArray>>)?.firstOrNull()
                @Suppress("UNCHECKED_CAST")
                val simY = (v1 as? Array<Array<FloatArray>>)?.firstOrNull()
                if (simX != null && simY != null && simX.size >= 17 && simY.size >= 17) {
                    return decodeSimCcLogits(simX, simY, cropWindow, frameWidth, frameHeight)
                }
            }
        }

        // Case B: Direct keypoint coordinates [1, 33, 4] or [1, 17, 3]
        val firstVal = result[0].value
        if (firstVal is Array<*>) {
            @Suppress("UNCHECKED_CAST")
            val arr3d = firstVal as? Array<Array<FloatArray>>
            val kps = arr3d?.firstOrNull()
            if (kps != null && kps.size >= 33 && kps[0].size >= 3) {
                val aspectX = frameWidth.toFloat() / frameHeight.coerceAtLeast(1).toFloat()
                return BodyLandmarkIndex.ALL.map { idx ->
                    val row = kps[idx.id]
                    val nx = cropWindow.mapCropNormToFrameNormX(row[0]).coerceIn(0f, 1f)
                    val ny = cropWindow.mapCropNormToFrameNormY(row[1]).coerceIn(0f, 1f)
                    val nz = if (row.size >= 4) row[2] else 0f
                    val conf = if (row.size >= 4) row[3].coerceIn(0f, 1f) else row[2].coerceIn(0f, 1f)
                    LandmarkPoint(
                        index = idx.id,
                        name = idx.label,
                        normX = nx,
                        normY = ny,
                        normZ = nz,
                        worldX = -nz,
                        worldY = (0.5f - ny) * 1.75f,
                        // Image-right (+nx) corresponds to -Z (Subject Left) when facing camera
                        worldZ = (0.5f - nx) * 1.75f * aspectX,
                        confidence = conf
                    )
                }
            } else if (kps != null && kps.size >= 17 && kps[0].size >= 3) {
                val coco17 = Array(17) { k ->
                    Triple(
                        cropWindow.mapCropNormToFrameNormX(kps[k][0]).coerceIn(0f, 1f),
                        cropWindow.mapCropNormToFrameNormY(kps[k][1]).coerceIn(0f, 1f),
                        kps[k][2].coerceIn(0f, 1f)
                    )
                }
                return liftCoco17ToBlazePose33(coco17, frameWidth, frameHeight)
            }
        }

        return emptyList()
    }

    internal fun decodeSimCcLogits(
        simX: Array<FloatArray>,
        simY: Array<FloatArray>,
        cropWindow: NormalizedCropWindow = NormalizedCropWindow(),
        frameWidth: Int = 192,
        frameHeight: Int = 256
    ): List<LandmarkPoint> {
        val coco17 = Array(17) { k ->
            val (subBinX, cx) = subpixelPeakWithSoftmaxConfidence(simX[k])
            val (subBinY, cy) = subpixelPeakWithSoftmaxConfidence(simY[k])
            val cropNx = (subBinX / simX[k].size.coerceAtLeast(1)).coerceIn(0f, 1f)
            val cropNy = (subBinY / simY[k].size.coerceAtLeast(1)).coerceIn(0f, 1f)
            val nx = cropWindow.mapCropNormToFrameNormX(cropNx).coerceIn(0f, 1f)
            val ny = cropWindow.mapCropNormToFrameNormY(cropNy).coerceIn(0f, 1f)
            Triple(nx, ny, sqrt(cx * cy).coerceIn(0f, 1f))
        }
        return liftCoco17ToBlazePose33(coco17, frameWidth, frameHeight)
    }

    /**
     * Finds the SimCC logit peak, computes local ±2-bin soft-argmax sub-pixel coordinate,
     * and evaluates SimCC peak prominence (`max - mean`) alongside Z-score (`(max - mean) / std`).
     * In MMPose RTMPose exports (`σ = 6` bins across 384/512 bins), real human peaks exhibit
     * `prominence ≈ 0.55–1.05` (`Z ≈ 2.6–5.0`), whereas blank/noisy frames stay `< 0.18`
     * even when tiny background variance inflates `Z`. Probability-normalized SimCC exports
     * (`sum ≈ 1.0`, `min >= 0`) fall back to pure Z-score scaling.
     */
    private fun subpixelPeakWithSoftmaxConfidence(logits: FloatArray): Pair<Float, Float> {
        if (logits.isEmpty()) return 0f to 0f
        var minVal = logits[0]
        var maxIdx = 0
        var maxVal = logits[0]
        var sum = 0.0
        var sumSq = 0.0
        for (i in logits.indices) {
            val v = logits[i]
            val vd = v.toDouble()
            sum += vd
            sumSq += vd * vd
            if (v < minVal) minVal = v
            if (v > maxVal) {
                maxVal = v
                maxIdx = i
            }
        }
        val n = logits.size.toDouble()
        val mean = sum / n
        val variance = (sumSq / n - mean * mean).coerceAtLeast(1e-12)
        val std = sqrt(variance).toFloat()
        val prominence = (maxVal - mean.toFloat()).coerceAtLeast(0f)
        val zScore = if (std > 1e-6f) prominence / std else 0f

        // Scale-invariant local 5-tap soft-argmax around maxIdx to eliminate SimCC quantization jitter
        val lo = max(0, maxIdx - 2)
        val hi = min(logits.size - 1, maxIdx + 2)
        val temp = std.coerceAtLeast(1e-5f)
        var localW = 0.0
        var localWeightedIdx = 0.0
        for (i in lo..hi) {
            val w = exp(((logits[i] - maxVal) / temp).coerceIn(-12f, 0f).toDouble())
            localW += w
            localWeightedIdx += w * i
        }
        val refinedIdx = if (localW > 1e-9) (localWeightedIdx / localW).toFloat() else maxIdx.toFloat()
        val isProbabilityNormalized = minVal >= -1e-4f && sum in 0.95..1.05
        val scaledConf = when {
            std <= 1e-6f || zScore < 2.0f -> 0.02f
            isProbabilityNormalized -> ((zScore - 3.3f) / 2.2f).coerceIn(0.02f, 0.99f)
            else -> ((prominence - 0.22f) / 0.42f).coerceIn(0.02f, 0.99f)
        }
        return refinedIdx to scaledConf
    }

    /**
     * Lifts 17 COCO keypoints into the unified 33-landmark right-handed OpenSim camera world frame:
     *   `+X` = toward camera (anterior when facing lens)
     *   `+Y` = vertical upward (`-normY`)
     *   `+Z` = image-left (`-normX`), which is Subject Right when facing the camera!
     *
     * Reconstructs limb foreshortening depth along `X` using anthropometric segment-length conservation
     * so both frontal squats/lunges and sagittal gait produce biomechanically faithful 3D joint angles.
     */
    fun liftCoco17ToBlazePose33(
        coco: Array<Triple<Float, Float, Float>>,
        frameWidth: Int = 192,
        frameHeight: Int = 256
    ): List<LandmarkPoint> {
        // COCO-17 order: 0 nose, 1 l_eye, 2 r_eye, 3 l_ear, 4 r_ear,
        // 5 l_sh, 6 r_sh, 7 l_elb, 8 r_elb, 9 l_wri, 10 r_wri,
        // 11 l_hip, 12 r_hip, 13 l_knee, 14 r_knee, 15 l_ank, 16 r_ank
        val midHipX = (coco[11].first + coco[12].first) * 0.5f
        val midHipY = (coco[11].second + coco[12].second) * 0.5f
        val midShX = (coco[5].first + coco[6].first) * 0.5f
        val midShY = (coco[5].second + coco[6].second) * 0.5f

        val aspectX = frameWidth.toFloat() / frameHeight.coerceAtLeast(1).toFloat()

        // Scale metric world from torso span (invariant during deep squats, unlike head-to-ankle span!)
        val torsoNormY = abs(midHipY - midShY)
        val torsoNormX = abs(midHipX - midShX) * aspectX
        val torsoNorm = sqrt(torsoNormY * torsoNormY + torsoNormX * torsoNormX)
        val topY = minOf(coco[0].second, coco[1].second, coco[2].second)
        val botY = maxOf(coco[15].second, coco[16].second)
        val fullSpan = (botY - topY).coerceAtLeast(0.22f)
        val meterPerNormY = if (torsoNorm > 0.08f) {
            (0.50f / torsoNorm).coerceIn(1.1f, 4.2f)
        } else {
            1.62f / fullSpan
        }
        val meterPerNormX = meterPerNormY * aspectX

        fun imagePlaneYz(nx: Float, ny: Float): Pair<Float, Float> {
            val wy = (midHipY - ny) * meterPerNormY
            // Image-left (nx < midHipX) -> +Z (Subject Right when facing camera); image-right -> -Z (Subject Left)
            val wz = (midHipX - nx) * meterPerNormX
            return wy to wz
        }

        // Detect sagittal / side view vs frontal view from projected shoulder+hip horizontal spread
        val hipLateralSpanM = abs(coco[12].first - coco[11].first) * meterPerNormX
        val shLateralSpanM = abs(coco[6].first - coco[5].first) * meterPerNormX
        val isSagittalView = max(hipLateralSpanM, shLateralSpanM) < 0.11f

        // Sign of camera view if facing away vs facing toward camera:
        // Facing camera: right shoulder/hip has smaller nx than left shoulder/hip (coco[6].first < coco[5].first).
        val facingSign = if ((coco[6].first - coco[5].first) <= 0.02f) 1f else -1f

        fun foreshortenedDeltaX(dy: Float, dz: Float, targetLengthM: Float, sign: Float): Float {
            val projSq = dy * dy + dz * dz
            val remSq = targetLengthM * targetLengthM - projSq
            return if (remSq > 0.0004f) sign * sqrt(remSq) else sign * 0.02f
        }

        // Pelvis & Shoulders
        val (lHipY, lHipZRaw) = imagePlaneYz(coco[11].first, coco[11].second)
        val (rHipY, rHipZRaw) = imagePlaneYz(coco[12].first, coco[12].second)
        val lHipX = if (isSagittalView) -0.095f else 0f
        val rHipX = if (isSagittalView) +0.095f else 0f

        val (lShY, lShZRaw) = imagePlaneYz(coco[5].first, coco[5].second)
        val (rShY, rShZRaw) = imagePlaneYz(coco[6].first, coco[6].second)
        val trunkDy = ((lShY + rShY) - (lHipY + rHipY)) * 0.5f
        val trunkDz = ((lShZRaw + rShZRaw) - (lHipZRaw + rHipZRaw)) * 0.5f
        val shAnteriorX = if (!isSagittalView) {
            foreshortenedDeltaX(trunkDy, trunkDz, 0.50f, +facingSign) * 0.45f
        } else 0f
        val lShX = (if (isSagittalView) -0.16f else 0f) + shAnteriorX
        val rShX = (if (isSagittalView) +0.16f else 0f) + shAnteriorX

        // Knees & Ankles with segment-length foreshortening depth
        val (lKneeY, lKneeZ) = imagePlaneYz(coco[13].first, coco[13].second)
        val (rKneeY, rKneeZ) = imagePlaneYz(coco[14].first, coco[14].second)
        val (lAnkY, lAnkZ) = imagePlaneYz(coco[15].first, coco[15].second)
        val (rAnkY, rAnkZ) = imagePlaneYz(coco[16].first, coco[16].second)

        val lKneeX = lHipX + if (!isSagittalView) {
            foreshortenedDeltaX(lKneeY - lHipY, lKneeZ - lHipZRaw, 0.42f, +facingSign)
        } else 0f
        val rKneeX = rHipX + if (!isSagittalView) {
            foreshortenedDeltaX(rKneeY - rHipY, rKneeZ - rHipZRaw, 0.42f, +facingSign)
        } else 0f

        val lAnkX = lKneeX + if (!isSagittalView) {
            -foreshortenedDeltaX(lAnkY - lKneeY, lAnkZ - lKneeZ, 0.41f, +facingSign)
        } else 0f
        val rAnkX = rKneeX + if (!isSagittalView) {
            -foreshortenedDeltaX(rAnkY - rKneeY, rAnkZ - rKneeZ, 0.41f, +facingSign)
        } else 0f

        // Elbows & Wrists
        val (lElbY, lElbZ) = imagePlaneYz(coco[7].first, coco[7].second)
        val (rElbY, rElbZ) = imagePlaneYz(coco[8].first, coco[8].second)
        val (lWriY, lWriZ) = imagePlaneYz(coco[9].first, coco[9].second)
        val (rWriY, rWriZ) = imagePlaneYz(coco[10].first, coco[10].second)

        val lElbX = lShX + if (!isSagittalView) {
            foreshortenedDeltaX(lElbY - lShY, lElbZ - lShZRaw, 0.29f, +facingSign) * 0.65f
        } else 0f
        val rElbX = rShX + if (!isSagittalView) {
            foreshortenedDeltaX(rElbY - rShY, rElbZ - rShZRaw, 0.29f, +facingSign) * 0.65f
        } else 0f
        val lWriX = lElbX + if (!isSagittalView) {
            foreshortenedDeltaX(lWriY - lElbY, lWriZ - lElbZ, 0.26f, +facingSign) * 0.75f
        } else 0f
        val rWriX = rElbX + if (!isSagittalView) {
            foreshortenedDeltaX(rWriY - rElbY, rWriZ - rElbZ, 0.26f, +facingSign) * 0.75f
        } else 0f

        fun mkPoint(
            idx: BodyLandmarkIndex,
            nx: Float,
            ny: Float,
            wx: Float,
            wy: Float,
            wz: Float,
            conf: Float
        ): LandmarkPoint = LandmarkPoint(
            index = idx.id,
            name = idx.label,
            normX = nx.coerceIn(0f, 1f),
            normY = ny.coerceIn(0f, 1f),
            normZ = -wx,
            worldX = wx,
            worldY = wy,
            worldZ = wz,
            confidence = conf.coerceIn(0f, 1f)
        )

        fun simpleHeadPoint(idx: BodyLandmarkIndex, nx: Float, ny: Float, antM: Float, conf: Float): LandmarkPoint {
            val (wy, wz) = imagePlaneYz(nx, ny)
            return mkPoint(idx, nx, ny, shAnteriorX + antM * facingSign, wy, wz, conf)
        }

        val lAnk = coco[15]
        val rAnk = coco[16]
        val footDropNorm = 0.022f
        val footFwdX = if (isSagittalView) 0f else 0.14f * facingSign
        val heelBackX = if (isSagittalView) 0f else -0.05f * facingSign
        // In sagittal view, determine forward walking direction from knee-relative-to-hip horizontal sign
        val sagFwdNormX = if (isSagittalView) {
            val kneeDx = ((coco[13].first + coco[14].first) * 0.5f) - midHipX
            if (kneeDx >= 0f) 0.045f else -0.045f
        } else 0f

        val byId = HashMap<Int, LandmarkPoint>(33)
        byId[0] = simpleHeadPoint(BodyLandmarkIndex.NOSE, coco[0].first, coco[0].second, 0.09f, coco[0].third)
        byId[1] = simpleHeadPoint(BodyLandmarkIndex.LEFT_EYE_INNER, coco[1].first, coco[1].second, 0.08f, coco[1].third)
        byId[2] = simpleHeadPoint(BodyLandmarkIndex.LEFT_EYE, coco[1].first, coco[1].second, 0.08f, coco[1].third)
        byId[3] = simpleHeadPoint(BodyLandmarkIndex.LEFT_EYE_OUTER, coco[1].first, coco[1].second, 0.07f, coco[1].third)
        byId[4] = simpleHeadPoint(BodyLandmarkIndex.RIGHT_EYE_INNER, coco[2].first, coco[2].second, 0.08f, coco[2].third)
        byId[5] = simpleHeadPoint(BodyLandmarkIndex.RIGHT_EYE, coco[2].first, coco[2].second, 0.08f, coco[2].third)
        byId[6] = simpleHeadPoint(BodyLandmarkIndex.RIGHT_EYE_OUTER, coco[2].first, coco[2].second, 0.07f, coco[2].third)
        byId[7] = simpleHeadPoint(BodyLandmarkIndex.LEFT_EAR, coco[3].first, coco[3].second, 0.01f, coco[3].third)
        byId[8] = simpleHeadPoint(BodyLandmarkIndex.RIGHT_EAR, coco[4].first, coco[4].second, 0.01f, coco[4].third)
        byId[9] = simpleHeadPoint(BodyLandmarkIndex.MOUTH_LEFT, coco[0].first + 0.01f, coco[0].second + 0.02f, 0.08f, coco[0].third)
        byId[10] = simpleHeadPoint(BodyLandmarkIndex.MOUTH_RIGHT, coco[0].first - 0.01f, coco[0].second + 0.02f, 0.08f, coco[0].third)

        byId[11] = mkPoint(BodyLandmarkIndex.LEFT_SHOULDER, coco[5].first, coco[5].second, lShX, lShY, lShZRaw, coco[5].third)
        byId[12] = mkPoint(BodyLandmarkIndex.RIGHT_SHOULDER, coco[6].first, coco[6].second, rShX, rShY, rShZRaw, coco[6].third)
        byId[13] = mkPoint(BodyLandmarkIndex.LEFT_ELBOW, coco[7].first, coco[7].second, lElbX, lElbY, lElbZ, coco[7].third)
        byId[14] = mkPoint(BodyLandmarkIndex.RIGHT_ELBOW, coco[8].first, coco[8].second, rElbX, rElbY, rElbZ, coco[8].third)
        byId[15] = mkPoint(BodyLandmarkIndex.LEFT_WRIST, coco[9].first, coco[9].second, lWriX, lWriY, lWriZ, coco[9].third)
        byId[16] = mkPoint(BodyLandmarkIndex.RIGHT_WRIST, coco[10].first, coco[10].second, rWriX, rWriY, rWriZ, coco[10].third)

        for (handIdx in listOf(17, 19, 21)) {
            val enumVal = BodyLandmarkIndex.fromId(handIdx)
            byId[handIdx] = mkPoint(enumVal, coco[9].first, coco[9].second + 0.02f, lWriX + 0.02f * facingSign, lWriY - 0.03f, lWriZ, coco[9].third * 0.8f)
        }
        for (handIdx in listOf(18, 20, 22)) {
            val enumVal = BodyLandmarkIndex.fromId(handIdx)
            byId[handIdx] = mkPoint(enumVal, coco[10].first, coco[10].second + 0.02f, rWriX + 0.02f * facingSign, rWriY - 0.03f, rWriZ, coco[10].third * 0.8f)
        }

        byId[23] = mkPoint(BodyLandmarkIndex.LEFT_HIP, coco[11].first, coco[11].second, lHipX, lHipY, lHipZRaw, coco[11].third)
        byId[24] = mkPoint(BodyLandmarkIndex.RIGHT_HIP, coco[12].first, coco[12].second, rHipX, rHipY, rHipZRaw, coco[12].third)
        byId[25] = mkPoint(BodyLandmarkIndex.LEFT_KNEE, coco[13].first, coco[13].second, lKneeX, lKneeY, lKneeZ, coco[13].third)
        byId[26] = mkPoint(BodyLandmarkIndex.RIGHT_KNEE, coco[14].first, coco[14].second, rKneeX, rKneeY, rKneeZ, coco[14].third)
        byId[27] = mkPoint(BodyLandmarkIndex.LEFT_ANKLE, lAnk.first, lAnk.second, lAnkX, lAnkY, lAnkZ, lAnk.third)
        byId[28] = mkPoint(BodyLandmarkIndex.RIGHT_ANKLE, rAnk.first, rAnk.second, rAnkX, rAnkY, rAnkZ, rAnk.third)

        // Synthesize anatomical calcaneus & hallux aligned with plantigrade foot (confidence 0.75x)
        val (lHeelY, lHeelZ) = imagePlaneYz(lAnk.first - sagFwdNormX * 0.4f, lAnk.second + footDropNorm)
        val (rHeelY, rHeelZ) = imagePlaneYz(rAnk.first - sagFwdNormX * 0.4f, rAnk.second + footDropNorm)
        val (lToeY, lToeZ) = imagePlaneYz(lAnk.first + sagFwdNormX + (if (!isSagittalView) 0.01f else 0f), lAnk.second + footDropNorm)
        val (rToeY, rToeZ) = imagePlaneYz(rAnk.first + sagFwdNormX - (if (!isSagittalView) 0.01f else 0f), rAnk.second + footDropNorm)

        byId[29] = mkPoint(BodyLandmarkIndex.LEFT_HEEL, lAnk.first - sagFwdNormX * 0.4f, lAnk.second + footDropNorm, lAnkX + heelBackX, lHeelY, lHeelZ, lAnk.third * 0.75f)
        byId[30] = mkPoint(BodyLandmarkIndex.RIGHT_HEEL, rAnk.first - sagFwdNormX * 0.4f, rAnk.second + footDropNorm, rAnkX + heelBackX, rHeelY, rHeelZ, rAnk.third * 0.75f)
        byId[31] = mkPoint(BodyLandmarkIndex.LEFT_FOOT_INDEX, lAnk.first + sagFwdNormX, lAnk.second + footDropNorm, lAnkX + footFwdX, lToeY, lToeZ, lAnk.third * 0.75f)
        byId[32] = mkPoint(BodyLandmarkIndex.RIGHT_FOOT_INDEX, rAnk.first + sagFwdNormX, rAnk.second + footDropNorm, rAnkX + footFwdX, rToeY, rToeZ, rAnk.third * 0.75f)

        return BodyLandmarkIndex.ALL.map { byId.getValue(it.id) }
    }

    override fun close() {
        runCatching { ortSession?.close() }
        ortSession = null
        runCatching { inputTensor?.close() }
        inputTensor = null
        inputBuffer = null
        inputs = null
        trackedPersonRoi = null
        isReady = false
    }
}

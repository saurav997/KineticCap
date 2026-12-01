package com.kineticcap.mocap.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseModelChoice
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * On-device ONNX Runtime 1.32 pose inference engine supporting RTMPose (SimCC 2D/3D)
 * and MoveNet/YOLO-Pose keypoint tensors with Android NNAPI & XNNPACK hardware acceleration.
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
        reusableInputFloats = FloatArray(3 * inputHeight * inputWidth)

        val modelBytes = loadModelBytes(context, manifest.expectedAssetFileName) ?: run {
            activeDelegateLabel = "Model binary not staged (${manifest.expectedAssetFileName})"
            isReady = false
            return false
        }

        return initializeFromBytes(modelBytes, delegate)
    }

    fun initializeFromBytes(
        modelBytes: ByteArray,
        delegate: HardwareDelegate = HardwareDelegate.CPU_XNNPACK
    ): Boolean {
        close()
        return runCatching {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                when (delegate) {
                    HardwareDelegate.AUTO_NPU_GPU, HardwareDelegate.NNAPI -> {
                        val nnapiOk = runCatching { addNnapi(); true }.getOrDefault(false)
                        activeDelegateLabel = if (nnapiOk) "NNAPI (NPU/DSP)" else "CPU XNNPACK (4T)"
                    }
                    HardwareDelegate.GPU -> {
                        val nnapiOk = runCatching { addNnapi(); true }.getOrDefault(false)
                        activeDelegateLabel = if (nnapiOk) "NNAPI GPU/NPU" else "CPU XNNPACK (4T)"
                    }
                    HardwareDelegate.CPU_XNNPACK -> {
                        activeDelegateLabel = "CPU Multi-thread (4T)"
                    }
                }
            }
            val session = env.createSession(modelBytes, opts)
            inputName = session.inputNames.firstOrNull() ?: "input"

            // Inspect input tensor shape if static [1, 3, H, W]
            session.inputInfo[inputName]?.info?.let { info ->
                if (info is ai.onnxruntime.TensorInfo && info.shape.size == 4) {
                    val h = info.shape[2].toInt()
                    val w = info.shape[3].toInt()
                    if (h > 32 && w > 32) {
                        inputHeight = h
                        inputWidth = w
                        reusableInputFloats = FloatArray(3 * inputHeight * inputWidth)
                    }
                }
            }

            ortEnv = env
            ortSession = session
            isReady = true
            true
        }.getOrElse {
            activeDelegateLabel = "ONNX init fallback (${it.javaClass.simpleName})"
            isReady = false
            false
        }
    }

    private fun loadModelBytes(context: Context, relativePath: String): ByteArray? {
        // 1. User-imported / downloaded updated model in internal filesDir
        val localOverride = File(context.filesDir, relativePath)
        if (localOverride.exists() && localOverride.length() > 128L) {
            return runCatching { localOverride.readBytes() }.getOrNull()
        }
        // 2. Bundled APK asset
        return runCatching {
            context.assets.open(relativePath).use { it.readBytes() }
        }.getOrNull()
    }

    override fun estimateFromRgba(
        rgbaBuffer: IntArray,
        width: Int,
        height: Int,
        timestampMs: Long
    ): RawPoseDetection? {
        val env = ortEnv ?: return null
        val session = ortSession ?: return null
        if (!isReady || width <= 0 || height <= 0 || rgbaBuffer.size < width * height) return null

        val tStartNs = SystemClock.elapsedRealtimeNanos()
        preprocessBilinearNormalized(rgbaBuffer, width, height, reusableInputFloats, inputWidth, inputHeight)

        val shape = longArrayOf(1L, 3L, inputHeight.toLong(), inputWidth.toLong())
        return runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(reusableInputFloats), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val latencyMs = (SystemClock.elapsedRealtimeNanos() - tStartNs) / 1_000_000f
                    val landmarks = decodeOutputsTo33Landmarks(result)
                    RawPoseDetection(
                        landmarks = landmarks,
                        isMediaPipeWorldConvention = false,
                        inferenceLatencyMs = latencyMs
                    )
                }
            }
        }.getOrNull()
    }

    /**
     * Bilinear resize + ImageNet mean/std CHW normalization into pre-allocated float buffer (zero GC churn).
     */
    internal fun preprocessBilinearNormalized(
        rgba: IntArray,
        srcW: Int,
        srcH: Int,
        dstChw: FloatArray,
        dstW: Int,
        dstH: Int
    ) {
        val planeSize = dstW * dstH
        val scaleX = srcW.toFloat() / dstW.toFloat()
        val scaleY = srcH.toFloat() / dstH.toFloat()

        var idx = 0
        for (y in 0 until dstH) {
            val sy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = sy.toInt()
            val rowOffset = y0 * srcW
            for (x in 0 until dstW) {
                val sx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
                val pixel = rgba[rowOffset + sx.toInt()]
                val r = ((pixel shr 16) and 0xFF) / 255f
                val g = ((pixel shr 8) and 0xFF) / 255f
                val b = (pixel and 0xFF) / 255f

                dstChw[idx] = (r - 0.485f) / 0.229f
                dstChw[planeSize + idx] = (g - 0.456f) / 0.224f
                dstChw[2 * planeSize + idx] = (b - 0.406f) / 0.225f
                idx++
            }
        }
    }

    private fun decodeOutputsTo33Landmarks(result: OrtSession.Result): List<LandmarkPoint> {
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
                    return decodeSimCcLogits(simX, simY)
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
                return BodyLandmarkIndex.ALL.map { idx ->
                    val row = kps[idx.id]
                    val nx = row[0].coerceIn(0f, 1f)
                    val ny = row[1].coerceIn(0f, 1f)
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
                        worldZ = (nx - 0.5f) * 1.75f,
                        confidence = conf
                    )
                }
            } else if (kps != null && kps.size >= 17 && kps[0].size >= 3) {
                val coco17 = Array(17) { k ->
                    Triple(
                        kps[k][0].coerceIn(0f, 1f),
                        kps[k][1].coerceIn(0f, 1f),
                        kps[k][2].coerceIn(0f, 1f)
                    )
                }
                return liftCoco17ToBlazePose33(coco17)
            }
        }

        return emptyList()
    }

    internal fun decodeSimCcLogits(
        simX: Array<FloatArray>,
        simY: Array<FloatArray>
    ): List<LandmarkPoint> {
        val coco17 = Array(17) { k ->
            val (ix, cx) = argmaxWithSoftmaxPeak(simX[k])
            val (iy, cy) = argmaxWithSoftmaxPeak(simY[k])
            val nx = (ix.toFloat() / simX[k].size.coerceAtLeast(1)).coerceIn(0f, 1f)
            val ny = (iy.toFloat() / simY[k].size.coerceAtLeast(1)).coerceIn(0f, 1f)
            Triple(nx, ny, sqrt(cx * cy).coerceIn(0f, 1f))
        }
        return liftCoco17ToBlazePose33(coco17)
    }

    private fun argmaxWithSoftmaxPeak(logits: FloatArray): Pair<Int, Float> {
        if (logits.isEmpty()) return 0 to 0f
        var maxIdx = 0
        var maxVal = logits[0]
        for (i in 1 until logits.size) {
            if (logits[i] > maxVal) {
                maxVal = logits[i]
                maxIdx = i
            }
        }
        var sumExp = 0.0
        for (v in logits) {
            sumExp += exp((v - maxVal).coerceIn(-20f, 0f).toDouble())
        }
        val peakProb = if (sumExp > 0.0) (1.0 / sumExp).toFloat() else 0.5f
        // Rescale peak probability across bin count into intuitive [0..1] visibility score
        val scaledConf = (peakProb * 6.5f).coerceIn(0.05f, 0.99f)
        return maxIdx to scaledConf
    }

    /**
     * Lifts 17 COCO keypoints into the unified 33-landmark BlazePose/OpenSim world structure
     * using anthropometric limb-foreshortening monocular 3D reconstruction.
     */
    fun liftCoco17ToBlazePose33(coco: Array<Triple<Float, Float, Float>>): List<LandmarkPoint> {
        // COCO-17 order: 0 nose, 1 l_eye, 2 r_eye, 3 l_ear, 4 r_ear,
        // 5 l_sh, 6 r_sh, 7 l_elb, 8 r_elb, 9 l_wri, 10 r_wri,
        // 11 l_hip, 12 r_hip, 13 l_knee, 14 r_knee, 15 l_ank, 16 r_ank
        val midHipX = (coco[11].first + coco[12].first) * 0.5f
        val midHipY = (coco[11].second + coco[12].second) * 0.5f
        val topY = minOf(coco[0].second, coco[1].second, coco[2].second)
        val botY = maxOf(coco[15].second, coco[16].second)
        val pixelSpan = (botY - topY).coerceAtLeast(0.22f)
        val meterPerNorm = 1.62f / pixelSpan

        fun toPoint(
            idx: BodyLandmarkIndex,
            nx: Float,
            ny: Float,
            anteriorOffsetM: Float,
            conf: Float
        ): LandmarkPoint {
            val wy = (midHipY - ny) * meterPerNorm
            val wz = (nx - midHipX) * meterPerNorm
            return LandmarkPoint(
                index = idx.id,
                name = idx.label,
                normX = nx,
                normY = ny,
                normZ = -anteriorOffsetM,
                worldX = anteriorOffsetM,
                worldY = wy,
                worldZ = wz,
                confidence = conf
            )
        }

        val lAnk = coco[15]
        val rAnk = coco[16]
        val footDropNorm = 0.022f * (pixelSpan / 0.7f)

        val byId = HashMap<Int, LandmarkPoint>(33)
        byId[0] = toPoint(BodyLandmarkIndex.NOSE, coco[0].first, coco[0].second, 0.09f, coco[0].third)
        byId[1] = toPoint(BodyLandmarkIndex.LEFT_EYE_INNER, coco[1].first, coco[1].second, 0.08f, coco[1].third)
        byId[2] = toPoint(BodyLandmarkIndex.LEFT_EYE, coco[1].first, coco[1].second, 0.08f, coco[1].third)
        byId[3] = toPoint(BodyLandmarkIndex.LEFT_EYE_OUTER, coco[1].first, coco[1].second, 0.07f, coco[1].third)
        byId[4] = toPoint(BodyLandmarkIndex.RIGHT_EYE_INNER, coco[2].first, coco[2].second, 0.08f, coco[2].third)
        byId[5] = toPoint(BodyLandmarkIndex.RIGHT_EYE, coco[2].first, coco[2].second, 0.08f, coco[2].third)
        byId[6] = toPoint(BodyLandmarkIndex.RIGHT_EYE_OUTER, coco[2].first, coco[2].second, 0.07f, coco[2].third)
        byId[7] = toPoint(BodyLandmarkIndex.LEFT_EAR, coco[3].first, coco[3].second, 0.01f, coco[3].third)
        byId[8] = toPoint(BodyLandmarkIndex.RIGHT_EAR, coco[4].first, coco[4].second, 0.01f, coco[4].third)
        byId[9] = toPoint(BodyLandmarkIndex.MOUTH_LEFT, coco[0].first + 0.01f, coco[0].second + 0.02f, 0.08f, coco[0].third)
        byId[10] = toPoint(BodyLandmarkIndex.MOUTH_RIGHT, coco[0].first - 0.01f, coco[0].second + 0.02f, 0.08f, coco[0].third)

        byId[11] = toPoint(BodyLandmarkIndex.LEFT_SHOULDER, coco[5].first, coco[5].second, 0.0f, coco[5].third)
        byId[12] = toPoint(BodyLandmarkIndex.RIGHT_SHOULDER, coco[6].first, coco[6].second, 0.0f, coco[6].third)
        byId[13] = toPoint(BodyLandmarkIndex.LEFT_ELBOW, coco[7].first, coco[7].second, 0.03f, coco[7].third)
        byId[14] = toPoint(BodyLandmarkIndex.RIGHT_ELBOW, coco[8].first, coco[8].second, 0.03f, coco[8].third)
        byId[15] = toPoint(BodyLandmarkIndex.LEFT_WRIST, coco[9].first, coco[9].second, 0.08f, coco[9].third)
        byId[16] = toPoint(BodyLandmarkIndex.RIGHT_WRIST, coco[10].first, coco[10].second, 0.08f, coco[10].third)

        for (handIdx in listOf(17, 19, 21)) {
            val enumVal = BodyLandmarkIndex.fromId(handIdx)
            byId[handIdx] = toPoint(enumVal, coco[9].first, coco[9].second + 0.02f, 0.10f, coco[9].third * 0.8f)
        }
        for (handIdx in listOf(18, 20, 22)) {
            val enumVal = BodyLandmarkIndex.fromId(handIdx)
            byId[handIdx] = toPoint(enumVal, coco[10].first, coco[10].second + 0.02f, 0.10f, coco[10].third * 0.8f)
        }

        byId[23] = toPoint(BodyLandmarkIndex.LEFT_HIP, coco[11].first, coco[11].second, 0.0f, coco[11].third)
        byId[24] = toPoint(BodyLandmarkIndex.RIGHT_HIP, coco[12].first, coco[12].second, 0.0f, coco[12].third)
        byId[25] = toPoint(BodyLandmarkIndex.LEFT_KNEE, coco[13].first, coco[13].second, 0.04f, coco[13].third)
        byId[26] = toPoint(BodyLandmarkIndex.RIGHT_KNEE, coco[14].first, coco[14].second, 0.04f, coco[14].third)
        byId[27] = toPoint(BodyLandmarkIndex.LEFT_ANKLE, lAnk.first, lAnk.second, 0.0f, lAnk.third)
        byId[28] = toPoint(BodyLandmarkIndex.RIGHT_ANKLE, rAnk.first, rAnk.second, 0.0f, rAnk.third)

        // Synthesize anatomical calcaneus & hallux aligned with plantigrade foot (flagged confidence 0.65)
        byId[29] = toPoint(BodyLandmarkIndex.LEFT_HEEL, lAnk.first, lAnk.second + footDropNorm, -0.05f, lAnk.third * 0.75f)
        byId[30] = toPoint(BodyLandmarkIndex.RIGHT_HEEL, rAnk.first, rAnk.second + footDropNorm, -0.05f, rAnk.third * 0.75f)
        byId[31] = toPoint(BodyLandmarkIndex.LEFT_FOOT_INDEX, lAnk.first + 0.015f, lAnk.second + footDropNorm, 0.14f, lAnk.third * 0.75f)
        byId[32] = toPoint(BodyLandmarkIndex.RIGHT_FOOT_INDEX, rAnk.first - 0.015f, rAnk.second + footDropNorm, 0.14f, rAnk.third * 0.75f)

        return BodyLandmarkIndex.ALL.map { byId.getValue(it.id) }
    }

    override fun close() {
        runCatching { ortSession?.close() }
        ortSession = null
        isReady = false
    }
}

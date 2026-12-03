package com.kineticcap.mocap.multiview

import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Structure-of-Arrays (SoA) 2D pose stream used by the on-device multi-view DLT solver
 * and mapped directly to/from the little-endian `KC2V` wire format (`docs/triangulation_spec.md` §§4–5).
 */
class PoseStreamSoA(
    val frameCount: Int,
    val landmarkCount: Int = LANDMARK_COUNT,
    val frameWidth: Int,
    val frameHeight: Int,
    val focalLengthMm: Float,
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    val cropLeft: Float = Float.NaN,
    val cropTop: Float = Float.NaN,
    val cropWidth: Float = Float.NaN,
    val cropHeight: Float = Float.NaN,
    val gravityX: Float,
    val gravityY: Float,
    val gravityZ: Float,
    val subjectHeightM: Float,
    val modelName: String,
    val timeNs: LongArray,
    val normX: FloatArray,
    val normY: FloatArray,
    val confidence: FloatArray
) {
    init {
        val total = frameCount * landmarkCount
        require(frameCount >= 0 && landmarkCount > 0) { "Invalid SoA dimensions" }
        require(timeNs.size == frameCount) { "timeNs length ${timeNs.size} != frameCount $frameCount" }
        require(normX.size == total && normY.size == total && confidence.size == total) {
            "SoA array size mismatch for $frameCount x $landmarkCount"
        }
    }

    fun gravityVec(): Vec3 = Vec3(gravityX, gravityY, gravityZ)

    companion object {
        const val LANDMARK_COUNT = 33

        fun fromFrames(
            frames: List<PoseFrame>,
            frameWidth: Int,
            frameHeight: Int,
            calibration: CalibrationProfile,
            modelName: String,
            startGravity: Vec3 = calibration.gravityVectorCam,
            cropLeft: Float = Float.NaN,
            cropTop: Float = Float.NaN,
            cropWidth: Float = Float.NaN,
            cropHeight: Float = Float.NaN
        ): PoseStreamSoA {
            val n = frames.size
            val total = n * LANDMARK_COUNT
            val timeNs = LongArray(n)
            val nx = FloatArray(total)
            val ny = FloatArray(total)
            val conf = FloatArray(total)

            for (f in 0 until n) {
                val frame = frames[f]
                timeNs[f] = frame.timestampMs * 1_000_000L
                val base = f * LANDMARK_COUNT
                val lms = frame.landmarks
                for (i in 0 until LANDMARK_COUNT) {
                    if (i < lms.size) {
                        val lm = lms[i]
                        nx[base + i] = lm.normX
                        ny[base + i] = lm.normY
                        conf[base + i] = lm.confidence
                    } else {
                        nx[base + i] = Float.NaN
                        ny[base + i] = Float.NaN
                        conf[base + i] = 0f
                    }
                }
            }

            // Orient physical sensor width/height to match upright image aspect orientation
            val portraitFrame = frameHeight > frameWidth
            val landscapeSensor = calibration.sensorWidthMm > calibration.sensorHeightMm
            val effSensorW = if (portraitFrame && landscapeSensor) calibration.sensorHeightMm else calibration.sensorWidthMm
            val effSensorH = if (portraitFrame && landscapeSensor) calibration.sensorWidthMm else calibration.sensorHeightMm

            return PoseStreamSoA(
                frameCount = n,
                landmarkCount = LANDMARK_COUNT,
                frameWidth = frameWidth.coerceAtLeast(1),
                frameHeight = frameHeight.coerceAtLeast(1),
                focalLengthMm = calibration.focalLengthMm,
                sensorWidthMm = effSensorW,
                sensorHeightMm = effSensorH,
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropWidth = cropWidth,
                cropHeight = cropHeight,
                gravityX = startGravity.x,
                gravityY = startGravity.y,
                gravityZ = startGravity.z,
                subjectHeightM = calibration.subjectHeightM,
                modelName = modelName,
                timeNs = timeNs,
                normX = nx,
                normY = ny,
                confidence = conf
            )
        }
    }
}

/**
 * Strict parser & builder for `kineticcap://join?v=1&trialId=<uuid>` (`docs/triangulation_spec.md` §§2, 9).
 * Rejects any payload containing extra account IDs, extra UIDs, unknown query keys, or malformed UUIDs.
 */
object JoinQrCodec {
    private const val PREFIX = "kineticcap://join?"

    fun encode(trialId: String): String {
        val canonical = UUID.fromString(trialId.trim()).toString()
        return "kineticcap://join?v=1&trialId=$canonical"
    }

    fun parseTrialId(raw: String): String? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(PREFIX)) return null
        if (trimmed.contains('#') || trimmed.contains(' ')) return null
        val query = trimmed.removePrefix(PREFIX)
        if (query.isEmpty()) return null

        val parts = query.split('&')
        if (parts.size != 2) return null

        var version: String? = null
        var trialIdStr: String? = null
        for (part in parts) {
            val eq = part.indexOf('=')
            if (eq <= 0 || eq == part.lastIndex) return null
            val key = part.substring(0, eq)
            val value = part.substring(eq + 1)
            if (value.contains('=')) return null
            when (key) {
                "v" -> {
                    if (version != null) return null
                    version = value
                }
                "trialId" -> {
                    if (trialIdStr != null) return null
                    trialIdStr = value
                }
                else -> return null
            }
        }

        if (version != "1") return null
        val candidate = trialIdStr ?: return null
        return runCatching {
            val uuid = UUID.fromString(candidate)
            if (uuid.toString().equals(candidate, ignoreCase = true)) uuid.toString() else null
        }.getOrNull()
    }
}

/**
 * Little-endian `KC2V` binary serializer/deserializer (`docs/triangulation_spec.md` §5).
 * Maps directly to [PoseStreamSoA] arrays with zero JSON overhead.
 */
object Kc2vCodec {
    private const val MAGIC_0: Byte = 'K'.code.toByte()
    private const val MAGIC_1: Byte = 'C'.code.toByte()
    private const val MAGIC_2: Byte = '2'.code.toByte()
    private const val MAGIC_3: Byte = 'V'.code.toByte()
    const val VERSION: Int = 1

    fun encode(stream: PoseStreamSoA): ByteArray {
        val modelBytes = stream.modelName.toByteArray(StandardCharsets.UTF_8)
        require(modelBytes.size <= 0xFFFF) { "modelName exceeds uint16 length" }

        val totalFloats = stream.frameCount * stream.landmarkCount
        val byteSize = 4 + 2 + 2 + 4 + 4 + 4 +
            (11 * 4) +
            2 + modelBytes.size +
            (stream.frameCount * 8) +
            (totalFloats * 4 * 3)

        val buf = ByteBuffer.allocate(byteSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(MAGIC_0).put(MAGIC_1).put(MAGIC_2).put(MAGIC_3)
        buf.putShort(VERSION.toShort())
        buf.putShort(stream.landmarkCount.toShort())
        buf.putInt(stream.frameCount)
        buf.putInt(stream.frameWidth)
        buf.putInt(stream.frameHeight)

        buf.putFloat(stream.focalLengthMm)
        buf.putFloat(stream.sensorWidthMm)
        buf.putFloat(stream.sensorHeightMm)

        buf.putFloat(stream.cropLeft)
        buf.putFloat(stream.cropTop)
        buf.putFloat(stream.cropWidth)
        buf.putFloat(stream.cropHeight)

        buf.putFloat(stream.gravityX)
        buf.putFloat(stream.gravityY)
        buf.putFloat(stream.gravityZ)
        buf.putFloat(stream.subjectHeightM)

        buf.putShort(modelBytes.size.toShort())
        buf.put(modelBytes)

        for (i in 0 until stream.frameCount) {
            buf.putLong(stream.timeNs[i])
        }
        for (i in 0 until totalFloats) {
            buf.putFloat(stream.normX[i])
        }
        for (i in 0 until totalFloats) {
            buf.putFloat(stream.normY[i])
        }
        for (i in 0 until totalFloats) {
            buf.putFloat(stream.confidence[i])
        }
        return buf.array()
    }

    fun decode(bytes: ByteArray): PoseStreamSoA {
        require(bytes.size >= 66) { "KC2V payload truncated (${bytes.size} bytes)" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(
            buf.get() == MAGIC_0 && buf.get() == MAGIC_1 &&
                buf.get() == MAGIC_2 && buf.get() == MAGIC_3
        ) { "Invalid KC2V magic header" }

        val version = buf.short.toInt() and 0xFFFF
        require(version == VERSION) { "Unsupported KC2V version: $version" }
        val landmarkCount = buf.short.toInt() and 0xFFFF
        val frameCount = buf.int
        val frameWidth = buf.int
        val frameHeight = buf.int
        require(landmarkCount > 0 && frameCount >= 0 && frameCount <= 100_000) {
            "Invalid KC2V counts: frames=$frameCount, landmarks=$landmarkCount"
        }

        val focalLengthMm = buf.float
        val sensorWidthMm = buf.float
        val sensorHeightMm = buf.float

        val cropLeft = buf.float
        val cropTop = buf.float
        val cropWidth = buf.float
        val cropHeight = buf.float

        val gravityX = buf.float
        val gravityY = buf.float
        val gravityZ = buf.float
        val subjectHeightM = buf.float

        val modelLen = buf.short.toInt() and 0xFFFF
        require(buf.remaining() >= modelLen) { "KC2V modelName truncated" }
        val modelBytes = ByteArray(modelLen)
        buf.get(modelBytes)
        val modelName = String(modelBytes, StandardCharsets.UTF_8)

        val totalFloats = frameCount * landmarkCount
        val expectedRemaining = (frameCount * 8) + (totalFloats * 4 * 3)
        require(buf.remaining() == expectedRemaining) {
            "KC2V body byte mismatch: remaining=${buf.remaining()}, expected=$expectedRemaining"
        }

        val timeNs = LongArray(frameCount) { buf.long }
        val normX = FloatArray(totalFloats) { buf.float }
        val normY = FloatArray(totalFloats) { buf.float }
        val confidence = FloatArray(totalFloats) { buf.float }

        return PoseStreamSoA(
            frameCount = frameCount,
            landmarkCount = landmarkCount,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            focalLengthMm = focalLengthMm,
            sensorWidthMm = sensorWidthMm,
            sensorHeightMm = sensorHeightMm,
            cropLeft = cropLeft,
            cropTop = cropTop,
            cropWidth = cropWidth,
            cropHeight = cropHeight,
            gravityX = gravityX,
            gravityY = gravityY,
            gravityZ = gravityZ,
            subjectHeightM = subjectHeightM,
            modelName = modelName,
            timeNs = timeNs,
            normX = normX,
            normY = normY,
            confidence = confidence
        )
    }
}

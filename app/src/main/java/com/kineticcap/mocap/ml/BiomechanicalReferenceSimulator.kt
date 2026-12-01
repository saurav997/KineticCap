package com.kineticcap.mocap.ml

import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Biomechanically valid forward-kinematics human motion generator for:
 * 1) Headless / emulator / CI verification of all 5 movement protocols
 * 2) Automatic fallback preview when no `.onnx` or `.task` binary is staged on device yet
 * 3) Interactive reference kinematics comparison in the Capture Studio
 *
 * Produces exact OpenSim world coordinates (+X anterior, +Y vertical up, +Z right lateral)
 * and oblique 35° camera-projected normalized 2D coordinates.
 */
object BiomechanicalReferenceSimulator {

    fun generateFrame(
        timeSeconds: Float,
        preset: SimulatedMovementPreset = SimulatedMovementPreset.DEEP_SQUAT,
        subjectHeightM: Float = 1.75f
    ): RawPoseDetection {
        val s = (subjectHeightM / 1.75f).coerceIn(0.65f, 1.45f)
        val hipHalfZ = 0.11f * s
        val shoulderHalfZ = 0.185f * s
        val thighLen = 0.42f * s
        val shankLen = 0.41f * s
        val trunkLen = 0.49f * s
        val upperArmLen = 0.29f * s
        val foreArmLen = 0.26f * s

        var hipFlexR = 0f
        var hipFlexL = 0f
        var kneeFlexR = 0f
        var kneeFlexL = 0f
        var ankleDorsiR = 0f
        var ankleDorsiL = 0f
        var trunkForwardDeg = 0f
        var shFlexR = 0f
        var shFlexL = 0f
        var shAbdR = 8f
        var shAbdL = 8f
        var elbFlexR = 12f
        var elbFlexL = 12f
        var pelvisListDeg = 0f

        val phase = 2.0 * PI * 0.45 * timeSeconds.toDouble() // ~2.2s cycle

        when (preset) {
            SimulatedMovementPreset.T_POSE -> {
                shAbdR = 90f
                shAbdL = 90f
                elbFlexR = 0f
                elbFlexL = 0f
            }
            SimulatedMovementPreset.DEEP_SQUAT -> {
                // Smooth raised-cosine squat cycle: 0 -> 1 -> 0
                val alpha = ((1.0 - cos(phase)) * 0.5).toFloat()
                kneeFlexR = 4f + 102f * alpha
                kneeFlexL = 4f + 101f * alpha
                hipFlexR = 3f + 94f * alpha
                hipFlexL = 3f + 93f * alpha
                ankleDorsiR = 24f * alpha
                ankleDorsiL = 24f * alpha
                trunkForwardDeg = 28f * alpha
                shFlexR = 78f * alpha
                shFlexL = 78f * alpha
                elbFlexR = 15f * alpha
                elbFlexL = 15f * alpha
            }
            SimulatedMovementPreset.WALKING_GAIT -> {
                val gPhase = 2.0 * PI * 0.90 * timeSeconds.toDouble()
                val sR = sin(gPhase).toFloat()
                val sL = sin(gPhase + PI).toFloat()
                hipFlexR = 22f * sR + 5f
                hipFlexL = 22f * sL + 5f
                kneeFlexR = 12f + 42f * max(0f, -sin(gPhase - 0.5).toFloat())
                kneeFlexL = 12f + 42f * max(0f, -sin(gPhase + PI - 0.5).toFloat())
                ankleDorsiR = 10f * cos(gPhase).toFloat()
                ankleDorsiL = 10f * cos(gPhase + PI).toFloat()
                trunkForwardDeg = 5f
                shFlexR = -24f * sR
                shFlexL = -24f * sL
                elbFlexR = 28f
                elbFlexL = 28f
            }
            SimulatedMovementPreset.SINGLE_LEG_STANCE -> {
                val sway = sin(phase * 0.8).toFloat()
                kneeFlexR = 8f + 2f * sway
                hipFlexR = 6f
                // Left leg lifted into 75° hip & 85° knee flexion
                hipFlexL = 75f + 3f * sway
                kneeFlexL = 85f
                pelvisListDeg = 3f * sway
                shAbdR = 35f
                shAbdL = 35f
                elbFlexR = 18f
                elbFlexL = 18f
            }
            SimulatedMovementPreset.FORWARD_LUNGE -> {
                val alpha = ((1.0 - cos(phase * 0.85)) * 0.5).toFloat()
                hipFlexR = 85f * alpha
                kneeFlexR = 92f * alpha
                ankleDorsiR = 18f * alpha
                hipFlexL = -18f * alpha
                kneeFlexL = 86f * alpha
                trunkForwardDeg = 12f * alpha
                shFlexR = 30f * alpha
                shFlexL = 30f * alpha
                elbFlexR = 45f * alpha
                elbFlexL = 45f * alpha
            }
        }

        // Forward kinematics from stance ankle upward so foot stays grounded on Y ≈ 0.04m
        fun rad(deg: Float) = Math.toRadians(deg.toDouble())
        val rShankTiltRad = rad(ankleDorsiR)
        val lShankTiltRad = rad(ankleDorsiL)

        // Stance leg height determines pelvis Y
        val rAnkle = Vec3(x = 0f, y = 0.07f * s, z = hipHalfZ)
        val rKnee = rAnkle + Vec3(
            x = (shankLen * sin(rShankTiltRad)).toFloat(),
            y = (shankLen * cos(rShankTiltRad)).toFloat(),
            z = 0f
        )
        // Thigh angle from vertical: hipFlex - trunkForward -> wait: kneeFlex = thighTilt + shankTilt => thighTilt = kneeFlex - ankleDorsi
        // Actually in sagittal FK: femur goes backward-up from knee by (kneeFlexR - ankleDorsiR)
        val rFemurBackAngle = rad(kneeFlexR - ankleDorsiR)
        val rHip = rKnee + Vec3(
            x = -(thighLen * sin(rFemurBackAngle)).toFloat(),
            y = (thighLen * cos(rFemurBackAngle)).toFloat(),
            z = 0f
        )

        val pelvisListRad = rad(pelvisListDeg)
        val midHip = Vec3(x = rHip.x, y = rHip.y, z = 0f)
        val lHip = midHip + Vec3(
            x = 0f,
            y = -(hipHalfZ * sin(pelvisListRad)).toFloat(),
            z = -hipHalfZ
        )
        val rHipAdj = midHip + Vec3(
            x = 0f,
            y = (hipHalfZ * sin(pelvisListRad)).toFloat(),
            z = hipHalfZ
        )

        // Left leg forward kinematics from lHip downward using hipFlexL & kneeFlexL
        val lHipRad = rad(hipFlexL)
        val lKnee = lHip + Vec3(
            x = (thighLen * sin(lHipRad)).toFloat(),
            y = -(thighLen * cos(lHipRad)).toFloat(),
            z = 0f
        )
        val lTibiaGlobalBackRad = rad(kneeFlexL - hipFlexL)
        val lAnkle = lKnee + Vec3(
            x = -(shankLen * sin(lTibiaGlobalBackRad)).toFloat(),
            y = -(shankLen * cos(lTibiaGlobalBackRad)).toFloat(),
            z = 0f
        )

        // Feet (calcaneus & hallux)
        val rFootPitch = rad(ankleDorsiR - (rShankTiltRad * 180.0 / PI).toFloat())
        val rHeel = rAnkle + Vec3(x = -0.055f * s, y = -0.05f * s, z = 0f)
        val rToe = rAnkle + Vec3(
            x = (0.145f * s * cos(rFootPitch)).toFloat(),
            y = (-0.05f * s + 0.145f * s * sin(rFootPitch)).toFloat(),
            z = 0.01f * s
        )
        val lHeel = lAnkle + Vec3(x = -0.055f * s, y = -0.05f * s, z = 0f)
        val lToe = lAnkle + Vec3(x = 0.145f * s, y = -0.05f * s, z = -0.01f * s)

        // Trunk & Head
        val trunkRad = rad(trunkForwardDeg)
        val midShoulder = midHip + Vec3(
            x = (trunkLen * sin(trunkRad)).toFloat(),
            y = (trunkLen * cos(trunkRad)).toFloat(),
            z = 0f
        )
        val rShoulder = midShoulder + Vec3(0f, 0f, shoulderHalfZ)
        val lShoulder = midShoulder + Vec3(0f, 0f, -shoulderHalfZ)

        val headCenter = midShoulder + Vec3(
            x = (0.20f * s * sin(trunkRad * 0.5)).toFloat(),
            y = (0.21f * s * cos(trunkRad * 0.5)).toFloat(),
            z = 0f
        )
        val nose = headCenter + Vec3(0.085f * s, 0f, 0f)

        // Upper limbs
        fun armChain(shoulder: Vec3, flexDeg: Float, abdDeg: Float, elbDeg: Float, zSign: Float): Pair<Vec3, Vec3> {
            val fRad = rad(flexDeg + trunkForwardDeg * 0.4f)
            val aRad = rad(abdDeg)
            val humerusDir = Vec3(
                x = (sin(fRad) * cos(aRad)).toFloat(),
                y = (-cos(fRad) * cos(aRad)).toFloat(),
                z = (zSign * sin(aRad)).toFloat()
            ).normalized(Vec3(0f, -1f, 0f))
            val elbow = shoulder + humerusDir * upperArmLen

            val efRad = rad(flexDeg + elbDeg + trunkForwardDeg * 0.4f)
            val forearmDir = if (abdDeg > 70f && elbDeg < 5f) {
                humerusDir
            } else {
                Vec3(
                    x = (sin(efRad) * cos(aRad * 0.6)).toFloat(),
                    y = (-cos(efRad) * cos(aRad * 0.6)).toFloat(),
                    z = (zSign * sin(aRad * 0.6)).toFloat()
                ).normalized(humerusDir)
            }
            val wrist = elbow + forearmDir * foreArmLen
            return elbow to wrist
        }

        val (rElbow, rWrist) = armChain(rShoulder, shFlexR, shAbdR, elbFlexR, +1f)
        val (lElbow, lWrist) = armChain(lShoulder, shFlexL, shAbdL, elbFlexL, -1f)

        val worldMap = mapOf(
            BodyLandmarkIndex.NOSE to nose,
            BodyLandmarkIndex.LEFT_EYE_INNER to (nose + Vec3(-0.015f, 0.025f, -0.018f)),
            BodyLandmarkIndex.LEFT_EYE to (nose + Vec3(-0.018f, 0.025f, -0.032f)),
            BodyLandmarkIndex.LEFT_EYE_OUTER to (nose + Vec3(-0.022f, 0.025f, -0.045f)),
            BodyLandmarkIndex.RIGHT_EYE_INNER to (nose + Vec3(-0.015f, 0.025f, 0.018f)),
            BodyLandmarkIndex.RIGHT_EYE to (nose + Vec3(-0.018f, 0.025f, 0.032f)),
            BodyLandmarkIndex.RIGHT_EYE_OUTER to (nose + Vec3(-0.022f, 0.025f, 0.045f)),
            BodyLandmarkIndex.LEFT_EAR to (headCenter + Vec3(-0.01f, 0.01f, -0.075f)),
            BodyLandmarkIndex.RIGHT_EAR to (headCenter + Vec3(-0.01f, 0.01f, 0.075f)),
            BodyLandmarkIndex.MOUTH_LEFT to (nose + Vec3(-0.01f, -0.03f, -0.022f)),
            BodyLandmarkIndex.MOUTH_RIGHT to (nose + Vec3(-0.01f, -0.03f, 0.022f)),
            BodyLandmarkIndex.LEFT_SHOULDER to lShoulder,
            BodyLandmarkIndex.RIGHT_SHOULDER to rShoulder,
            BodyLandmarkIndex.LEFT_ELBOW to lElbow,
            BodyLandmarkIndex.RIGHT_ELBOW to rElbow,
            BodyLandmarkIndex.LEFT_WRIST to lWrist,
            BodyLandmarkIndex.RIGHT_WRIST to rWrist,
            BodyLandmarkIndex.LEFT_PINKY to (lWrist + Vec3(0.03f, -0.05f, -0.01f)),
            BodyLandmarkIndex.RIGHT_PINKY to (rWrist + Vec3(0.03f, -0.05f, 0.01f)),
            BodyLandmarkIndex.LEFT_INDEX to (lWrist + Vec3(0.05f, -0.05f, 0.0f)),
            BodyLandmarkIndex.RIGHT_INDEX to (rWrist + Vec3(0.05f, -0.05f, 0.0f)),
            BodyLandmarkIndex.LEFT_THUMB to (lWrist + Vec3(0.04f, -0.03f, 0.02f)),
            BodyLandmarkIndex.RIGHT_THUMB to (rWrist + Vec3(0.04f, -0.03f, -0.02f)),
            BodyLandmarkIndex.LEFT_HIP to lHip,
            BodyLandmarkIndex.RIGHT_HIP to rHipAdj,
            BodyLandmarkIndex.LEFT_KNEE to lKnee,
            BodyLandmarkIndex.RIGHT_KNEE to rKnee,
            BodyLandmarkIndex.LEFT_ANKLE to lAnkle,
            BodyLandmarkIndex.RIGHT_ANKLE to rAnkle,
            BodyLandmarkIndex.LEFT_HEEL to lHeel,
            BodyLandmarkIndex.RIGHT_HEEL to rHeel,
            BodyLandmarkIndex.LEFT_FOOT_INDEX to lToe,
            BodyLandmarkIndex.RIGHT_FOOT_INDEX to rToe
        )

        // Pinhole 3/4 oblique clinical camera projection (38° azimuth) for crisp 2D preview overlay
        val yaw = Math.toRadians(38.0)
        val cosY = cos(yaw).toFloat()
        val sinY = sin(yaw).toFloat()
        val camDist = 2.85f

        val points = BodyLandmarkIndex.ALL.map { idx ->
            val w = worldMap.getValue(idx)
            val relY = w.y - 0.92f * s
            val camHoriz = w.z * cosY - w.x * sinY
            val camDepth = camDist - (w.x * cosY + w.z * sinY)
            val focalNorm = 1.22f
            val nx = (0.5f + (camHoriz / camDepth) * focalNorm).coerceIn(0.04f, 0.96f)
            val ny = (0.52f - (relY / camDepth) * focalNorm).coerceIn(0.04f, 0.96f)

            LandmarkPoint(
                index = idx.id,
                name = idx.label,
                normX = nx,
                normY = ny,
                normZ = camDepth - camDist,
                worldX = w.x,
                worldY = w.y,
                worldZ = w.z,
                confidence = 0.97f
            )
        }

        return RawPoseDetection(
            landmarks = points,
            isMediaPipeWorldConvention = false,
            inferenceLatencyMs = 4.2f
        )
    }
}

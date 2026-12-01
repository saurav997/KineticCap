package com.kineticcap.mocap.biomechanics

import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Aligns camera-space / MediaPipe-style 3D landmarks into the OpenSim Right-Handed World Frame:
 *   +X = Subject Anterior (forward walking / facing direction)
 *   +Y = Vertical Superior (upward against gravity, feet resting near Y = 0)
 *   +Z = Subject Right Lateral (left-to-right hip direction)
 */
object GravityAligner {

    /**
     * Computes camera pitch & roll angles (degrees) from an Android gravity sensor vector.
     * On upright portrait phone: gravity ≈ (0, +9.81, 0) in sensor coords or (0, -9.81, 0) in Y-up camera coords.
     */
    fun computeTiltAnglesDeg(gravityCam: Vec3): Pair<Float, Float> {
        val g = gravityCam.normalized(Vec3(0f, -1f, 0f))
        val pitchRad = atan2(g.z.toDouble(), sqrt((g.x * g.x + g.y * g.y).toDouble()))
        val rollRad = atan2(g.x.toDouble(), -g.y.toDouble())
        return Math.toDegrees(pitchRad).toFloat() to Math.toDegrees(rollRad).toFloat()
    }

    /**
     * Rotates vector `v` using Rodrigues' rotation formula so `upInInput` maps onto `(0, +1, 0)`.
     */
    fun rotateToGravityUp(v: Vec3, upInInput: Vec3): Vec3 {
        val u = upInInput.normalized(Vec3.UP)
        val target = Vec3.UP
        val cosTheta = u.dot(target).coerceIn(-1f, 1f)
        if (cosTheta > 0.9999f) return v
        if (cosTheta < -0.9999f) {
            // 180° flip around X-axis keeps right-handedness: (x, -y, -z)
            return Vec3(v.x, -v.y, -v.z)
        }
        val axis = u.cross(target).normalized(Vec3.ANTERIOR)
        val sinTheta = sqrt((1f - cosTheta * cosTheta).coerceAtLeast(0f))
        return v * cosTheta + axis.cross(v) * sinTheta + axis * (axis.dot(v) * (1f - cosTheta))
    }

    /**
     * Transforms raw model 3D coordinates (where MediaPipe world coordinates have +Y downward,
     * +X right, +Z toward camera, centered at mid-hip) into metric OpenSim coordinates (meters).
     */
    fun toOpenSimWorldLandmarks(
        rawLandmarks: List<LandmarkPoint>,
        calibration: CalibrationProfile,
        inputIsMediaPipeConvention: Boolean = true
    ): List<LandmarkPoint> {
        if (rawLandmarks.size < 33) return rawLandmarks

        // Step 1: Convert raw convention to initial Y-up camera frame
        val camUpLandmarks = rawLandmarks.map { lm ->
            val raw = lm.worldVec()
            if (inputIsMediaPipeConvention) {
                // MediaPipe world: X right, Y down, Z toward camera -> map to X=anterior(-Z), Y=up(-Y), Z=right(+X)
                Vec3(x = -raw.z, y = -raw.y, z = raw.x)
            } else {
                raw
            }
        }

        // Step 2: Apply gravity leveling from phone IMU
        val upFromGravity = (-calibration.gravityVectorCam.x).let {
            val g = calibration.gravityVectorCam
            if (g.norm() > 0.5f) Vec3(-g.x, -g.y, -g.z).normalized(Vec3.UP) else Vec3.UP
        }

        val scale = calibration.metricScaleFactor.coerceIn(0.4f, 2.5f)
        val leveled = camUpLandmarks.map { p -> rotateToGravityUp(p, upFromGravity) * scale }

        // Step 3: Canonicalize subject heading only if requested? No — preserve real 3D world orientation
        // while translating floor height so lowest stance foot sits on Y >= 0.02 m (shoe sole thickness).
        val footIndices = listOf(
            BodyLandmarkIndex.LEFT_ANKLE.id,
            BodyLandmarkIndex.RIGHT_ANKLE.id,
            BodyLandmarkIndex.LEFT_HEEL.id,
            BodyLandmarkIndex.RIGHT_HEEL.id,
            BodyLandmarkIndex.LEFT_FOOT_INDEX.id,
            BodyLandmarkIndex.RIGHT_FOOT_INDEX.id
        )
        val minFootY = footIndices
            .filter { it < leveled.size && rawLandmarks[it].confidence > 0.2f }
            .minOfOrNull { leveled[it].y }
            ?: (-calibration.standingFloorOffsetM)

        val floorShiftY = -minFootY + 0.02f

        return rawLandmarks.mapIndexed { idx, lm ->
            val p = leveled[idx]
            lm.copy(
                worldX = p.x,
                worldY = p.y + floorShiftY,
                worldZ = p.z
            )
        }
    }

    /**
     * Computes subject-specific metric scale factor from a standing neutral / T-pose frame
     * by measuring skeletal segment chain length vs user-entered `subjectHeightCm`.
     */
    fun calibrateNeutralPose(
        openSimLandmarks: List<LandmarkPoint>,
        subjectHeightCm: Float,
        subjectMassKg: Float,
        focalLengthMm: Float,
        sensorWidthMm: Float,
        sensorHeightMm: Float,
        gravityVectorCam: Vec3,
        rawAngles: com.kineticcap.mocap.domain.model.JointAngles
    ): CalibrationProfile {
        val targetHeightM = (subjectHeightCm / 100f).coerceIn(1.10f, 2.30f)
        val measuredSpanM = estimateAnthropometricHeightM(openSimLandmarks).coerceIn(0.60f, 2.80f)
        val scaleFactor = (targetHeightM / measuredSpanM).coerceIn(0.55f, 1.85f)
        val (pitchDeg, rollDeg) = computeTiltAnglesDeg(gravityVectorCam)

        return CalibrationProfile(
            subjectHeightCm = subjectHeightCm,
            subjectMassKg = subjectMassKg,
            focalLengthMm = focalLengthMm,
            sensorWidthMm = sensorWidthMm,
            sensorHeightMm = sensorHeightMm,
            gravityVectorCam = gravityVectorCam,
            cameraPitchDeg = pitchDeg,
            cameraRollDeg = rollDeg,
            metricScaleFactor = scaleFactor,
            standingFloorOffsetM = targetHeightM * 0.52f,
            neutralHipOffsetDeg = (rawAngles.hipFlexionRight + rawAngles.hipFlexionLeft) * 0.5f,
            neutralKneeOffsetDeg = (rawAngles.kneeFlexionRight + rawAngles.kneeFlexionLeft) * 0.5f,
            neutralAnkleOffsetDeg = (rawAngles.ankleDorsiflexionRight + rawAngles.ankleDorsiflexionLeft) * 0.5f,
            measuredHeightRawM = measuredSpanM,
            isCalibrated = true,
            calibratedAtEpochMs = System.currentTimeMillis()
        )
    }

    fun estimateAnthropometricHeightM(landmarks: List<LandmarkPoint>): Float {
        if (landmarks.size < 33) return 1.75f
        fun p(i: BodyLandmarkIndex) = landmarks[i.id].worldVec()

        val lLeg = p(BodyLandmarkIndex.LEFT_HIP).distanceTo(p(BodyLandmarkIndex.LEFT_KNEE)) +
            p(BodyLandmarkIndex.LEFT_KNEE).distanceTo(p(BodyLandmarkIndex.LEFT_ANKLE))
        val rLeg = p(BodyLandmarkIndex.RIGHT_HIP).distanceTo(p(BodyLandmarkIndex.RIGHT_KNEE)) +
            p(BodyLandmarkIndex.RIGHT_KNEE).distanceTo(p(BodyLandmarkIndex.RIGHT_ANKLE))
        val meanLeg = (lLeg + rLeg) * 0.5f

        val midHip = Vec3.midpoint(p(BodyLandmarkIndex.LEFT_HIP), p(BodyLandmarkIndex.RIGHT_HIP))
        val midShoulder = Vec3.midpoint(p(BodyLandmarkIndex.LEFT_SHOULDER), p(BodyLandmarkIndex.RIGHT_SHOULDER))
        val trunk = midHip.distanceTo(midShoulder)
        val nose = p(BodyLandmarkIndex.NOSE)
        val headNeck = midShoulder.distanceTo(nose) * 1.45f // Nose to vertex + malleolus to sole (~0.07m)

        return (meanLeg + trunk + headNeck + 0.07f).coerceAtLeast(0.8f)
    }
}

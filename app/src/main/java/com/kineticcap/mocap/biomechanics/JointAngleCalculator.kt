package com.kineticcap.mocap.biomechanics

import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.JointAngles
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SessionSummaryMetrics
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max

/**
 * ISB (Wu et al. 2002 / 2005) & Grood-Suntay (1983) 3D joint kinematics calculator
 * producing OpenSim `LaiUhlrich2022`-compatible joint angles in degrees.
 */
object JointAngleCalculator {

    data class OrthonormalBasis(
        val origin: Vec3,
        val xAnterior: Vec3,
        val ySuperior: Vec3,
        val zRight: Vec3
    ) {
        fun worldToLocal(vec: Vec3): Vec3 = Vec3(
            x = vec.dot(xAnterior),
            y = vec.dot(ySuperior),
            z = vec.dot(zRight)
        )
    }

    /**
     * Resolves anatomical Hip Joint Centers (HJC) from pose-estimated hip landmarks.
     * Note: 3D pose estimators (BlazePose / RTMPose) already place hip landmarks in the coronal
     * plane of the acetabula (unlike skin-mounted ASIS markers, which sit anterior/superior to HJC
     * per Harrington et al. 2007). We apply only medial acetabular centering (0.94x) without
     * introducing a spurious posterior ASIS-to-HJC shift.
     */
    fun computeHipJointCentersFromLandmarks(
        lHipLandmark: Vec3,
        rHipLandmark: Vec3
    ): Pair<Vec3, Vec3> {
        val midHip = Vec3.midpoint(lHipLandmark, rHipLandmark)
        val rightHjc = midHip.lerp(rHipLandmark, 0.96f)
        val leftHjc = midHip.lerp(lHipLandmark, 0.96f)
        return rightHjc to leftHjc
    }

    fun buildPelvisBasis(landmarks: List<LandmarkPoint>): OrthonormalBasis {
        val lHip = landmarks[BodyLandmarkIndex.LEFT_HIP.id].worldVec()
        val rHip = landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
        val lShoulder = landmarks[BodyLandmarkIndex.LEFT_SHOULDER.id].worldVec()
        val rShoulder = landmarks[BodyLandmarkIndex.RIGHT_SHOULDER.id].worldVec()

        val midHip = Vec3.midpoint(lHip, rHip)
        val midShoulder = Vec3.midpoint(lShoulder, rShoulder)

        val zRight = (rHip - lHip).normalized(Vec3.RIGHT)
        val trunkUpApprox = (midShoulder - midHip).normalized(Vec3.UP)
        val xAnterior = trunkUpApprox.cross(zRight).normalized(Vec3.ANTERIOR)
        val ySuperior = zRight.cross(xAnterior).normalized(Vec3.UP)

        return OrthonormalBasis(
            origin = midHip,
            xAnterior = xAnterior,
            ySuperior = ySuperior,
            zRight = zRight
        )
    }

    fun buildThoraxBasis(landmarks: List<LandmarkPoint>): OrthonormalBasis {
        val lHip = landmarks[BodyLandmarkIndex.LEFT_HIP.id].worldVec()
        val rHip = landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
        val lShoulder = landmarks[BodyLandmarkIndex.LEFT_SHOULDER.id].worldVec()
        val rShoulder = landmarks[BodyLandmarkIndex.RIGHT_SHOULDER.id].worldVec()

        val midHip = Vec3.midpoint(lHip, rHip)
        val midShoulder = Vec3.midpoint(lShoulder, rShoulder)

        val ySuperior = (midShoulder - midHip).normalized(Vec3.UP)
        val zRightRaw = (rShoulder - lShoulder).normalized(Vec3.RIGHT)
        val xAnterior = ySuperior.cross(zRightRaw).normalized(Vec3.ANTERIOR)
        val zRight = xAnterior.cross(ySuperior).normalized(Vec3.RIGHT)

        return OrthonormalBasis(
            origin = midShoulder,
            xAnterior = xAnterior,
            ySuperior = ySuperior,
            zRight = zRight
        )
    }

    fun calculate(
        landmarks: List<LandmarkPoint>,
        calibration: CalibrationProfile = CalibrationProfile()
    ): JointAngles {
        if (landmarks.size < 33) return JointAngles()
        fun pt(idx: BodyLandmarkIndex): Vec3 = landmarks[idx.id].worldVec()

        val pelvis = buildPelvisBasis(landmarks)
        val thorax = buildThoraxBasis(landmarks)

        val lHipRaw = pt(BodyLandmarkIndex.LEFT_HIP)
        val rHipRaw = pt(BodyLandmarkIndex.RIGHT_HIP)
        val (rHjc, lHjc) = computeHipJointCentersFromLandmarks(lHipRaw, rHipRaw)

        val rKnee = pt(BodyLandmarkIndex.RIGHT_KNEE)
        val lKnee = pt(BodyLandmarkIndex.LEFT_KNEE)
        val rAnkle = pt(BodyLandmarkIndex.RIGHT_ANKLE)
        val lAnkle = pt(BodyLandmarkIndex.LEFT_ANKLE)
        val rHeel = pt(BodyLandmarkIndex.RIGHT_HEEL)
        val lHeel = pt(BodyLandmarkIndex.LEFT_HEEL)
        val rToe = pt(BodyLandmarkIndex.RIGHT_FOOT_INDEX)
        val lToe = pt(BodyLandmarkIndex.LEFT_FOOT_INDEX)

        val rShoulder = pt(BodyLandmarkIndex.RIGHT_SHOULDER)
        val lShoulder = pt(BodyLandmarkIndex.LEFT_SHOULDER)
        val rElbow = pt(BodyLandmarkIndex.RIGHT_ELBOW)
        val lElbow = pt(BodyLandmarkIndex.LEFT_ELBOW)
        val rWrist = pt(BodyLandmarkIndex.RIGHT_WRIST)
        val lWrist = pt(BodyLandmarkIndex.LEFT_WRIST)

        // Pelvis global orientation relative to OpenSim world (+X anterior, +Y up, +Z right)
        val pelvisTilt = Math.toDegrees(atan2(-pelvis.xAnterior.y.toDouble(), pelvis.ySuperior.y.toDouble())).toFloat()
        val pelvisList = Math.toDegrees(asin(pelvis.zRight.y.coerceIn(-1f, 1f).toDouble())).toFloat()
        val pelvisRotation = Math.toDegrees(atan2(-pelvis.xAnterior.z.toDouble(), pelvis.xAnterior.x.toDouble())).toFloat()

        // Trunk / Lumbar angles (Thorax relative to global vertical & pelvis)
        val trunkInPelvis = pelvis.worldToLocal(thorax.ySuperior)
        // OpenSim lumbar_extension: negative = forward trunk lean (flexion), positive = extension
        val trunkTiltSagittal = -Math.toDegrees(atan2(trunkInPelvis.x.toDouble(), trunkInPelvis.y.toDouble())).toFloat()
        val trunkLateralLean = Math.toDegrees(atan2(trunkInPelvis.z.toDouble(), trunkInPelvis.y.toDouble())).toFloat()
        val shInPelvis = pelvis.worldToLocal(thorax.zRight)
        val trunkRotation = Math.toDegrees(atan2(-shInPelvis.x.toDouble(), shInPelvis.z.toDouble())).toFloat()

        // Hip Angles (Femur distal vector = knee - HJC expressed in Pelvis frame)
        // Standing straight: femurDistal ≈ (0, -L, 0) -> hipFlexion = 0°
        // Thigh horizontal forward (+X): femurDistal ≈ (+L, 0, 0) -> hipFlexion = +90°
        val rFemurDistalLocal = pelvis.worldToLocal(rKnee - rHjc).normalized(Vec3(0f, -1f, 0f))
        val lFemurDistalLocal = pelvis.worldToLocal(lKnee - lHjc).normalized(Vec3(0f, -1f, 0f))

        val hipFlexR = Math.toDegrees(atan2(rFemurDistalLocal.x.toDouble(), -rFemurDistalLocal.y.toDouble())).toFloat()
        val hipFlexL = Math.toDegrees(atan2(lFemurDistalLocal.x.toDouble(), -lFemurDistalLocal.y.toDouble())).toFloat()

        // Hip Adduction (+ = toward midline, - = abduction away from midline)
        // For Right leg (+Z lateral), medial is -Z; for Left leg (-Z lateral), medial is +Z
        val hipAddR = Math.toDegrees(asin((-rFemurDistalLocal.z).coerceIn(-1f, 1f).toDouble())).toFloat()
        val hipAddL = Math.toDegrees(asin((lFemurDistalLocal.z).coerceIn(-1f, 1f).toDouble())).toFloat()

        // Hip axial rotation estimate from shank-foot plane projected perpendicular to femur
        val rFootForward = (rToe - rHeel).normalized(pelvis.xAnterior)
        val lFootForward = (lToe - lHeel).normalized(pelvis.xAnterior)
        val rFootInPelvis = pelvis.worldToLocal(rFootForward)
        val lFootInPelvis = pelvis.worldToLocal(lFootForward)
        val hipRotR = (-Math.toDegrees(atan2(rFootInPelvis.z.toDouble(), rFootInPelvis.x.toDouble())).toFloat()).coerceIn(-60f, 60f)
        val hipRotL = (Math.toDegrees(atan2(lFootInPelvis.z.toDouble(), lFootInPelvis.x.toDouble())).toFloat()).coerceIn(-60f, 60f)

        // Knee Flexion (0° full extension, +90° parallel squat, +140° deep squat)
        val rThighDir = (rKnee - rHjc).normalized(Vec3(0f, -1f, 0f))
        val rShankDir = (rAnkle - rKnee).normalized(Vec3(0f, -1f, 0f))
        val lThighDir = (lKnee - lHjc).normalized(Vec3(0f, -1f, 0f))
        val lShankDir = (lAnkle - lKnee).normalized(Vec3(0f, -1f, 0f))

        val kneeFlexR = Vec3.angleDegrees(rThighDir, rShankDir).coerceIn(0f, 165f)
        val kneeFlexL = Vec3.angleDegrees(lThighDir, lShankDir).coerceIn(0f, 165f)

        // Frontal-Plane Knee Valgus (+ = medial knee collapse toward midline, - = varus)
        val kneeValgusR = computeFrontalKneeValgus(rHjc, rKnee, rAnkle, pelvis, isRight = true)
        val kneeValgusL = computeFrontalKneeValgus(lHjc, lKnee, lAnkle, pelvis, isRight = false)

        // Ankle Dorsiflexion (+ = dorsiflexion, 0° = plantigrade 90° foot-to-shank, - = plantarflexion)
        val rShankUp = (rKnee - rAnkle).normalized(Vec3.UP)
        val lShankUp = (lKnee - lAnkle).normalized(Vec3.UP)
        val ankleDorsiR = (90f - Vec3.angleDegrees(rShankUp, rFootForward)).coerceIn(-60f, 50f)
        val ankleDorsiL = (90f - Vec3.angleDegrees(lShankUp, lFootForward)).coerceIn(-60f, 50f)

        // Upper Extremity Angles in Thorax Frame
        val rHumerusLocal = thorax.worldToLocal(rElbow - rShoulder).normalized(Vec3(0f, -1f, 0f))
        val lHumerusLocal = thorax.worldToLocal(lElbow - lShoulder).normalized(Vec3(0f, -1f, 0f))

        val shoulderFlexR = Math.toDegrees(atan2(rHumerusLocal.x.toDouble(), -rHumerusLocal.y.toDouble())).toFloat()
        val shoulderFlexL = Math.toDegrees(atan2(lHumerusLocal.x.toDouble(), -lHumerusLocal.y.toDouble())).toFloat()

        // Shoulder Abduction: positive = arm raised laterally away from torso (0° at side, 90° T-pose)
        val shoulderAbdR = Math.toDegrees(atan2(rHumerusLocal.z.toDouble(), -rHumerusLocal.y.toDouble())).toFloat()
        val shoulderAbdL = Math.toDegrees(atan2(-lHumerusLocal.z.toDouble(), -lHumerusLocal.y.toDouble())).toFloat()

        // Elbow Flexion (0° straight arm, +90° right angle, +145° full flexion)
        val rUpperArmDir = (rElbow - rShoulder).normalized(Vec3(0f, -1f, 0f))
        val rForearmDir = (rWrist - rElbow).normalized(Vec3(0f, -1f, 0f))
        val lUpperArmDir = (lElbow - lShoulder).normalized(Vec3(0f, -1f, 0f))
        val lForearmDir = (lWrist - lElbow).normalized(Vec3(0f, -1f, 0f))

        val elbowFlexR = Vec3.angleDegrees(rUpperArmDir, rForearmDir).coerceIn(0f, 160f)
        val elbowFlexL = Vec3.angleDegrees(lUpperArmDir, lForearmDir).coerceIn(0f, 160f)

        // Winter (2009) Whole-Body Center of Mass
        val com = computeWholeBodyCenterOfMass(landmarks, rHjc, lHjc)

        val kneeSym = computeLimbSymmetryIndex(kneeFlexL, kneeFlexR)
        val hipSym = computeLimbSymmetryIndex(hipFlexL, hipFlexR)

        return JointAngles(
            hipFlexionRight = hipFlexR,
            hipFlexionLeft = hipFlexL,
            hipAdductionRight = hipAddR,
            hipAdductionLeft = hipAddL,
            hipRotationRight = hipRotR,
            hipRotationLeft = hipRotL,
            kneeFlexionRight = kneeFlexR,
            kneeFlexionLeft = kneeFlexL,
            kneeValgusRight = kneeValgusR,
            kneeValgusLeft = kneeValgusL,
            ankleDorsiflexionRight = ankleDorsiR,
            ankleDorsiflexionLeft = ankleDorsiL,
            shoulderFlexionRight = shoulderFlexR,
            shoulderFlexionLeft = shoulderFlexL,
            shoulderAbductionRight = shoulderAbdR,
            shoulderAbductionLeft = shoulderAbdL,
            elbowFlexionRight = elbowFlexR,
            elbowFlexionLeft = elbowFlexL,
            pelvisTilt = pelvisTilt,
            pelvisList = pelvisList,
            pelvisRotation = pelvisRotation,
            pelvisTx = pelvis.origin.x,
            pelvisTy = pelvis.origin.y,
            pelvisTz = pelvis.origin.z,
            trunkTiltSagittal = trunkTiltSagittal,
            trunkLateralLean = trunkLateralLean,
            trunkRotation = trunkRotation,
            centerOfMass = com,
            kneeSymmetryIndex = kneeSym,
            hipSymmetryIndex = hipSym
        )
    }

    private fun computeFrontalKneeValgus(
        hjc: Vec3,
        knee: Vec3,
        ankle: Vec3,
        pelvis: OrthonormalBasis,
        isRight: Boolean
    ): Float {
        val femurFrontal = pelvis.worldToLocal(knee - hjc).copy(x = 0f)
        val tibiaFrontal = pelvis.worldToLocal(ankle - knee).copy(x = 0f)
        if (femurFrontal.norm() < 0.05f || tibiaFrontal.norm() < 0.05f) return 0f
        val angleMag = Vec3.angleDegrees(femurFrontal, tibiaFrontal)
        // Cross product X-component in frontal (Y, Z) plane indicates medial vs lateral bend
        val crossX = femurFrontal.y * tibiaFrontal.z - femurFrontal.z * tibiaFrontal.y
        // Right leg: medial knee shift has knee.z < line(hjc, ankle) -> crossX < 0 when femur goes -Y,-Z and tibia goes -Y,+Z
        val signed = if (isRight) {
            if (crossX < 0f) angleMag else -angleMag
        } else {
            if (crossX > 0f) angleMag else -angleMag
        }
        return signed.coerceIn(-35f, 45f)
    }

    fun computeWholeBodyCenterOfMass(
        landmarks: List<LandmarkPoint>,
        rHjc: Vec3,
        lHjc: Vec3
    ): Vec3 {
        fun pt(i: BodyLandmarkIndex) = landmarks[i.id].worldVec()
        val midShoulder = Vec3.midpoint(pt(BodyLandmarkIndex.LEFT_SHOULDER), pt(BodyLandmarkIndex.RIGHT_SHOULDER))
        val midHip = Vec3.midpoint(rHjc, lHjc)
        val headCom = midShoulder.lerp(pt(BodyLandmarkIndex.NOSE), 1.0f)
        val trunkCom = midShoulder.lerp(midHip, 0.50f)

        val rUpperArm = pt(BodyLandmarkIndex.RIGHT_SHOULDER).lerp(pt(BodyLandmarkIndex.RIGHT_ELBOW), 0.436f)
        val lUpperArm = pt(BodyLandmarkIndex.LEFT_SHOULDER).lerp(pt(BodyLandmarkIndex.LEFT_ELBOW), 0.436f)
        val rForearmHand = pt(BodyLandmarkIndex.RIGHT_ELBOW).lerp(pt(BodyLandmarkIndex.RIGHT_WRIST), 0.682f)
        val lForearmHand = pt(BodyLandmarkIndex.LEFT_ELBOW).lerp(pt(BodyLandmarkIndex.LEFT_WRIST), 0.682f)

        val rThigh = rHjc.lerp(pt(BodyLandmarkIndex.RIGHT_KNEE), 0.433f)
        val lThigh = lHjc.lerp(pt(BodyLandmarkIndex.LEFT_KNEE), 0.433f)
        val rShankFoot = pt(BodyLandmarkIndex.RIGHT_KNEE).lerp(pt(BodyLandmarkIndex.RIGHT_ANKLE), 0.606f)
        val lShankFoot = pt(BodyLandmarkIndex.LEFT_KNEE).lerp(pt(BodyLandmarkIndex.LEFT_ANKLE), 0.606f)

        // Winter (2009) anthropometric mass weights summing to 1.000
        return headCom * 0.081f +
            trunkCom * 0.497f +
            (rUpperArm + lUpperArm) * 0.028f +
            (rForearmHand + lForearmHand) * 0.022f +
            (rThigh + lThigh) * 0.100f +
            (rShankFoot + lShankFoot) * 0.061f
    }

    fun computeLimbSymmetryIndex(leftDeg: Float, rightDeg: Float): Float {
        val maxAbs = max(abs(leftDeg), abs(rightDeg))
        if (maxAbs < 5.0f) return 100f
        val diff = abs(abs(leftDeg) - abs(rightDeg))
        return (100f * (1f - diff / maxAbs)).coerceIn(0f, 100f)
    }

    fun summarizeSession(frames: List<PoseFrame>, fps: Float): SessionSummaryMetrics {
        if (frames.isEmpty()) return SessionSummaryMetrics()

        var peakKneeR = 0f
        var peakKneeL = 0f
        var peakHipR = 0f
        var peakHipL = 0f
        var maxValgus = 0f
        var confSum = 0f

        // Hysteresis rep detector on mean knee flexion (>55° eccentric peak, <28° concentric return)
        var inFlexionPhase = false
        var reps = 0

        for (f in frames) {
            val a = f.jointAngles
            if (a.kneeFlexionRight > peakKneeR) peakKneeR = a.kneeFlexionRight
            if (a.kneeFlexionLeft > peakKneeL) peakKneeL = a.kneeFlexionLeft
            if (a.hipFlexionRight > peakHipR) peakHipR = a.hipFlexionRight
            if (a.hipFlexionLeft > peakHipL) peakHipL = a.hipFlexionLeft
            val v = max(a.kneeValgusRight, a.kneeValgusLeft)
            if (v > maxValgus) maxValgus = v
            confSum += f.meanConfidence

            val meanKnee = (a.kneeFlexionRight + a.kneeFlexionLeft) * 0.5f
            if (!inFlexionPhase && meanKnee >= 55f) {
                inFlexionPhase = true
            } else if (inFlexionPhase && meanKnee <= 28f) {
                inFlexionPhase = false
                reps++
            }
        }

        return SessionSummaryMetrics(
            peakKneeFlexionRight = peakKneeR,
            peakKneeFlexionLeft = peakKneeL,
            peakHipFlexionRight = peakHipR,
            peakHipFlexionLeft = peakHipL,
            maxDynamicValgusDeg = maxValgus,
            kneeRomSymmetryPct = computeLimbSymmetryIndex(peakKneeL, peakKneeR),
            detectedReps = reps,
            meanTrackingConfidencePct = ((confSum / frames.size) * 100f).coerceIn(0f, 100f),
            meanFps = fps
        )
    }
}

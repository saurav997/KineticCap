package com.kineticcap.mocap.biomechanics

import com.kineticcap.mocap.domain.model.AnatomicalMarker
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.SkeletonTopology
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.sqrt

/**
 * Synthesizes OpenCap's 43-marker anatomical set (`LaiUhlrich2022_markers_augmenter.xml`)
 * from 33 3D skeletal landmarks + subject height & mass anthropometrics.
 *
 * Mirrors the role of `opencap-core/MarkerAugmenter` (Uhlrich et al. 2023; Falisse et al. 2025)
 * entirely on-device with zero cloud dependency, while preserving exact marker names & ordering.
 */
object OpenCapMarkerAugmenter43 {

    fun augment(
        landmarks: List<LandmarkPoint>,
        calibration: CalibrationProfile
    ): List<AnatomicalMarker> {
        if (landmarks.size < 33) return emptyList()
        fun pt(i: BodyLandmarkIndex): Vec3 = landmarks[i.id].worldVec()
        fun conf(i: BodyLandmarkIndex): Float = landmarks[i.id].confidence

        val heightM = calibration.subjectHeightM
        val massKg = calibration.subjectMassKg.coerceIn(30f, 180f)
        // Anthropometric joint breadth scaling factor (soft-tissue / BMI aware)
        val bmi = massKg / (heightM * heightM)
        val breadthScale = sqrt((bmi / 22.0f).coerceIn(0.75f, 1.45f)) * (heightM / 1.75f)

        val pelvis = JointAngleCalculator.buildPelvisBasis(landmarks)
        val thorax = JointAngleCalculator.buildThoraxBasis(landmarks)

        val lHipRaw = pt(BodyLandmarkIndex.LEFT_HIP)
        val rHipRaw = pt(BodyLandmarkIndex.RIGHT_HIP)
        val interHipDist = lHipRaw.distanceTo(rHipRaw).coerceIn(0.16f, 0.38f)
        // Inverse Harrington et al. (2007): reconstruct ASIS/PSIS pelvic width & origin from HJC landmarks
        val pelvicWidth = ((interHipDist * 0.5f - 0.0073f) / 0.33f).coerceIn(0.20f, 0.40f)
        val pelvicDepth = pelvicWidth * 0.72f
        val (rHjc, lHjc) = JointAngleCalculator.computeHipJointCentersFromLandmarks(lHipRaw, rHipRaw)
        val midAsisOrigin = pelvis.origin +
            pelvis.xAnterior * (0.24f * pelvicDepth + 0.0099f) +
            pelvis.ySuperior * (0.30f * pelvicWidth + 0.0109f)

        // Pelvis anatomical landmarks (ASIS, PSIS, Sacral)
        val asisHalfWidth = pelvicWidth * 0.50f
        val psisHalfWidth = pelvicWidth * 0.22f
        val rAsis = midAsisOrigin + pelvis.zRight * asisHalfWidth
        val lAsis = midAsisOrigin - pelvis.zRight * asisHalfWidth
        val rPsis = midAsisOrigin - pelvis.xAnterior * pelvicDepth + pelvis.ySuperior * 0.015f + pelvis.zRight * psisHalfWidth
        val lPsis = midAsisOrigin - pelvis.xAnterior * pelvicDepth + pelvis.ySuperior * 0.015f - pelvis.zRight * psisHalfWidth
        val vSacral = Vec3.midpoint(rPsis, lPsis) - pelvis.xAnterior * 0.012f

        // Torso & Shoulder acromion markers
        val rShCenter = pt(BodyLandmarkIndex.RIGHT_SHOULDER)
        val lShCenter = pt(BodyLandmarkIndex.LEFT_SHOULDER)
        val midShoulder = Vec3.midpoint(rShCenter, lShCenter)
        val c7 = midShoulder - thorax.xAnterior * (0.065f * breadthScale) + thorax.ySuperior * (0.035f * heightM / 1.75f)
        val sternum = midShoulder + thorax.xAnterior * (0.075f * breadthScale) - thorax.ySuperior * (0.055f * heightM / 1.75f)
        val rAcromion = rShCenter + thorax.ySuperior * (0.025f * breadthScale)
        val lAcromion = lShCenter + thorax.ySuperior * (0.025f * breadthScale)

        // Lower Extremity Epicondyles, Malleoli, and 3-Marker Thigh/Shank Clusters
        val kneeHalfWidth = 0.052f * breadthScale
        val ankleHalfWidth = 0.036f * breadthScale

        val rKneeCenter = pt(BodyLandmarkIndex.RIGHT_KNEE)
        val lKneeCenter = pt(BodyLandmarkIndex.LEFT_KNEE)
        val rAnkleCenter = pt(BodyLandmarkIndex.RIGHT_ANKLE)
        val lAnkleCenter = pt(BodyLandmarkIndex.LEFT_ANKLE)
        val rHeel = pt(BodyLandmarkIndex.RIGHT_HEEL)
        val lHeel = pt(BodyLandmarkIndex.LEFT_HEEL)
        val rToe = pt(BodyLandmarkIndex.RIGHT_FOOT_INDEX)
        val lToe = pt(BodyLandmarkIndex.LEFT_FOOT_INDEX)

        val rFemurBasis = buildLimbBasis(rHjc, rKneeCenter, rToe - rHeel, pelvis.zRight)
        val lFemurBasis = buildLimbBasis(lHjc, lKneeCenter, lToe - lHeel, pelvis.zRight)
        val rTibiaBasis = buildLimbBasis(rKneeCenter, rAnkleCenter, rToe - rHeel, rFemurBasis.zRight)
        val lTibiaBasis = buildLimbBasis(lKneeCenter, lAnkleCenter, lToe - lHeel, lFemurBasis.zRight)

        // Right leg: +zRight is lateral, -zRight is medial
        val rKneeLat = rKneeCenter + rFemurBasis.zRight * kneeHalfWidth
        val rKneeMed = rKneeCenter - rFemurBasis.zRight * kneeHalfWidth
        // Left leg: -zRight is lateral, +zRight is medial
        val lKneeLat = lKneeCenter - lFemurBasis.zRight * kneeHalfWidth
        val lKneeMed = lKneeCenter + lFemurBasis.zRight * kneeHalfWidth

        val rAnkleLat = rAnkleCenter + rTibiaBasis.zRight * ankleHalfWidth
        val rAnkleMed = rAnkleCenter - rTibiaBasis.zRight * ankleHalfWidth
        val lAnkleLat = lAnkleCenter - lTibiaBasis.zRight * ankleHalfWidth
        val lAnkleMed = lAnkleCenter + lTibiaBasis.zRight * ankleHalfWidth

        // Rigid 3-marker tracking plates on lateral thigh & lateral-anterior shank
        val rThighMid = rHjc.lerp(rKneeCenter, 0.50f)
        val rThigh1 = rThighMid + rFemurBasis.ySuperior * 0.06f + rFemurBasis.zRight * (0.065f * breadthScale) + rFemurBasis.xAnterior * 0.02f
        val rThigh2 = rThighMid - rFemurBasis.ySuperior * 0.04f + rFemurBasis.zRight * (0.068f * breadthScale) - rFemurBasis.xAnterior * 0.02f
        val rThigh3 = rThighMid - rFemurBasis.ySuperior * 0.05f + rFemurBasis.xAnterior * (0.060f * breadthScale) + rFemurBasis.zRight * 0.03f

        val lThighMid = lHjc.lerp(lKneeCenter, 0.50f)
        val lThigh1 = lThighMid + lFemurBasis.ySuperior * 0.06f - lFemurBasis.zRight * (0.065f * breadthScale) + lFemurBasis.xAnterior * 0.02f
        val lThigh2 = lThighMid - lFemurBasis.ySuperior * 0.04f - lFemurBasis.zRight * (0.068f * breadthScale) - lFemurBasis.xAnterior * 0.02f
        val lThigh3 = lThighMid - lFemurBasis.ySuperior * 0.05f + lFemurBasis.xAnterior * (0.060f * breadthScale) - lFemurBasis.zRight * 0.03f

        val rShankMid = rKneeCenter.lerp(rAnkleCenter, 0.48f)
        val rSh1 = rShankMid + rTibiaBasis.ySuperior * 0.05f + rTibiaBasis.zRight * (0.048f * breadthScale) + rTibiaBasis.xAnterior * 0.02f
        val rSh2 = rShankMid - rTibiaBasis.ySuperior * 0.04f + rTibiaBasis.zRight * (0.046f * breadthScale) - rTibiaBasis.xAnterior * 0.015f
        val rSh3 = rShankMid - rTibiaBasis.ySuperior * 0.03f + rTibiaBasis.xAnterior * (0.045f * breadthScale) + rTibiaBasis.zRight * 0.02f

        val lShankMid = lKneeCenter.lerp(lAnkleCenter, 0.48f)
        val lSh1 = lShankMid + lTibiaBasis.ySuperior * 0.05f - lTibiaBasis.zRight * (0.048f * breadthScale) + lTibiaBasis.xAnterior * 0.02f
        val lSh2 = lShankMid - lTibiaBasis.ySuperior * 0.04f - lTibiaBasis.zRight * (0.046f * breadthScale) - lTibiaBasis.xAnterior * 0.015f
        val lSh3 = lShankMid - lTibiaBasis.ySuperior * 0.03f + lTibiaBasis.xAnterior * (0.045f * breadthScale) - lTibiaBasis.zRight * 0.02f

        // Foot calcaneus, hallux/1st metatarsal, and 5th metatarsal
        val rFootLateral = rTibiaBasis.zRight
        val lFootLateral = Vec3(-lTibiaBasis.zRight.x, -lTibiaBasis.zRight.y, -lTibiaBasis.zRight.z)
        val r5Meta = rHeel.lerp(rToe, 0.72f) + rFootLateral * (0.042f * breadthScale)
        val l5Meta = lHeel.lerp(lToe, 0.72f) + lFootLateral * (0.042f * breadthScale)

        // Upper extremity medial/lateral humeral epicondyles & radial/ulnar wrist styloids
        val elbowHalfWidth = 0.034f * breadthScale
        val wristHalfWidth = 0.027f * breadthScale
        val rElbowCenter = pt(BodyLandmarkIndex.RIGHT_ELBOW)
        val lElbowCenter = pt(BodyLandmarkIndex.LEFT_ELBOW)
        val rWristCenter = pt(BodyLandmarkIndex.RIGHT_WRIST)
        val lWristCenter = pt(BodyLandmarkIndex.LEFT_WRIST)

        val rArmLatAxis = buildUpperLimbLateralAxis(rShCenter, rElbowCenter, rWristCenter, thorax.zRight)
        val lArmLatAxis = buildUpperLimbLateralAxis(lShCenter, lElbowCenter, lWristCenter, Vec3(-thorax.zRight.x, -thorax.zRight.y, -thorax.zRight.z))

        val rLElbow = rElbowCenter + rArmLatAxis * elbowHalfWidth
        val rMElbow = rElbowCenter - rArmLatAxis * elbowHalfWidth
        val lLElbow = lElbowCenter + lArmLatAxis * elbowHalfWidth
        val lMElbow = lElbowCenter - lArmLatAxis * elbowHalfWidth

        val rLWrist = rWristCenter + rArmLatAxis * wristHalfWidth
        val rMWrist = rWristCenter - rArmLatAxis * wristHalfWidth
        val lLWrist = lWristCenter + lArmLatAxis * wristHalfWidth
        val lMWrist = lWristCenter - lArmLatAxis * wristHalfWidth

        val cTorso = (conf(BodyLandmarkIndex.LEFT_SHOULDER) + conf(BodyLandmarkIndex.RIGHT_SHOULDER) +
            conf(BodyLandmarkIndex.LEFT_HIP) + conf(BodyLandmarkIndex.RIGHT_HIP)) * 0.25f

        val map = mapOf(
            "C7" to (c7 to cTorso),
            "r_shoulder" to (rAcromion to conf(BodyLandmarkIndex.RIGHT_SHOULDER)),
            "L_shoulder" to (lAcromion to conf(BodyLandmarkIndex.LEFT_SHOULDER)),
            "r.ASIS" to (rAsis to conf(BodyLandmarkIndex.RIGHT_HIP)),
            "L.ASIS" to (lAsis to conf(BodyLandmarkIndex.LEFT_HIP)),
            "r.PSIS" to (rPsis to conf(BodyLandmarkIndex.RIGHT_HIP)),
            "L.PSIS" to (lPsis to conf(BodyLandmarkIndex.LEFT_HIP)),
            "V.Sacral" to (vSacral to cTorso),
            "r_thigh1" to (rThigh1 to conf(BodyLandmarkIndex.RIGHT_KNEE)),
            "r_thigh2" to (rThigh2 to conf(BodyLandmarkIndex.RIGHT_KNEE)),
            "r_thigh3" to (rThigh3 to conf(BodyLandmarkIndex.RIGHT_KNEE)),
            "L_thigh1" to (lThigh1 to conf(BodyLandmarkIndex.LEFT_KNEE)),
            "L_thigh2" to (lThigh2 to conf(BodyLandmarkIndex.LEFT_KNEE)),
            "L_thigh3" to (lThigh3 to conf(BodyLandmarkIndex.LEFT_KNEE)),
            "r_knee" to (rKneeLat to conf(BodyLandmarkIndex.RIGHT_KNEE)),
            "L_knee" to (lKneeLat to conf(BodyLandmarkIndex.LEFT_KNEE)),
            "r_mknee" to (rKneeMed to conf(BodyLandmarkIndex.RIGHT_KNEE)),
            "L_mknee" to (lKneeMed to conf(BodyLandmarkIndex.LEFT_KNEE)),
            "r_sh1" to (rSh1 to conf(BodyLandmarkIndex.RIGHT_ANKLE)),
            "r_sh2" to (rSh2 to conf(BodyLandmarkIndex.RIGHT_ANKLE)),
            "r_sh3" to (rSh3 to conf(BodyLandmarkIndex.RIGHT_ANKLE)),
            "L_sh1" to (lSh1 to conf(BodyLandmarkIndex.LEFT_ANKLE)),
            "L_sh2" to (lSh2 to conf(BodyLandmarkIndex.LEFT_ANKLE)),
            "L_sh3" to (lSh3 to conf(BodyLandmarkIndex.LEFT_ANKLE)),
            "r_ankle" to (rAnkleLat to conf(BodyLandmarkIndex.RIGHT_ANKLE)),
            "L_ankle" to (lAnkleLat to conf(BodyLandmarkIndex.LEFT_ANKLE)),
            "r_mankle" to (rAnkleMed to conf(BodyLandmarkIndex.RIGHT_ANKLE)),
            "L_mankle" to (lAnkleMed to conf(BodyLandmarkIndex.LEFT_ANKLE)),
            "r_calc" to (rHeel to conf(BodyLandmarkIndex.RIGHT_HEEL)),
            "L_calc" to (lHeel to conf(BodyLandmarkIndex.LEFT_HEEL)),
            "r_toe" to (rToe to conf(BodyLandmarkIndex.RIGHT_FOOT_INDEX)),
            "L_toe" to (lToe to conf(BodyLandmarkIndex.LEFT_FOOT_INDEX)),
            "r_5meta" to (r5Meta to conf(BodyLandmarkIndex.RIGHT_FOOT_INDEX)),
            "L_5meta" to (l5Meta to conf(BodyLandmarkIndex.LEFT_FOOT_INDEX)),
            "r_lelbow" to (rLElbow to conf(BodyLandmarkIndex.RIGHT_ELBOW)),
            "L_lelbow" to (lLElbow to conf(BodyLandmarkIndex.LEFT_ELBOW)),
            "r_melbow" to (rMElbow to conf(BodyLandmarkIndex.RIGHT_ELBOW)),
            "L_melbow" to (lMElbow to conf(BodyLandmarkIndex.LEFT_ELBOW)),
            "r_lwrist" to (rLWrist to conf(BodyLandmarkIndex.RIGHT_WRIST)),
            "L_lwrist" to (lLWrist to conf(BodyLandmarkIndex.LEFT_WRIST)),
            "r_mwrist" to (rMWrist to conf(BodyLandmarkIndex.RIGHT_WRIST)),
            "L_mwrist" to (lMWrist to conf(BodyLandmarkIndex.LEFT_WRIST)),
            "Sternum" to (sternum to cTorso)
        )

        return SkeletonTopology.OPENCAP_43_MARKER_NAMES.map { name ->
            val (vec, c) = map.getValue(name)
            AnatomicalMarker(name = name, x = vec.x, y = vec.y, z = vec.z, confidence = c)
        }
    }

    private fun buildLimbBasis(
        proximal: Vec3,
        distal: Vec3,
        anteriorHint: Vec3,
        rightFallback: Vec3
    ): JointAngleCalculator.OrthonormalBasis {
        val ySuperior = (proximal - distal).normalized(Vec3.UP)
        val antHint = if (anteriorHint.norm() > 0.03f) anteriorHint.normalized(Vec3.ANTERIOR) else Vec3.ANTERIOR
        val zRightRaw = antHint.cross(ySuperior)
        val zRight = if (zRightRaw.norm() > 0.05f) {
            val candidate = zRightRaw.normalized(rightFallback)
            if (candidate.dot(rightFallback) >= 0f) candidate else candidate * -1f
        } else {
            rightFallback
        }
        val xAnterior = ySuperior.cross(zRight).normalized(Vec3.ANTERIOR)
        return JointAngleCalculator.OrthonormalBasis(
            origin = proximal,
            xAnterior = xAnterior,
            ySuperior = ySuperior,
            zRight = zRight
        )
    }

    private fun buildUpperLimbLateralAxis(
        shoulder: Vec3,
        elbow: Vec3,
        wrist: Vec3,
        outwardFallback: Vec3
    ): Vec3 {
        val u1 = (elbow - shoulder).normalized(Vec3(0f, -1f, 0f))
        val u2 = (wrist - elbow).normalized(Vec3(0f, -1f, 0f))
        val cross = u1.cross(u2)
        return if (cross.norm() > 0.12f) {
            val n = cross.normalized(outwardFallback)
            if (n.dot(outwardFallback) >= 0f) n else n * -1f
        } else {
            outwardFallback.normalized(Vec3.RIGHT)
        }
    }
}

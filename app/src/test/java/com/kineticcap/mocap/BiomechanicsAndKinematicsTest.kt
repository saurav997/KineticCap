package com.kineticcap.mocap

import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.SkeletonTopology
import com.kineticcap.mocap.domain.model.Vec3
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class BiomechanicsAndKinematicsTest {

    @Test
    fun tPoseProducesUprightLowerLimbsAnd90DegShoulderAbduction() {
        val cal = CalibrationProfile(subjectHeightCm = 175f, subjectMassKg = 72f)
        val raw = BiomechanicalReferenceSimulator.generateFrame(
            timeSeconds = 0f,
            preset = SimulatedMovementPreset.T_POSE,
            subjectHeightM = 1.75f
        )
        val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, inputIsMediaPipeConvention = false)
        val angles = JointAngleCalculator.calculate(aligned, cal)

        assertTrue("Right knee should be extended in T-pose, got ${angles.kneeFlexionRight}", angles.kneeFlexionRight < 8f)
        assertTrue("Left knee should be extended in T-pose, got ${angles.kneeFlexionLeft}", angles.kneeFlexionLeft < 8f)
        assertTrue("Right shoulder abduction should be ~90°, got ${angles.shoulderAbductionRight}", angles.shoulderAbductionRight in 82f..98f)
        assertTrue("Left shoulder abduction should be ~90°, got ${angles.shoulderAbductionLeft}", angles.shoulderAbductionLeft in 82f..98f)
        assertTrue("Shoulder flexion must stay near 0° in T-pose, got ${angles.shoulderFlexionRight}", abs(angles.shoulderFlexionRight) < 6f)
        assertEquals(100f, angles.kneeSymmetryIndex, 2.0f)
    }

    @Test
    fun forwardTrunkLeanProducesNonZeroLumbarExtensionAndPartitionedPelvicTilt() {
        val raw = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.T_POSE, 1.75f)
        // Rotate upper torso (shoulders + head) 45° forward in sagittal (+X, +Y) plane around mid-hip
        val midHip = Vec3.midpoint(
            raw.landmarks[BodyLandmarkIndex.LEFT_HIP.id].worldVec(),
            raw.landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
        )
        val bowRad = Math.toRadians(45.0)
        val cosB = cos(bowRad).toFloat()
        val sinB = sin(bowRad).toFloat()
        val bowed = raw.landmarks.map { lm ->
            if (lm.index <= BodyLandmarkIndex.RIGHT_THUMB.id) {
                val rel = lm.worldVec() - midHip
                val rotX = rel.x * cosB + rel.y * sinB
                val rotY = -rel.x * sinB + rel.y * cosB
                lm.copy(worldX = midHip.x + rotX, worldY = midHip.y + rotY)
            } else {
                lm
            }
        }

        val angles = JointAngleCalculator.calculate(bowed)
        val forwardLumbarLeanDeg = -angles.trunkTiltSagittal
        assertTrue(
            "45° forward trunk bow must produce non-zero lumbar flexion (>22°), got $forwardLumbarLeanDeg",
            forwardLumbarLeanDeg in 22f..38f
        )
        assertTrue(
            "Pelvis must tilt anteriorly (< -8°) without absorbing 100% of trunk bow, got ${angles.pelvisTilt}",
            angles.pelvisTilt in -22f..-8f
        )
    }

    @Test
    fun shoulderAnglesRemainSingularityFreeAcrossTPoseAndArmsForwardPoles() {
        // 1. T-pose pole (+Z right lateral) with small perturbations in all 4 (dx, dy) quadrants
        for (dx in listOf(-0.05f, 0.05f)) {
            for (dy in listOf(-0.03f, 0.03f)) {
                val (flexR, abdR) = JointAngleCalculator.computeShoulderFlexionAndAbduction(
                    Vec3(dx, dy, 0.998f),
                    isRight = true
                )
                assertTrue("T-pose abduction must stay ~90°, got $abdR", abdR in 84f..96f)
                assertTrue("T-pose flexion must NOT gimbal-jump (got $flexR)", abs(flexR) < 6f)
            }
        }

        // 2. 90° Arms-Forward pole (+X anterior) with small perturbations in all 4 (dy, dz) quadrants
        for (dy in listOf(-0.03f, 0.03f)) {
            for (dz in listOf(-0.05f, 0.05f)) {
                val (flexR, abdR) = JointAngleCalculator.computeShoulderFlexionAndAbduction(
                    Vec3(0.998f, dy, dz),
                    isRight = true
                )
                assertTrue("Arms-forward flexion must stay ~90°, got $flexR", flexR in 84f..96f)
                assertTrue("Arms-forward abduction must NOT gimbal-jump (got $abdR)", abs(abdR) < 6f)
            }
        }
    }

    @Test
    fun deepSquatReachesDeepFlexionLowersComAndCountsRepetitions() {
        val cal = CalibrationProfile(subjectHeightCm = 178f, subjectMassKg = 75f)
        val fps = 30f
        val frames = List(135) { idx ->
            val t = idx / fps
            val raw = BiomechanicalReferenceSimulator.generateFrame(t, SimulatedMovementPreset.DEEP_SQUAT, 1.78f)
            val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, false)
            val angles = JointAngleCalculator.calculate(aligned, cal)
            PoseFrame(
                frameIndex = idx + 1,
                timestampMs = (t * 1000f).toLong(),
                landmarks = aligned,
                openCapMarkers43 = OpenCapMarkerAugmenter43.augment(aligned, cal),
                jointAngles = angles,
                meanConfidence = 0.97f
            )
        }

        val standingComY = frames.first().jointAngles.centerOfMass.y
        val minComY = frames.minOf { it.jointAngles.centerOfMass.y }
        assertTrue("Center of Mass Y must descend during deep squat ($minComY < $standingComY)", minComY < standingComY - 0.15f)

        val maxLumbarFlexion = frames.maxOf { -it.jointAngles.trunkTiltSagittal }
        assertTrue("Deep squat must register sagittal lumbar lean (>10°), got $maxLumbarFlexion", maxLumbarFlexion > 10f)

        val summary = JointAngleCalculator.summarizeSession(frames, fps)
        assertTrue("Peak right knee flexion should exceed 95°, got ${summary.peakKneeFlexionRight}", summary.peakKneeFlexionRight > 95f)
        assertTrue("Peak right hip flexion should exceed 80°, got ${summary.peakHipFlexionRight}", summary.peakHipFlexionRight > 80f)
        assertEquals("Should detect 2 squat repetitions", 2, summary.detectedReps)
        assertTrue("Symmetric squat LSI should exceed 95%", summary.kneeRomSymmetryPct >= 95f)
    }

    @Test
    fun imuSensorMappingCorrectsCameraPitchWithoutFalseCoronalRollAndHandlesLandscape() {
        // 1. Portrait rear camera pitched 20° downward toward floor:
        // Android sensor (+X right, +Y top, +Z out of screen): +Z tilts skyward by sin(20°), +Y = cos(20°)
        val pitchRad = Math.toRadians(20.0)
        val gPitch = GravityAligner.mapDeviceSensorToCameraGravity(
            sensorX = 0f,
            sensorY = (9.81 * cos(pitchRad)).toFloat(),
            sensorZ = (9.81 * sin(pitchRad)).toFloat(),
            displayRotationDeg = 0,
            isFrontCamera = false
        )
        val (pitchDeg, rollDeg) = GravityAligner.computeTiltAnglesDeg(gPitch)
        assertEquals("20° downward camera pitch must map to pitchDeg=+20°", 20f, pitchDeg, 0.2f)
        assertEquals("Pure sagittal camera pitch must have 0° coronal roll", 0f, rollDeg, 0.2f)

        // Verify a vertical human observed by that 20°-pitched camera levels cleanly with 0° pelvic list!
        val uprightHuman = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.T_POSE, 1.75f).landmarks
        val observedInPitchedCam = uprightHuman.map { lm ->
            val p = lm.worldVec()
            // World vertical (+Y) appears tilted toward +X by +20° in pitched camera frame
            val cx = (p.x * cos(pitchRad) + p.y * sin(pitchRad)).toFloat()
            val cy = (-p.x * sin(pitchRad) + p.y * cos(pitchRad)).toFloat()
            lm.copy(worldX = cx, worldY = cy, worldZ = p.z)
        }
        val leveled = GravityAligner.toOpenSimWorldLandmarks(
            observedInPitchedCam,
            CalibrationProfile(gravityVectorCam = gPitch),
            inputIsMediaPipeConvention = false
        )
        val leveledAngles = JointAngleCalculator.calculate(leveled)
        assertEquals("Leveled human must have 0° coronal pelvic list", 0f, leveledAngles.pelvisList, 0.5f)
        assertEquals("Leveled human must have 0° sagittal pelvic tilt", 0f, leveledAngles.pelvisTilt, 1.0f)

        // 2. Landscape-Left (ROTATION_90: phone +X points skyward -> sensor = (+9.81, 0, 0))
        val gLandLeft = GravityAligner.mapDeviceSensorToCameraGravity(9.81f, 0f, 0f, displayRotationDeg = 90, isFrontCamera = false)
        val (p90, r90) = GravityAligner.computeTiltAnglesDeg(gLandLeft)
        assertEquals(0f, p90, 0.1f)
        assertEquals(0f, r90, 0.1f)

        // 3. Landscape-Right (ROTATION_270: phone -X points skyward -> sensor = (-9.81, 0, 0))
        val gLandRight = GravityAligner.mapDeviceSensorToCameraGravity(-9.81f, 0f, 0f, displayRotationDeg = 270, isFrontCamera = true)
        val (p270, r270) = GravityAligner.computeTiltAnglesDeg(gLandRight)
        assertEquals(0f, p270, 0.1f)
        assertEquals(0f, r270, 0.1f)
    }

    @Test
    fun neutralPoseCalibrationAppliesStandingJointZeroOffsets() {
        val raw = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.WALKING_GAIT, 1.75f)
        val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, CalibrationProfile(), false)
        val uncalAngles = JointAngleCalculator.calculate(aligned, CalibrationProfile(isCalibrated = false))
        assertTrue("Walking frame has non-zero initial knee flexion", uncalAngles.kneeFlexionRight > 4f)

        val calibrated = GravityAligner.calibrateNeutralPose(
            openSimLandmarks = aligned,
            subjectHeightCm = 180f,
            subjectMassKg = 76f,
            focalLengthMm = 4.25f,
            sensorWidthMm = 5.6f,
            sensorHeightMm = 4.2f,
            gravityVectorCam = Vec3(0f, -9.81f, 0f),
            rawAngles = uncalAngles
        )
        val zeroedAngles = JointAngleCalculator.calculate(aligned, calibrated)
        assertTrue(
            "Calibrated neutral offset must reduce standing knee flexion bias (${zeroedAngles.kneeFlexionRight} < ${uncalAngles.kneeFlexionRight})",
            zeroedAngles.kneeFlexionRight < uncalAngles.kneeFlexionRight - 3f
        )
    }

    @Test
    fun gravityAlignerPreservesSegmentLengthsAcrossTiltedAndInvertedOrientations() {
        val raw = BiomechanicalReferenceSimulator.generateFrame(0.5f, SimulatedMovementPreset.WALKING_GAIT, 1.75f)
        val origFemurLen = raw.landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
            .distanceTo(raw.landmarks[BodyLandmarkIndex.RIGHT_KNEE.id].worldVec())

        val tiltedGravities = listOf(
            Vec3(0f, -9.81f, 0f),
            Vec3(2.5f, -9.1f, 1.8f),
            Vec3(0f, 9.81f, 0f)
        )

        for (g in tiltedGravities) {
            val cal = CalibrationProfile(gravityVectorCam = g, metricScaleFactor = 1.0f)
            val leveled = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, false)
            val leveledFemurLen = leveled[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
                .distanceTo(leveled[BodyLandmarkIndex.RIGHT_KNEE.id].worldVec())
            assertEquals("Rigid femur length must be invariant under rotation", origFemurLen, leveledFemurLen, 1e-4f)

            val minFootY = minOf(
                leveled[BodyLandmarkIndex.LEFT_HEEL.id].worldY,
                leveled[BodyLandmarkIndex.RIGHT_HEEL.id].worldY,
                leveled[BodyLandmarkIndex.LEFT_FOOT_INDEX.id].worldY,
                leveled[BodyLandmarkIndex.RIGHT_FOOT_INDEX.id].worldY
            )
            assertTrue("Lowest foot marker should sit near floor plane Y >= 0, got $minFootY", minFootY >= -0.01f)
        }
    }

    @Test
    fun markerAugmenterProducesExact43OpenCapMarkersWithAnatomicalLateralMedialOrdering() {
        val calSmall = CalibrationProfile(subjectHeightCm = 152f, subjectMassKg = 52f)
        val calTall = CalibrationProfile(subjectHeightCm = 196f, subjectMassKg = 92f)

        val rawSmall = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.T_POSE, 1.52f)
        val rawTall = BiomechanicalReferenceSimulator.generateFrame(0f, SimulatedMovementPreset.T_POSE, 1.96f)

        val mSmall = OpenCapMarkerAugmenter43.augment(rawSmall.landmarks, calSmall)
        val mTall = OpenCapMarkerAugmenter43.augment(rawTall.landmarks, calTall)

        assertEquals(43, mSmall.size)
        assertEquals(SkeletonTopology.OPENCAP_43_MARKER_NAMES, mSmall.map { it.name })
        assertTrue(mSmall.all { it.toVec3().isFiniteVector() })

        val byName = mTall.associateBy { it.name }
        assertTrue("Right lateral epicondyle must be lateral (+Z) to medial epicondyle", byName.getValue("r_knee").z > byName.getValue("r_mknee").z)
        assertTrue("Left lateral epicondyle must be lateral (-Z) to medial epicondyle", byName.getValue("L_knee").z < byName.getValue("L_mknee").z)
        assertTrue("ASIS must be anterior (+X) to PSIS", byName.getValue("r.ASIS").x > byName.getValue("r.PSIS").x)

        assertEquals(byName.getValue("r.ASIS").y, byName.getValue("L.ASIS").y, 0.01f)
        assertTrue("Taller subject C7 height must exceed shorter subject C7 height", byName.getValue("C7").y > mSmall.first { it.name == "C7" }.y)
    }

    @Test
    fun degenerateZeroVectorsAndEmptyInputsNeverProduceNaN() {
        val emptyAngles = JointAngleCalculator.calculate(emptyList())
        assertEquals(0f, emptyAngles.kneeFlexionRight, 1e-5f)

        val collapsed = BodyLandmarkIndex.ALL.map { idx ->
            LandmarkPoint(idx.id, idx.label, 0.5f, 0.5f, 0f, 0f, 0f, 0f, 0.5f)
        }
        val angles = JointAngleCalculator.calculate(collapsed)
        assertTrue(angles.kneeFlexionRight.isFinite())
        assertTrue(angles.hipFlexionRight.isFinite())
        assertTrue(angles.pelvisTilt.isFinite())
        assertTrue(angles.trunkTiltSagittal.isFinite())
        assertTrue(angles.centerOfMass.isFiniteVector())
        assertTrue(abs(angles.kneeSymmetryIndex) <= 100f)
    }

    @Test
    fun allFiveMovementProtocolsAndPartialOcclusionRemainBoundedAndFinite() {
        val cal = CalibrationProfile(subjectHeightCm = 172f, subjectMassKg = 68f, isCalibrated = true)
        for (preset in SimulatedMovementPreset.entries) {
            for (step in 0 until 30) {
                val tSec = step * 0.08f
                val raw = BiomechanicalReferenceSimulator.generateFrame(tSec, preset, 1.72f)
                val occluded = raw.landmarks.map { lm ->
                    if (step % 5 == 0 && (lm.index == BodyLandmarkIndex.LEFT_WRIST.id || lm.index == BodyLandmarkIndex.LEFT_KNEE.id)) {
                        lm.copy(confidence = 0.18f)
                    } else {
                        lm
                    }
                }
                val aligned = GravityAligner.toOpenSimWorldLandmarks(occluded, cal, false)
                val angles = JointAngleCalculator.calculate(aligned, cal)
                val markers = OpenCapMarkerAugmenter43.augment(aligned, cal)

                assertEquals("Preset $preset must produce 43 markers", 43, markers.size)
                assertTrue("Preset $preset knee R in [0, 165]", angles.kneeFlexionRight in 0f..165f)
                assertTrue("Preset $preset knee L in [0, 165]", angles.kneeFlexionLeft in 0f..165f)
                assertTrue("Preset $preset hip R finite", angles.hipFlexionRight.isFinite())
                assertTrue("Preset $preset ankle R in [-60, 50]", angles.ankleDorsiflexionRight in -60f..50f)
                assertTrue("Preset $preset elbow R in [0, 160]", angles.elbowFlexionRight in 0f..160f)
            }
        }
    }
}

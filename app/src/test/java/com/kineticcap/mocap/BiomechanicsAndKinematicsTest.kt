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
        assertTrue("Right shoulder abduction should be ~90°, got ${angles.shoulderAbductionRight}", angles.shoulderAbductionRight in 80f..100f)
        assertTrue("Left shoulder abduction should be ~90°, got ${angles.shoulderAbductionLeft}", angles.shoulderAbductionLeft in 80f..100f)
        assertEquals(100f, angles.kneeSymmetryIndex, 2.0f)
    }

    @Test
    fun deepSquatReachesDeepFlexionLowersComAndCountsRepetitions() {
        val cal = CalibrationProfile(subjectHeightCm = 178f, subjectMassKg = 75f)
        val fps = 30f
        // 4.5s at 0.45 Hz = ~2 full squat cycles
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

        val summary = JointAngleCalculator.summarizeSession(frames, fps)
        assertTrue("Peak right knee flexion should exceed 95°, got ${summary.peakKneeFlexionRight}", summary.peakKneeFlexionRight > 95f)
        assertTrue("Peak right hip flexion should exceed 80°, got ${summary.peakHipFlexionRight}", summary.peakHipFlexionRight > 80f)
        assertEquals("Should detect 2 squat repetitions", 2, summary.detectedReps)
        assertTrue("Symmetric squat LSI should exceed 95%", summary.kneeRomSymmetryPct >= 95f)
    }

    @Test
    fun gravityAlignerPreservesSegmentLengthsAcrossTiltedAndInvertedOrientations() {
        val raw = BiomechanicalReferenceSimulator.generateFrame(0.5f, SimulatedMovementPreset.WALKING_GAIT, 1.75f)
        val origFemurLen = raw.landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec()
            .distanceTo(raw.landmarks[BodyLandmarkIndex.RIGHT_KNEE.id].worldVec())

        val tiltedGravities = listOf(
            Vec3(0f, -9.81f, 0f),
            Vec3(2.5f, -9.1f, 1.8f),
            Vec3(0f, 9.81f, 0f) // 180° antiparallel edge case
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
        // In OpenSim (+Z = subject right): right lateral knee has larger Z than right medial knee
        assertTrue("Right lateral epicondyle must be lateral (+Z) to medial epicondyle", byName.getValue("r_knee").z > byName.getValue("r_mknee").z)
        assertTrue("Left lateral epicondyle must be lateral (-Z) to medial epicondyle", byName.getValue("L_knee").z < byName.getValue("L_mknee").z)
        assertTrue("ASIS must be anterior (+X) to PSIS", byName.getValue("r.ASIS").x > byName.getValue("r.PSIS").x)

        // Bilateral T-pose symmetry
        assertEquals(byName.getValue("r.ASIS").y, byName.getValue("L.ASIS").y, 0.01f)
        assertTrue("Taller subject C7 height must exceed shorter subject C7 height", byName.getValue("C7").y > mSmall.first { it.name == "C7" }.y)
    }

    @Test
    fun degenerateZeroVectorsAndEmptyInputsNeverProduceNaN() {
        val emptyAngles = JointAngleCalculator.calculate(emptyList())
        assertEquals(0f, emptyAngles.kneeFlexionRight, 1e-5f)

        // All 33 landmarks collapsed at identical point (0, 0, 0)
        val collapsed = BodyLandmarkIndex.ALL.map { idx ->
            LandmarkPoint(idx.id, idx.label, 0.5f, 0.5f, 0f, 0f, 0f, 0f, 0.5f)
        }
        val angles = JointAngleCalculator.calculate(collapsed)
        assertTrue(angles.kneeFlexionRight.isFinite())
        assertTrue(angles.hipFlexionRight.isFinite())
        assertTrue(angles.pelvisTilt.isFinite())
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
                // Inject partial occlusion on left wrist & left knee every 5th frame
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

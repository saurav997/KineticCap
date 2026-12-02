package com.kineticcap.mocap.export

import kotlinx.serialization.Serializable

@Serializable
data class SegmentLengthOverridesCm(
    val femurCm: Float? = null,
    val tibiaCm: Float? = null,
    val upperArmCm: Float? = null,
    val forearmCm: Float? = null,
    val spineCm: Float? = null
)

@Serializable
data class ArmatureExportConfig(
    val subjectHeightCm: Float,
    val segmentOverridesCm: SegmentLengthOverridesCm = SegmentLengthOverridesCm(),
    val useMeasuredProportionsWhen3D: Boolean = true,
    val applyButterworthFilter: Boolean = true,
    val butterworthCutoffHz: Float = 6.0f
)

enum class ArmatureRest { TPose, Standing }

/**
 * One 18-joint tree shared by glTF, BVH, and rig JSON.
 * Offsets are metres in the rig frame: +X character left, +Y up, +Z forward.
 */
object ArmatureHierarchy {
    const val JOINT_COUNT = 18
    val NAMES = arrayOf(
        "Hips", "Chest", "Neck", "Head",
        "LeftCollar", "LeftUpArm", "LeftLowArm", "LeftHand",
        "RightCollar", "RightUpArm", "RightLowArm", "RightHand",
        "LeftUpLeg", "LeftLowLeg", "LeftFoot",
        "RightUpLeg", "RightLowLeg", "RightFoot"
    )
    val PARENT = intArrayOf(-1, 0, 1, 2, 1, 4, 5, 6, 1, 8, 9, 10, 0, 12, 13, 0, 15, 16)

    fun restOffsetsMeters(heightCm: Float, overrides: SegmentLengthOverridesCm = SegmentLengthOverridesCm()): Array<FloatArray> {
        val s = heightCm.coerceIn(110f, 230f) / 175f
        fun m(cm: Float) = cm * s / 100f
        val spine = overrides.spineCm?.div(100f) ?: m(26f)
        val neck = m(21f)
        val head = m(10f)
        val collar = m(18.5f)
        val upArm = overrides.upperArmCm?.div(100f) ?: m(28.5f)
        val fore = overrides.forearmCm?.div(100f) ?: m(25.5f)
        val hand = m(9f)
        val hip = m(9.5f)
        val thigh = overrides.femurCm?.div(100f) ?: m(42f)
        val shank = overrides.tibiaCm?.div(100f) ?: m(41f)
        val foot = m(14.5f)
        return arrayOf(
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(0f, spine, 0f),
            floatArrayOf(0f, neck, 0f),
            floatArrayOf(0f, head, 0f),
            floatArrayOf(collar, 0f, 0f),
            floatArrayOf(upArm, 0f, 0f),
            floatArrayOf(fore, 0f, 0f),
            floatArrayOf(hand, 0f, 0f),
            floatArrayOf(-collar, 0f, 0f),
            floatArrayOf(-upArm, 0f, 0f),
            floatArrayOf(-fore, 0f, 0f),
            floatArrayOf(-hand, 0f, 0f),
            floatArrayOf(hip, -thigh, 0f),
            floatArrayOf(0f, -shank, 0f),
            floatArrayOf(0f, -m(4f), foot),
            floatArrayOf(-hip, -thigh, 0f),
            floatArrayOf(0f, -shank, 0f),
            floatArrayOf(0f, -m(4f), foot)
        )
    }
}

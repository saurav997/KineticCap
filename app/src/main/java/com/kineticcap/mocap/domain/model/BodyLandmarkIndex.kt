package com.kineticcap.mocap.domain.model

enum class BodySide {
    LEFT,
    RIGHT,
    AXIAL
}

enum class BodyLandmarkIndex(val id: Int, val label: String, val side: BodySide) {
    NOSE(0, "Nose", BodySide.AXIAL),
    LEFT_EYE_INNER(1, "Left Eye Inner", BodySide.LEFT),
    LEFT_EYE(2, "Left Eye", BodySide.LEFT),
    LEFT_EYE_OUTER(3, "Left Eye Outer", BodySide.LEFT),
    RIGHT_EYE_INNER(4, "Right Eye Inner", BodySide.RIGHT),
    RIGHT_EYE(5, "Right Eye", BodySide.RIGHT),
    RIGHT_EYE_OUTER(6, "Right Eye Outer", BodySide.RIGHT),
    LEFT_EAR(7, "Left Ear", BodySide.LEFT),
    RIGHT_EAR(8, "Right Ear", BodySide.RIGHT),
    MOUTH_LEFT(9, "Mouth Left", BodySide.LEFT),
    MOUTH_RIGHT(10, "Mouth Right", BodySide.RIGHT),
    LEFT_SHOULDER(11, "Left Shoulder", BodySide.LEFT),
    RIGHT_SHOULDER(12, "Right Shoulder", BodySide.RIGHT),
    LEFT_ELBOW(13, "Left Elbow", BodySide.LEFT),
    RIGHT_ELBOW(14, "Right Elbow", BodySide.RIGHT),
    LEFT_WRIST(15, "Left Wrist", BodySide.LEFT),
    RIGHT_WRIST(16, "Right Wrist", BodySide.RIGHT),
    LEFT_PINKY(17, "Left Pinky", BodySide.LEFT),
    RIGHT_PINKY(18, "Right Pinky", BodySide.RIGHT),
    LEFT_INDEX(19, "Left Index", BodySide.LEFT),
    RIGHT_INDEX(20, "Right Index", BodySide.RIGHT),
    LEFT_THUMB(21, "Left Thumb", BodySide.LEFT),
    RIGHT_THUMB(22, "Right Thumb", BodySide.RIGHT),
    LEFT_HIP(23, "Left Hip", BodySide.LEFT),
    RIGHT_HIP(24, "Right Hip", BodySide.RIGHT),
    LEFT_KNEE(25, "Left Knee", BodySide.LEFT),
    RIGHT_KNEE(26, "Right Knee", BodySide.RIGHT),
    LEFT_ANKLE(27, "Left Ankle", BodySide.LEFT),
    RIGHT_ANKLE(28, "Right Ankle", BodySide.RIGHT),
    LEFT_HEEL(29, "Left Heel", BodySide.LEFT),
    RIGHT_HEEL(30, "Right Heel", BodySide.RIGHT),
    LEFT_FOOT_INDEX(31, "Left Toe", BodySide.LEFT),
    RIGHT_FOOT_INDEX(32, "Right Toe", BodySide.RIGHT);

    companion object {
        val ALL: List<BodyLandmarkIndex> = entries
        private val BY_ID: Map<Int, BodyLandmarkIndex> = entries.associateBy { it.id }

        fun fromId(id: Int): BodyLandmarkIndex = BY_ID[id] ?: NOSE
    }
}

data class BoneConnection(
    val start: BodyLandmarkIndex,
    val end: BodyLandmarkIndex,
    val side: BodySide
)

object SkeletonTopology {
    val BONES: List<BoneConnection> = listOf(
        // Torso & Pelvis
        BoneConnection(BodyLandmarkIndex.LEFT_SHOULDER, BodyLandmarkIndex.RIGHT_SHOULDER, BodySide.AXIAL),
        BoneConnection(BodyLandmarkIndex.LEFT_HIP, BodyLandmarkIndex.RIGHT_HIP, BodySide.AXIAL),
        BoneConnection(BodyLandmarkIndex.LEFT_SHOULDER, BodyLandmarkIndex.LEFT_HIP, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.RIGHT_SHOULDER, BodyLandmarkIndex.RIGHT_HIP, BodySide.RIGHT),

        // Right Upper Extremity
        BoneConnection(BodyLandmarkIndex.RIGHT_SHOULDER, BodyLandmarkIndex.RIGHT_ELBOW, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_ELBOW, BodyLandmarkIndex.RIGHT_WRIST, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_WRIST, BodyLandmarkIndex.RIGHT_INDEX, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_WRIST, BodyLandmarkIndex.RIGHT_PINKY, BodySide.RIGHT),

        // Left Upper Extremity
        BoneConnection(BodyLandmarkIndex.LEFT_SHOULDER, BodyLandmarkIndex.LEFT_ELBOW, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_ELBOW, BodyLandmarkIndex.LEFT_WRIST, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_WRIST, BodyLandmarkIndex.LEFT_INDEX, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_WRIST, BodyLandmarkIndex.LEFT_PINKY, BodySide.LEFT),

        // Right Lower Extremity
        BoneConnection(BodyLandmarkIndex.RIGHT_HIP, BodyLandmarkIndex.RIGHT_KNEE, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_KNEE, BodyLandmarkIndex.RIGHT_ANKLE, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_ANKLE, BodyLandmarkIndex.RIGHT_HEEL, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_ANKLE, BodyLandmarkIndex.RIGHT_FOOT_INDEX, BodySide.RIGHT),
        BoneConnection(BodyLandmarkIndex.RIGHT_HEEL, BodyLandmarkIndex.RIGHT_FOOT_INDEX, BodySide.RIGHT),

        // Left Lower Extremity
        BoneConnection(BodyLandmarkIndex.LEFT_HIP, BodyLandmarkIndex.LEFT_KNEE, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_KNEE, BodyLandmarkIndex.LEFT_ANKLE, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_ANKLE, BodyLandmarkIndex.LEFT_HEEL, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_ANKLE, BodyLandmarkIndex.LEFT_FOOT_INDEX, BodySide.LEFT),
        BoneConnection(BodyLandmarkIndex.LEFT_HEEL, BodyLandmarkIndex.LEFT_FOOT_INDEX, BodySide.LEFT)
    )

    /**
     * Exact 43 anatomical marker names matching OpenCap's LaiUhlrich2022_markers_augmenter.xml.
     */
    val OPENCAP_43_MARKER_NAMES: List<String> = listOf(
        "C7",
        "r_shoulder", "L_shoulder",
        "r.ASIS", "L.ASIS", "r.PSIS", "L.PSIS", "V.Sacral",
        "r_thigh1", "r_thigh2", "r_thigh3",
        "L_thigh1", "L_thigh2", "L_thigh3",
        "r_knee", "L_knee", "r_mknee", "L_mknee",
        "r_sh1", "r_sh2", "r_sh3",
        "L_sh1", "L_sh2", "L_sh3",
        "r_ankle", "L_ankle", "r_mankle", "L_mankle",
        "r_calc", "L_calc",
        "r_toe", "L_toe",
        "r_5meta", "L_5meta",
        "r_lelbow", "L_lelbow", "r_melbow", "L_melbow",
        "r_lwrist", "L_lwrist", "r_mwrist", "L_mwrist",
        "Sternum"
    )
}

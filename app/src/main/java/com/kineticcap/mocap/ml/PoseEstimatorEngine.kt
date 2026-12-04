package com.kineticcap.mocap.ml

import android.content.Context
import android.graphics.Bitmap
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseModelChoice

data class RawPoseDetection(
    val landmarks: List<LandmarkPoint>,
    val isMediaPipeWorldConvention: Boolean,
    val inferenceLatencyMs: Float
)

data class ModelVersionManifest(
    val modelId: String,
    val version: String,
    val expectedAssetFileName: String,
    val inputWidth: Int,
    val inputHeight: Int,
    val keypointCount: Int
)

interface PoseEstimatorEngine {
    val engineName: String
    val activeDelegateLabel: String
    val isReady: Boolean

    fun initialize(
        context: Context,
        modelChoice: PoseModelChoice,
        delegate: HardwareDelegate
    ): Boolean

    /**
     * Runs the model on one upright camera frame. The bitmap is owned by the caller and reused for
     * the next frame, so an engine must not keep it.
     */
    fun estimate(frame: Bitmap, timestampMs: Long): RawPoseDetection?

    fun close()
}

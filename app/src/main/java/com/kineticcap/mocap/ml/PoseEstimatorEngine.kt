package com.kineticcap.mocap.ml

import android.content.Context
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

    fun estimateFromRgba(
        rgbaBuffer: IntArray,
        width: Int,
        height: Int,
        timestampMs: Long
    ): RawPoseDetection?

    fun close()
}

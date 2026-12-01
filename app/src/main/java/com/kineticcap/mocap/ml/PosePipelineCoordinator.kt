package com.kineticcap.mocap.ml

import android.content.Context
import android.os.SystemClock
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.biomechanics.SkeletonOneEuroSmoother
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.PerformanceTelemetry
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coordinates model initialization, automatic hardware/model fallback, 1€ temporal smoothing,
 * IMU gravity alignment, ISB joint angle calculation, 43-marker augmentation, and frame telemetry.
 */
class PosePipelineCoordinator(private val context: Context) {

    private val onnxEngine = OnnxRtmPoseEngine()
    private val smoother = SkeletonOneEuroSmoother()
    private val frameCounter = AtomicInteger(0)

    private var activeSettings = PipelineSettings()
    private var activeCalibration = CalibrationProfile()
    private var simulatorStartMs = SystemClock.elapsedRealtime()
    var activePreset: SimulatedMovementPreset = SimulatedMovementPreset.DEEP_SQUAT

    // Rolling FPS & latency window
    private val frameTimestampsMs = ArrayDeque<Long>(32)
    private var droppedFrames = 0
    private var thermalStatusLabel = "Nominal"
    private var thermalThrottleActive = false
    private var dynamicFrameSkip = 1

    fun configure(settings: PipelineSettings, calibration: CalibrationProfile) {
        val modelChanged = settings.modelChoice != activeSettings.modelChoice ||
            settings.delegate != activeSettings.delegate
        activeSettings = settings
        activeCalibration = calibration
        smoother.updateParams(settings.oneEuroMinCutoffHz, settings.oneEuroBeta)

        if (modelChanged || (!onnxEngine.isReady && settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR)) {
            if (settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR) {
                onnxEngine.initialize(context, settings.modelChoice, settings.delegate)
            } else {
                onnxEngine.close()
            }
            smoother.reset()
        }
    }

    fun updateCalibration(calibration: CalibrationProfile) {
        activeCalibration = calibration
    }

    fun updateThermalState(statusLabel: String, throttleLevel: Int) {
        thermalStatusLabel = statusLabel
        if (activeSettings.enableThermalGuard && throttleLevel >= 2) {
            thermalThrottleActive = true
            dynamicFrameSkip = if (throttleLevel >= 3) 3 else 2
        } else {
            thermalThrottleActive = false
            dynamicFrameSkip = 1
        }
    }

    fun resetTracking() {
        smoother.reset()
        frameCounter.set(0)
        synchronized(frameTimestampsMs) { frameTimestampsMs.clear() }
        simulatorStartMs = SystemClock.elapsedRealtime()
    }

    /**
     * Processes a camera RGBA frame (or falls back to the Kinematic Reference Twin when selected
     * or when external model weights are not yet staged in `filesDir/models/`).
     */
    fun processFrame(
        rgbaPixels: IntArray?,
        width: Int,
        height: Int,
        captureTimestampMs: Long
    ): Pair<PoseFrame, PerformanceTelemetry>? {
        val seq = frameCounter.incrementAndGet()
        if (dynamicFrameSkip > 1 && seq % dynamicFrameSkip != 0) {
            droppedFrames++
            return null
        }

        val pipelineStartNs = SystemClock.elapsedRealtimeNanos()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val camToInferenceMs = (nowElapsedMs - captureTimestampMs).coerceAtLeast(0L).toFloat()

        val rawDetection: RawPoseDetection = if (
            activeSettings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR &&
            onnxEngine.isReady &&
            rgbaPixels != null
        ) {
            onnxEngine.estimateFromRgba(rgbaPixels, width, height, captureTimestampMs)
                ?: return null
        } else {
            val simSec = (nowElapsedMs - simulatorStartMs) / 1000f
            BiomechanicalReferenceSimulator.generateFrame(
                timeSeconds = simSec,
                preset = activePreset,
                subjectHeightM = activeCalibration.subjectHeightM
            )
        }

        val kinStartNs = SystemClock.elapsedRealtimeNanos()

        // 1. Align to OpenSim gravity-leveled metric world frame
        val worldAligned = GravityAligner.toOpenSimWorldLandmarks(
            rawLandmarks = rawDetection.landmarks,
            calibration = activeCalibration,
            inputIsMediaPipeConvention = rawDetection.isMediaPipeWorldConvention
        )

        // 2. Confidence-adaptive 1€ temporal smoothing
        val smoothed = smoother.smooth(worldAligned, captureTimestampMs)

        // 3. ISB / Grood-Suntay 3D joint angles
        val angles = JointAngleCalculator.calculate(smoothed, activeCalibration)

        // 4. OpenCap 43-marker anatomical synthesis
        val markers43 = if (activeSettings.enable43MarkerAugmenter) {
            OpenCapMarkerAugmenter43.augment(smoothed, activeCalibration)
        } else {
            emptyList()
        }

        val meanConf = if (smoothed.isNotEmpty()) {
            smoothed.sumOf { it.confidence.toDouble() }.toFloat() / smoothed.size
        } else {
            0f
        }

        val kinMs = (SystemClock.elapsedRealtimeNanos() - kinStartNs) / 1_000_000f
        val totalMs = (SystemClock.elapsedRealtimeNanos() - pipelineStartNs) / 1_000_000f

        val fps = computeRollingFps(nowElapsedMs)
        val runtime = Runtime.getRuntime()
        val usedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).toInt()

        val activeDelegateText = when {
            activeSettings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR -> "Analytical FK Twin"
            onnxEngine.isReady -> onnxEngine.activeDelegateLabel
            else -> "Twin Fallback (Import .onnx in Settings)"
        }

        val poseFrame = PoseFrame(
            frameIndex = seq,
            timestampMs = captureTimestampMs,
            landmarks = smoothed,
            openCapMarkers43 = markers43,
            jointAngles = angles,
            meanConfidence = meanConf,
            inferenceLatencyMs = rawDetection.inferenceLatencyMs
        )

        val telemetry = PerformanceTelemetry(
            currentFps = fps,
            cameraToInferenceMs = camToInferenceMs.coerceAtMost(250f),
            inferenceMs = rawDetection.inferenceLatencyMs,
            kinematicsMs = kinMs,
            totalPipelineMs = totalMs,
            droppedFrames = droppedFrames,
            frameSkipInterval = dynamicFrameSkip,
            thermalStatusLabel = thermalStatusLabel,
            thermalThrottleActive = thermalThrottleActive,
            memoryUsedMb = usedMb,
            activeDelegateName = activeDelegateText,
            activeModelLabel = activeSettings.modelChoice.displayName
        )

        return poseFrame to telemetry
    }

    private fun computeRollingFps(nowMs: Long): Float {
        synchronized(frameTimestampsMs) {
            frameTimestampsMs.addLast(nowMs)
            while (frameTimestampsMs.size > 30) {
                frameTimestampsMs.removeFirst()
            }
            if (frameTimestampsMs.size < 2) return 30f
            val spanMs = (frameTimestampsMs.last() - frameTimestampsMs.first()).coerceAtLeast(1L)
            return ((frameTimestampsMs.size - 1) * 1000f / spanMs).coerceIn(1f, 120f)
        }
    }

    fun close() {
        onnxEngine.close()
    }
}

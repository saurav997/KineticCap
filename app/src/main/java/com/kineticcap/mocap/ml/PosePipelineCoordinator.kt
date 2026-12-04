package com.kineticcap.mocap.ml

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.biomechanics.SkeletonOneEuroSmoother
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.JointAngles
import com.kineticcap.mocap.domain.model.PerformanceTelemetry
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.PoseSource
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.Vec3
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Coordinates MediaPipe Pose Landmarker & ONNX Runtime RTMPose initialization, automatic
 * hardware/model fallback, confidence-adaptive 1€ smoothing, IMU gravity alignment,
 * ISB joint angle calculation, 43-marker augmentation, and live frame telemetry.
 *
 * All native JNI model lifecycles (`initialize`, `estimate`, `close`) are guarded by
 * `engineLock` so switching models while CameraX streams frames never triggers a native use-after-free.
 */
class PosePipelineCoordinator(private val context: Context) {

    private val engineLock = ReentrantLock()
    private val mediaPipeEngine = MediaPipePoseEngine()
    private val onnxEngine = OnnxRtmPoseEngine()
    @Volatile
    private var activeNeuralEngine: PoseEstimatorEngine? = null

    private val smoother = SkeletonOneEuroSmoother()
    private val frameCounter = AtomicInteger(0)

    @Volatile
    private var activeSettings = PipelineSettings()
    @Volatile
    private var activeCalibration = CalibrationProfile()
    private var simulatorStartMs = SystemClock.elapsedRealtime()
    @Volatile
    var activePreset: SimulatedMovementPreset = SimulatedMovementPreset.DEEP_SQUAT

    // Rolling FPS & latency window
    private val frameTimestampsMs = ArrayDeque<Long>(32)
    private val droppedFrames = AtomicInteger(0)
    private val skipCounter = AtomicInteger(0)
    @Volatile
    private var thermalStatusLabel = "Nominal"
    @Volatile
    private var thermalThrottleActive = false
    @Volatile
    private var dynamicFrameSkip = 1

    fun configure(settings: PipelineSettings, calibration: CalibrationProfile) {
        engineLock.withLock {
            val modelOrDelegateChanged = settings.modelChoice != activeSettings.modelChoice ||
                settings.delegate != activeSettings.delegate ||
                (settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR && activeNeuralEngine?.isReady != true)

            activeSettings = settings
            activeCalibration = calibration
            smoother.updateParams(settings.oneEuroMinCutoffHz, settings.oneEuroBeta)

            if (modelOrDelegateChanged) {
                when {
                    settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR -> {
                        mediaPipeEngine.close()
                        onnxEngine.close()
                        activeNeuralEngine = null
                    }
                    settings.modelChoice.isMediaPipe -> {
                        onnxEngine.close()
                        if (mediaPipeEngine.initialize(context, settings.modelChoice, settings.delegate)) {
                            activeNeuralEngine = mediaPipeEngine
                        } else if (onnxEngine.initialize(context, PoseModelChoice.ONNX_RTMPOSE_M, settings.delegate)) {
                            activeNeuralEngine = onnxEngine
                        } else {
                            activeNeuralEngine = null
                        }
                    }
                    else -> {
                        mediaPipeEngine.close()
                        if (onnxEngine.initialize(context, settings.modelChoice, settings.delegate)) {
                            activeNeuralEngine = onnxEngine
                        } else if (mediaPipeEngine.initialize(context, PoseModelChoice.MEDIAPIPE_LITE, settings.delegate)) {
                            activeNeuralEngine = mediaPipeEngine
                        } else {
                            activeNeuralEngine = null
                        }
                    }
                }
                smoother.reset()
            }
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

    /**
     * Processes a camera RGBA frame through MediaPipe Pose Landmarker or ONNX RTMPose-m,
     * or runs the deterministic Kinematic Reference Twin when `BIOMECH_SIMULATOR` is selected.
     */
    /**
     * The thermal guard's frame skip, checked by the camera before it copies any pixels.
     * A skipped frame costs nothing but closing the image.
     */
    fun shouldProcessNextCameraFrame(): Boolean {
        val skip = dynamicFrameSkip
        if (skip <= 1) return true
        if (skipCounter.incrementAndGet() % skip == 0) return true
        droppedFrames.incrementAndGet()
        return false
    }

    /**
     * Runs one frame: [cameraFrame] through the active model, or the reference twin when it is null
     * or no model is ready.
     */
    fun processFrame(
        cameraFrame: Bitmap?,
        captureTimestampMs: Long
    ): Pair<PoseFrame, PerformanceTelemetry>? {
        val seq = frameCounter.incrementAndGet()

        // Non-blocking lock acquisition: if a model swap is actively tearing down / loading JNI weights,
        // drop this single camera frame cleanly instead of blocking CameraX or racing native session.close().
        if (!engineLock.tryLock()) {
            droppedFrames.incrementAndGet()
            return null
        }

        val pipelineStartNs = SystemClock.elapsedRealtimeNanos()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val camToInferenceMs = (nowElapsedMs - captureTimestampMs).coerceAtLeast(0L).toFloat()

        val settingsSnap: PipelineSettings
        val calibrationSnap: CalibrationProfile
        val activeDelegateText: String
        val usedNeuralCamera: Boolean
        val rawDetection: RawPoseDetection

        try {
            settingsSnap = activeSettings
            calibrationSnap = activeCalibration
            val engine = activeNeuralEngine
            usedNeuralCamera = settingsSnap.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR &&
                engine != null &&
                engine.isReady &&
                cameraFrame != null

            rawDetection = if (usedNeuralCamera) {
                engine!!.estimate(cameraFrame!!, captureTimestampMs) ?: return null
            } else {
                val simSec = (nowElapsedMs - simulatorStartMs) / 1000f
                BiomechanicalReferenceSimulator.generateFrame(
                    timeSeconds = simSec,
                    preset = activePreset,
                    subjectHeightM = calibrationSnap.subjectHeightM
                )
            }

            activeDelegateText = when {
                settingsSnap.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR -> "Analytical FK Twin"
                engine != null && engine.isReady -> engine.activeDelegateLabel
                else -> "Twin Fallback (Stage model weights)"
            }
        } finally {
            engineLock.unlock()
        }

        val fps = computeRollingFps(nowElapsedMs)
        val runtime = Runtime.getRuntime()
        val usedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).toInt()

        // Live neural camera ran cleanly, but no human subject is currently inside the frame
        if (rawDetection.landmarks.isEmpty()) {
            smoother.reset()
            val totalMs = (SystemClock.elapsedRealtimeNanos() - pipelineStartNs) / 1_000_000f
            val emptyFrame = PoseFrame(
                frameIndex = seq,
                timestampMs = captureTimestampMs,
                landmarks = emptyList(),
                openCapMarkers43 = emptyList(),
                jointAngles = JointAngles(),
                meanConfidence = 0f,
                inferenceLatencyMs = rawDetection.inferenceLatencyMs,
                source = if (usedNeuralCamera) PoseSource.LIVE else PoseSource.TWIN
            )
            val telemetry = PerformanceTelemetry(
                currentFps = fps,
                cameraToInferenceMs = camToInferenceMs.coerceAtMost(250f),
                inferenceMs = rawDetection.inferenceLatencyMs,
                kinematicsMs = 0f,
                totalPipelineMs = totalMs,
                droppedFrames = droppedFrames.get(),
                frameSkipInterval = dynamicFrameSkip,
                thermalStatusLabel = thermalStatusLabel,
                thermalThrottleActive = thermalThrottleActive,
                memoryUsedMb = usedMb,
                activeDelegateName = activeDelegateText,
                activeModelLabel = settingsSnap.modelChoice.displayName
            )
            return emptyFrame to telemetry
        }

        val kinStartNs = SystemClock.elapsedRealtimeNanos()

        val effectiveCalibration = if (usedNeuralCamera) {
            calibrationSnap
        } else {
            calibrationSnap.copy(gravityVectorCam = Vec3(0f, -9.81f, 0f))
        }

        val worldAligned = GravityAligner.toOpenSimWorldLandmarks(
            rawLandmarks = rawDetection.landmarks,
            calibration = effectiveCalibration,
            inputIsMediaPipeConvention = rawDetection.isMediaPipeWorldConvention
        )

        val smoothed = smoother.smooth(worldAligned, captureTimestampMs)
        val angles = JointAngleCalculator.calculate(smoothed, effectiveCalibration)
        // The 43 markers are drawn live only when the overlay shows them; exports rebuild them from the
        // landmarks, so computing them for every frame only cost allocations.
        val markers43 = if (settingsSnap.enable43MarkerAugmenter && settingsSnap.show43DenseMarkers) {
            OpenCapMarkerAugmenter43.augment(smoothed, effectiveCalibration)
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

        val poseFrame = PoseFrame(
            frameIndex = seq,
            timestampMs = captureTimestampMs,
            landmarks = smoothed,
            openCapMarkers43 = markers43,
            jointAngles = angles,
            meanConfidence = meanConf,
            inferenceLatencyMs = rawDetection.inferenceLatencyMs,
            source = if (usedNeuralCamera) PoseSource.LIVE else PoseSource.TWIN
        )

        val telemetry = PerformanceTelemetry(
            currentFps = fps,
            cameraToInferenceMs = camToInferenceMs.coerceAtMost(250f),
            inferenceMs = rawDetection.inferenceLatencyMs,
            kinematicsMs = kinMs,
            totalPipelineMs = totalMs,
            droppedFrames = droppedFrames.get(),
            frameSkipInterval = dynamicFrameSkip,
            thermalStatusLabel = thermalStatusLabel,
            thermalThrottleActive = thermalThrottleActive,
            memoryUsedMb = usedMb,
            activeDelegateName = activeDelegateText,
            activeModelLabel = settingsSnap.modelChoice.displayName
        )

        return poseFrame to telemetry
    }

    // A frame is LIVE only when a model measured a real camera image. The fallback twin (camera still
    // starting, no permission, model not staged) is TWIN even when a camera model is selected, so it can
    // never enter a take through the pre-roll.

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

    val isNeuralEngineReady: Boolean
        get() = activeSettings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR &&
            activeNeuralEngine?.isReady == true

    fun close() {
        engineLock.withLock {
            mediaPipeEngine.close()
            onnxEngine.close()
            activeNeuralEngine = null
        }
    }
}

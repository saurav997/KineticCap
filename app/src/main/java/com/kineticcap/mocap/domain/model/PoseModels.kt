package com.kineticcap.mocap.domain.model

import kotlinx.serialization.Serializable
import kotlin.math.acos
import kotlin.math.sqrt

@Serializable
data class Vec3(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f
) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)
    operator fun div(scalar: Float): Vec3 =
        if (kotlin.math.abs(scalar) > 1e-8f) Vec3(x / scalar, y / scalar, z / scalar) else ZERO

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x
    )

    fun normSq(): Float = x * x + y * y + z * z

    fun norm(): Float = sqrt(normSq())

    fun normalized(fallback: Vec3 = Vec3(0f, 1f, 0f)): Vec3 {
        val length = norm()
        return if (length > 1e-6f && length.isFinite()) {
            Vec3(x / length, y / length, z / length)
        } else {
            fallback
        }
    }

    fun distanceTo(other: Vec3): Float = (this - other).norm()

    fun lerp(target: Vec3, alpha: Float): Vec3 {
        val t = alpha.coerceIn(0f, 1f)
        return Vec3(
            x + (target.x - x) * t,
            y + (target.y - y) * t,
            z + (target.z - z) * t
        )
    }

    fun isFiniteVector(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
        val RIGHT = Vec3(0f, 0f, 1f)
        val ANTERIOR = Vec3(1f, 0f, 0f)

        fun angleDegrees(a: Vec3, b: Vec3): Float {
            val na = a.norm()
            val nb = b.norm()
            if (na < 1e-6f || nb < 1e-6f) return 0f
            val cosTheta = (a.dot(b) / (na * nb)).coerceIn(-1f, 1f)
            return Math.toDegrees(acos(cosTheta.toDouble())).toFloat()
        }

        fun midpoint(a: Vec3, b: Vec3): Vec3 = Vec3(
            (a.x + b.x) * 0.5f,
            (a.y + b.y) * 0.5f,
            (a.z + b.z) * 0.5f
        )
    }
}

@Serializable
data class LandmarkPoint(
    val index: Int,
    val name: String,
    val normX: Float,
    val normY: Float,
    val normZ: Float = 0f,
    val worldX: Float,
    val worldY: Float,
    val worldZ: Float,
    val confidence: Float
) {
    fun worldVec(): Vec3 = Vec3(worldX, worldY, worldZ)
}

@Serializable
data class AnatomicalMarker(
    val name: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val confidence: Float = 1.0f
) {
    fun toVec3(): Vec3 = Vec3(x, y, z)
}

@Serializable
data class JointAngles(
    val hipFlexionRight: Float = 0f,
    val hipFlexionLeft: Float = 0f,
    val hipAdductionRight: Float = 0f,
    val hipAdductionLeft: Float = 0f,
    val hipRotationRight: Float = 0f,
    val hipRotationLeft: Float = 0f,
    val kneeFlexionRight: Float = 0f,
    val kneeFlexionLeft: Float = 0f,
    val kneeValgusRight: Float = 0f,
    val kneeValgusLeft: Float = 0f,
    val ankleDorsiflexionRight: Float = 0f,
    val ankleDorsiflexionLeft: Float = 0f,
    val shoulderFlexionRight: Float = 0f,
    val shoulderFlexionLeft: Float = 0f,
    val shoulderAbductionRight: Float = 0f,
    val shoulderAbductionLeft: Float = 0f,
    val elbowFlexionRight: Float = 0f,
    val elbowFlexionLeft: Float = 0f,
    val pelvisTilt: Float = 0f,
    val pelvisList: Float = 0f,
    val pelvisRotation: Float = 0f,
    val pelvisTx: Float = 0f,
    val pelvisTy: Float = 0.90f,
    val pelvisTz: Float = 0f,
    val trunkTiltSagittal: Float = 0f,
    val trunkLateralLean: Float = 0f,
    val trunkRotation: Float = 0f,
    val centerOfMass: Vec3 = Vec3(0f, 0.95f, 0f),
    val kneeSymmetryIndex: Float = 100f,
    val hipSymmetryIndex: Float = 100f
)

@Serializable
enum class PoseSource { LIVE, TWIN }

@Serializable
data class PoseFrame(
    val frameIndex: Int,
    val timestampMs: Long,
    val landmarks: List<LandmarkPoint>,
    val openCapMarkers43: List<AnatomicalMarker> = emptyList(),
    val jointAngles: JointAngles = JointAngles(),
    val meanConfidence: Float = 0f,
    val inferenceLatencyMs: Float = 0f,
    val source: PoseSource = PoseSource.LIVE
)

@Serializable
data class CalibrationProfile(
    val subjectHeightCm: Float = 175f,
    val subjectMassKg: Float = 72f,
    val focalLengthMm: Float = 4.25f,
    val sensorWidthMm: Float = 5.6f,
    val sensorHeightMm: Float = 4.2f,
    val gravityVectorCam: Vec3 = Vec3(0f, -9.81f, 0f),
    val cameraPitchDeg: Float = 0f,
    val cameraRollDeg: Float = 0f,
    val metricScaleFactor: Float = 1.0f,
    val standingFloorOffsetM: Float = 0.90f,
    val neutralHipOffsetDeg: Float = 0f,
    val neutralKneeOffsetDeg: Float = 0f,
    val neutralAnkleOffsetDeg: Float = 0f,
    val measuredHeightRawM: Float = 1.75f,
    val isCalibrated: Boolean = false,
    val calibratedAtEpochMs: Long = 0L
) {
    val subjectHeightM: Float get() = (subjectHeightCm / 100f).coerceIn(1.0f, 2.5f)
}

@Serializable
data class SessionSummaryMetrics(
    val peakKneeFlexionRight: Float = 0f,
    val peakKneeFlexionLeft: Float = 0f,
    val peakHipFlexionRight: Float = 0f,
    val peakHipFlexionLeft: Float = 0f,
    val maxDynamicValgusDeg: Float = 0f,
    val kneeRomSymmetryPct: Float = 100f,
    val detectedReps: Int = 0,
    val meanTrackingConfidencePct: Float = 0f,
    val meanFps: Float = 0f
)

@Serializable
enum class Reconstruction {
    Monocular,
    TwoPhoneDlt
}

@Serializable
enum class ThemePreference(val displayName: String) {
    DARK("Night studio"),
    LIGHT("Daylight lab"),
    SYSTEM("Match device")
}

@Serializable
data class CaptureSession(
    val id: String,
    val title: String,
    val activityTag: String,
    val createdAtEpochMs: Long,
    val durationMs: Long,
    val fps: Float,
    val frameCount: Int,
    val modelName: String,
    val calibration: CalibrationProfile,
    val summaryMetrics: SessionSummaryMetrics,
    val frames: List<PoseFrame> = emptyList(),
    val frameWidth: Int = 480,
    val frameHeight: Int = 640,
    val videoFilePath: String? = null,
    val reconstruction: Reconstruction = Reconstruction.Monocular,
    val trialId: String? = null,
    val qcStatus: String = "PASS",
    val qcReasons: List<String> = emptyList(),
    val syncPolicy: SyncPolicy = SyncPolicy.CLOUD
)

enum class SyncPolicy { CLOUD, LOCAL_ONLY, DEMO }

@Serializable
enum class PoseModelChoice(val displayName: String, val shortBadge: String, val subtitle: String) {
    MEDIAPIPE_FULL(
        "MediaPipe Pose Full",
        "MP Full",
        "Balanced 33-landmark metric 3D world tracking on GPU/XNNPACK"
    ),
    ONNX_RTMPOSE_M(
        "RTMPose-m (ONNX Runtime)",
        "RTMPose ONNX",
        "High-accuracy SimCC keypoints via ONNX 1.32 + XNNPACK/NNAPI"
    ),
    MEDIAPIPE_LITE(
        "MediaPipe Pose Lite",
        "MP Lite 30fps",
        "High-FPS 33-landmark metric 3D tracking for sustained 30 FPS sessions"
    ),
    MEDIAPIPE_HEAVY(
        "MediaPipe Pose Heavy",
        "MediaPipe Heavy",
        "Maximum monocular 3D precision (auto-falls back to Full if unstaged)"
    ),
    BIOMECH_SIMULATOR(
        "Kinematic Reference Twin",
        "Reference Twin",
        "Deterministic gait, squat, lunge, and T-pose signal generator"
    );

    val isMediaPipe: Boolean
        get() = this == MEDIAPIPE_FULL || this == MEDIAPIPE_LITE || this == MEDIAPIPE_HEAVY
}

@Serializable
enum class HardwareDelegate(val displayName: String) {
    AUTO_NPU_GPU("Auto (NNAPI / GPU fallback to XNNPACK)"),
    NNAPI("Android NNAPI (NPU / DSP)"),
    GPU("GPU Delegate"),
    CPU_XNNPACK("CPU Multi-thread (XNNPACK)")
}

@Serializable
enum class CaptureQuality(val displayName: String, val width: Int, val height: Int, val targetFps: Int) {
    FAST_480P("Fast 640×480 @ 30 fps", 640, 480, 30),
    BALANCED_720P("Balanced 1280×720 @ 30 fps", 1280, 720, 30),
    HIGH_1080P("Detail 1920×1080 @ 30 fps", 1920, 1080, 30)
}

@Serializable
enum class SimulatedMovementPreset(val label: String) {
    DEEP_SQUAT("Deep Squat"),
    WALKING_GAIT("Walking Gait"),
    T_POSE("Static T-Pose"),
    SINGLE_LEG_STANCE("Single-Leg Balance"),
    FORWARD_LUNGE("Forward Lunge")
}

@Serializable
data class PipelineSettings(
    val modelChoice: PoseModelChoice = PoseModelChoice.MEDIAPIPE_LITE,
    val delegate: HardwareDelegate = HardwareDelegate.AUTO_NPU_GPU,
    val captureQuality: CaptureQuality = CaptureQuality.BALANCED_720P,
    val oneEuroMinCutoffHz: Float = 1.4f,
    val oneEuroBeta: Float = 0.04f,
    val butterworthExportCutoffHz: Float = 6.0f,
    val enable43MarkerAugmenter: Boolean = true,
    val enableThermalGuard: Boolean = true,
    val useFrontCamera: Boolean = false,
    val showGoniometerArcs: Boolean = true,
    val show43DenseMarkers: Boolean = false,
    val backendServerUrl: String = "http://127.0.0.1:8000",
    val themePreference: ThemePreference = ThemePreference.DARK,
    val tutorialModeEnabled: Boolean = false
)

data class PerformanceTelemetry(
    val currentFps: Float = 0f,
    val cameraToInferenceMs: Float = 0f,
    val inferenceMs: Float = 0f,
    val kinematicsMs: Float = 0f,
    val totalPipelineMs: Float = 0f,
    val droppedFrames: Int = 0,
    val frameSkipInterval: Int = 1,
    val thermalStatusLabel: String = "Nominal",
    val thermalThrottleActive: Boolean = false,
    val memoryUsedMb: Int = 0,
    val activeDelegateName: String = "Initializing",
    val activeModelLabel: String = "RTMPose-m"
)

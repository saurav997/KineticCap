package com.kineticcap.mocap.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.capture.RotationWindow
import com.kineticcap.mocap.capture.cameraStill
import com.kineticcap.mocap.capture.cameraStillSentence
import com.kineticcap.mocap.capture.AIMED_AWAY_REASON
import com.kineticcap.mocap.capture.DEVICE_HOT_REASON
import com.kineticcap.mocap.capture.FRAME_GAP_REASON
import com.kineticcap.mocap.capture.KNEES_OUT_REASON
import com.kineticcap.mocap.capture.LEG_BLOCKED_REASON
import com.kineticcap.mocap.capture.PHONE_TILTED_REASON
import com.kineticcap.mocap.capture.SHOULDERS_OUT_REASON
import com.kineticcap.mocap.capture.TakeTally
import com.kineticcap.mocap.capture.TOO_CLOSE_REASON
import com.kineticcap.mocap.capture.TOO_FAR_REASON
import com.kineticcap.mocap.capture.bodyFrame
import com.kineticcap.mocap.capture.cameraAimedAway
import com.kineticcap.mocap.capture.frameGap
import com.kineticcap.mocap.capture.moreSentences
import com.kineticcap.mocap.capture.phoneTilted
import com.kineticcap.mocap.capture.preRollIndexes
import com.kineticcap.mocap.capture.readySentence
import com.kineticcap.mocap.capture.LOW_FPS_REASON
import com.kineticcap.mocap.capture.TIME_LIMIT_REASON
import com.kineticcap.mocap.capture.TOO_DARK_REASON
import com.kineticcap.mocap.capture.lowFrameRate
import com.kineticcap.mocap.capture.lowFrameRateSentence
import com.kineticcap.mocap.capture.timeLimitReached
import com.kineticcap.mocap.capture.tooDark
import com.kineticcap.mocap.capture.tooDarkSentence
import com.kineticcap.mocap.capture.FEET_OUT_REASON
import com.kineticcap.mocap.capture.HEAD_OUT_REASON
import com.kineticcap.mocap.capture.deviceHotForSession
import com.kineticcap.mocap.capture.deviceHotSentence
import com.kineticcap.mocap.capture.camerasMovedForSolve
import com.kineticcap.mocap.capture.feetOutOfView
import com.kineticcap.mocap.capture.feetWarnForSession
import com.kineticcap.mocap.capture.framingSentence
import com.kineticcap.mocap.capture.headOutOfView
import com.kineticcap.mocap.capture.headSentence
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.camera.CameraPoseController
import com.kineticcap.mocap.camera.CameraZoom
import com.kineticcap.mocap.camera.DeviceSensorAndThermalMonitor
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.export.ArmatureExportConfig
import com.kineticcap.mocap.data.SessionRepository
import com.kineticcap.mocap.data.sync.AccountSyncWorker
import com.kineticcap.mocap.data.sync.CloudListenHandle
import com.kineticcap.mocap.data.sync.FirebaseSyncGateway
import com.kineticcap.mocap.data.sync.SyncRunner
import com.kineticcap.mocap.data.sync.readableAuthError
import com.kineticcap.mocap.lab.LabCatalog
import com.kineticcap.mocap.lab.LabSensorHub
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PerformanceTelemetry
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.PoseSource
import com.kineticcap.mocap.domain.model.Reconstruction
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.ThemePreference
import com.kineticcap.mocap.domain.model.Vec3
import com.kineticcap.mocap.ml.PosePipelineCoordinator
import com.kineticcap.mocap.multiview.CaptureRigMode
import com.kineticcap.mocap.multiview.MultiviewSolveOutcome
import com.kineticcap.mocap.multiview.MultiviewTriangulator
import com.kineticcap.mocap.multiview.PoseStreamSoA
import com.kineticcap.mocap.multiview.PreRollLandmarkRing
import com.kineticcap.mocap.multiview.QrPairingHelper
import com.kineticcap.mocap.multiview.TwoPhoneCoordinator
import com.kineticcap.mocap.multiview.TwoPhoneRole
import com.kineticcap.mocap.multiview.TwoPhoneStage
import com.kineticcap.mocap.multiview.TwoPhoneUiState
import com.kineticcap.mocap.ui.components.PoseViewport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Everything that changes at camera frame rate. Kept out of [MocapUiState] so a new frame redraws
 * only the overlay and the live readouts, not every screen.
 */
data class LiveCaptureState(
    val viewport: PoseViewport = PoseViewport(),
    val telemetry: PerformanceTelemetry = PerformanceTelemetry(),
    val recordingElapsedMs: Long = 0L,
    val recordedFrameCount: Int = 0
)

/** The Lab tab's live instrument. Only the Lab screen collects it. */
data class LabUiState(
    val projectId: String? = null,
    val lines: List<Pair<String, String>> = emptyList(),
    val trace: List<Float> = emptyList(),
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val w: Float = 1f,
    val missing: String? = null
)

/** Screen state that changes on user actions, not per frame. */
data class MocapUiState(
    val settings: PipelineSettings = PipelineSettings(),
    val calibration: CalibrationProfile = CalibrationProfile(),
    val cameraPermissionGranted: Boolean = false,
    val cameraZoom: CameraZoom = CameraZoom(),
    val activePreset: SimulatedMovementPreset = SimulatedMovementPreset.DEEP_SQUAT,
    val isRecording: Boolean = false,
    val selectedActivityTag: String = "Deep Squat",
    val isCalibratingCountdown: Boolean = false,
    val calibrationCountdownSec: Int = 0,
    /** Session headers (no frames). */
    val sessions: List<CaptureSession> = emptyList(),
    /** The open session, with its frames. */
    val selectedSession: CaptureSession? = null,
    val isPlayingBack: Boolean = false,
    val isProcessingBackend: Boolean = false,
    val lastExportPreviewTitle: String? = null,
    val lastExportPreviewSnippet: String? = null,
    val statusBannerMessage: String? = null,
    val cameraStillSentence: String = "Checking whether the phone is still.",
    val framingSentence: String = "",
    val headSentence: String = "",
    val deviceHotSentence: String = "",
    val lowFpsSentence: String = "",
    val darkSentence: String = "",
    val moreSentence: String = "",
    val readySentence: String = "",
    val syncStatusLabel: String = "Sync is not set up. Recording stays on this phone.",
    val accountEmail: String? = null,
    val twoPhone: TwoPhoneUiState = TwoPhoneUiState(),
    val navigateToDestinationSignal: UiDestination? = null
)

class MocapViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = SessionRepository(appContext)
    private val coordinator = PosePipelineCoordinator(appContext)

    private val _uiState = MutableStateFlow(MocapUiState())
    val uiState: StateFlow<MocapUiState> = _uiState.asStateFlow()

    private val _live = MutableStateFlow(LiveCaptureState())
    val liveState: StateFlow<LiveCaptureState> = _live.asStateFlow()

    private val _lab = MutableStateFlow(LabUiState())
    val labState: StateFlow<LabUiState> = _lab.asStateFlow()

    private val _playbackIndex = MutableStateFlow(0)
    val playbackIndex: StateFlow<Int> = _playbackIndex.asStateFlow()

    /** Serializes [publishProcessedFrame]; the camera thread and the twin ticker can both call it. */
    private val frameLock = Any()

    private val recordedBuffer = ArrayList<PoseFrame>(1800)
    private val preRollRing = PreRollLandmarkRing(windowMs = 3_000L, maxFrames = 120)
    private var recordingStartElapsedMs = 0L
    /** The model that measured the take, fixed when recording starts (switching models mid-take does not relabel it). */
    private var recordingModelName = ""
    private var recordingStartGravity: Vec3 = Vec3(0f, -9.81f, 0f)
    private val rotationWindow = RotationWindow()
    private var peakWindowDeg = 0f
    private val frameX = FloatArray(33)
    private val frameY = FloatArray(33)
    private val frameC = FloatArray(33)
    private val tally = TakeTally()
    private var latestHeadroom = Float.NaN
    private var latestThrottle = 0
    private var latestLux = Float.NaN
    private var timeLimitStopRequested = false
    private var lastPoseTimestampMs = 0L
    private var readySinceElapsedMs = 0L
    private var activeTwoPhoneTrialId: String? = null
    private var activeTwoPhoneRole: TwoPhoneRole = TwoPhoneRole.NONE

    @Volatile
    private var pendingHubStream: PoseStreamSoA? = null
    @Volatile
    private var pendingHubStopGravity: Vec3 = Vec3(0f, -9.81f, 0f)
    @Volatile
    private var pendingGuestStream: PoseStreamSoA? = null

    private var lastCameraFrameElapsedMs = 0L
    private val lastQrScanMs = AtomicLong(0L)
    private var qrPixels = IntArray(0)
    private var boundPreviewViewRef: WeakReference<PreviewView>? = null
    private var boundLifecycleRef: WeakReference<LifecycleOwner>? = null

    private var simTickerJob: Job? = null
    private var playbackJob: Job? = null
    private var calibrationJob: Job? = null
    private var settingsSaveJob: Job? = null
    private var calibrationSaveJob: Job? = null
    private var cloudRetryJob: Job? = null
    private var cloudListen: CloudListenHandle? = null
    private var cloudRetryDelayMs = CLOUD_RETRY_MIN_MS
    private val labHub by lazy { LabSensorHub(appContext) }
    private val labTrace = FloatArray(LAB_TRACE_SIZE)
    private var labTraceCount = 0
    private var labTraceHead = 0

    /** Pose screens (Record, Setup) currently visible. Sensors and the twin ticker run only while > 0 or recording. */
    private var visiblePoseScreens = 0

    private val twoPhoneCoordinator = TwoPhoneCoordinator(
        context = appContext,
        scope = viewModelScope,
        // The coordinator calls back from its socket thread. Every callback moves to the main thread,
        // so recording state and the hub's pending streams are only touched there.
        onSyncedRecordingStart = { trialId, role ->
            viewModelScope.launch { beginTwoPhoneSyncedRecording(trialId, role) }
        },
        onRemoteStopRequested = {
            viewModelScope.launch {
                if (_uiState.value.isRecording) finishAndSaveRecording(triggeredRemotely = true)
            }
        },
        onGuestKc2vReceivedOnHub = { trialId, guestStream ->
            viewModelScope.launch {
                pendingGuestStream = guestStream
                tryRunHubTriangulation(trialId)
            }
        },
        onPeerDisconnectedDuringTrial = { errMsg ->
            viewModelScope.launch {
                if (_uiState.value.isRecording) finishAndSaveRecording(triggeredRemotely = true)
                _uiState.update { it.copy(statusBannerMessage = errMsg) }
            }
        }
    )

    private val sensorMonitor = DeviceSensorAndThermalMonitor(
        context = appContext,
        // Sensor callbacks run on the monitor's background thread.
        onGravityUpdated = { gravityVec ->
            val (pitch, roll) = GravityAligner.computeTiltAnglesDeg(gravityVec)
            val current = _uiState.value.calibration
            coordinator.updateCalibration(
                current.copy(gravityVectorCam = gravityVec, cameraPitchDeg = pitch, cameraRollDeg = roll)
            )
            if (_uiState.value.isRecording) synchronized(tally) { tally.noteTilt(roll, pitch) }
            // The screen shows whole degrees; republishing every sensor sample redrew every screen.
            if (abs(current.cameraPitchDeg - pitch) >= TILT_PUBLISH_DEG || abs(current.cameraRollDeg - roll) >= TILT_PUBLISH_DEG) {
                _uiState.update {
                    it.copy(calibration = it.calibration.copy(gravityVectorCam = gravityVec, cameraPitchDeg = pitch, cameraRollDeg = roll))
                }
            }
        },
        onThermalChanged = { label, level ->
            coordinator.updateThermalState(label, level)
            latestThrottle = level
            if (_uiState.value.isRecording && level >= 2) synchronized(tally) { tally.severe = true }
            publishHeat()
        },
        onGyroSample = { tNs, x, y, z ->
            val deg = rotationWindow.add(tNs, x, y, z)
            if (_uiState.value.isRecording && deg > peakWindowDeg) peakWindowDeg = deg
            val sentence = cameraStillSentence(deg, hasGyro = true, peakMoved = peakWindowDeg >= 2f)
            if (sentence != _uiState.value.cameraStillSentence) {
                _uiState.update { it.copy(cameraStillSentence = sentence) }
            }
        },
        onHeadroom = { headroom ->
            latestHeadroom = headroom
            if (_uiState.value.isRecording) synchronized(tally) { tally.noteHeadroom(headroom) }
            publishHeat()
        },
        onLux = { lux ->
            latestLux = lux
            if (_uiState.value.isRecording) synchronized(tally) { tally.noteLux(tooDark(lux)) }
            val sentence = tooDarkSentence(lux)
            if (sentence != _uiState.value.darkSentence) {
                _uiState.update { it.copy(darkSentence = sentence) }
            }
        }
    )

    private val cameraController = CameraPoseController(
        context = appContext,
        onZoomChanged = { zoom ->
            _uiState.update { it.copy(cameraZoom = zoom) }
        },
        onIntrinsicsAvailable = { intrinsics ->
            sensorMonitor.isFrontCameraActive = intrinsics.isFrontFacing
            val updatedCal = _uiState.value.calibration.copy(
                focalLengthMm = intrinsics.focalLengthMm,
                sensorWidthMm = intrinsics.sensorWidthMm,
                sensorHeightMm = intrinsics.sensorHeightMm
            )
            coordinator.updateCalibration(updatedCal)
            _uiState.update { it.copy(calibration = updatedCal) }
        },
        shouldAnalyze = { coordinator.shouldProcessNextCameraFrame() },
        onFrameAvailable = { frame, tsMs, isMirrored ->
            lastCameraFrameElapsedMs = SystemClock.elapsedRealtime()
            val w = frame.width
            val h = frame.height

            // ZXing runs strictly while the Guest QR scan screen is open (`docs/triangulation_spec.md` §8)
            if (_uiState.value.twoPhone.isScanningQr && (tsMs - lastQrScanMs.get()) >= 110L) {
                lastQrScanMs.set(tsMs)
                if (qrPixels.size < w * h) qrPixels = IntArray(w * h)
                frame.getPixels(qrPixels, 0, w, 0, 0, w, h)
                val scannedTrialId = QrPairingHelper.decodeJoinTrialIdFromRgba(qrPixels, w, h)
                if (scannedTrialId != null) {
                    viewModelScope.launch {
                        twoPhoneCoordinator.submitGuestJoinInput(scannedTrialId)
                    }
                }
            }

            val neuralActive = coordinator.isNeuralEngineReady
            val output = coordinator.processFrame(frame, tsMs) ?: return@CameraPoseController
            val effectiveW = if (neuralActive) w else 480
            val effectiveH = if (neuralActive) h else 640
            val effectiveMirrored = neuralActive && isMirrored
            publishProcessedFrame(output.first, output.second, effectiveW, effectiveH, effectiveMirrored)
        }
    )

    init {
        if (!sensorMonitor.hasGyro) {
            _uiState.update { it.copy(cameraStillSentence = cameraStillSentence(0f, hasGyro = false, peakMoved = false)) }
        }
        viewModelScope.launch {
            twoPhoneCoordinator.state.collect { tp ->
                _uiState.update { it.copy(twoPhone = tp) }
            }
        }
        viewModelScope.launch {
            // Refresh the sync line after every background drain.
            SyncRunner.drains.collect { refreshSyncLabel() }
        }
        viewModelScope.launch {
            val loadedSettings = repository.loadSettings()
            val loadedCal = repository.loadCalibration()
            val sessions = repository.listSessions()
            val firstSession = sessions.firstOrNull()?.let { repository.loadSession(it.id) }
            sensorMonitor.isFrontCameraActive = loadedSettings.useFrontCamera
            val email = withContext(Dispatchers.IO) { FirebaseSyncGateway(appContext).email() }
            val syncLabel = repository.syncStatusLabel()
            _uiState.update {
                it.copy(
                    settings = loadedSettings,
                    calibration = loadedCal,
                    sessions = sessions,
                    selectedSession = firstSession,
                    syncStatusLabel = syncLabel,
                    accountEmail = email
                )
            }
            AccountSyncWorker.ensure(appContext)
            watchCloud()
            withContext(Dispatchers.Default) {
                coordinator.configure(loadedSettings, loadedCal)
            }
            updateSensing()
        }
    }

    /**
     * Record and Setup call this while they are on screen and started. Sensors and the reference-twin
     * ticker run only then, or while a take is recording; never on Sessions, Lab, Settings or in the background.
     */
    fun setPoseScreenVisible(visible: Boolean) {
        visiblePoseScreens = (visiblePoseScreens + if (visible) 1 else -1).coerceAtLeast(0)
        updateSensing()
    }

    private fun updateSensing() {
        val active = visiblePoseScreens > 0 || _uiState.value.isRecording
        if (active) {
            sensorMonitor.start()
            if (simTickerJob?.isActive != true) startFallbackOrTwinTicker()
        } else {
            sensorMonitor.stop()
            rotationWindow.clear()
            simTickerJob?.cancel()
            simTickerJob = null
        }
    }

    /** Runs the reference twin while no camera frame arrived recently (twin chosen, no permission, camera starting). */
    private fun startFallbackOrTwinTicker() {
        simTickerJob?.cancel()
        simTickerJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val cameraStreaming = _uiState.value.cameraPermissionGranted &&
                    _uiState.value.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR &&
                    (now - lastCameraFrameElapsedMs) < 450L

                if (!cameraStreaming) {
                    val result = coordinator.processFrame(null, now)
                    if (result != null) {
                        publishProcessedFrame(result.first, result.second, 480, 640, isMirrored = false)
                    }
                }
                delay(33L)
            }
        }
    }

    private fun publishHeat() {
        val sentence = deviceHotSentence(latestHeadroom, latestThrottle)
        if (sentence != _uiState.value.deviceHotSentence) {
            _uiState.update { it.copy(deviceHotSentence = sentence) }
        }
    }

    private fun publishProcessedFrame(
        frame: PoseFrame,
        telemetry: PerformanceTelemetry,
        frameWidth: Int,
        frameHeight: Int,
        isMirrored: Boolean
    ) = synchronized(frameLock) {
        var recElapsed = 0L
        var recCount = 0
        val recording = _uiState.value.isRecording
        val hasBody = frame.landmarks.size >= 33
        if (recording) {
            synchronized(recordedBuffer) {
                if (frame.source != PoseSource.TWIN && hasBody) recordedBuffer.add(frame)
                recCount = recordedBuffer.size
            }
            recElapsed = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(0L)
            if (timeLimitReached(recElapsed) && !timeLimitStopRequested) {
                timeLimitStopRequested = true
                // Finish on the main thread, never on the camera thread.
                viewModelScope.launch { finishAndSaveRecording(triggeredRemotely = false, timeLimitHit = true) }
            }
        } else if (hasBody && frame.source != PoseSource.TWIN) {
            // Only real camera frames may be pulled into a take by the pre-roll.
            preRollRing.push(frame)
        }

        val gapMs = if (lastPoseTimestampMs > 0L) frame.timestampMs - lastPoseTimestampMs else 0L
        lastPoseTimestampMs = frame.timestampMs
        val state = _uiState.value
        var framing = state.framingSentence
        var head = state.headSentence
        var flags = EMPTY_BODY_FRAME
        if (hasBody) {
            for (index in 0 until 33) {
                val point = frame.landmarks[index]
                frameX[index] = point.normX
                frameY[index] = point.normY
                frameC[index] = point.confidence
            }
            val feetOut = feetOutOfView(frameX, frameY, frameC)
            val headOut = headOutOfView(frameX, frameY, frameC)
            flags = bodyFrame(frameX, frameY, frameC)
            if (recording) synchronized(tally) { tally.notePose(feetOut, headOut, flags) }
            framing = framingSentence(feetOut)
            head = headSentence(headOut)
        }
        if (recording) synchronized(tally) { tally.noteGap(gapMs) }
        val fpsLine = lowFrameRateSentence(telemetry.currentFps)
        val cal = state.calibration
        val moreBase = moreSentences(flags, cal.cameraRollDeg, cal.cameraPitchDeg, gapMs)
        val more = when {
            cal.isCalibrated -> moreBase
            moreBase.isEmpty() -> "Calibrate neutral."
            else -> "$moreBase Calibrate neutral."
        }
        val clear = flags.personSeen && cal.isCalibrated && more.isEmpty() && framing.isEmpty() && head.isEmpty() &&
            fpsLine.isEmpty() && state.darkSentence.isEmpty() &&
            state.deviceHotSentence.isEmpty() && state.cameraStillSentence.startsWith("Camera still")
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!clear) readySinceElapsedMs = 0L else if (readySinceElapsedMs == 0L) readySinceElapsedMs = nowElapsed
        val ready = readySentence(if (readySinceElapsedMs == 0L) 0L else nowElapsed - readySinceElapsedMs)

        _live.value = LiveCaptureState(
            viewport = PoseViewport(frame, frameWidth, frameHeight, isMirrored),
            telemetry = telemetry,
            recordingElapsedMs = if (recording) recElapsed else 0L,
            recordedFrameCount = if (recording) recCount else 0
        )
        // Capture notes change a few times a second at most; screen state is touched only then.
        if (framing != state.framingSentence || head != state.headSentence || fpsLine != state.lowFpsSentence ||
            more != state.moreSentence || ready != state.readySentence
        ) {
            _uiState.update {
                it.copy(
                    framingSentence = framing,
                    headSentence = head,
                    lowFpsSentence = fpsLine,
                    moreSentence = more,
                    readySentence = ready
                )
            }
        }
    }

    fun consumeNavigationSignal() {
        _uiState.update { it.copy(navigateToDestinationSignal = null) }
    }

    fun onCameraPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(cameraPermissionGranted = granted) }
        if (granted) {
            val owner = boundLifecycleRef?.get()
            val pv = boundPreviewViewRef?.get()
            if (owner != null && pv != null) {
                bindCameraPreview(owner, pv)
            }
        }
    }

    fun bindCameraPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        boundLifecycleRef = WeakReference(lifecycleOwner)
        boundPreviewViewRef = WeakReference(previewView)
        val state = _uiState.value
        if (!state.cameraPermissionGranted || state.settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) return
        val forceRear = state.twoPhone.locksBackWidestZoom
        val useFront = if (forceRear) false else state.settings.useFrontCamera
        sensorMonitor.isFrontCameraActive = useFront
        cameraController.start(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            quality = state.settings.captureQuality,
            frontCamera = useFront
        )
        if (forceRear) {
            cameraController.setLinearZoom(0f)
        }
    }

    fun stopCameraPreview(releasingView: PreviewView? = null) {
        val currentBound = boundPreviewViewRef?.get()
        if (releasingView == null || currentBound == null || currentBound === releasingView) {
            cameraController.stop()
            if (releasingView != null && currentBound === releasingView) {
                boundPreviewViewRef = null
            }
        }
    }

    fun setRigMode(mode: CaptureRigMode) {
        if (_uiState.value.isRecording) return
        twoPhoneCoordinator.setRigMode(mode)
        if (mode == CaptureRigMode.TWO_PHONES) {
            // Spec §2.1: Two-phone capture always uses rear camera locked at widest zoom
            if (_uiState.value.settings.useFrontCamera) {
                updateSettings(_uiState.value.settings.copy(useFrontCamera = false))
            } else {
                cameraController.setLinearZoom(0f)
            }
        }
    }

    fun startTwoPhoneHub() {
        setRigMode(CaptureRigMode.TWO_PHONES)
        pendingHubStream = null
        pendingGuestStream = null
        twoPhoneCoordinator.startAsHub()
    }

    fun startTwoPhoneGuestScan() {
        setRigMode(CaptureRigMode.TWO_PHONES)
        pendingHubStream = null
        pendingGuestStream = null
        twoPhoneCoordinator.beginGuestQrScan()
    }

    fun submitGuestPasteUuid(raw: String) {
        val accepted = twoPhoneCoordinator.submitGuestJoinInput(raw)
        if (!accepted) {
            _uiState.update {
                it.copy(statusBannerMessage = "Enter a valid hub QR link or trial UUID.")
            }
        }
    }

    fun disconnectTwoPhoneRig() {
        twoPhoneCoordinator.setRigMode(CaptureRigMode.SINGLE_PHONE)
    }

    fun setCameraLinearZoom(linear: Float) {
        if (_uiState.value.twoPhone.locksBackWidestZoom) return
        cameraController.setLinearZoom(linear)
    }

    fun pinchCameraZoom(scaleFactor: Float) {
        if (_uiState.value.twoPhone.locksBackWidestZoom) return
        cameraController.pinchBy(scaleFactor)
    }

    fun toggleCameraFacing() {
        if (_uiState.value.twoPhone.locksBackWidestZoom) {
            _uiState.update {
                it.copy(statusBannerMessage = "Two-phone 3D mode locks the rear camera at widest zoom.")
            }
            return
        }
        val updated = _uiState.value.settings.copy(useFrontCamera = !_uiState.value.settings.useFrontCamera)
        updateSettings(updated)
    }

    fun cycleThemePreference() {
        val next = when (_uiState.value.settings.themePreference) {
            ThemePreference.DARK -> ThemePreference.LIGHT
            ThemePreference.LIGHT -> ThemePreference.SYSTEM
            ThemePreference.SYSTEM -> ThemePreference.DARK
        }
        updateSettings(_uiState.value.settings.copy(themePreference = next))
    }

    fun selectModelChoice(choice: PoseModelChoice) {
        if (_uiState.value.settings.modelChoice == choice) return
        updateSettings(_uiState.value.settings.copy(modelChoice = choice))
    }

    fun selectMovementPreset(preset: SimulatedMovementPreset) {
        coordinator.activePreset = preset
        _uiState.update {
            it.copy(
                activePreset = preset,
                selectedActivityTag = preset.label
            )
        }
    }

    fun toggleRecording() {
        val tp = _uiState.value.twoPhone
        if (_uiState.value.isRecording) {
            finishAndSaveRecording(triggeredRemotely = false)
            return
        }
        if (_uiState.value.settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) {
            _uiState.update {
                it.copy(statusBannerMessage = "The reference twin is a preview. Choose a camera model to record.")
            }
            return
        }

        if (tp.isTwoPhoneActive) {
            when (tp.stage) {
                TwoPhoneStage.PAIRED_READY, TwoPhoneStage.WAITING_PEER_START -> {
                    twoPhoneCoordinator.onLocalRecordPressed()
                }
                else -> {
                    _uiState.update {
                        it.copy(statusBannerMessage = "Pair the hub and guest phones with the QR code before recording.")
                    }
                }
            }
            return
        }

        activeTwoPhoneTrialId = null
        activeTwoPhoneRole = TwoPhoneRole.NONE
        recordingStartGravity = _uiState.value.calibration.gravityVectorCam
        peakWindowDeg = 0f
        synchronized(tally) { tally.reset() }
        timeLimitStopRequested = false
        lastPoseTimestampMs = 0L
        readySinceElapsedMs = 0L
        val preRoll = preRollRing.drainSnapshot()
        val keep = preRollIndexes(preRoll.map { it.timestampMs }).toSet()
        synchronized(recordedBuffer) {
            recordedBuffer.clear()
            preRoll.forEachIndexed { index, frame -> if (index in keep) recordedBuffer.add(frame) }
        }
        lastPoseTimestampMs = preRoll.lastOrNull()?.timestampMs ?: 0L
        recordingStartElapsedMs = SystemClock.elapsedRealtime()
        recordingModelName = _uiState.value.settings.modelChoice.displayName
        _uiState.update { it.copy(isRecording = true, statusBannerMessage = null) }
        updateSensing()
    }

    private fun beginTwoPhoneSyncedRecording(trialId: String, role: TwoPhoneRole) {
        activeTwoPhoneTrialId = trialId
        activeTwoPhoneRole = role
        pendingHubStream = null
        pendingGuestStream = null
        recordingStartGravity = _uiState.value.calibration.gravityVectorCam
        peakWindowDeg = 0f
        synchronized(tally) { tally.reset() }
        timeLimitStopRequested = false
        lastPoseTimestampMs = 0L
        readySinceElapsedMs = 0L
        val preRoll = preRollRing.drainSnapshot()
        synchronized(recordedBuffer) {
            recordedBuffer.clear()
            recordedBuffer.addAll(preRoll)
        }
        recordingStartElapsedMs = SystemClock.elapsedRealtime()
        recordingModelName = _uiState.value.settings.modelChoice.displayName
        _uiState.update { it.copy(isRecording = true, statusBannerMessage = null) }
        updateSensing()
    }

    /** Main thread only. Stops the take, then summarizes and saves it off the main thread. */
    private fun finishAndSaveRecording(triggeredRemotely: Boolean, timeLimitHit: Boolean = false) {
        if (!_uiState.value.isRecording) return
        val captured: List<PoseFrame>
        synchronized(recordedBuffer) {
            captured = recordedBuffer.toList()
            recordedBuffer.clear()
        }
        val stopGravity = _uiState.value.calibration.gravityVectorCam
        val durationMs = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(100L)
        val stateSnapshot = _uiState.value
        val viewportSnapshot = _live.value.viewport
        val trialId = activeTwoPhoneTrialId
        val role = activeTwoPhoneRole
        activeTwoPhoneTrialId = null
        activeTwoPhoneRole = TwoPhoneRole.NONE

        _uiState.update { it.copy(isRecording = false) }
        updateSensing()

        if (trialId != null && !triggeredRemotely) {
            twoPhoneCoordinator.notifyPeerStop()
        }

        if (captured.size < 5) {
            _uiState.update {
                it.copy(statusBannerMessage = "Recording was shorter than 5 frames. Hold movement for at least 1 second.")
            }
            return
        }

        val gravityDrift = Vec3.angleDegrees(recordingStartGravity, stopGravity)
        val still = cameraStill(
            peakWindowDeg = peakWindowDeg,
            gravityDriftDeg = gravityDrift,
            hasGyro = sensorMonitor.hasGyro
        )
        val camerasMoved = camerasMovedForSolve(gravityDrift, still)
        val rawFps = captured.size * 1000f / durationMs
        val qcReasons = synchronized(tally) {
            tally.reasons(
                stillReasons = still.reasons,
                rawFps = rawFps,
                timeLimitHit = timeLimitHit,
                neutralMissing = !stateSnapshot.calibration.isCalibrated
            )
        }
        val fps = rawFps.coerceIn(5f, 120f)
        val tag = stateSnapshot.selectedActivityTag
        val sessionNumber = stateSnapshot.sessions.size + 1
        val modelDisplayName = recordingModelName.ifEmpty { stateSnapshot.settings.modelChoice.displayName }

        viewModelScope.launch {
            val monocularSession = withContext(Dispatchers.Default) {
                CaptureSession(
                    id = UUID.randomUUID().toString(),
                    title = if (trialId != null) "$tag (${role.name.lowercase(Locale.US)} view)" else "$tag #$sessionNumber",
                    activityTag = tag,
                    createdAtEpochMs = System.currentTimeMillis(),
                    durationMs = durationMs,
                    fps = fps,
                    frameCount = captured.size,
                    modelName = modelDisplayName,
                    calibration = stateSnapshot.calibration,
                    summaryMetrics = JointAngleCalculator.summarizeSession(captured, fps),
                    frames = captured,
                    frameWidth = viewportSnapshot.frameWidth.coerceAtLeast(1),
                    frameHeight = viewportSnapshot.frameHeight.coerceAtLeast(1),
                    reconstruction = Reconstruction.Monocular,
                    trialId = trialId,
                    qcStatus = if (qcReasons.isEmpty()) "PASS" else "WARN",
                    qcReasons = qcReasons
                )
            }
            // Spec §1: the guest keeps its monocular take on this phone and does not upload a duplicate.
            val saved = runCatching {
                repository.saveSession(monocularSession, enqueueCloudSync = role != TwoPhoneRole.GUEST)
            }.getOrElse { error ->
                _uiState.update { it.copy(statusBannerMessage = "Could not save the take: ${error.localizedMessage ?: "write error"}") }
                return@launch
            }
            val all = repository.listSessions()
            val syncLbl = repository.syncStatusLabel()
            stopPlayback()
            _playbackIndex.value = 0
            _uiState.update {
                it.copy(
                    sessions = all,
                    selectedSession = saved,
                    syncStatusLabel = syncLbl,
                    statusBannerMessage = if (trialId == null) {
                        val savedLine = String.format(Locale.US, "Session saved (%d frames at %.1f fps)", captured.size, fps)
                        val lead = if (timeLimitHit) "Time limit reached, trial saved. " else ""
                        if (qcReasons.isEmpty()) lead + savedLine else "$lead$savedLine. ${qcReasons.joinToString(". ")}."
                    } else null
                )
            }

            if (trialId != null) {
                val streamGravity = if (camerasMoved) Vec3(Float.NaN, Float.NaN, Float.NaN) else recordingStartGravity
                val localSoA = withContext(Dispatchers.Default) {
                    PoseStreamSoA.fromFrames(
                        frames = captured,
                        frameWidth = monocularSession.frameWidth,
                        frameHeight = monocularSession.frameHeight,
                        calibration = stateSnapshot.calibration,
                        modelName = modelDisplayName,
                        startGravity = streamGravity
                    )
                }

                when (role) {
                    TwoPhoneRole.GUEST -> {
                        val sent = withContext(Dispatchers.IO) {
                            twoPhoneCoordinator.sendGuestKc2vStream(localSoA)
                        }
                        _uiState.update {
                            it.copy(
                                statusBannerMessage = when {
                                    !sent -> MultiviewTriangulator.ERR_OTHER_PHONE_LEFT
                                    camerasMoved -> "Sent the trial. The cameras moved, so the hub will not solve it."
                                    else -> "Sent 2D landmarks to hub phone. Local monocular trial kept."
                                }
                            )
                        }
                    }

                    TwoPhoneRole.HUB -> {
                        pendingHubStream = localSoA
                        pendingHubStopGravity = stopGravity
                        tryRunHubTriangulation(trialId)
                    }

                    TwoPhoneRole.NONE -> Unit
                }
            }
        }
    }

    private fun tryRunHubTriangulation(trialId: String) {
        val hubSoA = pendingHubStream ?: return
        val guestSoA = pendingGuestStream ?: return
        pendingHubStream = null
        pendingGuestStream = null

        twoPhoneCoordinator.markHubSolving()
        val calSnap = _uiState.value.calibration
        val tagSnap = _uiState.value.selectedActivityTag
        val stopG = pendingHubStopGravity

        viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                MultiviewTriangulator.solveTwoPhoneTrial(
                    trialId = trialId,
                    title = "$tagSnap (3D Triangulated)",
                    activityTag = tagSnap,
                    hub = hubSoA,
                    guest = guestSoA,
                    hubCalibration = calSnap,
                    hubStopGravity = stopG
                )
            }

            when (outcome) {
                is MultiviewSolveOutcome.Success -> {
                    // A failed save must never crash the hub or lose the banner; the solve result stays on screen.
                    val saved = runCatching { repository.saveSession(outcome.session, enqueueCloudSync = true) }
                    if (saved.isFailure) {
                        val msg = "Solved the 3D trial but could not save it: ${saved.exceptionOrNull()?.localizedMessage ?: "write error"}"
                        twoPhoneCoordinator.markHubError(msg)
                        _uiState.update { it.copy(statusBannerMessage = msg) }
                        return@launch
                    }
                    val updatedSessions = repository.listSessions()
                    val syncLbl = repository.syncStatusLabel()
                    val msg = outcome.advisoryMessage ?: String.format(
                        Locale.US,
                        "Two-phone DLT solved (%d frames, sync lag %.1f frames)",
                        outcome.session.frameCount,
                        outcome.lagFrames
                    )
                    twoPhoneCoordinator.markHubCompleted(msg)
                    stopPlayback()
                    _playbackIndex.value = 0
                    _uiState.update {
                        it.copy(
                            sessions = updatedSessions,
                            selectedSession = saved.getOrNull(),
                            syncStatusLabel = syncLbl,
                            statusBannerMessage = msg,
                            navigateToDestinationSignal = UiDestination.SESSIONS
                        )
                    }
                }

                is MultiviewSolveOutcome.Failure -> {
                    twoPhoneCoordinator.markHubError(outcome.message)
                    _uiState.update {
                        it.copy(statusBannerMessage = outcome.message)
                    }
                }
            }
        }
    }

    fun updateSubjectAnthropometrics(heightCm: Float, massKg: Float) {
        val updated = _uiState.value.calibration.copy(
            subjectHeightCm = heightCm.coerceIn(110f, 230f),
            subjectMassKg = massKg.coerceIn(30f, 180f)
        )
        coordinator.updateCalibration(updated)
        _uiState.update { it.copy(calibration = updated) }
        // Sliders call this on every drag step; write the file once the value settles.
        calibrationSaveJob?.cancel()
        calibrationSaveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            repository.saveCalibration(_uiState.value.calibration)
        }
    }

    fun runGuidedNeutralCalibration() {
        if (_uiState.value.isCalibratingCountdown) return
        calibrationJob?.cancel()
        calibrationJob = viewModelScope.launch {
            val prevPreset = coordinator.activePreset
            if (!coordinator.isNeuralEngineReady) {
                coordinator.activePreset = SimulatedMovementPreset.T_POSE
            }
            for (sec in 3 downTo 1) {
                _uiState.update { it.copy(isCalibratingCountdown = true, calibrationCountdownSec = sec) }
                delay(900L)
            }

            val collected = mutableListOf<List<LandmarkPoint>>()
            repeat(15) {
                _live.value.viewport.frame?.landmarks?.let { lms ->
                    if (lms.size == 33) collected.add(lms)
                }
                delay(35L)
            }

            coordinator.activePreset = prevPreset
            val currentCal = _uiState.value.calibration
            val averagedLandmarks = if (collected.isNotEmpty()) {
                averageLandmarkFrames(collected)
            } else {
                _live.value.viewport.frame?.landmarks.orEmpty()
            }

            if (averagedLandmarks.size == 33) {
                val uncalibratedRef = currentCal.copy(isCalibrated = false)
                val neutralAngles = JointAngleCalculator.calculate(averagedLandmarks, uncalibratedRef)
                val calibrated = GravityAligner.calibrateNeutralPose(
                    openSimLandmarks = averagedLandmarks,
                    subjectHeightCm = currentCal.subjectHeightCm,
                    subjectMassKg = currentCal.subjectMassKg,
                    focalLengthMm = currentCal.focalLengthMm,
                    sensorWidthMm = currentCal.sensorWidthMm,
                    sensorHeightMm = currentCal.sensorHeightMm,
                    gravityVectorCam = currentCal.gravityVectorCam,
                    rawAngles = neutralAngles
                )
                coordinator.updateCalibration(calibrated)
                repository.saveCalibration(calibrated)
                _uiState.update {
                    it.copy(
                        calibration = calibrated,
                        isCalibratingCountdown = false,
                        calibrationCountdownSec = 0,
                        statusBannerMessage = String.format(
                            Locale.US,
                            "Calibration saved (scale %.2fx)",
                            calibrated.metricScaleFactor
                        )
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isCalibratingCountdown = false,
                        calibrationCountdownSec = 0,
                        statusBannerMessage = "Keep full body visible in frame to complete calibration."
                    )
                }
            }
        }
    }

    private fun averageLandmarkFrames(frames: List<List<LandmarkPoint>>): List<LandmarkPoint> {
        val count = frames.size.toFloat()
        val first = frames.first()
        return List(first.size) { idx ->
            var nx = 0f; var ny = 0f; var nz = 0f
            var wx = 0f; var wy = 0f; var wz = 0f; var c = 0f
            for (f in frames) {
                val p = f[idx]
                nx += p.normX; ny += p.normY; nz += p.normZ
                wx += p.worldX; wy += p.worldY; wz += p.worldZ
                c += p.confidence
            }
            first[idx].copy(
                normX = nx / count,
                normY = ny / count,
                normZ = nz / count,
                worldX = wx / count,
                worldY = wy / count,
                worldZ = wz / count,
                confidence = c / count
            )
        }
    }

    fun updateSettings(newSettings: PipelineSettings) {
        val prev = _uiState.value.settings
        val cameraConfigChanged = prev.useFrontCamera != newSettings.useFrontCamera ||
            prev.captureQuality != newSettings.captureQuality ||
            (prev.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) != (newSettings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR)

        val effectiveFront = if (_uiState.value.twoPhone.locksBackWidestZoom) false else newSettings.useFrontCamera
        sensorMonitor.isFrontCameraActive = effectiveFront
        _uiState.update { it.copy(settings = newSettings) }
        // Only fields the pose engine reads reconfigure it (that takes the engine lock and can reload a model).
        if (prev.modelChoice != newSettings.modelChoice || prev.delegate != newSettings.delegate ||
            prev.oneEuroMinCutoffHz != newSettings.oneEuroMinCutoffHz || prev.oneEuroBeta != newSettings.oneEuroBeta ||
            prev.enableThermalGuard != newSettings.enableThermalGuard || prev.enable43MarkerAugmenter != newSettings.enable43MarkerAugmenter ||
            prev.show43DenseMarkers != newSettings.show43DenseMarkers
        ) {
            val calSnap = _uiState.value.calibration
            viewModelScope.launch(Dispatchers.Default) { coordinator.configure(newSettings, calSnap) }
        }
        // Sliders and text fields call this per step; persist and queue sync once the value settles.
        settingsSaveJob?.cancel()
        settingsSaveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            repository.saveSettings(_uiState.value.settings)
            val syncLbl = repository.syncStatusLabel()
            _uiState.update { it.copy(syncStatusLabel = syncLbl) }
        }

        if (cameraConfigChanged && newSettings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) {
            cameraController.stop()
        }
    }

    fun importOnnxModelUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }
                val pathStr = uri.lastPathSegment?.lowercase().orEmpty()
                val isTaskBundle = pathStr.endsWith(".task")
                val destName = if (isTaskBundle) "pose_landmarker_heavy.task" else "rtmpose_m_256x192.onnx"
                val targetChoice = if (isTaskBundle) PoseModelChoice.MEDIAPIPE_HEAVY else PoseModelChoice.ONNX_RTMPOSE_M
                val dest = File(modelsDir, destName)
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                val updated = _uiState.value.settings.copy(modelChoice = targetChoice)
                coordinator.configure(updated, _uiState.value.calibration)
                repository.saveSettings(updated)
                val ready = coordinator.isNeuralEngineReady
                _uiState.update {
                    it.copy(
                        settings = updated,
                        statusBannerMessage = if (ready) {
                            "Loaded ${targetChoice.shortBadge} model (${dest.length() / 1024} KB)"
                        } else {
                            "Copied file (${dest.length() / 1024} KB), but model graph failed validation"
                        }
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusBannerMessage = "Could not import model file: ${err.localizedMessage ?: "invalid file"}")
                }
            }
        }
    }

    /** Opens a session from the list: loads its frames from disk, then shows it. */
    fun selectSession(session: CaptureSession) {
        stopPlayback()
        viewModelScope.launch {
            val full = repository.loadSession(session.id) ?: session
            _playbackIndex.value = 0
            _uiState.update {
                it.copy(
                    selectedSession = full,
                    lastExportPreviewTitle = null,
                    lastExportPreviewSnippet = null
                )
            }
        }
    }

    fun createAccount(email: String, password: String) {
        viewModelScope.launch {
            val gateway = FirebaseSyncGateway(appContext)
            val result = gateway.createAccount(email.trim(), password)
            if (result.isFailure) {
                _uiState.update {
                    it.copy(syncStatusLabel = readableAuthError(result.exceptionOrNull() ?: IllegalStateException("Could not create the account.")))
                }
                return@launch
            }
            syncSignedInAccount(gateway)
        }
    }

    fun signIn(email: String, password: String) {
        viewModelScope.launch {
            val gateway = FirebaseSyncGateway(appContext)
            val result = gateway.signIn(email.trim(), password)
            if (result.isFailure) {
                _uiState.update {
                    it.copy(syncStatusLabel = readableAuthError(result.exceptionOrNull() ?: IllegalStateException("Could not sign in.")))
                }
                return@launch
            }
            syncSignedInAccount(gateway)
        }
    }

    fun playLab(projectId: String) {
        val project = LabCatalog.byId(projectId) ?: return
        labTraceCount = 0
        labTraceHead = 0
        _lab.value = LabUiState(projectId = projectId)
        labHub.start(project) { reading ->
            if (_lab.value.projectId != project.id) return@start
            if (!reading.trace.isNaN()) pushLabTrace(reading.trace)
            _lab.value = LabUiState(
                projectId = project.id,
                lines = reading.lines,
                trace = labTraceSnapshot(),
                x = reading.x,
                y = reading.y,
                z = reading.z,
                w = reading.w,
                missing = reading.missing
            )
        }
    }

    /** Stops the Lab sensor. Called when the Lab screen leaves, the app stops, or the ViewModel is cleared. */
    fun stopLab() {
        labHub.stop()
        if (_lab.value.projectId != null) _lab.value = LabUiState()
    }

    private fun pushLabTrace(value: Float) {
        labTrace[(labTraceHead + labTraceCount) % LAB_TRACE_SIZE] = value
        if (labTraceCount < LAB_TRACE_SIZE) labTraceCount++ else labTraceHead = (labTraceHead + 1) % LAB_TRACE_SIZE
    }

    private fun labTraceSnapshot(): List<Float> = List(labTraceCount) { labTrace[(labTraceHead + it) % LAB_TRACE_SIZE] }

    fun signInWithGoogle(activityContext: android.content.Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(syncStatusLabel = "Opening Google accounts.") }
            val gateway = FirebaseSyncGateway(appContext)
            val result = gateway.signInWithGoogle(activityContext)
            if (result.isFailure) {
                _uiState.update {
                    it.copy(syncStatusLabel = readableAuthError(result.exceptionOrNull() ?: IllegalStateException("Could not sign in.")))
                }
                return@launch
            }
            syncSignedInAccount(gateway)
        }
    }

    fun signOut() {
        cloudListen?.stop()
        cloudListen = null
        FirebaseSyncGateway(appContext).signOut()
        viewModelScope.launch { refreshSyncLabel() }
    }

    /**
     * Live cloud changes for the signed-in account. A listener error re-attaches with backoff instead of
     * silently ending live sync.
     */
    private fun watchCloud() {
        cloudRetryJob?.cancel()
        cloudListen?.stop()
        cloudListen = null
        val gateway = FirebaseSyncGateway(appContext)
        val uid = gateway.uid() ?: return
        cloudListen = gateway.listen(
            uid = uid,
            onChange = { payloads, settings ->
                cloudRetryDelayMs = CLOUD_RETRY_MIN_MS
                viewModelScope.launch {
                    if (repository.applyCloudPayloads(uid, payloads, settings)) {
                        if (settings != null) _uiState.update { it.copy(settings = repository.loadSettings()) }
                        publishSessions()
                    }
                }
            },
            onError = {
                viewModelScope.launch {
                    cloudListen?.stop()
                    cloudListen = null
                    cloudRetryJob?.cancel()
                    cloudRetryJob = viewModelScope.launch {
                        delay(cloudRetryDelayMs)
                        cloudRetryDelayMs = (cloudRetryDelayMs * 2).coerceAtMost(CLOUD_RETRY_MAX_MS)
                        watchCloud()
                    }
                }
            }
        )
    }

    private suspend fun syncSignedInAccount(gateway: FirebaseSyncGateway) {
        _uiState.update { it.copy(syncStatusLabel = "Syncing") }
        watchCloud()
        repository.pullCloud()
        repository.drainCloud(gateway.online())
        val reloadedSettings = repository.loadSettings()
        _uiState.update { it.copy(settings = reloadedSettings) }
        publishSessions()
    }

    /**
     * Reloads the session list (headers only). The open session keeps its frames; only its metadata
     * is refreshed, and another session opens if this one was deleted elsewhere.
     */
    private suspend fun publishSessions() {
        val sessions = repository.listSessions()
        val syncLabel = repository.syncStatusLabel()
        val email = withContext(Dispatchers.IO) { FirebaseSyncGateway(appContext).email() }
        val current = _uiState.value.selectedSession
        val selected = current?.let { open -> sessions.firstOrNull { it.id == open.id }?.copy(frames = open.frames) }
            ?: sessions.firstOrNull()?.let { repository.loadSession(it.id) }
        _uiState.update { state ->
            state.copy(
                sessions = sessions,
                selectedSession = selected,
                syncStatusLabel = syncLabel,
                accountEmail = email
            )
        }
    }

    private suspend fun refreshSyncLabel() {
        val label = repository.syncStatusLabel()
        val email = withContext(Dispatchers.IO) { FirebaseSyncGateway(appContext).email() }
        _uiState.update { it.copy(syncStatusLabel = label, accountEmail = email) }
    }

    fun deleteSession(session: CaptureSession) {
        stopPlayback()
        viewModelScope.launch {
            repository.deleteSession(session.id)
            val remaining = repository.listSessions()
            val next = remaining.firstOrNull()?.let { repository.loadSession(it.id) }
            val syncLbl = repository.syncStatusLabel()
            _playbackIndex.value = 0
            _uiState.update {
                it.copy(
                    sessions = remaining,
                    selectedSession = next,
                    syncStatusLabel = syncLbl
                )
            }
        }
    }

    fun scrubPlaybackFrame(index: Int) {
        val maxIdx = (_uiState.value.selectedSession?.frames?.size ?: 1) - 1
        _playbackIndex.value = index.coerceIn(0, maxIdx.coerceAtLeast(0))
    }

    fun togglePlayback() {
        if (_uiState.value.isPlayingBack) {
            stopPlayback()
            return
        }
        val session = _uiState.value.selectedSession ?: return
        if (session.frames.isEmpty()) return

        _uiState.update { it.copy(isPlayingBack = true) }
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            val delayMs = (1000f / session.fps.coerceIn(10f, 60f)).toLong()
            while (isActive && _uiState.value.isPlayingBack) {
                val cur = _playbackIndex.value
                _playbackIndex.value = if (cur + 1 >= session.frames.size) 0 else cur + 1
                delay(delayMs)
            }
        }
    }

    fun stopPlayback() {
        playbackJob?.cancel()
        _uiState.update { it.copy(isPlayingBack = false) }
    }

    fun exportSession(
        session: CaptureSession,
        format: ExportFormat,
        armatureConfig: ArmatureExportConfig? = null,
        onShareIntentReady: (Intent) -> Unit
    ) {
        viewModelScope.launch {
            runCatching {
                val file = repository.exportSessionToFile(
                    session = session,
                    format = format,
                    butterworthCutoffHz = _uiState.value.settings.butterworthExportCutoffHz,
                    armatureConfig = armatureConfig
                )
                val heightCm = armatureConfig?.subjectHeightCm ?: session.calibration.subjectHeightCm
                val (snippet, sizeBytes) = withContext(Dispatchers.IO) {
                    val preview = if (format.isBinary) {
                        String.format(
                            Locale.US,
                            "GLB v2.0 | %d bytes | 18 joints | height=%.1f cm | %d frames @ %.1f fps",
                            file.length(), heightCm, session.frames.size, session.fps
                        )
                    } else {
                        file.useLines { lines -> lines.take(12).joinToString("\n") }
                    }
                    preview to file.length()
                }
                _uiState.update {
                    it.copy(
                        lastExportPreviewTitle = "${file.name} (${maxOf(1L, sizeBytes / 1024)} KB)",
                        lastExportPreviewSnippet = snippet,
                        statusBannerMessage = "${format.label} exported to ${file.name}"
                    )
                }
                onShareIntentReady(repository.buildShareIntent(file, format))
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusBannerMessage = "Export failed: ${err.localizedMessage ?: "write error"}")
                }
            }
        }
    }

    fun processSessionOnBackend(
        session: CaptureSession,
        onShareIntentReady: (Intent) -> Unit
    ) {
        if (_uiState.value.isProcessingBackend) return
        val serverUrl = _uiState.value.settings.backendServerUrl
        val cutoffHz = _uiState.value.settings.butterworthExportCutoffHz
        _uiState.update { it.copy(isProcessingBackend = true, statusBannerMessage = null) }

        viewModelScope.launch {
            runCatching {
                repository.processSessionViaOfflineBackend(session, serverUrl, cutoffHz)
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        isProcessingBackend = false,
                        lastExportPreviewTitle = "${result.trcFile.name} (Server ${result.markerCount} markers, ${result.frameCount} frames)",
                        lastExportPreviewSnippet = result.previewSnippet,
                        statusBannerMessage = "Server processed ${result.trcFile.name}" +
                            (result.motFile?.let { m -> " and ${m.name}" } ?: "")
                    )
                }
                onShareIntentReady(repository.buildShareIntent(result.trcFile, ExportFormat.TRC))
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isProcessingBackend = false,
                        statusBannerMessage = "Offline server unreachable at $serverUrl (${err.localizedMessage ?: "connection refused"})."
                    )
                }
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    override fun onCleared() {
        cloudListen?.stop()
        cloudListen = null
        twoPhoneCoordinator.teardownNetwork()
        sensorMonitor.stop()
        labHub.stop()
        cameraController.stop()
        coordinator.close()
    }

    private companion object {
        const val SAVE_DEBOUNCE_MS = 300L
        const val TILT_PUBLISH_DEG = 0.1f
        const val LAB_TRACE_SIZE = 96
        const val CLOUD_RETRY_MIN_MS = 5_000L
        const val CLOUD_RETRY_MAX_MS = 5 * 60_000L
        val EMPTY_BODY_FRAME = bodyFrame(FloatArray(0), FloatArray(0), FloatArray(0))
    }
}

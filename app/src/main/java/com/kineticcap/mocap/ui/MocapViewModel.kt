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
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.camera.CameraPoseController
import com.kineticcap.mocap.data.sync.AccountSyncWorker
import com.kineticcap.mocap.data.sync.CloudListenHandle
import com.kineticcap.mocap.data.sync.FirebaseSyncGateway
import com.kineticcap.mocap.camera.CameraZoom
import com.kineticcap.mocap.camera.DeviceSensorAndThermalMonitor
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.data.SessionRepository
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PerformanceTelemetry
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.ml.PosePipelineCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.UUID

data class MocapUiState(
    val settings: PipelineSettings = PipelineSettings(),
    val calibration: CalibrationProfile = CalibrationProfile(),
    val liveFrame: PoseFrame? = null,
    val liveFrameWidth: Int = 480,
    val liveFrameHeight: Int = 640,
    val isLiveMirrored: Boolean = false,
    val telemetry: PerformanceTelemetry = PerformanceTelemetry(),
    val cameraPermissionGranted: Boolean = false,
    val cameraZoom: CameraZoom = CameraZoom(),
    val activePreset: SimulatedMovementPreset = SimulatedMovementPreset.DEEP_SQUAT,
    val isRecording: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val recordedFrameCount: Int = 0,
    val selectedActivityTag: String = "Deep Squat",
    val isCalibratingCountdown: Boolean = false,
    val calibrationCountdownSec: Int = 0,
    val sessions: List<CaptureSession> = emptyList(),
    val selectedSession: CaptureSession? = null,
    val playbackFrameIndex: Int = 0,
    val isPlayingBack: Boolean = false,
    val isProcessingBackend: Boolean = false,
    val lastExportPreviewTitle: String? = null,
    val lastExportPreviewSnippet: String? = null,
    val statusBannerMessage: String? = null,
    val syncStatusLabel: String = "Sync is not set up. Recording stays on this phone."
)

class MocapViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = SessionRepository(appContext)
    private val coordinator = PosePipelineCoordinator(appContext)

    private val _uiState = MutableStateFlow(MocapUiState())
    val uiState: StateFlow<MocapUiState> = _uiState.asStateFlow()

    private val recordedBuffer = ArrayList<PoseFrame>(1800)
    private var recordingStartElapsedMs = 0L
    private var lastCameraFrameElapsedMs = 0L
    private var boundPreviewViewRef: WeakReference<PreviewView>? = null
    private var boundLifecycleRef: WeakReference<LifecycleOwner>? = null

    private var simTickerJob: Job? = null
    private var playbackJob: Job? = null
    private var calibrationJob: Job? = null
    private var cloudListen: CloudListenHandle? = null

    private val sensorMonitor = DeviceSensorAndThermalMonitor(
        context = appContext,
        onGravityUpdated = { gravityVec ->
            val (pitch, roll) = GravityAligner.computeTiltAnglesDeg(gravityVec)
            val updatedCal = _uiState.value.calibration.copy(
                gravityVectorCam = gravityVec,
                cameraPitchDeg = pitch,
                cameraRollDeg = roll
            )
            coordinator.updateCalibration(updatedCal)
            _uiState.update { it.copy(calibration = updatedCal) }
        },
        onThermalChanged = { label, level ->
            coordinator.updateThermalState(label, level)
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
        onFrameAvailable = { rgba, w, h, tsMs, isMirrored ->
            lastCameraFrameElapsedMs = SystemClock.elapsedRealtime()
            val neuralActive = coordinator.isNeuralEngineReady
            val output = coordinator.processFrame(rgba, w, h, tsMs) ?: return@CameraPoseController
            // Only mirror 2D overlay when landmarks actually came from the un-mirrored front camera frame
            val effectiveW = if (neuralActive) w else 480
            val effectiveH = if (neuralActive) h else 640
            val effectiveMirrored = neuralActive && isMirrored
            publishProcessedFrame(output.first, output.second, effectiveW, effectiveH, effectiveMirrored)
        }
    )

    init {
        sensorMonitor.start()
        viewModelScope.launch {
            val loadedSettings = repository.loadSettings()
            val loadedCal = repository.loadCalibration()
            val sessions = repository.loadAllSessions()
            sensorMonitor.isFrontCameraActive = loadedSettings.useFrontCamera
            _uiState.update {
                it.copy(
                    settings = loadedSettings,
                    calibration = loadedCal,
                    sessions = sessions,
                    selectedSession = sessions.firstOrNull(),
                    syncStatusLabel = repository.syncStatusLabel()
                )
            }
            AccountSyncWorker.ensure(appContext)
            watchCloud()
            kotlinx.coroutines.withContext(Dispatchers.Default) {
                coordinator.configure(loadedSettings, loadedCal)
            }
            startFallbackOrTwinTicker()
        }
    }

    /**
     * Drives a steady 30 FPS kinematic loop whenever the Kinematic Reference Twin is selected
     * OR when running on an emulator/device without active camera frames.
     */
    private fun startFallbackOrTwinTicker() {
        simTickerJob?.cancel()
        simTickerJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val cameraStreaming = _uiState.value.cameraPermissionGranted &&
                    _uiState.value.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR &&
                    (now - lastCameraFrameElapsedMs) < 450L

                if (!cameraStreaming) {
                    val result = coordinator.processFrame(null, 480, 640, now)
                    if (result != null) {
                        publishProcessedFrame(result.first, result.second, 480, 640, isMirrored = false)
                    }
                }
                delay(33L)
            }
        }
    }

    private fun publishProcessedFrame(
        frame: PoseFrame,
        telemetry: PerformanceTelemetry,
        frameWidth: Int,
        frameHeight: Int,
        isMirrored: Boolean
    ) {
        var recElapsed = 0L
        var recCount = 0
        val recording = _uiState.value.isRecording
        if (recording && frame.landmarks.size >= 33) {
            synchronized(recordedBuffer) {
                recordedBuffer.add(frame)
                recCount = recordedBuffer.size
            }
            recElapsed = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(0L)
        } else if (recording) {
            synchronized(recordedBuffer) { recCount = recordedBuffer.size }
            recElapsed = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(0L)
        }

        _uiState.update {
            it.copy(
                liveFrame = frame,
                liveFrameWidth = frameWidth,
                liveFrameHeight = frameHeight,
                isLiveMirrored = isMirrored,
                telemetry = telemetry,
                recordingElapsedMs = if (recording) recElapsed else 0L,
                recordedFrameCount = if (recording) recCount else 0
            )
        }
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
        sensorMonitor.isFrontCameraActive = state.settings.useFrontCamera
        cameraController.start(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            quality = state.settings.captureQuality,
            frontCamera = state.settings.useFrontCamera
        )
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

    fun setCameraLinearZoom(linear: Float) {
        cameraController.setLinearZoom(linear)
    }

    fun pinchCameraZoom(scaleFactor: Float) {
        cameraController.pinchBy(scaleFactor)
    }

    fun toggleCameraFacing() {
        val updated = _uiState.value.settings.copy(useFrontCamera = !_uiState.value.settings.useFrontCamera)
        updateSettings(updated)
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
        if (_uiState.value.isRecording) {
            finishAndSaveRecording()
        } else {
            synchronized(recordedBuffer) { recordedBuffer.clear() }
            recordingStartElapsedMs = SystemClock.elapsedRealtime()
            _uiState.update {
                it.copy(
                    isRecording = true,
                    recordingElapsedMs = 0L,
                    recordedFrameCount = 0,
                    statusBannerMessage = null
                )
            }
        }
    }

    private fun finishAndSaveRecording() {
        val captured: List<PoseFrame>
        synchronized(recordedBuffer) {
            captured = recordedBuffer.toList()
            recordedBuffer.clear()
        }
        val durationMs = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(100L)
        val stateSnapshot = _uiState.value
        _uiState.update { it.copy(isRecording = false, recordingElapsedMs = 0L, recordedFrameCount = 0) }

        if (captured.size < 5) {
            _uiState.update {
                it.copy(statusBannerMessage = "Recording was shorter than 5 frames. Hold movement for at least 1 second.")
            }
            return
        }

        val fps = ((captured.size * 1000f) / durationMs).coerceIn(5f, 120f)
        val tag = stateSnapshot.selectedActivityTag
        val sessionNumber = stateSnapshot.sessions.size + 1
        val session = CaptureSession(
            id = UUID.randomUUID().toString(),
            title = "$tag #$sessionNumber",
            activityTag = tag,
            createdAtEpochMs = System.currentTimeMillis(),
            durationMs = durationMs,
            fps = fps,
            frameCount = captured.size,
            modelName = stateSnapshot.settings.modelChoice.displayName,
            calibration = stateSnapshot.calibration,
            summaryMetrics = JointAngleCalculator.summarizeSession(captured, fps),
            frames = captured,
            frameWidth = stateSnapshot.liveFrameWidth.coerceAtLeast(1),
            frameHeight = stateSnapshot.liveFrameHeight.coerceAtLeast(1)
        )

        viewModelScope.launch {
            repository.saveSession(session)
            val all = repository.loadAllSessions()
            _uiState.update {
                it.copy(
                    sessions = all,
                    selectedSession = session,
                    playbackFrameIndex = 0,
                    statusBannerMessage = String.format(
                        Locale.US,
                        "Session saved (%d frames at %.1f fps)",
                        captured.size,
                        fps
                    )
                )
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
        viewModelScope.launch { repository.saveCalibration(updated) }
    }

    /**
     * Runs a 3-second guided standing neutral / T-pose capture, averaging landmarks
     * to compute subject metric scaling, neutral joint zeroing offsets, and camera leveling.
     */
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

            // Collect 15 frames (~0.5s) in upright neutral pose
            val collected = mutableListOf<List<LandmarkPoint>>()
            repeat(15) {
                _uiState.value.liveFrame?.landmarks?.let { lms ->
                    if (lms.size == 33) collected.add(lms)
                }
                delay(35L)
            }

            coordinator.activePreset = prevPreset
            val currentCal = _uiState.value.calibration
            val averagedLandmarks = if (collected.isNotEmpty()) {
                averageLandmarkFrames(collected)
            } else {
                _uiState.value.liveFrame?.landmarks.orEmpty()
            }

            if (averagedLandmarks.size == 33) {
                // Evaluate raw uncalibrated standing angles to capture neutral joint offsets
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

        sensorMonitor.isFrontCameraActive = newSettings.useFrontCamera
        val calSnap = _uiState.value.calibration
        _uiState.update { it.copy(settings = newSettings) }
        viewModelScope.launch(Dispatchers.Default) {
            coordinator.configure(newSettings, calSnap)
            repository.saveSettings(newSettings)
        }

        if (cameraConfigChanged) {
            if (newSettings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) {
                cameraController.stop()
            } else {
                val owner = boundLifecycleRef?.get()
                val pv = boundPreviewViewRef?.get()
                if (owner != null && pv != null && _uiState.value.cameraPermissionGranted) {
                    cameraController.start(
                        lifecycleOwner = owner,
                        previewView = pv,
                        quality = newSettings.captureQuality,
                        frontCamera = newSettings.useFrontCamera
                    )
                }
            }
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

    fun selectSession(session: CaptureSession) {
        stopPlayback()
        _uiState.update {
            it.copy(
                selectedSession = session,
                playbackFrameIndex = 0,
                lastExportPreviewTitle = null,
                lastExportPreviewSnippet = null
            )
        }
    }

    fun createAccount(email: String, password: String) {
        viewModelScope.launch {
            val gateway = FirebaseSyncGateway(appContext)
            val result = gateway.createAccount(email.trim(), password)
            if (result.isFailure) {
                _uiState.update {
                    it.copy(syncStatusLabel = result.exceptionOrNull()?.message ?: "Could not create the account.")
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
                    it.copy(syncStatusLabel = result.exceptionOrNull()?.message ?: "Could not sign in.")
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

    private fun watchCloud() {
        cloudListen?.stop()
        cloudListen = null
        val gateway = FirebaseSyncGateway(appContext)
        val uid = gateway.uid() ?: return
        cloudListen = gateway.listen(uid) { payloads, settings ->
            viewModelScope.launch {
                repository.applyCloudPayloads(uid, payloads, settings)
                publishSessions()
            }
        }
    }

    private suspend fun syncSignedInAccount(gateway: FirebaseSyncGateway) {
        _uiState.update { it.copy(syncStatusLabel = "Syncing") }
        watchCloud()
        val uid = gateway.uid()
        if (uid != null && gateway.online()) {
            val snap = gateway.pull(uid)
            repository.applyCloudPayloads(uid, snap.sessionPayloads, snap.settingsPayload)
        }
        repository.drainCloud(gateway.online())
        publishSessions()
    }

    private suspend fun publishSessions() {
        val sessions = repository.loadAllSessions()
        _uiState.update { state ->
            val selected = sessions.firstOrNull { it.id == state.selectedSession?.id } ?: sessions.firstOrNull()
            state.copy(
                sessions = sessions,
                selectedSession = selected,
                syncStatusLabel = repository.syncStatusLabel()
            )
        }
    }

    private suspend fun refreshSyncLabel() {
        _uiState.update { it.copy(syncStatusLabel = repository.syncStatusLabel()) }
    }

    fun deleteSession(session: CaptureSession) {
        stopPlayback()
        viewModelScope.launch {
            repository.deleteSession(session.id)
            val remaining = repository.loadAllSessions()
            _uiState.update {
                it.copy(
                    sessions = remaining,
                    selectedSession = remaining.firstOrNull(),
                    playbackFrameIndex = 0
                )
            }
        }
    }

    fun scrubPlaybackFrame(index: Int) {
        val maxIdx = (_uiState.value.selectedSession?.frames?.size ?: 1) - 1
        _uiState.update { it.copy(playbackFrameIndex = index.coerceIn(0, maxIdx.coerceAtLeast(0))) }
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
                val cur = _uiState.value.playbackFrameIndex
                val next = if (cur + 1 >= session.frames.size) 0 else cur + 1
                _uiState.update { it.copy(playbackFrameIndex = next) }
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
        onShareIntentReady: (Intent) -> Unit
    ) {
        viewModelScope.launch {
            runCatching {
                val file = repository.exportSessionToFile(
                    session = session,
                    format = format,
                    butterworthCutoffHz = _uiState.value.settings.butterworthExportCutoffHz
                )
                val snippet = file.useLines { lines -> lines.take(12).joinToString("\n") }
                _uiState.update {
                    it.copy(
                        lastExportPreviewTitle = "${file.name} (${maxOf(1L, file.length() / 1024)} KB)",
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
        super.onCleared()
        sensorMonitor.stop()
        cameraController.stop()
        coordinator.close()
    }
}

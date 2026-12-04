package com.kineticcap.mocap.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.Reconstruction
import com.kineticcap.mocap.domain.model.SessionSummaryMetrics
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.domain.model.SyncPolicy
import com.kineticcap.mocap.export.ArmatureExportConfig
import com.kineticcap.mocap.export.BvhExporter
import com.kineticcap.mocap.export.CsvExporter
import com.kineticcap.mocap.export.GlbArmatureExporter
import com.kineticcap.mocap.export.JsonSessionExporter
import com.kineticcap.mocap.export.RigJsonExporter
import com.kineticcap.mocap.export.MotExporter
import com.kineticcap.mocap.data.sync.AccountStore
import com.kineticcap.mocap.data.sync.FirebaseSyncGateway
import com.kineticcap.mocap.data.sync.KineticDatabase
import com.kineticcap.mocap.data.sync.OutboxDrainer
import com.kineticcap.mocap.data.sync.RoomAccountStore
import com.kineticcap.mocap.data.sync.SessionSyncRecord
import com.kineticcap.mocap.data.sync.SettingsSyncRecord
import com.kineticcap.mocap.data.sync.SnapshotMerger
import com.kineticcap.mocap.data.sync.syncPhase
import com.kineticcap.mocap.data.sync.syncStatusLabel
import com.kineticcap.mocap.export.TrcExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import com.kineticcap.mocap.data.sync.DrainReport
import com.kineticcap.mocap.data.sync.SyncRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String,
    val description: String,
    val isBinary: Boolean = false
) {
    TRC("trc", "text/tab-separated-values", "OpenSim TRC (43 Markers)", "43 anatomical markers in meters for OpenSim Scale & IK"),
    MOT("mot", "text/plain", "OpenSim MOT (Joint Angles)", "25 rotational & pelvic coordinates in degrees (LaiUhlrich2022)"),
    BVH("bvh", "text/plain", "Biovision BVH (.bvh)", "18-joint 3D ZXY skeletal animation scaled to subject height"),
    CSV("csv", "text/csv", "Clinical Kinematics CSV", "Tabular joint angles, CoM trajectory & symmetry for Excel/MATLAB/R"),
    JSON("json", "application/json", "KineticCap JSON v2", "Complete 33 landmarks, 43 markers, ISB angles & calibration metadata"),
    GLB("glb", "model/gltf-binary", "glTF 2.0 Armature (.glb)", "Binary quaternion 3D skeleton for Blender, Godot, Unity, and Unreal", isBinary = true),
    RIG_JSON("rig.json", "application/json", "Armature Skeleton (.rig.json)", "Compact rest pose, segment lengths, and per-frame quaternions")
}

data class OfflineBackendResult(
    val trcFile: File,
    val motFile: File?,
    val frameCount: Int,
    val markerCount: Int,
    val previewSnippet: String
)

class SessionRepository(
    context: Context,
    accounts: AccountStore? = null
) {
    private val context: Context = context.applicationContext
    private val json = AppJson.storage

    private val accountStore: AccountStore by lazy {
        accounts ?: RoomAccountStore(KineticDatabase.get(this.context).accountDao())
    }

    private val drainer: OutboxDrainer by lazy { OutboxDrainer(accountStore) }

    private val store = SessionStore(File(this.context.filesDir, "sessions"))
    private val exportsDir: File get() = File(context.filesDir, "exports").apply { mkdirs() }
    private val configDir: File get() = File(context.filesDir, "config").apply { mkdirs() }
    private val settingsFile: File get() = File(configDir, "pipeline_settings.json")
    private val calibrationFile: File get() = File(configDir, "calibration_profile.json")
    private val demoSeededMarker: File get() = File(configDir, "demo_sessions_seeded")

    suspend fun loadSettings(): PipelineSettings = withContext(Dispatchers.IO) {
        readConfig(settingsFile) ?: PipelineSettings()
    }

    suspend fun saveSettings(settings: PipelineSettings) = withContext(Dispatchers.IO) {
        val text = json.encodeToString(settings)
        writeTextAtomically(settingsFile, text)
        runCatching { drainer.rememberSettings(SettingsSyncRecord(text, System.currentTimeMillis())) }
        requestCloudDrain()
    }

    suspend fun loadCalibration(): CalibrationProfile = withContext(Dispatchers.IO) {
        readConfig(calibrationFile) ?: CalibrationProfile()
    }

    suspend fun saveCalibration(calibration: CalibrationProfile) = withContext(Dispatchers.IO) {
        writeTextAtomically(calibrationFile, json.encodeToString(calibration))
    }

    private inline fun <reified T> readConfig(file: File): T? {
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<T>(file.readText()) }.getOrNull()
    }

    /**
     * Session headers (no pose frames), newest first. Use [loadSession] for the frames of one session.
     * Demo sessions are seeded once per install, so deleting them does not bring them back.
     */
    suspend fun listSessions(): List<CaptureSession> = withContext(Dispatchers.IO) {
        store.purgeExpiredTrash(System.currentTimeMillis())
        val migrated = ArrayList<CaptureSession>()
        val headers = store.locked { store.listHeaders { migrated += it } }
        // A take saved before headers existed is queued once, if it was meant for the cloud.
        for (legacy in migrated) {
            if (legacy.syncPolicy != SyncPolicy.CLOUD) continue
            runCatching {
                if (accountStore.session(legacy.id) == null) {
                    drainer.rememberSession(legacy.toSyncRecord(legacy.createdAtEpochMs))
                }
            }
        }
        if (headers.isNotEmpty() || demoSeededMarker.exists()) {
            if (!demoSeededMarker.exists()) writeTextAtomically(demoSeededMarker, "1")
            return@withContext headers
        }
        val seeded = listOf(
            createSeededReferenceSession("Baseline Deep Squat (2 Reps)", "Deep Squat", SimulatedMovementPreset.DEEP_SQUAT, 4.6f),
            createSeededReferenceSession("Sagittal Walking Gait", "Walking Gait", SimulatedMovementPreset.WALKING_GAIT, 3.5f)
        ).map { it.copy(syncPolicy = SyncPolicy.DEMO) }
        store.locked { seeded.forEach(store::writeSession) }
        writeTextAtomically(demoSeededMarker, "1")
        seeded.map { it.copy(frames = emptyList()) }
    }

    /** One session with its pose frames, or its header alone if the frames live on another phone. */
    suspend fun loadSession(id: String): CaptureSession? = withContext(Dispatchers.IO) {
        store.locked { store.readSession(id) }
    }

    /**
     * Saves a take. The policy is fixed here, once: [enqueueCloudSync] false keeps it on this phone for good.
     * Upload is queued and sent in the background; this never waits on the network.
     */
    suspend fun saveSession(session: CaptureSession, enqueueCloudSync: Boolean = true): CaptureSession = withContext(Dispatchers.IO) {
        val stored = when (session.syncPolicy) {
            SyncPolicy.DEMO -> session
            else -> session.copy(syncPolicy = if (enqueueCloudSync) SyncPolicy.CLOUD else SyncPolicy.LOCAL_ONLY)
        }
        store.locked { store.writeSession(stored) }
        if (stored.syncPolicy == SyncPolicy.CLOUD) {
            runCatching { drainer.rememberSession(stored.toSyncRecord(System.currentTimeMillis())) }
            requestCloudDrain()
        }
        stored
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        store.locked { store.delete(sessionId) }
        runCatching {
            val existing = accountStore.session(sessionId) ?: return@runCatching
            drainer.rememberSession(existing.copy(deleted = true, updatedAtEpochMs = System.currentTimeMillis()))
            requestCloudDrain()
        }
    }

    /**
     * Applies payloads from the signed-in user's Firestore folder. Strictly newer rows update Room and the
     * session header; the frames file is never rewritten. A remote delete moves the session to the 30-day trash.
     * Returns whether anything visible changed.
     */
    suspend fun applyCloudPayloads(
        ownerUid: String,
        sessionPayloads: List<String>,
        settingsPayload: String?
    ): Boolean = withContext(Dispatchers.IO) {
        store.locked {
            val applied = SnapshotMerger().apply(drainer, ownerUid, sessionPayloads, settingsPayload)
            for (record in applied.sessions) {
                if (record.deleted) {
                    store.moveToTrash(record.id, record.updatedAtEpochMs)
                } else {
                    store.writeHeader(mergeRemoteHeader(store.readHeader(record.id), record))
                }
            }
            val settings = applied.settings?.let {
                runCatching { json.decodeFromString<PipelineSettings>(it.settingsJson) }.getOrNull()
            }
            if (settings != null) writeTextAtomically(settingsFile, json.encodeToString(settings))
            applied.sessions.isNotEmpty() || settings != null
        }
    }

    private fun mergeRemoteHeader(existing: CaptureSession?, record: SessionSyncRecord): CaptureSession {
        val reconstruction = runCatching { Reconstruction.valueOf(record.reconstruction) }.getOrDefault(Reconstruction.Monocular)
        val base = existing ?: CaptureSession(
            id = record.id,
            title = record.title,
            activityTag = record.activityTag,
            createdAtEpochMs = record.createdAtEpochMs,
            durationMs = record.durationMs,
            fps = record.fps,
            frameCount = record.frameCount,
            modelName = record.modelName,
            calibration = CalibrationProfile(),
            summaryMetrics = SessionSummaryMetrics()
        )
        return base.copy(
            title = record.title,
            activityTag = record.activityTag,
            createdAtEpochMs = record.createdAtEpochMs,
            durationMs = record.durationMs,
            fps = record.fps,
            frameCount = if (existing == null) record.frameCount else base.frameCount,
            modelName = record.modelName,
            summaryMetrics = base.summaryMetrics.copy(
                peakKneeFlexionRight = record.peakKneeFlexionRight,
                peakKneeFlexionLeft = record.peakKneeFlexionLeft
            ),
            reconstruction = reconstruction,
            trialId = record.trialId ?: base.trialId,
            qcStatus = record.qcStatus,
            qcReasons = record.qcReasons,
            syncPolicy = SyncPolicy.CLOUD
        )
    }

    /**
     * Pulls what changed in the cloud since the last pull and applies it. The cursor is per account,
     * so switching accounts starts from the beginning.
     */
    suspend fun pullCloud(): Boolean = withContext(Dispatchers.IO) {
        val gateway = FirebaseSyncGateway(context)
        val uid = gateway.uid() ?: return@withContext false
        if (!gateway.online()) return@withContext false
        val cursorFile = File(configDir, "sync_cursor_$uid")
        val since = runCatching { cursorFile.readText().trim().toLong() }.getOrDefault(0L)
        val snap = gateway.pull(uid, since)
        val changed = applyCloudPayloads(uid, snap.sessionPayloads, snap.settingsPayload)
        if (snap.newestUpdatedAtEpochMs > since) writeTextAtomically(cursorFile, snap.newestUpdatedAtEpochMs.toString())
        changed
    }

    /** Sends queued rows now, one drain at a time for the whole process. */
    suspend fun drainCloud(online: Boolean): DrainReport = SyncRunner.exclusive {
        val gateway = FirebaseSyncGateway(context)
        val uid = gateway.uid()
        val canSend = online && uid != null
        drainer.drain(System.currentTimeMillis(), canSend) { entry -> gateway.push(uid!!, entry) }
    }

    /** Queues a background drain if signed in and online. Returns immediately. */
    fun requestCloudDrain() {
        SyncRunner.request {
            val gateway = FirebaseSyncGateway(context)
            if (gateway.configured() && gateway.uid() != null && gateway.online()) {
                val uid = gateway.uid()
                drainer.drain(System.currentTimeMillis(), online = true) { entry -> gateway.push(uid!!, entry) }
            }
        }
    }

    suspend fun syncStatusLabel(): String = withContext(Dispatchers.IO) {
        val gateway = FirebaseSyncGateway(context)
        val pending = runCatching { accountStore.pendingCount(OutboxDrainer.MAX_ATTEMPTS) }.getOrDefault(0)
        syncStatusLabel(
            syncPhase(
                configured = gateway.configured(),
                signedIn = gateway.uid() != null,
                pending = pending,
                syncing = SyncRunner.syncing.value
            )
        )
    }

    suspend fun exportSessionToFile(
        session: CaptureSession,
        format: ExportFormat,
        butterworthCutoffHz: Float = 6.0f,
        armatureConfig: ArmatureExportConfig? = null
    ): File = withContext(Dispatchers.IO) {
        val safeSlug = sessionSlug(session)
        val fileName = "${safeSlug}_${session.id.take(6)}.${format.extension}"
        val outFile = File(exportsDir, fileName)
        val config = armatureConfig ?: ArmatureExportConfig(
            subjectHeightCm = session.calibration.subjectHeightCm,
            butterworthCutoffHz = butterworthCutoffHz
        )
        if (format == ExportFormat.GLB) {
            val bytes = GlbArmatureExporter.export(session, config)
            writeAtomically(outFile) { it.write(bytes) }
            return@withContext outFile
        }
        if (format == ExportFormat.RIG_JSON) {
            writeTextAtomically(outFile, RigJsonExporter.export(session, config))
            return@withContext outFile
        }

        val content = when (format) {
            ExportFormat.TRC -> TrcExporter.export(
                session = session,
                fileName = fileName,
                use43AugmentedMarkers = true,
                applyButterworthFilter = true,
                cutoffHz = butterworthCutoffHz
            )
            ExportFormat.MOT -> MotExporter.export(
                session = session,
                applyButterworthFilter = true,
                cutoffHz = butterworthCutoffHz
            )
            ExportFormat.BVH -> BvhExporter.export(
                session = session,
                applyButterworthFilter = config.applyButterworthFilter,
                cutoffHz = config.butterworthCutoffHz,
                config = config
            )
            ExportFormat.CSV -> CsvExporter.export(
                session = session,
                applyButterworthFilter = true,
                cutoffHz = butterworthCutoffHz
            )
            ExportFormat.JSON -> JsonSessionExporter.export(session)
        }

        writeTextAtomically(outFile, content)
        outFile
    }

    /**
     * Sends a recorded `CaptureSession` to the user-configured self-hosted FastAPI / Pose2Sim
     * biomechanics server (`POST /api/v1/process-monocular`) and saves the returned OpenSim `.trc`
     * and `.mot` files locally.
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun processSessionViaOfflineBackend(
        session: CaptureSession,
        serverBaseUrl: String,
        butterworthCutoffHz: Float = 6.0f
    ): OfflineBackendResult = withContext(Dispatchers.IO) {
        val cleanBase = serverBaseUrl.trim().trimEnd('/')
        require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) {
            "Backend endpoint must start with http:// or https://"
        }

        val endpoint = URL("$cleanBase/api/v1/process-monocular")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6_000
            readTimeout = 15_000
            doOutput = true
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        val responseText = try {
            // Streamed: {"cutoffHz":x,"session":<session>}. Python's json reads the NaN tokens a
            // two-phone trial can contain.
            conn.outputStream.buffered(64 * 1024).use { out ->
                out.write("{\"cutoffHz\":$butterworthCutoffHz,\"session\":".toByteArray(Charsets.UTF_8))
                json.encodeToStream(session, out)
                out.write('}'.code)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Server HTTP $code: ${body.take(180)}")
            }
            body
        } finally {
            conn.disconnect()
        }

        val root = json.parseToJsonElement(responseText).jsonObject
        val trcContent = root["trcContent"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Backend response missing trcContent")
        val motContent = root["motContent"]?.jsonPrimitive?.content
        val frameCount = root["frameCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: session.frameCount
        val markerCount = root["markerCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 43

        val safeSlug = sessionSlug(session)
        val trcFile = File(exportsDir, "${safeSlug}_server_${session.id.take(6)}.trc").also {
            writeTextAtomically(it, trcContent)
        }
        val motFile = motContent?.takeIf { it.isNotBlank() }?.let { mot ->
            File(exportsDir, "${safeSlug}_server_${session.id.take(6)}.mot").also { writeTextAtomically(it, mot) }
        }

        val preview = trcContent.lineSequence().take(10).joinToString("\n")
        OfflineBackendResult(
            trcFile = trcFile,
            motFile = motFile,
            frameCount = frameCount,
            markerCount = markerCount,
            previewSnippet = preview
        )
    }

    private fun CaptureSession.toSyncRecord(now: Long) = SessionSyncRecord(
        id = id,
        title = title,
        activityTag = activityTag,
        createdAtEpochMs = createdAtEpochMs,
        durationMs = durationMs,
        fps = fps,
        frameCount = frameCount,
        modelName = modelName,
        peakKneeFlexionRight = summaryMetrics.peakKneeFlexionRight,
        peakKneeFlexionLeft = summaryMetrics.peakKneeFlexionLeft,
        updatedAtEpochMs = now,
        trialId = trialId,
        reconstruction = reconstruction.name,
        qcStatus = qcStatus,
        qcReasons = qcReasons
    )


    private fun sessionSlug(session: CaptureSession): String =
        session.title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { session.id }

    fun buildShareIntent(exportedFile: File, format: ExportFormat): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportedFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "KineticCap Export - ${exportedFile.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun createSeededReferenceSession(
        title: String,
        activityTag: String,
        preset: SimulatedMovementPreset,
        durationSec: Float
    ): CaptureSession {
        val fps = 30f
        val totalFrames = (durationSec * fps).toInt().coerceAtLeast(30)
        val cal = CalibrationProfile(subjectHeightCm = 176f, subjectMassKg = 73f, isCalibrated = true)
        val baseEpoch = System.currentTimeMillis() - 60_000L

        val frames = List(totalFrames) { idx ->
            val tSec = idx / fps
            val raw = BiomechanicalReferenceSimulator.generateFrame(
                timeSeconds = tSec,
                preset = preset,
                subjectHeightM = cal.subjectHeightM
            )
            val aligned = GravityAligner.toOpenSimWorldLandmarks(raw.landmarks, cal, false)
            val angles = JointAngleCalculator.calculate(aligned, cal)
            val markers43 = OpenCapMarkerAugmenter43.augment(aligned, cal)
            PoseFrame(
                frameIndex = idx + 1,
                timestampMs = (tSec * 1000f).toLong(),
                landmarks = aligned,
                openCapMarkers43 = markers43,
                jointAngles = angles,
                meanConfidence = 0.97f,
                inferenceLatencyMs = 4.1f
            )
        }

        return CaptureSession(
            id = UUID.randomUUID().toString(),
            title = title,
            activityTag = activityTag,
            createdAtEpochMs = baseEpoch,
            durationMs = (durationSec * 1000f).toLong(),
            fps = fps,
            frameCount = frames.size,
            modelName = "Kinematic Reference Twin",
            calibration = cal,
            summaryMetrics = JointAngleCalculator.summarizeSession(frames, fps),
            frames = frames,
            frameWidth = 480,
            frameHeight = 640
        )
    }
}

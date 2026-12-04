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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
    private val context: Context,
    accounts: AccountStore? = null
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val accountStore: AccountStore by lazy {
        accounts ?: RoomAccountStore(KineticDatabase.get(context).accountDao())
    }

    private val drainer: OutboxDrainer by lazy {
        OutboxDrainer(accountStore)
    }

    private val sessionsDir: File get() = File(context.filesDir, "sessions").apply { mkdirs() }
    private val exportsDir: File get() = File(context.filesDir, "exports").apply { mkdirs() }
    private val configDir: File get() = File(context.filesDir, "config").apply { mkdirs() }

    suspend fun loadSettings(): PipelineSettings = withContext(Dispatchers.IO) {
        val file = File(configDir, "pipeline_settings.json")
        if (!file.exists()) return@withContext PipelineSettings()
        runCatching { json.decodeFromString<PipelineSettings>(file.readText()) }
            .getOrDefault(PipelineSettings())
    }

    suspend fun saveSettings(settings: PipelineSettings) = withContext(Dispatchers.IO) {
        val file = File(configDir, "pipeline_settings.json")
        file.writeText(json.encodeToString(settings))
        runCatching {
            drainer.rememberSettings(
                SettingsSyncRecord(file.readText(), System.currentTimeMillis())
            )
            drainIfSignedInAndOnline()
        }
    }

    suspend fun loadCalibration(): CalibrationProfile = withContext(Dispatchers.IO) {
        val file = File(configDir, "calibration_profile.json")
        if (!file.exists()) return@withContext CalibrationProfile()
        runCatching { json.decodeFromString<CalibrationProfile>(file.readText()) }
            .getOrDefault(CalibrationProfile())
    }

    suspend fun saveCalibration(calibration: CalibrationProfile) = withContext(Dispatchers.IO) {
        val file = File(configDir, "calibration_profile.json")
        file.writeText(json.encodeToString(calibration))
    }

    suspend fun loadAllSessions(): List<CaptureSession> = withContext(Dispatchers.IO) {
        val trash = File(sessionsDir, "deleted")
        if (trash.isDirectory) {
            expiredTrash(trash.listFiles()?.toList().orEmpty(), System.currentTimeMillis()).forEach { it.delete() }
        }
        val existing = sessionsDir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<CaptureSession>(file.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.createdAtEpochMs }
            .orEmpty()

        if (existing.isNotEmpty()) {
            existing.forEach { session ->
                runCatching {
                    if (session.syncPolicy == SyncPolicy.CLOUD && accountStore.session(session.id) == null) {
                        drainer.rememberSession(session.toSyncRecord(session.createdAtEpochMs))
                    }
                }
            }
            return@withContext existing
        }

        // Seed 2 clinically realistic reference trials on first launch for immediate inspection & export
        val seeded = listOf(
            createSeededReferenceSession(
                title = "Baseline Deep Squat (2 Reps)",
                activityTag = "Deep Squat",
                preset = SimulatedMovementPreset.DEEP_SQUAT,
                durationSec = 4.6f
            ),
            createSeededReferenceSession(
                title = "Sagittal Walking Gait",
                activityTag = "Walking Gait",
                preset = SimulatedMovementPreset.WALKING_GAIT,
                durationSec = 3.5f
            )
        )
        seeded.forEach { saveSession(it.copy(syncPolicy = SyncPolicy.DEMO), enqueueCloudSync = false) }
        seeded
    }

    suspend fun saveSession(session: CaptureSession, enqueueCloudSync: Boolean = true) = withContext(Dispatchers.IO) {
        val stored = when (session.syncPolicy) {
            SyncPolicy.DEMO -> session
            else -> session.copy(syncPolicy = if (enqueueCloudSync) SyncPolicy.CLOUD else SyncPolicy.LOCAL_ONLY)
        }
        val file = File(sessionsDir, "${stored.id}.json")
        file.writeText(json.encodeToString(stored))
        if (stored.syncPolicy == SyncPolicy.CLOUD) {
            runCatching {
                drainer.rememberSession(session.toSyncRecord(System.currentTimeMillis()))
                drainIfSignedInAndOnline()
            }
        }
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        File(sessionsDir, "$sessionId.json").delete()
        runCatching {
            val existing = drainerLetSession(sessionId)
            if (existing != null) {
                drainer.rememberSession(existing.copy(deleted = true, updatedAtEpochMs = System.currentTimeMillis()))
                drainIfSignedInAndOnline()
            }
        }
    }

    private suspend fun drainIfSignedInAndOnline() {
        val gateway = FirebaseSyncGateway(context)
        if (gateway.configured() && gateway.uid() != null && gateway.online()) {
            drainCloud(online = true)
        }
    }

    /**
     * Payload strings from the signed-in user's Firestore folder.
     * Newer rows land in Room. The session list reads the JSON file, so a stub is written
     * without replacing pose frames that already live on this phone.
     */
    suspend fun applyCloudPayloads(
        ownerUid: String,
        sessionPayloads: List<String>,
        settingsPayload: String?
    ) = withContext(Dispatchers.IO) {
        val applied = SnapshotMerger(json).apply(drainer, ownerUid, sessionPayloads, settingsPayload)
        for (record in applied.sessions) {
            val file = File(sessionsDir, "${record.id}.json")
            if (record.deleted) {
                if (file.exists()) {
                    file.copyTo(trashFile(sessionsDir, record.id, record.updatedAtEpochMs), overwrite = true)
                    file.delete()
                }
                continue
            }
            val existing = if (file.exists()) {
                runCatching { json.decodeFromString<CaptureSession>(file.readText()) }.getOrNull()
            } else {
                null
            }
            val reconEnum = runCatching { Reconstruction.valueOf(record.reconstruction) }
                .getOrDefault(Reconstruction.Monocular)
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
                summaryMetrics = SessionSummaryMetrics(
                    peakKneeFlexionRight = record.peakKneeFlexionRight,
                    peakKneeFlexionLeft = record.peakKneeFlexionLeft
                ),
                reconstruction = reconEnum,
                trialId = record.trialId
            )
            val updated = base.copy(
                title = record.title,
                activityTag = record.activityTag,
                createdAtEpochMs = record.createdAtEpochMs,
                durationMs = record.durationMs,
                fps = record.fps,
                frameCount = if (base.frames.isEmpty()) record.frameCount else base.frameCount,
                modelName = record.modelName,
                summaryMetrics = base.summaryMetrics.copy(
                    peakKneeFlexionRight = record.peakKneeFlexionRight,
                    peakKneeFlexionLeft = record.peakKneeFlexionLeft
                ),
                reconstruction = reconEnum,
                trialId = record.trialId ?: base.trialId
            )
            file.writeText(json.encodeToString(updated))
        }
        val settingsRecord = applied.settings ?: return@withContext
        val parsed = runCatching {
            json.decodeFromString<PipelineSettings>(settingsRecord.settingsJson)
        }.getOrNull() ?: return@withContext
        File(configDir, "pipeline_settings.json").writeText(json.encodeToString(parsed))
    }

    suspend fun drainCloud(online: Boolean) = withContext(Dispatchers.IO) {
        cloudSyncing = true
        try {
            val gateway = FirebaseSyncGateway(context)
            val uid = gateway.uid()
            val canSend = online && gateway.configured() && uid != null
            drainer.drain(System.currentTimeMillis(), canSend) { entry ->
                suspendCancellableCoroutine { cont ->
                    gateway.push(uid!!, entry) { ok ->
                        if (cont.isActive) cont.resume(ok)
                    }
                }
            }
        } finally {
            cloudSyncing = false
        }
    }

    suspend fun syncStatusLabel(): String = withContext(Dispatchers.IO) {
        val gateway = FirebaseSyncGateway(context)
        val pending = runCatching { accountStore.pending(Long.MAX_VALUE).size }.getOrDefault(0)
        syncStatusLabel(
            syncPhase(
                configured = gateway.configured(),
                signedIn = gateway.uid() != null,
                pending = pending,
                syncing = cloudSyncing
            )
        )
    }

    private suspend fun drainerLetSession(sessionId: String): SessionSyncRecord? {
        return accountStore.session(sessionId)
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
            outFile.outputStream().buffered(65536).use { it.write(bytes) }
            return@withContext outFile
        }
        if (format == ExportFormat.RIG_JSON) {
            outFile.writeText(RigJsonExporter.export(session, config))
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
            ExportFormat.JSON -> JsonSessionExporter.export(session, pretty = true)
        }

        outFile.writeText(content)
        outFile
    }

    /**
     * Sends a recorded `CaptureSession` to the user-configured self-hosted FastAPI / Pose2Sim
     * biomechanics server (`POST /api/v1/process-monocular`) and saves the returned OpenSim `.trc`
     * and `.mot` files locally.
     */
    suspend fun processSessionViaOfflineBackend(
        session: CaptureSession,
        serverBaseUrl: String,
        butterworthCutoffHz: Float = 6.0f
    ): OfflineBackendResult = withContext(Dispatchers.IO) {
        val cleanBase = serverBaseUrl.trim().trimEnd('/')
        require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) {
            "Backend endpoint must start with http:// or https://"
        }

        val sessionJsonElement = json.parseToJsonElement(json.encodeToString(session))
        val requestBody = buildJsonObject {
            put("cutoffHz", butterworthCutoffHz)
            put("session", sessionJsonElement)
        }.toString()

        val endpoint = URL("$cleanBase/api/v1/process-monocular")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        val responseText = try {
            conn.outputStream.use { out ->
                out.write(requestBody.toByteArray(Charsets.UTF_8))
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
        val trcFile = File(exportsDir, "${safeSlug}_server_${session.id.take(6)}.trc").apply {
            writeText(trcContent)
        }
        val motFile = motContent?.takeIf { it.isNotBlank() }?.let { mot ->
            File(exportsDir, "${safeSlug}_server_${session.id.take(6)}.mot").apply {
                writeText(mot)
            }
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

    companion object {
        @Volatile
        var cloudSyncing: Boolean = false
    }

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

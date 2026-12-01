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
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.export.BvhExporter
import com.kineticcap.mocap.export.JsonSessionExporter
import com.kineticcap.mocap.export.MotExporter
import com.kineticcap.mocap.export.TrcExporter
import com.kineticcap.mocap.ml.BiomechanicalReferenceSimulator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

enum class ExportFormat(val extension: String, val mimeType: String, val label: String, val description: String) {
    TRC("trc", "text/tab-separated-values", "OpenSim TRC (43 Markers)", "43 anatomical markers in meters for OpenSim Scale & IK"),
    MOT("mot", "text/plain", "OpenSim MOT (Joint Angles)", "25 rotational & pelvic coordinates in degrees (LaiUhlrich2022)"),
    BVH("bvh", "text/plain", "Biovision BVH (3D Rig)", "Hierarchical ZXY skeleton animation for Blender, Unity & Unreal"),
    JSON("json", "application/json", "KineticCap JSON v2", "Complete 33 landmarks, 43 markers, ISB angles & calibration metadata")
}

class SessionRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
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
        val existing = sessionsDir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<CaptureSession>(file.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.createdAtEpochMs }
            .orEmpty()

        if (existing.isNotEmpty()) return@withContext existing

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
        seeded.forEach { saveSession(it) }
        seeded
    }

    suspend fun saveSession(session: CaptureSession) = withContext(Dispatchers.IO) {
        val file = File(sessionsDir, "${session.id}.json")
        file.writeText(json.encodeToString(session))
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        File(sessionsDir, "$sessionId.json").delete()
    }

    suspend fun exportSessionToFile(
        session: CaptureSession,
        format: ExportFormat,
        butterworthCutoffHz: Float = 6.0f
    ): File = withContext(Dispatchers.IO) {
        val safeSlug = session.title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { session.id }
        val fileName = "${safeSlug}_${session.id.take(6)}.${format.extension}"
        val outFile = File(exportsDir, fileName)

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
            ExportFormat.BVH -> BvhExporter.export(session)
            ExportFormat.JSON -> JsonSessionExporter.export(session, pretty = true)
        }

        outFile.writeText(content)
        outFile
    }

    fun buildShareIntent(exportedFile: File, format: ExportFormat): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportedFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "KineticCap Export — ${exportedFile.name}")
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
            frames = frames
        )
    }
}

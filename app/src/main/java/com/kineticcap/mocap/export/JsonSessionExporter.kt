package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.data.AppJson
import com.kineticcap.mocap.domain.model.CaptureSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class KineticCapJsonArchive(
    val schemaVersion: String = "2.0",
    val generator: String = "KineticCap Android Markerless Motion Capture",
    val coordinateConvention: String = "OpenSim Right-Handed (+X Anterior, +Y Superior/Gravity-Up, +Z Right Lateral, meters)",
    val angleConvention: String = "ISB / OpenSim LaiUhlrich2022 (degrees)",
    val missingPointConvention: String = "confidence 0 marks a point that was not measured; its coordinates are 0",
    val session: CaptureSession
)

/**
 * The lossless session archive. Output is strict JSON: a point a two-phone solve rejected is
 * stored as NaN on the phone, and is written here as 0 with confidence 0.
 */
object JsonSessionExporter {

    private val prettyJson = Json(AppJson.wire) { prettyPrint = true }

    fun export(session: CaptureSession, pretty: Boolean = false): String {
        val archive = KineticCapJsonArchive(session = session.withMarkers().withoutNonFiniteValues())
        return (if (pretty) prettyJson else AppJson.wire).encodeToString(archive)
    }

    fun decode(jsonText: String): KineticCapJsonArchive =
        AppJson.wire.decodeFromString<KineticCapJsonArchive>(jsonText)

    /** Live capture computes the 43 markers only while they are drawn; the archive always carries them. */
    private fun CaptureSession.withMarkers(): CaptureSession {
        if (frames.none { it.openCapMarkers43.isEmpty() && it.landmarks.size >= 33 }) return this
        return copy(frames = frames.map { frame ->
            if (frame.openCapMarkers43.isNotEmpty() || frame.landmarks.size < 33) frame
            else frame.copy(openCapMarkers43 = OpenCapMarkerAugmenter43.augment(frame.landmarks, calibration))
        })
    }

    private fun CaptureSession.withoutNonFiniteValues(): CaptureSession {
        if (frames.none { f -> f.landmarks.any { !it.isFinite() } || f.openCapMarkers43.any { !it.isFinite() } }) {
            return this
        }
        return copy(frames = frames.map { frame ->
            frame.copy(
                landmarks = frame.landmarks.map { p ->
                    if (p.isFinite()) p else p.copy(normZ = 0f, worldX = 0f, worldY = 0f, worldZ = 0f, confidence = 0f)
                },
                openCapMarkers43 = frame.openCapMarkers43.map { m ->
                    if (m.isFinite()) m else m.copy(x = 0f, y = 0f, z = 0f, confidence = 0f)
                }
            )
        })
    }

    private fun com.kineticcap.mocap.domain.model.LandmarkPoint.isFinite() =
        normX.isFinite() && normY.isFinite() && normZ.isFinite() &&
            worldX.isFinite() && worldY.isFinite() && worldZ.isFinite()

    private fun com.kineticcap.mocap.domain.model.AnatomicalMarker.isFinite() =
        x.isFinite() && y.isFinite() && z.isFinite()
}

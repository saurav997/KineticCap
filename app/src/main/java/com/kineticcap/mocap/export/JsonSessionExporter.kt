package com.kineticcap.mocap.export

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
    val session: CaptureSession
)

object JsonSessionExporter {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun export(session: CaptureSession, pretty: Boolean = true): String {
        val archive = KineticCapJsonArchive(session = session)
        return if (pretty) {
            prettyJson.encodeToString(archive)
        } else {
            compactJson.encodeToString(archive)
        }
    }

    fun decode(jsonText: String): KineticCapJsonArchive {
        return compactJson.decodeFromString<KineticCapJsonArchive>(jsonText)
    }
}

package com.kineticcap.mocap.data.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Plain session fields stored in the cloud. A future iOS client can read this
 * object without Android types. Full pose frames stay on the phone.
 */
@Serializable
data class SessionSyncRecord(
    val id: String,
    val title: String,
    val activityTag: String,
    val createdAtEpochMs: Long,
    val durationMs: Long,
    val fps: Float,
    val frameCount: Int,
    val modelName: String,
    val peakKneeFlexionRight: Float,
    val peakKneeFlexionLeft: Float,
    val updatedAtEpochMs: Long,
    val deleted: Boolean = false,
    val trialId: String? = null,
    val reconstruction: String = "Monocular",
    val qcStatus: String = "PASS",
    val qcReasons: List<String> = emptyList()
)

fun reasonsToText(reasons: List<String>): String = reasons.joinToString("\n")

fun reasonsFromText(text: String): List<String> = text.split('\n').filter { it.isNotBlank() }

/** Top-level Firestore fields beside the payload. Older documents stay readable. */
fun sessionCloudExtras(payloadJson: String): Map<String, Any> {
    val record = Json { ignoreUnknownKeys = true }.decodeFromString<SessionSyncRecord>(payloadJson)
    return mapOf("qcStatus" to record.qcStatus, "qcReasons" to record.qcReasons)
}

@Serializable
data class SettingsSyncRecord(
    val settingsJson: String,
    val updatedAtEpochMs: Long
)

enum class SyncPhase {
    Unconfigured,
    SignedOut,
    OfflineQueued,
    Syncing,
    Synced
}

fun syncPhase(configured: Boolean, signedIn: Boolean, pending: Int, syncing: Boolean): SyncPhase {
    if (!configured) return SyncPhase.Unconfigured
    if (!signedIn) return SyncPhase.SignedOut
    if (syncing) return SyncPhase.Syncing
    if (pending > 0) return SyncPhase.OfflineQueued
    return SyncPhase.Synced
}

fun syncStatusLabel(phase: SyncPhase): String = when (phase) {
    SyncPhase.Unconfigured -> "Sync is not set up. Recording stays on this phone."
    SyncPhase.SignedOut -> "Sign in to sync this phone."
    SyncPhase.OfflineQueued -> "Offline. Changes are waiting on this phone."
    SyncPhase.Syncing -> "Syncing"
    SyncPhase.Synced -> "Synced"
}

/**
 * Background sync waits longer after each failure and never starts the camera or a pose model.
 */
object SyncBackoff {
    const val runsCameraOrPose: Boolean = false

    fun delayMs(attempt: Int): Long {
        val step = attempt.coerceAtLeast(1)
        var delay = 30_000L
        repeat(step - 1) {
            delay = (delay * 4).coerceAtMost(30 * 60_000L)
        }
        return delay
    }
}

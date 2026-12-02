package com.kineticcap.mocap.data.sync

import kotlinx.serialization.json.Json

/**
 * Turns Firestore payload strings into Room rows through [OutboxDrainer.applyRemote].
 * Tests call this. They do not decode the payload themselves and then write the database.
 */
class SnapshotMerger(
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) {
    suspend fun apply(
        drainer: OutboxDrainer,
        ownerUid: String,
        sessionPayloads: List<String>,
        settingsPayload: String?
    ): AppliedRemote {
        val sessions = sessionPayloads.mapNotNull { payload ->
            runCatching { json.decodeFromString<SessionSyncRecord>(payload) }.getOrNull()
        }
        val settings = settingsPayload?.let { payload ->
            runCatching { json.decodeFromString<SettingsSyncRecord>(payload) }.getOrNull()
        }
        return drainer.applyRemote(ownerUid, sessions, settings)
    }
}

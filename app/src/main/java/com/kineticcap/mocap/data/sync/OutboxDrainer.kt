package com.kineticcap.mocap.data.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The real queue. Tests call this class. They do not rebuild the queue.
 * Sending is injected so a test can stand in for the network without replacing the ledger.
 */
class OutboxDrainer(
    private val store: AccountStore,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) {
    suspend fun rememberSession(record: SessionSyncRecord) {
        store.upsertSession(record)
        store.enqueue(
            OutboxEntry(
                id = "$KIND_SESSION:${record.id}",
                kind = KIND_SESSION,
                entityId = record.id,
                payloadJson = json.encodeToString(record),
                enqueuedAtEpochMs = record.updatedAtEpochMs,
                attemptCount = 0,
                nextAttemptAtEpochMs = record.updatedAtEpochMs,
                ownerUid = store.ownerUid()
            )
        )
    }

    suspend fun rememberSettings(record: SettingsSyncRecord) {
        store.upsertSettings(record)
        store.enqueue(
            OutboxEntry(
                id = "$KIND_SETTINGS:settings",
                kind = KIND_SETTINGS,
                entityId = "settings",
                payloadJson = json.encodeToString(record),
                enqueuedAtEpochMs = record.updatedAtEpochMs,
                attemptCount = 0,
                nextAttemptAtEpochMs = record.updatedAtEpochMs,
                ownerUid = store.ownerUid()
            )
        )
    }

    suspend fun drain(
        nowEpochMs: Long,
        online: Boolean,
        send: suspend (OutboxEntry) -> Boolean
    ): DrainReport {
        if (!online) {
            return DrainReport(emptyList(), store.pending(Long.MAX_VALUE).size)
        }
        val sent = ArrayList<String>()
        for (entry in store.pending(nowEpochMs)) {
            val ok = runCatching { send(entry) }.getOrDefault(false)
            if (ok) {
                store.removeOutbox(entry.id)
                sent += entry.id
            } else {
                val attempt = entry.attemptCount + 1
                store.reschedule(entry.id, attempt, nowEpochMs + SyncBackoff.delayMs(attempt))
            }
        }
        return DrainReport(sent, store.pending(Long.MAX_VALUE).size)
    }

    /**
     * A snapshot from the signed-in user's cloud folder. Newer rows replace local metadata.
     * Rows for a different owner are ignored.
     */
    suspend fun applyRemote(
        ownerUid: String,
        sessions: List<SessionSyncRecord>,
        settings: SettingsSyncRecord?
    ): AppliedRemote {
        if (ownerUid.isBlank()) return AppliedRemote()
        store.setOwnerUid(ownerUid)
        val written = ArrayList<SessionSyncRecord>()
        for (remote in sessions) {
            val local = store.session(remote.id)
            if (local == null || remote.updatedAtEpochMs >= local.updatedAtEpochMs) {
                store.upsertSession(remote)
                written += remote
            }
        }
        var writtenSettings: SettingsSyncRecord? = null
        if (settings != null) {
            val local = store.settings()
            if (local == null || settings.updatedAtEpochMs >= local.updatedAtEpochMs) {
                store.upsertSettings(settings)
                writtenSettings = settings
            }
        }
        return AppliedRemote(written, writtenSettings)
    }

    companion object {
        const val KIND_SESSION = "session"
        const val KIND_SETTINGS = "settings"
        const val KIND_LAB_PROJECT = "labProject"
        const val KIND_LAB_RUN = "labRun"
    }
}

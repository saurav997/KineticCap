package com.kineticcap.mocap.data.sync

import com.kineticcap.mocap.data.AppJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The upload queue. One row per entity (`kind:entityId`), so a burst of edits to one session is one write.
 *
 * Idempotence rules:
 * - A row is deleted after a successful send only if its payload is still the one that was sent
 *   (compare-and-delete). An edit made while the send was in flight stays queued.
 * - A row that failed [MAX_ATTEMPTS] times is a dead letter: it stays in the table for inspection,
 *   is not retried, and does not keep the background worker retrying.
 * - A remote snapshot replaces local metadata only when it is strictly newer, so a phone's own echo is a no-op.
 */
class OutboxDrainer(
    private val store: AccountStore,
    private val json: Json = AppJson.wire
) {
    suspend fun rememberSession(record: SessionSyncRecord) {
        store.upsertSession(record)
        enqueue(KIND_SESSION, record.id, json.encodeToString(record), record.updatedAtEpochMs)
    }

    suspend fun rememberSettings(record: SettingsSyncRecord) {
        store.upsertSettings(record)
        enqueue(KIND_SETTINGS, SETTINGS_ENTITY, json.encodeToString(record), record.updatedAtEpochMs)
    }

    private suspend fun enqueue(kind: String, entityId: String, payload: String, at: Long) {
        store.enqueue(
            OutboxEntry(
                id = "$kind:$entityId",
                kind = kind,
                entityId = entityId,
                payloadJson = payload,
                enqueuedAtEpochMs = at,
                attemptCount = 0,
                nextAttemptAtEpochMs = at,
                ownerUid = store.ownerUid()
            )
        )
    }

    suspend fun drain(
        nowEpochMs: Long,
        online: Boolean,
        send: suspend (OutboxEntry) -> Boolean
    ): DrainReport {
        if (!online) return DrainReport(emptyList(), store.pendingCount(MAX_ATTEMPTS))
        val sent = ArrayList<String>()
        for (entry in store.pending(nowEpochMs, MAX_ATTEMPTS)) {
            val ok = runCatching { send(entry) }.getOrDefault(false)
            if (ok) {
                store.removeOutboxIfUnchanged(entry.id, entry.payloadJson)
                sent += entry.id
            } else {
                val attempt = entry.attemptCount + 1
                store.reschedule(entry.id, attempt, nowEpochMs + SyncBackoff.delayMs(attempt))
            }
        }
        return DrainReport(sent, store.pendingCount(MAX_ATTEMPTS))
    }

    /**
     * A snapshot from the signed-in user's cloud folder. Rows newer than the local copy replace it.
     * Rows for a blank owner are ignored.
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
            if (local == null || remote.updatedAtEpochMs > local.updatedAtEpochMs) {
                store.upsertSession(remote)
                written += remote
            }
        }
        var writtenSettings: SettingsSyncRecord? = null
        if (settings != null) {
            val local = store.settings()
            if (local == null || settings.updatedAtEpochMs > local.updatedAtEpochMs) {
                store.upsertSettings(settings)
                writtenSettings = settings
            }
        }
        return AppliedRemote(written, writtenSettings)
    }

    companion object {
        const val KIND_SESSION = "session"
        const val KIND_SETTINGS = "settings"
        const val SETTINGS_ENTITY = "settings"

        /** After this many failed sends a row stops retrying (about a day of backoff). */
        const val MAX_ATTEMPTS = 10
    }
}

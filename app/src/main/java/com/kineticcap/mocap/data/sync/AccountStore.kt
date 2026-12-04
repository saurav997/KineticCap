package com.kineticcap.mocap.data.sync

data class OutboxEntry(
    val id: String,
    val kind: String,
    val entityId: String,
    val payloadJson: String,
    val enqueuedAtEpochMs: Long,
    val attemptCount: Int,
    val nextAttemptAtEpochMs: Long,
    val ownerUid: String = ""
)

/** Local sync ledger: metadata rows and the upload queue, scoped to the signed-in owner. */
interface AccountStore {
    suspend fun ownerUid(): String
    suspend fun setOwnerUid(uid: String)
    suspend fun upsertSession(record: SessionSyncRecord)
    suspend fun session(id: String): SessionSyncRecord?
    suspend fun upsertSettings(record: SettingsSyncRecord)
    suspend fun settings(): SettingsSyncRecord?
    suspend fun enqueue(entry: OutboxEntry)

    /** The owner's rows due by [nowEpochMs] that have failed fewer than [maxAttempts] times, oldest first. */
    suspend fun pending(nowEpochMs: Long, maxAttempts: Int = Int.MAX_VALUE): List<OutboxEntry>

    /** How many of the owner's rows are still waiting to be sent (dead letters excluded). */
    suspend fun pendingCount(maxAttempts: Int = Int.MAX_VALUE): Int

    /** Deletes a sent row only if nobody replaced its payload during the send. */
    suspend fun removeOutboxIfUnchanged(id: String, sentPayloadJson: String)
    suspend fun reschedule(id: String, attemptCount: Int, nextAttemptAtEpochMs: Long)
}

data class DrainReport(
    val sentIds: List<String>,
    val waiting: Int
)

data class AppliedRemote(
    val sessions: List<SessionSyncRecord> = emptyList(),
    val settings: SettingsSyncRecord? = null
)

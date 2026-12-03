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

interface AccountStore {
    suspend fun ownerUid(): String
    suspend fun setOwnerUid(uid: String)
    suspend fun upsertSession(record: SessionSyncRecord)
    suspend fun session(id: String): SessionSyncRecord?
    suspend fun allSessions(): List<SessionSyncRecord>
    suspend fun upsertSettings(record: SettingsSyncRecord)
    suspend fun settings(): SettingsSyncRecord?
    suspend fun enqueue(entry: OutboxEntry)
    suspend fun pending(nowEpochMs: Long): List<OutboxEntry>
    suspend fun removeOutbox(id: String)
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

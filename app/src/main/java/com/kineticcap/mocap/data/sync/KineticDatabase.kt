package com.kineticcap.mocap.data.sync

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "sync_sessions")
data class SessionRow(
    @PrimaryKey val id: String,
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
    val deleted: Boolean,
    val trialId: String? = null,
    val reconstruction: String = "Monocular",
    val qcStatus: String = "PASS",
    val qcReasons: String = ""
)

@Entity(tableName = "sync_settings")
data class SettingsRow(
    @PrimaryKey val id: Int = 1,
    val settingsJson: String,
    val updatedAtEpochMs: Long
)

@Entity(tableName = "sync_owner")
data class OwnerRow(
    @PrimaryKey val id: Int = 1,
    val uid: String
)

@Entity(tableName = "sync_outbox")
data class OutboxRow(
    @PrimaryKey val id: String,
    val kind: String,
    val entityId: String,
    val payloadJson: String,
    val enqueuedAtEpochMs: Long,
    val attemptCount: Int,
    val nextAttemptAtEpochMs: Long,
    val ownerUid: String = ""
)

@Dao
interface AccountDao {
    @Query("SELECT uid FROM sync_owner WHERE id = 1")
    suspend fun ownerUid(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setOwner(row: OwnerRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(row: SessionRow)

    @Query("SELECT * FROM sync_sessions WHERE id = :id")
    suspend fun session(id: String): SessionRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(row: SettingsRow)

    @Query("SELECT * FROM sync_settings WHERE id = 1")
    suspend fun settings(): SettingsRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(row: OutboxRow)

    @Query(
        "SELECT * FROM sync_outbox WHERE nextAttemptAtEpochMs <= :now AND ownerUid = :owner " +
            "AND attemptCount < :maxAttempts ORDER BY enqueuedAtEpochMs ASC, id ASC"
    )
    suspend fun pending(now: Long, owner: String, maxAttempts: Int): List<OutboxRow>

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE ownerUid = :owner AND attemptCount < :maxAttempts")
    suspend fun pendingCount(owner: String, maxAttempts: Int): Int

    /** Compare-and-delete: a row replaced during the send keeps its new payload. */
    @Query("DELETE FROM sync_outbox WHERE id = :id AND payloadJson = :sentPayload")
    suspend fun removeIfUnchanged(id: String, sentPayload: String)

    @Query("UPDATE sync_outbox SET attemptCount = :attemptCount, nextAttemptAtEpochMs = :nextAt WHERE id = :id")
    suspend fun reschedule(id: String, attemptCount: Int, nextAt: Long)
}

@Database(
    entities = [SessionRow::class, SettingsRow::class, OwnerRow::class, OutboxRow::class],
    version = 4,
    exportSchema = true
)
abstract class KineticDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao

    companion object {
        @Volatile private var instance: KineticDatabase? = null

        fun get(context: Context): KineticDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KineticDatabase::class.java,
                    "kinetic_account.db"
                ).addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    // Only the first public schema has no migration. Every later version must ship one,
                    // because a destructive fallback would drop the upload queue.
                    .fallbackToDestructiveMigrationFrom(true, 1)
                    .build().also { instance = it }
            }
        }
    }
}

class RoomAccountStore(private val dao: AccountDao) : AccountStore {
    override suspend fun ownerUid(): String = dao.ownerUid().orEmpty()

    override suspend fun setOwnerUid(uid: String) {
        dao.setOwner(OwnerRow(uid = uid))
    }

    override suspend fun upsertSession(record: SessionSyncRecord) {
        dao.upsertSession(
            SessionRow(
                id = record.id,
                title = record.title,
                activityTag = record.activityTag,
                createdAtEpochMs = record.createdAtEpochMs,
                durationMs = record.durationMs,
                fps = record.fps,
                frameCount = record.frameCount,
                modelName = record.modelName,
                peakKneeFlexionRight = record.peakKneeFlexionRight,
                peakKneeFlexionLeft = record.peakKneeFlexionLeft,
                updatedAtEpochMs = record.updatedAtEpochMs,
                deleted = record.deleted,
                trialId = record.trialId,
                reconstruction = record.reconstruction,
                qcStatus = record.qcStatus,
                qcReasons = reasonsToText(record.qcReasons)
            )
        )
    }

    override suspend fun session(id: String): SessionSyncRecord? = dao.session(id)?.toRecord()

    override suspend fun upsertSettings(record: SettingsSyncRecord) {
        dao.upsertSettings(SettingsRow(settingsJson = record.settingsJson, updatedAtEpochMs = record.updatedAtEpochMs))
    }

    override suspend fun settings(): SettingsSyncRecord? {
        val row = dao.settings() ?: return null
        return SettingsSyncRecord(row.settingsJson, row.updatedAtEpochMs)
    }

    override suspend fun enqueue(entry: OutboxEntry) {
        dao.enqueue(
            OutboxRow(
                id = entry.id,
                kind = entry.kind,
                entityId = entry.entityId,
                payloadJson = entry.payloadJson,
                enqueuedAtEpochMs = entry.enqueuedAtEpochMs,
                attemptCount = entry.attemptCount,
                nextAttemptAtEpochMs = entry.nextAttemptAtEpochMs,
                ownerUid = entry.ownerUid
            )
        )
    }

    override suspend fun pending(nowEpochMs: Long, maxAttempts: Int): List<OutboxEntry> =
        dao.pending(nowEpochMs, ownerUid(), maxAttempts).map { it.toEntry() }

    override suspend fun pendingCount(maxAttempts: Int): Int = dao.pendingCount(ownerUid(), maxAttempts)

    override suspend fun removeOutboxIfUnchanged(id: String, sentPayloadJson: String) {
        dao.removeIfUnchanged(id, sentPayloadJson)
    }

    override suspend fun reschedule(id: String, attemptCount: Int, nextAttemptAtEpochMs: Long) {
        dao.reschedule(id, attemptCount, nextAttemptAtEpochMs)
    }
}

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sync_outbox ADD COLUMN ownerUid TEXT NOT NULL DEFAULT ''")
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sync_sessions ADD COLUMN qcStatus TEXT NOT NULL DEFAULT 'PASS'")
        db.execSQL("ALTER TABLE sync_sessions ADD COLUMN qcReasons TEXT NOT NULL DEFAULT ''")
    }
}

private fun SessionRow.toRecord() = SessionSyncRecord(
    id, title, activityTag, createdAtEpochMs, durationMs, fps, frameCount, modelName,
    peakKneeFlexionRight, peakKneeFlexionLeft, updatedAtEpochMs, deleted, trialId, reconstruction,
    qcStatus, reasonsFromText(qcReasons)
)

private fun OutboxRow.toEntry() = OutboxEntry(
    id, kind, entityId, payloadJson, enqueuedAtEpochMs, attemptCount, nextAttemptAtEpochMs, ownerUid
)

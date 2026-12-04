package com.kineticcap.mocap

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kineticcap.mocap.data.SessionRepository
import com.kineticcap.mocap.data.sync.KineticDatabase
import com.kineticcap.mocap.data.sync.OutboxDrainer
import com.kineticcap.mocap.data.sync.RoomAccountStore
import com.kineticcap.mocap.data.sync.SessionSyncRecord
import com.kineticcap.mocap.data.sync.SettingsSyncRecord
import com.kineticcap.mocap.data.sync.SyncBackoff
import com.kineticcap.mocap.data.sync.SyncPhase
import com.kineticcap.mocap.data.sync.syncPhase
import com.kineticcap.mocap.data.sync.syncStatusLabel
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.SessionSummaryMetrics
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AccountSyncTest {

    @Test
    fun offlineWriteStaysInRoomAndTheOutboxThenDrainsInOrder() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val drainer = OutboxDrainer(store)
        val first = sample("a", "Squat", 1_000L)
        val second = sample("b", "Walk", 2_000L)
        drainer.rememberSession(first)
        drainer.rememberSession(second)

        assertEquals("Squat", store.session("a")?.title)
        val held = drainer.drain(nowEpochMs = 2_000L, online = false) { true }
        assertEquals(0, held.sentIds.size)
        assertEquals(2, held.waiting)

        val sent = ArrayList<String>()
        val drained = drainer.drain(nowEpochMs = 2_000L, online = true) { entry ->
            sent += entry.entityId
            true
        }
        assertEquals(listOf("a", "b"), sent)
        assertEquals(2, drained.sentIds.size)
        assertEquals(0, drained.waiting)

        drainer.applyRemote(
            ownerUid = "user-a",
            sessions = listOf(first.copy(title = "Squat from the other phone", updatedAtEpochMs = 5_000L)),
            settings = SettingsSyncRecord("""{"model":"lite"}""", 5_000L)
        )
        assertEquals("Squat from the other phone", store.session("a")?.title)
        assertEquals("""{"model":"lite"}""", store.settings()?.settingsJson)
        db.close()
    }

    @Test
    fun aFailedSendWaitsInsteadOfLooping() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val drainer = OutboxDrainer(RoomAccountStore(db.accountDao()))
        drainer.rememberSession(sample("c", "Lunge", 10_000L))
        val first = drainer.drain(10_000L, online = true) { false }
        assertEquals(1, first.waiting)
        val immediate = drainer.drain(10_000L, online = true) { true }
        assertTrue(immediate.sentIds.isEmpty())
        val later = drainer.drain(10_000L + SyncBackoff.delayMs(1), online = true) { true }
        assertEquals(1, later.sentIds.size)
        db.close()
    }

    @Test
    fun anotherAccountDoesNotSendTheFirstAccountsQueue() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val drainer = OutboxDrainer(store)
        store.setOwnerUid("user-a")
        drainer.rememberSession(sample("a", "Squat", 1_000L))
        store.setOwnerUid("user-b")
        val drained = drainer.drain(2_000L, online = true) { true }
        assertEquals(0, drained.sentIds.size)
        assertEquals(0, drained.waiting)
        store.setOwnerUid("user-a")
        val sent = drainer.drain(2_000L, online = true) { true }
        assertEquals(1, sent.sentIds.size)
        db.close()
    }

    @Test
    fun aLocalOnlyTakeIsNotUploadedWhenTheListReloads() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        File(context.filesDir, "sessions").deleteRecursively()
        val db = Room.inMemoryDatabaseBuilder(context, KineticDatabase::class.java)
            .allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val repo = SessionRepository(context, store)
        val guest = CaptureSession(
            id = "guest-stays-local",
            title = "Guest",
            activityTag = "Squat",
            createdAtEpochMs = 3_000L,
            durationMs = 1_000L,
            fps = 30f,
            frameCount = 10,
            modelName = "MediaPipe Pose Lite",
            calibration = CalibrationProfile(),
            summaryMetrics = SessionSummaryMetrics()
        )
        repo.saveSession(guest, enqueueCloudSync = false)
        repo.listSessions()
        assertNull(store.session("guest-stays-local"))
        db.close()
    }

    @Test
    fun statusLabelsDistinguishQueuedSyncingAndSynced() {
        val queued = syncStatusLabel(syncPhase(true, true, pending = 2, syncing = false))
        val syncing = syncStatusLabel(syncPhase(true, true, pending = 2, syncing = true))
        val synced = syncStatusLabel(syncPhase(true, true, pending = 0, syncing = false))
        assertEquals(SyncPhase.OfflineQueued, syncPhase(true, true, 2, false))
        assertEquals(SyncPhase.Syncing, syncPhase(true, true, 2, true))
        assertEquals(SyncPhase.Synced, syncPhase(true, true, 0, false))
        assertTrue(queued != syncing && syncing != synced)
        assertFalse(SyncBackoff.runsCameraOrPose)
        assertTrue(SyncBackoff.delayMs(3) > SyncBackoff.delayMs(1))
    }

    @Test
    fun rulesAllowOnlyThePathOwner() {
        val rules = repoFile("firebase/firestore.rules").readText()
        assertTrue(rules.contains("request.auth != null && request.auth.uid == userId"))
        assertFalse(rules.contains("allow read, write: if true"))
    }

    @Test
    fun guideExplainsSignInOfflineAndTheSecondDevice() {
        val text = TutorialCatalog.steps.joinToString("\n") { it.title + " " + it.body + " " + it.actionHint }
        assertTrue(text.contains("sign in with email"))
        assertTrue(text.contains("The app works offline"))
        assertTrue(text.contains("another device signed into the same account sees the sessions"))
        assertTrue(text.contains("QR code"))
    }

    @Test
    fun twoPhoneDltMetadataSyncsViaOutboxWhileGuestBackupStaysLocalOnly() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = SessionRepository(context, store)

        val sharedTrialId = "770e8400-e29b-41d4-a716-446655440000"
        val guestLocalTake = CaptureSession(
            id = "guest-local-monocular",
            title = "Deep Squat (guest view)",
            activityTag = "Deep Squat",
            createdAtEpochMs = 2_000L,
            durationMs = 1_500L,
            fps = 30f,
            frameCount = 45,
            modelName = "MediaPipe Pose Lite",
            calibration = CalibrationProfile(),
            summaryMetrics = SessionSummaryMetrics(peakKneeFlexionRight = 82f, peakKneeFlexionLeft = 80f),
            reconstruction = com.kineticcap.mocap.domain.model.Reconstruction.Monocular,
            trialId = sharedTrialId
        )
        repo.saveSession(guestLocalTake, enqueueCloudSync = false)
        assertTrue(File(context.filesDir, "sessions/guest-local-monocular.json").exists())
        assertNull("Guest monocular take must not enqueue duplicate cloud row", store.session("guest-local-monocular"))

        val hub3dSession = guestLocalTake.copy(
            id = sharedTrialId,
            title = "Deep Squat (3D Triangulated)",
            modelName = "Two-phone DLT",
            reconstruction = com.kineticcap.mocap.domain.model.Reconstruction.TwoPhoneDlt
        )
        repo.saveSession(hub3dSession, enqueueCloudSync = true)
        val syncedRow = store.session(sharedTrialId)
        assertNotNull(syncedRow)
        assertEquals("TwoPhoneDlt", syncedRow?.reconstruction)
        assertEquals(sharedTrialId, syncedRow?.trialId)
        db.close()
    }

    @Test
    fun remotePayloadUpdatesRoomAndTheSessionFileTheListReads() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = SessionRepository(context, store)
        val record = sample("phone-b", "Squat from the other phone", 8_000L).copy(
            peakKneeFlexionRight = 91.5f,
            peakKneeFlexionLeft = 88.5f
        )
        repo.applyCloudPayloads(
            ownerUid = "user-a",
            sessionPayloads = listOf(syncJson.encodeToString(record)),
            settingsPayload = syncJson.encodeToString(
                SettingsSyncRecord(syncJson.encodeToString(PipelineSettings(useFrontCamera = true)), 8_000L)
            )
        )
        val row = store.session("phone-b")
        assertEquals("Squat from the other phone", row?.title)
        assertEquals(91.5, (row?.peakKneeFlexionRight ?: -1f).toDouble(), 0.01)
        // Metadata from another phone lands in the session header the list reads; no frames file is written.
        assertTrue(repo.listSessions().any { it.id == "phone-b" && it.title == "Squat from the other phone" })
        assertFalse(File(context.filesDir, "sessions/phone-b.json").exists())
        val settings = syncJson.decodeFromString<PipelineSettings>(
            File(context.filesDir, "config/pipeline_settings.json").readText()
        )
        assertTrue(settings.useFrontCamera)

        repo.applyCloudPayloads(
            "user-a",
            listOf(syncJson.encodeToString(record.copy(title = "Old title", updatedAtEpochMs = 1L))),
            null
        )
        assertEquals("Squat from the other phone", store.session("phone-b")?.title)

        repo.applyCloudPayloads(
            "",
            listOf(syncJson.encodeToString(sample("hidden", "Hidden squat", 9_000L))),
            null
        )
        assertNull(store.session("hidden"))

        repo.applyCloudPayloads(
            "user-a",
            listOf(syncJson.encodeToString(record.copy(deleted = true, updatedAtEpochMs = 9_000L))),
            null
        )
        val trashed = File(context.filesDir, "sessions/deleted").listFiles()?.firstOrNull { it.name.startsWith("phone-b.") }
        assertNotNull(trashed)
        assertTrue(trashed!!.readText().contains("Squat from the other phone"))
        assertFalse(repo.listSessions().any { it.id == "phone-b" })
        db.close()
    }

    @Test
    fun anExistingSessionFileIsQueuedIntoRoomOnce() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KineticDatabase::class.java
        ).allowMainThreadQueries().build()
        val store = RoomAccountStore(db.accountDao())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "sessions").apply { mkdirs() }
        val session = CaptureSession(
            id = "legacy-file",
            title = "Legacy squat",
            activityTag = "Deep Squat",
            createdAtEpochMs = 1_000L,
            durationMs = 1_000L,
            fps = 30f,
            frameCount = 1,
            modelName = "MediaPipe Pose Lite",
            calibration = CalibrationProfile(),
            summaryMetrics = SessionSummaryMetrics(peakKneeFlexionRight = 40f, peakKneeFlexionLeft = 41f)
        )
        File(dir, "legacy-file.json").writeText(syncJson.encodeToString(session))
        val repo = SessionRepository(context, store)
        val loaded = repo.listSessions()
        assertTrue(loaded.any { it.id == "legacy-file" && it.title == "Legacy squat" })
        assertEquals("Legacy squat", store.session("legacy-file")?.title)
        val before = store.pending(Long.MAX_VALUE).size
        repo.listSessions()
        assertEquals(before, store.pending(Long.MAX_VALUE).size)
        db.close()
    }

    private val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun sample(id: String, title: String, at: Long) = SessionSyncRecord(
        id = id,
        title = title,
        activityTag = title,
        createdAtEpochMs = at,
        durationMs = 1000L,
        fps = 30f,
        frameCount = 30,
        modelName = "MediaPipe Pose Lite",
        peakKneeFlexionRight = 90f,
        peakKneeFlexionLeft = 88f,
        updatedAtEpochMs = at
    )

    private fun repoFile(path: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var left = 6
        while (left > 0 && dir.parentFile != null) {
            val candidate = File(dir, path)
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: dir
            left -= 1
        }
        throw AssertionError("missing $path")
    }
}

package com.kineticcap.mocap

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kineticcap.mocap.data.sync.FirebaseSyncGateway
import com.kineticcap.mocap.data.sync.KineticDatabase
import com.kineticcap.mocap.data.sync.OutboxDrainer
import com.kineticcap.mocap.data.sync.RoomAccountStore
import com.kineticcap.mocap.data.sync.SessionSyncRecord
import com.kineticcap.mocap.data.sync.SettingsSyncRecord
import com.kineticcap.mocap.data.sync.SyncBackoff
import com.kineticcap.mocap.data.sync.SyncPhase
import com.kineticcap.mocap.data.sync.syncPhase
import com.kineticcap.mocap.data.sync.syncStatusLabel
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val text = TutorialCatalog.steps.joinToString("\n") { it.title + " " + it.body }
        assertTrue(text.contains("sign in with email"))
        assertTrue(text.contains("The app works offline"))
        assertTrue(text.contains("another device signed into the same account sees the sessions"))
    }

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

package com.kineticcap.mocap.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kineticcap.mocap.data.SessionRepository
import java.util.concurrent.TimeUnit

/**
 * Deferred sync. This worker does not open the camera and does not load a pose model.
 * WorkManager waits for a network and backs off after a failure.
 */
class AccountSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (SyncBackoff.runsCameraOrPose) return Result.failure()
        val gateway = FirebaseSyncGateway(applicationContext)
        val uid = gateway.uid()
        if (!gateway.configured() || uid == null) return Result.success()
        val repository = SessionRepository(applicationContext)
        if (gateway.online()) {
            val snap = gateway.pull(uid)
            repository.applyCloudPayloads(uid, snap.sessionPayloads, snap.settingsPayload)
        }
        val report = repository.drainCloud(gateway.online())
        return if (report.waiting > 0) Result.retry() else Result.success()
    }

    companion object {
        fun ensure(context: Context) {
            val request = PeriodicWorkRequestBuilder<AccountSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SyncBackoff.delayMs(1), TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "kinetic-account-sync",
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

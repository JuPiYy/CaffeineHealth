package com.uc.caffeine.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Periodic background sync. Retries transient failures; stops for good on auth errors. */
class SyncWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val engine = SyncEngine.create(applicationContext)
        val config = SyncConfigStore(applicationContext)
        if (!engine.isLoggedIn() || config.serverUrl.isBlank() || !config.autoSyncEnabled) {
            return Result.success()
        }
        return try {
            engine.syncNow()
            Result.success()
        } catch (e: SyncException) {
            when (e.kind) {
                SyncError.AUTH, SyncError.NOT_LOGGED_IN -> {
                    engine.handleAuthFailure()
                    Result.failure()
                }
                SyncError.INVALID_URL, SyncError.INVALID_RESPONSE -> Result.failure()
                else -> Result.retry()
            }
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

package com.example.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.PrivateLinkApp
import java.util.concurrent.TimeUnit

/**
 * Battery-efficient WorkManager task for Normal Mode.
 * Performs lightweight signaling server wake-up health checks and attempts to connect
 * if configured — never claims guaranteed real-time background delivery.
 */
class PendingRetryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? PrivateLinkApp ?: return Result.failure()
        val repo = app.container.repository
        repo.checkSignalingHealth(maxAttempts = 2)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "privatelink_periodic_health_check"

        fun schedule(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = PeriodicWorkRequestBuilder<PendingRetryWorker>(30, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

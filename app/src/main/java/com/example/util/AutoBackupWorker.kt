package com.example.util

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class AutoBackupWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return when (val outcome = AutomaticBackupManager.performBackupNow(context, requireEnabled = true)) {
            is AutoBackupOutcome.Success -> {
                AppNotificationManager.notifyBackupSuccess(
                    context,
                    "Automatic backup completed successfully"
                )
                Result.success()
            }
            is AutoBackupOutcome.Disabled -> {
                Result.success()
            }
            is AutoBackupOutcome.MissingFolder -> {
                AppNotificationManager.notifyBackupFailure(
                    context,
                    "Automatic backup failed — please select a backup folder"
                )
                Result.failure()
            }
            is AutoBackupOutcome.IoFailure -> {
                if (runAttemptCount < 3) {
                    Result.retry()
                } else {
                    AppNotificationManager.notifyBackupFailure(
                        context,
                        "Automatic backup failed — ${outcome.reason}"
                    )
                    Result.failure()
                }
            }
        }
    }
}

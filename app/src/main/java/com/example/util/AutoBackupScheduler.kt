package com.example.util

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.AutoBackupPreferencesRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object AutoBackupScheduler {
    private const val WORK_NAME = "auto_backup_work"

    suspend fun scheduleIfReady(context: Context, frequencyHours: Int): Boolean {
        val prefs = AutoBackupPreferencesRepository(context)
        val folderUri = prefs.backupFolderUri.first()
        if (folderUri.isNullOrBlank()) {
            return false
        }
        schedule(context, frequencyHours)
        prefs.setNextScheduledBackup(System.currentTimeMillis() + frequencyHours.coerceAtLeast(1) * 3600_000L)
        return true
    }

    fun schedule(context: Context, frequencyHours: Int) {
        val safeHours = frequencyHours.coerceAtLeast(1).toLong()
        val constraints = Constraints.Builder()
            .setRequiresStorageNotLow(true)
            .build()

        val workRequest = PeriodicWorkRequestBuilder<AutoBackupWorker>(
            safeHours, TimeUnit.HOURS
        )
            .setInitialDelay(safeHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            workRequest
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}

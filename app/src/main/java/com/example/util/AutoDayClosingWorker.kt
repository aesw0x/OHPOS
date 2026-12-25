package com.example.util

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class AutoDayClosingWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ok = DayClosingManager.checkAutomaticRollover(context)
        return if (ok) Result.success() else Result.retry()
    }
}

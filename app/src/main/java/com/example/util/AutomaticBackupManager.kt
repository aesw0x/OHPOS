package com.example.util

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.AutoBackupPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class AutoBackupOutcome {
    object Success : AutoBackupOutcome()
    object Disabled : AutoBackupOutcome()
    object MissingFolder : AutoBackupOutcome()
    data class IoFailure(val reason: String) : AutoBackupOutcome()
}

object AutomaticBackupManager {
    suspend fun performBackupNow(
        context: Context,
        requireEnabled: Boolean = true
    ): AutoBackupOutcome = withContext(Dispatchers.IO) {
        try {
            val prefs = AutoBackupPreferencesRepository(context)
            if (requireEnabled) {
                val isEnabled = prefs.isAutoBackupEnabled.first()
                if (!isEnabled) return@withContext AutoBackupOutcome.Disabled
            }

            val folderUriString = prefs.backupFolderUri.first()
                ?: return@withContext AutoBackupOutcome.MissingFolder

            val folderUri = Uri.parse(folderUriString)
            val folder = DocumentFile.fromTreeUri(context, folderUri)
            if (folder == null || !folder.exists() || !folder.isDirectory || !folder.canWrite()) {
                return@withContext AutoBackupOutcome.IoFailure("Cannot write to the selected backup folder. Please re-select it.")
            }

            val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)
            val filename = "OH_POS_Backup_${dateFormat.format(Date())}.zip"
            val mimeType = "application/zip"

            val newFile = folder.createFile(mimeType, filename)
                ?: return@withContext AutoBackupOutcome.IoFailure("Failed to create backup file.")

            val success = BackupRestoreManager.performBackup(context, newFile.uri)
            if (!success) {
                try {
                    newFile.delete()
                } catch (_: Exception) {
                }
                return@withContext AutoBackupOutcome.IoFailure("Failed to write backup archive.")
            }

            val now = System.currentTimeMillis()
            prefs.setLastSuccessfulBackup(now)
            val freqHours = prefs.backupFrequencyHours.first()
            prefs.setNextScheduledBackup(now + freqHours * 3600_000L)

            val retention = prefs.backupRetention.first()
            if (retention > 0) {
                val files = folder.listFiles().filter {
                    val name = it.name ?: ""
                    name.startsWith("OH_POS_Backup_") && (name.endsWith(".zip") || it.type == "application/zip")
                }
                if (files.size > retention) {
                    val sortedFiles = files.sortedByDescending { it.lastModified() }
                    for (i in retention until sortedFiles.size) {
                        sortedFiles[i].delete()
                    }
                }
            }
            AutoBackupOutcome.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            AutoBackupOutcome.IoFailure(e.message ?: "Unknown backup error")
        }
    }

    suspend fun performAutomaticBackup(context: Context): Boolean {
        return performBackupNow(context, requireEnabled = true) is AutoBackupOutcome.Success
    }
}

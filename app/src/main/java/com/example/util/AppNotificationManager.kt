package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.NotificationPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

object AppNotificationManager {

    private const val CHANNEL_BACKUP_SUCCESS = "backup_success"
    private const val CHANNEL_BACKUP_FAILURE = "backup_failure"
    private const val CHANNEL_PRINTER_FAILURE = "printer_failure"
    private const val CHANNEL_DAY_CLOSING = "day_closing"

    private const val ID_BACKUP_SUCCESS = 1001
    private const val ID_BACKUP_FAILURE = 1002
    private const val ID_PRINTER_FAILURE = 1003
    private const val ID_DAY_CLOSING = 1004

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channels = listOf(
            NotificationChannel(
                CHANNEL_BACKUP_SUCCESS,
                "Backup Complete",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notifications when a backup completes successfully"
            },
            NotificationChannel(
                CHANNEL_BACKUP_FAILURE,
                "Backup Failed",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when a backup fails"
            },
            NotificationChannel(
                CHANNEL_PRINTER_FAILURE,
                "Print Failure",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when a print job fails or the printer is unreachable"
            },
            NotificationChannel(
                CHANNEL_DAY_CLOSING,
                "Daily Closing",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when a business day closes automatically"
            }
        )

        channels.forEach { manager.createNotificationChannel(it) }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun createTargetIntent(context: Context, target: String): PendingIntent {
        val intent = Intent().apply {
            component = ComponentName(context, "com.example.MainActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("extra_notification_target", target)
        }
        return PendingIntent.getActivity(
            context,
            target.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    suspend fun notifyBackupSuccess(context: Context, message: String) {
        val enabled = withContext(Dispatchers.IO) {
            NotificationPreferencesRepository(context).backupSuccessEnabled.first()
        }
        if (!enabled) return

        post(
            context = context,
            channelId = CHANNEL_BACKUP_SUCCESS,
            notificationId = ID_BACKUP_SUCCESS,
            title = "Backup Complete",
            message = message,
            priority = NotificationCompat.PRIORITY_LOW,
            pendingIntent = createTargetIntent(context, "backup_settings")
        )
    }

    suspend fun notifyBackupFailure(context: Context, message: String) {
        val enabled = withContext(Dispatchers.IO) {
            NotificationPreferencesRepository(context).backupFailureEnabled.first()
        }
        if (!enabled) return

        post(
            context = context,
            channelId = CHANNEL_BACKUP_FAILURE,
            notificationId = ID_BACKUP_FAILURE,
            title = "Backup Failed",
            message = message,
            priority = NotificationCompat.PRIORITY_HIGH,
            pendingIntent = createTargetIntent(context, "backup_settings")
        )
    }

    suspend fun notifyPrinterFailure(context: Context, message: String) {
        val enabled = withContext(Dispatchers.IO) {
            NotificationPreferencesRepository(context).printerFailureEnabled.first()
        }
        if (!enabled) return

        post(
            context = context,
            channelId = CHANNEL_PRINTER_FAILURE,
            notificationId = ID_PRINTER_FAILURE,
            title = "Print Failed",
            message = message,
            priority = NotificationCompat.PRIORITY_HIGH,
            pendingIntent = createTargetIntent(context, "printer_settings")
        )
    }

    fun notifyDayClosed(context: Context, message: String, pdfUriStr: String?) {
        val pendingIntent = if (!pdfUriStr.isNullOrBlank()) {
            try {
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(pdfUriStr), "application/pdf")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
                }
                if (viewIntent.resolveActivity(context.packageManager) != null) {
                    PendingIntent.getActivity(
                        context,
                        ID_DAY_CLOSING,
                        viewIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                } else {
                    createTargetIntent(context, "day_closing")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                createTargetIntent(context, "day_closing")
            }
        } else {
            createTargetIntent(context, "day_closing")
        }

        post(
            context = context,
            channelId = CHANNEL_DAY_CLOSING,
            notificationId = ID_DAY_CLOSING,
            title = "Day Closed",
            message = message,
            priority = NotificationCompat.PRIORITY_DEFAULT,
            pendingIntent = pendingIntent
        )
    }

    private fun post(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        message: String,
        priority: Int,
        pendingIntent: PendingIntent? = null
    ) {
        createChannels(context)
        if (!hasNotificationPermission(context)) return

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(priority)
            .setAutoCancel(true)

        pendingIntent?.let {
            builder.setContentIntent(it)
        }

        val notification = builder.build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }
}

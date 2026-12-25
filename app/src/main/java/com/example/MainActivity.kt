package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import com.example.data.AppDatabase
import com.example.ui.screens.MainScreen
import com.example.ui.theme.AppDesignSystem
import com.example.util.AppNotificationManager
import com.example.util.PrinterStatusMonitor

@androidx.compose.material3.ExperimentalMaterial3Api
class MainActivity : FragmentActivity() {

    companion object {
        const val EXTRA_NOTIFICATION_TARGET = "extra_notification_target"
    }

    private val notificationTarget = mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled via system state */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        AppNotificationManager.createChannels(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !AppNotificationManager.hasNotificationPermission(this)
        ) {
            val prefs = getSharedPreferences("ohpos_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notification_permission", false)) {
                prefs.edit().putBoolean("asked_notification_permission", true).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (savedInstanceState == null) {
            intent?.getStringExtra(EXTRA_NOTIFICATION_TARGET)?.let {
                notificationTarget.value = it
                intent?.removeExtra(EXTRA_NOTIFICATION_TARGET)
            }
        }

        enableEdgeToEdge()
        setContent {
            AppDesignSystem {
                MainScreen(
                    notificationTarget = notificationTarget.value,
                    onNotificationTargetConsumed = { notificationTarget.value = null }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        PrinterStatusMonitor.startMonitoring(
            applicationContext,
            AppDatabase.getDatabase(applicationContext)
        )
    }

    override fun onStop() {
        super.onStop()
        PrinterStatusMonitor.stopMonitoring()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_NOTIFICATION_TARGET)?.let {
            notificationTarget.value = it
            intent.removeExtra(EXTRA_NOTIFICATION_TARGET)
        }
        setIntent(intent)
    }
}

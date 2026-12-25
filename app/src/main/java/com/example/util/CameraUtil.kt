package com.example.util

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object CameraUtil {
    fun createImageUri(context: Context): Uri {
        val file = File(context.cacheDir, "menu_scan_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun cleanupScanFiles(context: Context, uris: List<Uri> = emptyList()) {
        for (uri in uris) {
            val fileName = uri.lastPathSegment ?: continue
            if (fileName.startsWith("menu_scan_") && fileName.endsWith(".jpg")) {
                File(context.cacheDir, fileName).delete()
            }
        }
        if (uris.isEmpty()) {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("menu_scan_") && file.name.endsWith(".jpg")) {
                    file.delete()
                }
            }
        }
    }
}

# Add project specific ProGuard rules here.
# Preserve Gson-serialized backup/restore models and Room entities.
-keep class com.example.util.BackupManifest { *; }
-keep class com.example.data.RestaurantProfile { *; }
-keep class com.example.data.MenuItem { *; }
-keep class com.example.data.Bill { *; }
-keep class com.example.data.BillItem { *; }
-keep class com.example.data.SavedPrinter { *; }
-keep class com.example.data.DailyClosure { *; }
-keepattributes Signature
-keepattributes *Annotation*

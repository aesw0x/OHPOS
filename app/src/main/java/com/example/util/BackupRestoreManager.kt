package com.example.util

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import com.example.data.*
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupManifest(
    val app: String = "OH POS",
    val backupVersion: Int = 2,
    val appVersion: String,
    val created: String,
    val restaurantName: String,
    val device: String,
    val androidVersion: String,
    val menuItems: Int,
    val categories: Int,
    val orders: Int
)

object BackupRestoreManager {
    private const val CURRENT_BACKUP_VERSION = 2
    private const val MAX_ENTRY_BYTES = 50 * 1024 * 1024
    private const val MAX_LOGO_BYTES = 15 * 1024 * 1024

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val compactGson: Gson = Gson()

    private val printerIntKeys = setOf("paper_size")

    private class LimitedNonClosingInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long
    ) : InputStream() {
        private var totalRead = 0L

        override fun read(): Int {
            val byteRead = delegate.read()
            if (byteRead != -1) {
                totalRead++
                if (totalRead > maxBytes) {
                    throw IllegalStateException("Backup entry exceeds maximum allowed size.")
                }
            }
            return byteRead
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = delegate.read(b, off, len)
            if (count > 0) {
                totalRead += count
                if (totalRead > maxBytes) {
                    throw IllegalStateException("Backup entry exceeds maximum allowed size.")
                }
            }
            return count
        }

        override fun close() {
            // Keep underlying ZipInputStream open until zip.closeEntry() is called.
        }
    }

    private fun parseOrdersJson(input: InputStream): Pair<List<Bill>, List<BillItem>> {
        val bills = mutableListOf<Bill>()
        val billItems = mutableListOf<BillItem>()
        val reader = JsonReader(InputStreamReader(LimitedNonClosingInputStream(input, MAX_ENTRY_BYTES.toLong()), Charsets.UTF_8))
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "bills" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val raw = gson.fromJson<Bill>(reader, Bill::class.java)
                            bills.add(sanitizeBill(raw))
                        }
                        reader.endArray()
                    }
                }
                "billItems" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val raw = gson.fromJson<BillItem>(reader, BillItem::class.java)
                            billItems.add(sanitizeBillItem(raw))
                        }
                        reader.endArray()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return bills to billItems
    }

    private fun readLimitedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Backup entry exceeds maximum allowed size.")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    suspend fun performBackup(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val db = AppDatabase.getDatabase(context)
            var menuItems: List<MenuItem> = emptyList()
            var bills: List<Bill> = emptyList()
            var billItems: List<BillItem> = emptyList()
            var restaurantProfile: RestaurantProfile? = null
            var printers: List<SavedPrinter> = emptyList()
            var dailyClosures: List<DailyClosure> = emptyList()

            db.withTransaction {
                menuItems = db.menuDao().getAllMenuItemsSync()
                bills = db.billDao().getBillsSync()
                billItems = db.billDao().getAllBillItemsSync()
                restaurantProfile = db.restaurantProfileDao().getProfileSync()
                printers = db.printerDao().getAllPrintersSync()
                dailyClosures = db.dailyClosureDao().getAllClosuresSync()
            }

            val categories = menuItems.map { it.category }.distinct()

            val printerPrefsMap = context.printerSettingsDataStore.data.first().asMap().mapKeys { it.key.name }
            val gstPrefsMap = context.gstDataStore.data.first().asMap().mapKeys { it.key.name }
            val appearancePrefsMap = context.appearanceSettingsDataStore.data.first().asMap().mapKeys { it.key.name }
            val dailyClosingPrefsMap = context.dailyClosingDataStore.data.first().asMap()
                .mapKeys { it.key.name }
                .filterKeys { it != "export_folder_uri" }
            val autoBackupPrefsMap = context.autoBackupDataStore.data.first().asMap()
                .mapKeys { it.key.name }
                .filterKeys { it == "backup_frequency_hours" || it == "backup_retention" }
            val invoiceNumberPrefsMap = context.invoiceNumberDataStore.data.first().asMap()
                .mapKeys { it.key.name }

            val manifest = BackupManifest(
                backupVersion = CURRENT_BACKUP_VERSION,
                appVersion = com.example.BuildConfig.VERSION_NAME,
                created = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()),
                restaurantName = restaurantProfile?.name ?: "Unknown",
                device = Build.MODEL,
                androidVersion = Build.VERSION.RELEASE,
                menuItems = menuItems.size,
                categories = categories.size,
                orders = bills.size
            )

            val os = context.contentResolver.openOutputStream(uri, "wt")
                ?: return@withContext false

            os.use { outStream ->
                ZipOutputStream(outStream).use { zip ->
                    fun writeJsonToZip(filename: String, obj: Any) {
                        zip.putNextEntry(ZipEntry(filename))
                        val writer = OutputStreamWriter(zip, Charsets.UTF_8)
                        gson.toJson(obj, writer)
                        writer.flush()
                        zip.closeEntry()
                    }

                    writeJsonToZip("manifest.json", manifest)
                    writeJsonToZip("restaurant.json", restaurantProfile ?: RestaurantProfile())
                    writeJsonToZip("menu.json", menuItems)
                    writeJsonToZip("categories.json", categories)

                    zip.putNextEntry(ZipEntry("orders.json"))
                    val ordersWriter = JsonWriter(OutputStreamWriter(zip, Charsets.UTF_8))
                    ordersWriter.beginObject()
                    ordersWriter.name("bills")
                    ordersWriter.beginArray()
                    for (bill in bills) {
                        compactGson.toJson(bill, Bill::class.java, ordersWriter)
                    }
                    ordersWriter.endArray()
                    ordersWriter.name("billItems")
                    ordersWriter.beginArray()
                    for (item in billItems) {
                        compactGson.toJson(item, BillItem::class.java, ordersWriter)
                    }
                    ordersWriter.endArray()
                    ordersWriter.endObject()
                    ordersWriter.flush()
                    zip.closeEntry()

                    writeJsonToZip("daily_closures.json", dailyClosures)
                    writeJsonToZip("settings.json", printerPrefsMap)
                    writeJsonToZip("gst_settings.json", gstPrefsMap)
                    writeJsonToZip("appearance_settings.json", appearancePrefsMap)
                    writeJsonToZip("daily_closing_settings.json", dailyClosingPrefsMap)
                    writeJsonToZip("auto_backup_settings.json", autoBackupPrefsMap)
                    writeJsonToZip("invoice_number_settings.json", invoiceNumberPrefsMap)

                    val logoUriStr = restaurantProfile?.logoUri
                    if (!logoUriStr.isNullOrBlank() && logoUriStr.startsWith("file://")) {
                        val logoPath = Uri.parse(logoUriStr).path
                        val logoFile = logoPath?.let { File(it) }
                        if (logoFile != null && logoFile.exists() && logoFile.length() <= MAX_LOGO_BYTES) {
                            zip.putNextEntry(ZipEntry("logo.jpg"))
                            FileInputStream(logoFile).use { fis ->
                                fis.copyTo(zip)
                            }
                            zip.closeEntry()
                        }
                    }

                    writeJsonToZip("printers.json", printers)
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun inspectBackup(context: Context, uri: Uri): Result<BackupManifest> = withContext(Dispatchers.IO) {
        try {
            var manifest: BackupManifest? = null
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(Exception("Unable to open backup file."))

            inputStream.use { stream ->
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (entry.name == "manifest.json") {
                            val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                            manifest = gson.fromJson(jsonStr, BackupManifest::class.java)
                            zip.closeEntry()
                            break
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            val m = manifest
            if (m != null && m.app == "OH POS" && m.backupVersion in 1..CURRENT_BACKUP_VERSION) {
                Result.success(m)
            } else if (m != null && m.backupVersion > CURRENT_BACKUP_VERSION) {
                Result.failure(Exception("Backup was created with a newer version of OH POS (v${m.backupVersion}). Please update the app."))
            } else {
                Result.failure(Exception("Invalid backup file: manifest missing or incorrect app."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeBill(raw: Bill): Bill {
        val normalizedState = when ((raw.state as String?)?.uppercase(Locale.US)) {
            "CANCELLED", "PENDING_DELETION" -> "CANCELLED"
            else -> if (raw.isDeleted) "CANCELLED" else "ACTIVE"
        }
        return Bill(
            id = raw.id,
            timestamp = raw.timestamp,
            totalAmount = if (raw.totalAmount.isFinite()) raw.totalAmount else 0.0,
            totalItems = raw.totalItems,
            orderMode = (raw.orderMode as String?) ?: "Restaurant",
            printStatus = (raw.printStatus as String?) ?: "SAVED",
            isDeleted = normalizedState == "CANCELLED",
            state = normalizedState,
            paymentMethod = (raw.paymentMethod as String?) ?: "CASH",
            gstAmount = if (raw.gstAmount.isFinite()) raw.gstAmount else 0.0,
            discountAmount = if (raw.discountAmount.isFinite()) raw.discountAmount else 0.0,
            gstRatePercent = when {
                !raw.gstRatePercent.isFinite() -> if (raw.gstAmount > 0.0) 5.0 else 0.0
                raw.gstRatePercent <= 0.0 && raw.gstAmount > 0.0 -> 5.0
                else -> raw.gstRatePercent.coerceIn(0.0, 100.0)
            },
            isGstInclusive = raw.isGstInclusive,
            invoiceNumber = ((raw.invoiceNumber as String?)?.takeIf { it.isNotBlank() }) ?: raw.id.toString()
        )
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeBillItem(raw: BillItem): BillItem {
        return BillItem(
            id = raw.id,
            billId = raw.billId,
            menuItemId = raw.menuItemId,
            menuItemName = (raw.menuItemName as String?) ?: "Item",
            menuItemCategory = (raw.menuItemCategory as String?) ?: "Uncategorized",
            quantity = raw.quantity,
            price = if (raw.price.isFinite()) raw.price else 0.0
        )
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeMenuItem(raw: MenuItem): MenuItem {
        return MenuItem(
            id = raw.id,
            name = (raw.name as String?) ?: "Item",
            price = if (raw.price.isFinite()) raw.price else 0.0,
            deliveryPrice = raw.deliveryPrice?.takeIf { it.isFinite() },
            category = (raw.category as String?) ?: "Uncategorized",
            description = (raw.description as String?) ?: "",
            imageUrl = (raw.imageUrl as String?) ?: "",
            isActive = raw.isActive
        )
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizePrinter(raw: SavedPrinter): SavedPrinter {
        return SavedPrinter(
            id = raw.id,
            name = (raw.name as String?) ?: "Printer",
            type = (raw.type as String?) ?: "WIFI",
            address = (raw.address as String?) ?: "",
            isDefault = raw.isDefault,
            paperWidth = if (raw.paperWidth == 58 || raw.paperWidth == 80) raw.paperWidth else 58
        )
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeProfile(raw: RestaurantProfile, restoredLogoUri: String?): RestaurantProfile {
        return RestaurantProfile(
            id = if (raw.id > 0) raw.id else 1,
            name = (raw.name as String?) ?: "",
            businessType = (raw.businessType as String?) ?: "",
            phone = (raw.phone as String?) ?: "",
            email = (raw.email as String?) ?: "",
            address = (raw.address as String?) ?: "",
            gstNumber = (raw.gstNumber as String?) ?: "",
            openingTime = (raw.openingTime as String?) ?: "",
            closingTime = (raw.closingTime as String?) ?: "",
            logoUri = restoredLogoUri ?: raw.logoUri
        )
    }

    suspend fun executeRestore(context: Context, uri: Uri): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            var manifest: BackupManifest? = null
            var restaurant: RestaurantProfile? = null
            var menuItems: List<MenuItem>? = null
            var hasOrdersPayload = false
            var restoredBillsList: List<Bill> = emptyList()
            var restoredBillItemsList: List<BillItem> = emptyList()
            var dailyClosures: List<DailyClosure>? = null
            var settingsData: Map<String, Any>? = null
            var gstSettingsData: Map<String, Any>? = null
            var appearanceSettingsData: Map<String, Any>? = null
            var dailyClosingSettingsData: Map<String, Any>? = null
            var autoBackupSettingsData: Map<String, Any>? = null
            var invoiceNumberSettingsData: Map<String, Any>? = null
            var printers: List<SavedPrinter>? = null
            var logoBytes: ByteArray? = null

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(Exception("Cannot read selected backup file."))

            inputStream.use { stream ->
                ZipInputStream(stream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        when (entry.name) {
                            "logo.jpg" -> {
                                logoBytes = readLimitedBytes(zip, MAX_LOGO_BYTES)
                            }
                            "manifest.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                manifest = gson.fromJson(jsonStr, BackupManifest::class.java)
                            }
                            "restaurant.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                restaurant = gson.fromJson(jsonStr, RestaurantProfile::class.java)
                            }
                            "menu.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                menuItems = gson.fromJson(jsonStr, object : TypeToken<List<MenuItem>>() {}.type)
                            }
                            "orders.json" -> {
                                val parsedOrders = parseOrdersJson(zip)
                                restoredBillsList = parsedOrders.first
                                restoredBillItemsList = parsedOrders.second
                                hasOrdersPayload = true
                            }
                            "daily_closures.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                dailyClosures = gson.fromJson(jsonStr, object : TypeToken<List<DailyClosure>>() {}.type)
                            }
                            "settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                settingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "gst_settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                gstSettingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "appearance_settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                appearanceSettingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "daily_closing_settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                dailyClosingSettingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "auto_backup_settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                autoBackupSettingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "invoice_number_settings.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                invoiceNumberSettingsData = gson.fromJson(jsonStr, object : TypeToken<Map<String, Any>>() {}.type)
                            }
                            "printers.json" -> {
                                val jsonStr = readLimitedBytes(zip, MAX_ENTRY_BYTES).toString(Charsets.UTF_8)
                                printers = gson.fromJson(jsonStr, object : TypeToken<List<SavedPrinter>>() {}.type)
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }

            val m = manifest
            if (m == null || m.app != "OH POS" || m.backupVersion !in 1..CURRENT_BACKUP_VERSION) {
                return@withContext Result.failure(Exception("Invalid or incompatible backup file."))
            }

            val restoredLogoUri: String? = logoBytes?.let { bytes ->
                val logoFile = File(context.filesDir, "logo_restored.jpg")
                FileOutputStream(logoFile).use { it.write(bytes) }
                Uri.fromFile(logoFile).toString()
            }

            val db = AppDatabase.getDatabase(context)

            db.withTransaction {
                db.clearAllTables()
                restaurant?.let {
                    db.restaurantProfileDao().insertProfile(sanitizeProfile(it, restoredLogoUri))
                }
                menuItems?.let { list ->
                    db.menuDao().insertAll(list.map(::sanitizeMenuItem))
                }
                if (hasOrdersPayload) {
                    val validBillIds = restoredBillsList.map { it.id }.toHashSet()
                    val validItems = restoredBillItemsList.filter { it.billId in validBillIds }

                    for (chunk in restoredBillsList.chunked(500)) {
                        db.billDao().insertBills(chunk)
                    }
                    for (chunk in validItems.chunked(500)) {
                        db.billDao().insertBillItems(chunk)
                    }
                }
                printers?.let { list ->
                    for (p in list) db.printerDao().insertPrinter(sanitizePrinter(p))
                }

                if (dailyClosures != null) {
                    for (closure in dailyClosures!!) {
                        if (closure.totalOrders == 0 && closure.totalSales == 0.0 && closure.pdfFilePath.isNullOrBlank()) {
                            continue
                        }
                        db.dailyClosureDao().insertClosure(closure)
                    }
                } else if (hasOrdersPayload) {
                    val latestBillTimestamp = restoredBillsList.maxOfOrNull { it.timestamp }
                    if (latestBillTimestamp != null) {
                        val sentinelDateString = DayClosingManager.formatBusinessDate(latestBillTimestamp)
                        val todayStr = DayClosingManager.formatBusinessDate(System.currentTimeMillis())
                        if (sentinelDateString < todayStr) {
                            val syntheticClosure = DailyClosure(
                                dateString = sentinelDateString,
                                closedAtTimestamp = DayClosingManager.endOfDay(sentinelDateString),
                                totalOrders = 0,
                                totalSales = 0.0,
                                pdfFilePath = null
                            )
                            db.dailyClosureDao().insertClosure(syntheticClosure)
                            Log.d("BackupRestore", "Inserted past-day restore sentinel closure: date=$sentinelDateString")
                        }
                    }
                }
            }

            if (settingsData != null) {
                context.printerSettingsDataStore.edit { prefs ->
                    prefs.clear()
                    settingsData!!.forEach { (k, v) ->
                        when (v) {
                            is Boolean -> prefs[booleanPreferencesKey(k)] = v
                            is Double -> {
                                if (k in printerIntKeys) {
                                    prefs[intPreferencesKey(k)] = v.toInt()
                                } else {
                                    prefs[doublePreferencesKey(k)] = v
                                }
                            }
                            is String -> prefs[stringPreferencesKey(k)] = v
                        }
                    }
                }
            }

            if (gstSettingsData != null) {
                context.gstDataStore.edit { prefs ->
                    prefs.clear()
                    gstSettingsData!!.forEach { (k, v) ->
                        when (v) {
                            is Boolean -> prefs[booleanPreferencesKey(k)] = v
                            is Double -> prefs[doublePreferencesKey(k)] = v
                        }
                    }
                }
            }

            if (appearanceSettingsData != null) {
                context.appearanceSettingsDataStore.edit { prefs ->
                    prefs.clear()
                    appearanceSettingsData!!.forEach { (k, v) ->
                        if (v is String) prefs[stringPreferencesKey(k)] = v
                    }
                }
            }

            if (dailyClosingSettingsData != null) {
                context.dailyClosingDataStore.edit { prefs ->
                    val existingFolder = prefs[stringPreferencesKey("export_folder_uri")]
                    prefs.clear()
                    if (existingFolder != null) {
                        prefs[stringPreferencesKey("export_folder_uri")] = existingFolder
                    }
                    dailyClosingSettingsData!!.forEach { (k, v) ->
                        when (v) {
                            is Boolean -> prefs[booleanPreferencesKey(k)] = v
                            is Double -> prefs[intPreferencesKey(k)] = v.toInt()
                        }
                    }
                }
            }

            if (autoBackupSettingsData != null) {
                context.autoBackupDataStore.edit { prefs ->
                    (autoBackupSettingsData!!["backup_frequency_hours"] as? Double)?.let {
                        prefs[intPreferencesKey("backup_frequency_hours")] = it.toInt()
                    }
                    (autoBackupSettingsData!!["backup_retention"] as? Double)?.let {
                        prefs[intPreferencesKey("backup_retention")] = it.toInt()
                    }
                }
            }

            if (invoiceNumberSettingsData != null) {
                context.invoiceNumberDataStore.edit { prefs ->
                    prefs.clear()
                    invoiceNumberSettingsData!!.forEach { (k, v) ->
                        when (v) {
                            is Boolean -> prefs[booleanPreferencesKey(k)] = v
                            is Double -> prefs[intPreferencesKey(k)] = v.toInt()
                            is String -> prefs[stringPreferencesKey(k)] = v
                        }
                    }
                }
            } else {
                context.invoiceNumberDataStore.edit { it.clear() }
            }

            PrinterStatusMonitor.clearStatuses()
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }
}

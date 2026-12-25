package com.example.util

import android.content.Context
import android.net.Uri
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.AppDatabase
import com.example.data.BillWithItems
import com.example.data.DailyClosure
import com.example.data.DailyClosingPreferencesRepository
import com.example.data.PrinterPreferencesRepository
import com.example.ui.screens.DayStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

object DayClosingManager {
    private const val AUTO_CLOSE_WORK_NAME = "auto_day_closing_work"
    val rolloverMutex = Mutex()

    fun formatBusinessDate(timeMillis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timeMillis }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun formatTimeHHmm(timeMillis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timeMillis }
        return String.format(
            Locale.US,
            "%02d:%02d",
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    fun startOfDay(timeMillis: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timeMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun endOfDay(dateStr: String): Long {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val parsed = dateFormat.parse(dateStr) ?: return System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            time = parsed
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        return cal.timeInMillis
    }

    fun getActiveBusinessDayStart(lastClosure: DailyClosure?, nowMillis: Long): Long {
        return lastClosure?.closedAtTimestamp ?: (startOfDay(nowMillis) - 1L)
    }

    fun buildDayStats(
        resName: String,
        businessDate: String,
        bills: List<BillWithItems>,
        referenceTimeMillis: Long
    ): DayStats {
        val earliestBill = bills.minByOrNull { it.bill.timestamp }?.bill
        val openingTime = earliestBill?.let { formatTimeHHmm(it.timestamp) } ?: "-"
        val currTimeStr = formatTimeHHmm(referenceTimeMillis)

        val totalSales = bills.sumOf { it.bill.totalAmount }

        var topItemName = "-"
        var topCatName = "-"
        val itemStats = mutableMapOf<String, Int>()
        val catStats = mutableMapOf<String, Int>()

        for (bill in bills) {
            for (item in bill.items) {
                itemStats[item.menuItemName] = (itemStats[item.menuItemName] ?: 0) + item.quantity
                catStats[item.menuItemCategory] = (catStats[item.menuItemCategory] ?: 0) + item.quantity
            }
        }
        if (itemStats.isNotEmpty()) topItemName = itemStats.maxByOrNull { it.value }?.key ?: "-"
        if (catStats.isNotEmpty()) topCatName = catStats.maxByOrNull { it.value }?.key ?: "-"

        return DayStats(
            restaurantName = resName,
            businessDate = businessDate,
            orders = bills.size,
            grossSales = totalSales,
            gstCollected = bills.sumOf { it.bill.gstAmount },
            discounts = bills.sumOf { it.bill.discountAmount },
            cash = bills.filter { it.bill.paymentMethod.equals("CASH", ignoreCase = true) }.sumOf { it.bill.totalAmount },
            upi = bills.filter { it.bill.paymentMethod.equals("UPI", ignoreCase = true) }.sumOf { it.bill.totalAmount },
            card = bills.filter { it.bill.paymentMethod.equals("CARD", ignoreCase = true) }.sumOf { it.bill.totalAmount },
            averageBill = if (bills.isNotEmpty()) totalSales / bills.size else 0.0,
            highestBill = bills.maxOfOrNull { it.bill.totalAmount } ?: 0.0,
            lowestBill = bills.minOfOrNull { it.bill.totalAmount } ?: 0.0,
            topSellingItem = topItemName,
            topSellingCategory = topCatName,
            itemsSold = bills.sumOf { it.bill.totalItems },
            openingTime = openingTime,
            currentTime = currTimeStr
        )
    }

    suspend fun checkAutomaticRollover(context: Context): Boolean = rolloverMutex.withLock {
        try {
            val db = AppDatabase.getDatabase(context)
            val closureDao = db.dailyClosureDao()
            val billDao = db.billDao()
            val prefRepo = PrinterPreferencesRepository(context)
            val dailyClosingPrefRepo = DailyClosingPreferencesRepository(context)

            val isAutoCloseEnabled = dailyClosingPrefRepo.isAutoCloseEnabled.first()
            if (!isAutoCloseEnabled) return@withLock true

            val autoCloseHour = dailyClosingPrefRepo.autoCloseHour.first()
            val autoCloseMinute = dailyClosingPrefRepo.autoCloseMinute.first()
            val savedFolderUriStr = dailyClosingPrefRepo.exportFolderUri.first()

            val sharedPrefs = context.getSharedPreferences("ohpos_prefs", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val calendar = Calendar.getInstance().apply { timeInMillis = now }
            val todayStr = formatBusinessDate(now)

            val currentHour = calendar.get(Calendar.HOUR_OF_DAY)
            val currentMinute = calendar.get(Calendar.MINUTE)
            val hasPassedAutoCloseTime =
                (currentHour > autoCloseHour) || (currentHour == autoCloseHour && currentMinute >= autoCloseMinute)

            val lastClosureObj = closureDao.getLastClosureSync()
            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

            var startDateStr: String? = null
            if (lastClosureObj != null) {
                val lastDateParsed = dateFormat.parse(lastClosureObj.dateString)
                if (lastDateParsed != null) {
                    val cal = Calendar.getInstance().apply { time = lastDateParsed }
                    cal.add(Calendar.DAY_OF_MONTH, 1)
                    startDateStr = dateFormat.format(cal.time)
                }
            } else {
                startDateStr = sharedPrefs.getString("last_active_business_date", null)
                if (startDateStr == null) {
                    sharedPrefs.edit().putString("last_active_business_date", todayStr).apply()
                    return@withLock true
                }
            }

            if (startDateStr == null) return@withLock true

            val startParsed = dateFormat.parse(startDateStr) ?: return@withLock true
            val todayParsed = dateFormat.parse(todayStr) ?: return@withLock true

            val datesToClose = mutableListOf<String>()
            val loopCalendar = Calendar.getInstance().apply { time = startParsed }

            while (loopCalendar.timeInMillis <= todayParsed.time) {
                val loopDateStr = dateFormat.format(loopCalendar.time)
                val isToday = loopDateStr == todayStr
                if (!isToday || hasPassedAutoCloseTime) {
                    datesToClose.add(loopDateStr)
                }
                loopCalendar.add(Calendar.DAY_OF_MONTH, 1)
            }

            if (datesToClose.isEmpty()) {
                sharedPrefs.edit().putString("last_active_business_date", todayStr).apply()
                return@withLock true
            }

            val checkNow = System.currentTimeMillis()
            var runningLastClosedTs = lastClosureObj?.closedAtTimestamp ?: 0L
            val maxCutoffTs = if (datesToClose.last() == todayStr) checkNow else endOfDay(datesToClose.last())
            val activeBills = billDao.getActiveBillsBetweenExclusiveStartSync(runningLastClosedTs, maxCutoffTs)

            for (dateToCloseStr in datesToClose) {
                val existingClosure = closureDao.getClosureForDate(dateToCloseStr)
                if (existingClosure != null) {
                    runningLastClosedTs = maxOf(runningLastClosedTs, existingClosure.closedAtTimestamp)
                    continue
                }

                val isToday = dateToCloseStr == todayStr
                val cutoffTs = if (isToday) checkNow else endOfDay(dateToCloseStr)

                val dayBills = activeBills.filter {
                    it.bill.timestamp > runningLastClosedTs && it.bill.timestamp <= cutoffTs
                }

                var pdfUriStr: String? = null
                if (dayBills.isNotEmpty()) {
                    if (savedFolderUriStr.isNullOrBlank()) {
                        return@withLock false
                    }
                    val resName = prefRepo.resNameFlow.first()
                    val autoStats = buildDayStats(resName, dateToCloseStr, dayBills, cutoffTs)
                    try {
                        pdfUriStr = PdfGenerator.generateDailyReport(
                            context,
                            Uri.parse(savedFolderUriStr),
                            autoStats,
                            dayBills
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.printStackTrace()
                        return@withLock false
                    }
                }

                val closure = DailyClosure(
                    dateString = dateToCloseStr,
                    closedAtTimestamp = cutoffTs,
                    totalOrders = dayBills.size,
                    totalSales = dayBills.sumOf { it.bill.totalAmount },
                    pdfFilePath = pdfUriStr
                )
                closureDao.insertClosure(closure)
                runningLastClosedTs = cutoffTs

                AppNotificationManager.notifyDayClosed(
                    context,
                    "Business day for $dateToCloseStr has been automatically closed.",
                    pdfUriStr
                )
            }

            sharedPrefs.edit().putString("last_active_business_date", todayStr).apply()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun scheduleAutoClose(context: Context) {
        val workRequest = PeriodicWorkRequestBuilder<AutoDayClosingWorker>(
            30,
            TimeUnit.MINUTES
        ).build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            AUTO_CLOSE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            workRequest
        )
    }

    fun cancelAutoClose(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(AUTO_CLOSE_WORK_NAME)
    }
}

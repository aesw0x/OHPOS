package com.example.ui.screens

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.DailyClosure
import com.example.util.DayClosingManager
import com.example.util.PdfGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DayStats(
    val restaurantName: String = "",
    val businessDate: String = "",
    val orders: Int = 0,
    val grossSales: Double = 0.0,
    val gstCollected: Double = 0.0,
    val discounts: Double = 0.0,
    val cash: Double = 0.0,
    val upi: Double = 0.0,
    val card: Double = 0.0,
    val averageBill: Double = 0.0,
    val highestBill: Double = 0.0,
    val lowestBill: Double = 0.0,
    val topSellingItem: String = "-",
    val topSellingCategory: String = "-",
    val itemsSold: Int = 0,
    val openingTime: String = "-",
    val currentTime: String = "-"
)

@OptIn(ExperimentalCoroutinesApi::class)
class DayClosingViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getDatabase(application)
    private val closureDao = db.dailyClosureDao()
    private val billDao = db.billDao()
    private val prefRepo = com.example.data.PrinterPreferencesRepository(application)

    private val dateTickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000L)
        }
    }

    private val _autoCloseFailed = MutableStateFlow(false)
    val autoCloseFailed = _autoCloseFailed.asStateFlow()

    private val _generationProgress = MutableStateFlow("")
    val generationProgress = _generationProgress.asStateFlow()

    fun clearAutoCloseFailure() {
        _autoCloseFailed.value = false
    }

    val lastClosure = closureDao.getLastClosureFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val isDayClosed = combine(lastClosure, dateTickerFlow) { closure, now ->
        val todayStr = DayClosingManager.formatBusinessDate(now)
        closure?.dateString == todayStr
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val activeDayStartFlow = combine(lastClosure, dateTickerFlow) { closure, now ->
        DayClosingManager.getActiveBusinessDayStart(closure, now)
    }.distinctUntilChanged()

    val todayBillsFlow = activeDayStartFlow
        .flatMapLatest { activeStart ->
            billDao.getActiveBillsAfter(activeStart)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dayStats = combine(
        todayBillsFlow,
        prefRepo.resNameFlow,
        dateTickerFlow
    ) { todayBills, resName, now ->
        val todayStr = DayClosingManager.formatBusinessDate(now)
        DayClosingManager.buildDayStats(resName, todayStr, todayBills, now)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DayStats())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                delay(5000)
                while (true) {
                    val ok = DayClosingManager.checkAutomaticRollover(getApplication<Application>().applicationContext)
                    if (!ok) {
                        _autoCloseFailed.value = true
                    }
                    delay(60_000L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun closeDay(
        context: Context,
        folderUri: Uri,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                DayClosingManager.rolloverMutex.withLock {
                    val closeCutoff = System.currentTimeMillis()
                    val todayStr = DayClosingManager.formatBusinessDate(closeCutoff)

                    val existing = closureDao.getClosureForDate(todayStr)
                    if (existing != null) {
                        withContext(Dispatchers.Main) {
                            onError("This day has already been closed.")
                        }
                        return@withLock
                    }

                    val lastClosureSync = closureDao.getLastClosureSync()
                    val activeStart = DayClosingManager.getActiveBusinessDayStart(lastClosureSync, closeCutoff)
                    val billsToClose = billDao.getActiveBillsBetweenExclusiveStartSync(activeStart, closeCutoff)

                    val resName = prefRepo.resNameFlow.first()
                    val stats = DayClosingManager.buildDayStats(resName, todayStr, billsToClose, closeCutoff)

                    val uriStr = PdfGenerator.generateDailyReport(
                        context,
                        folderUri,
                        stats,
                        billsToClose
                    ) { progressText ->
                        _generationProgress.value = progressText
                    }

                    val closure = DailyClosure(
                        dateString = todayStr,
                        closedAtTimestamp = closeCutoff,
                        totalOrders = stats.orders,
                        totalSales = stats.grossSales,
                        pdfFilePath = uriStr
                    )
                    closureDao.insertClosure(closure)

                    withContext(Dispatchers.Main) {
                        onSuccess()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    onError(e.message ?: "Failed to generate PDF")
                }
            } finally {
                _generationProgress.value = ""
            }
        }
    }
}

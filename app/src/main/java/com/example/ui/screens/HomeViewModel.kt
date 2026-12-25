package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.BillDao
import com.example.data.BillWithItems
import com.example.util.DayClosingManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val billDao: BillDao = database.billDao()
    private val dailyClosureDao = database.dailyClosureDao()

    private val dateTickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000L)
        }
    }

    private val lastClosure = dailyClosureDao.getLastClosureFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val lastClosureState = lastClosure

    private val activeDayStartFlow = combine(lastClosure, dateTickerFlow) { closure, now ->
        DayClosingManager.getActiveBusinessDayStart(closure, now)
    }.distinctUntilChanged()

    val todayBills = activeDayStartFlow
        .flatMapLatest { activeStart ->
            billDao.getActiveBillsAfter(activeStart)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalSalesToday = todayBills.map { bills ->
        bills.sumOf { it.bill.totalAmount }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val totalOrdersToday = todayBills.map { bills ->
        bills.size
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val recentOrders = billDao.getRecentBills(3)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    data class TopItem(val name: String, val totalQuantity: Int, val totalRevenue: Double)

    val topItems = todayBills.map { bills ->
        val itemStats = mutableMapOf<String, Pair<Int, Double>>()
        for (bill in bills) {
            for (item in bill.items) {
                val current = itemStats[item.menuItemName] ?: Pair(0, 0.0)
                itemStats[item.menuItemName] = Pair(
                    current.first + item.quantity,
                    current.second + (item.price * item.quantity)
                )
            }
        }
        itemStats.map { (name, stats) ->
            TopItem(name, stats.first, stats.second)
        }.sortedByDescending { it.totalQuantity }.take(3)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun printBill(context: android.content.Context, billWithItems: BillWithItems) {
        viewModelScope.launch {
            val printerDao = database.printerDao()
            val defaultPrinter = printerDao.getEffectiveDefaultPrinterSync()
            if (defaultPrinter != null) {
                val prefRepo = com.example.data.PrinterPreferencesRepository(context)
                val success = com.example.util.PrinterManager.printReceipt(
                    context,
                    defaultPrinter,
                    billWithItems.bill,
                    billWithItems.items,
                    prefRepo.resNameFlow.first(),
                    prefRepo.resAddressFlow.first(),
                    prefRepo.resPhoneFlow.first(),
                    prefRepo.resGstFlow.first(),
                    prefRepo.invoiceFooterFlow.first(),
                    prefRepo.thankYouMsgFlow.first(),
                    prefRepo.printDateFlow.first(),
                    prefRepo.printTimeFlow.first(),
                    prefRepo.printCashierFlow.first(),
                    prefRepo.printPaymentMethodFlow.first(),
                    prefRepo.printQrFlow.first(),
                    prefRepo.printOrderTypeFlow.first(),
                    prefRepo.printItemNotesFlow.first(),
                    prefRepo.printGstBreakdownFlow.first(),
                    prefRepo.printDiscountFlow.first(),
                    prefRepo.printCustomerNameFlow.first(),
                    prefRepo.printCustomerPhoneFlow.first(),
                    prefRepo.qrCodeContentFlow.first()
                )

                if (success) {
                    billDao.updatePrintStatus(billWithItems.bill.id, "PRINTED")
                } else if (billWithItems.bill.printStatus != "PRINTED") {
                    billDao.updatePrintStatus(billWithItems.bill.id, "PRINT_FAILED")
                }

                withContext(Dispatchers.Main) {
                    if (success) {
                        android.widget.Toast.makeText(context, "✓ Bill printed successfully", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.widget.Toast.makeText(context, "Printing Failed", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                if (billWithItems.bill.printStatus != "PRINTED") {
                    billDao.updatePrintStatus(billWithItems.bill.id, "SAVED")
                }
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Bill saved. Printer not connected.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun cancelBill(
        context: android.content.Context,
        billId: Int,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val (ok, msg) = com.example.util.BillEditManager.performCancelBill(context, database, billId)
            onResult(ok, msg)
        }
    }

    fun updateBill(
        context: android.content.Context,
        original: BillWithItems,
        updatedItems: List<com.example.data.BillItem>,
        reprintCustomerCopy: Boolean,
        printAddOnKot: Boolean,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val (ok, msg) = com.example.util.BillEditManager.performUpdateBill(
                context = context,
                database = database,
                original = original,
                updatedItems = updatedItems,
                reprintCustomerCopy = reprintCustomerCopy,
                printAddOnKot = printAddOnKot
            )
            onResult(ok, msg)
        }
    }
}

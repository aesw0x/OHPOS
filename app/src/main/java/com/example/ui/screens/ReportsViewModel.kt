package com.example.ui.screens

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.Bill
import com.example.data.BillDao
import com.example.data.BillWithItems
import com.example.data.DailyClosure
import com.example.data.DailyClosureDao
import com.example.data.PrinterPreferencesRepository
import com.example.util.DayClosingManager
import com.example.util.PdfGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class SelectedReportDate(
    val year: Int,
    val month: Int,
    val dayOfMonth: Int
) : Comparable<SelectedReportDate> {
    override fun compareTo(other: SelectedReportDate): Int {
        return compareValuesBy(this, other, { it.year }, { it.month }, { it.dayOfMonth })
    }

    fun isAfter(other: SelectedReportDate): Boolean = this > other

    fun toDateString(): String =
        String.format(Locale.US, "%04d-%02d-%02d", year, month, dayOfMonth)

    fun toDisplayDate(locale: Locale = Locale.getDefault()): String {
        val cal = Calendar.getInstance(locale).apply {
            clear()
            set(year, month - 1, dayOfMonth, 12, 0, 0)
        }
        return SimpleDateFormat("MMM d, yyyy", locale).format(cal.time)
    }

    fun toUtcMidnightMillis(): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, dayOfMonth, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun toLocalDayBounds(timeZone: TimeZone = TimeZone.getDefault()): Pair<Long, Long> {
        val cal = Calendar.getInstance(timeZone).apply {
            clear()
            set(year, month - 1, dayOfMonth, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startMs = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 1)
        val endMsExclusive = cal.timeInMillis
        return startMs to endMsExclusive
    }

    fun shiftDays(delta: Int): SelectedReportDate {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, dayOfMonth, 12, 0, 0)
            add(Calendar.DAY_OF_MONTH, delta)
        }
        return SelectedReportDate(
            year = cal.get(Calendar.YEAR),
            month = cal.get(Calendar.MONTH) + 1,
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    companion object {
        fun today(timeZone: TimeZone = TimeZone.getDefault()): SelectedReportDate {
            val cal = Calendar.getInstance(timeZone)
            return SelectedReportDate(
                year = cal.get(Calendar.YEAR),
                month = cal.get(Calendar.MONTH) + 1,
                dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        fun fromUtcMidnightMillis(utcMillis: Long): SelectedReportDate {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = utcMillis
            }
            return SelectedReportDate(
                year = cal.get(Calendar.YEAR),
                month = cal.get(Calendar.MONTH) + 1,
                dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        fun fromDateString(dateString: String): SelectedReportDate? {
            val parts = dateString.trim().split("-")
            if (parts.size != 3) return null
            val year = parts[0].toIntOrNull() ?: return null
            val month = parts[1].toIntOrNull() ?: return null
            val day = parts[2].toIntOrNull() ?: return null
            if (year !in 1970..2100 || month !in 1..12 || day !in 1..31) return null
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                isLenient = false
                clear()
                set(year, month - 1, day, 0, 0, 0)
            }
            return try {
                cal.timeInMillis
                SelectedReportDate(year, month, day)
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class SelectedDateReportState(
    val date: SelectedReportDate = SelectedReportDate.today(),
    val dayStats: DayStats = DayStats(),
    val allBills: List<BillWithItems> = emptyList(),
    val activeOrdersCount: Int = 0,
    val cancelledOrdersCount: Int = 0,
    val hourlyChartData: List<ReportsViewModel.ChartData> = emptyList(),
    val topCategories: List<ReportsViewModel.CategoryStat> = emptyList(),
    val closure: DailyClosure? = null,
    val isLoading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
class ReportsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val billDao: BillDao = database.billDao()
    private val dailyClosureDao: DailyClosureDao = database.dailyClosureDao()
    private val printerPrefRepo = PrinterPreferencesRepository(application)

    private data class ReportWindow(val filter: String, val startMs: Long)

    private sealed class HistoryQuerySpec {
        data class Window(val filter: String, val startMs: Long, val endMs: Long, val maxTs: Long) : HistoryQuerySpec()
        data class AllTime(val query: String, val limit: Int) : HistoryQuerySpec()
    }

    private val dateTickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000L)
        }
    }

    private val lastClosure = dailyClosureDao.getLastClosureFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val lastClosureState = lastClosure

    val archivedReports = dailyClosureDao.getRecentNonEmptyClosures(5)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val archivedReportsCount = dailyClosureDao.getNonEmptyClosureCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val allArchivedReports = dailyClosureDao.getAllNonEmptyClosures()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedTimeFilter = MutableStateFlow("Today")
    val selectedTimeFilter: StateFlow<String> = _selectedTimeFilter.asStateFlow()

    fun setTimeFilter(filter: String) {
        _selectedTimeFilter.value = filter
    }

    private val reportWindowFlow = combine(_selectedTimeFilter, lastClosure, dateTickerFlow) { filter, closure, now ->
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        when (filter) {
            "Today" -> ReportWindow(filter, DayClosingManager.getActiveBusinessDayStart(closure, now))
            "This Week" -> {
                calendar.set(Calendar.DAY_OF_WEEK, calendar.firstDayOfWeek)
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                ReportWindow(filter, calendar.timeInMillis)
            }
            "This Month" -> {
                calendar.set(Calendar.DAY_OF_MONTH, 1)
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                ReportWindow(filter, calendar.timeInMillis)
            }
            else -> ReportWindow(filter, 0L)
        }
    }.distinctUntilChanged()

    val filteredBills = reportWindowFlow
        .flatMapLatest { window ->
            when (window.filter) {
                "Today" -> billDao.getActiveBillsAfter(window.startMs)
                "This Week", "This Month" -> billDao.getActiveBillsFrom(window.startMs)
                else -> billDao.getActiveBills()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentTransactions = billDao.getRecentBills(4)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _historySearchQuery = MutableStateFlow("")
    val historySearchQuery: StateFlow<String> = _historySearchQuery.asStateFlow()

    fun setHistorySearchQuery(query: String) {
        _historySearchQuery.value = query
    }

    private val _historyTimeFilter = MutableStateFlow("Today")
    val historyTimeFilter: StateFlow<String> = _historyTimeFilter.asStateFlow()

    private val _allTimeLimit = MutableStateFlow(100)
    val allTimeLimit: StateFlow<Int> = _allTimeLimit.asStateFlow()

    fun setHistoryTimeFilter(filter: String) {
        _historyTimeFilter.value = filter
        _allTimeLimit.value = 100
    }

    fun loadMoreHistory() {
        _allTimeLimit.value += 100
    }

    private val historyQuerySpecFlow = combine(
        _historyTimeFilter,
        _historySearchQuery,
        lastClosure,
        dateTickerFlow,
        _allTimeLimit
    ) { filter, query, closure, now, limit ->
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val activeStart = DayClosingManager.getActiveBusinessDayStart(closure, now)

        when (filter) {
            "Today" -> HistoryQuerySpec.Window(filter, activeStart, 0L, 0L)
            "Yesterday" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.add(Calendar.DAY_OF_YEAR, -1)
                val startOfYesterday = calendar.timeInMillis
                calendar.add(Calendar.DAY_OF_YEAR, 1)
                val endOfYesterday = calendar.timeInMillis
                HistoryQuerySpec.Window(filter, startOfYesterday, endOfYesterday, activeStart)
            }
            "This Week" -> {
                calendar.set(Calendar.DAY_OF_WEEK, calendar.firstDayOfWeek)
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                HistoryQuerySpec.Window(filter, calendar.timeInMillis, 0L, 0L)
            }
            "This Month" -> {
                calendar.set(Calendar.DAY_OF_MONTH, 1)
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                HistoryQuerySpec.Window(filter, calendar.timeInMillis, 0L, 0L)
            }
            else -> HistoryQuerySpec.AllTime(query.trim(), limit)
        }
    }.distinctUntilChanged()

    private val rawHistoryBillsFlow = historyQuerySpecFlow.flatMapLatest { spec ->
        when (spec) {
            is HistoryQuerySpec.Window -> when (spec.filter) {
                "Today" -> billDao.getBillSummariesAfter(spec.startMs)
                "Yesterday" -> billDao.getBillSummariesInRangeUpTo(spec.startMs, spec.endMs, spec.maxTs)
                else -> billDao.getBillSummariesFrom(spec.startMs)
            }
            is HistoryQuerySpec.AllTime -> {
                if (spec.query.isNotBlank()) {
                    billDao.searchBillSummariesLimited(spec.query, 200)
                } else {
                    billDao.getBillSummariesLimited(spec.limit)
                }
            }
        }
    }

    val filteredHistoryBills: StateFlow<List<Bill>> = combine(
        rawHistoryBillsFlow,
        _historySearchQuery,
        _historyTimeFilter
    ) { bills, query, filter ->
        if (query.isBlank() || filter == "All Time") {
            bills
        } else {
            val trimmedQuery = query.trim()
            bills.filter {
                it.displayInvoiceNumber().contains(trimmedQuery, ignoreCase = true) ||
                    it.id.toString().contains(trimmedQuery, ignoreCase = true)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun getBillWithItems(billId: Int): BillWithItems? = withContext(Dispatchers.IO) {
        billDao.getBillWithItemsByIdSync(billId)
    }

    fun printBillById(context: Context, billId: Int) {
        viewModelScope.launch {
            val loaded = getBillWithItems(billId)
            if (loaded != null) {
                printBill(context, loaded)
            }
        }
    }

    val totalSales = filteredBills.map { bills ->
        bills.sumOf { it.bill.totalAmount }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val totalOrders = filteredBills.map { bills ->
        bills.size
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    data class CategoryStat(val name: String, val percentage: Float, val revenue: Double)

    private fun computeCategoryStats(bills: List<BillWithItems>): List<CategoryStat> {
        val categoryRevenue = mutableMapOf<String, Double>()
        var totalRevenue = 0.0

        for (billWithItems in bills) {
            for (item in billWithItems.items) {
                val revenue = item.price * item.quantity
                categoryRevenue[item.menuItemCategory] = (categoryRevenue[item.menuItemCategory] ?: 0.0) + revenue
                totalRevenue += revenue
            }
        }

        if (totalRevenue == 0.0) return emptyList()

        return categoryRevenue.map { (category, revenue) ->
            CategoryStat(category, (revenue / totalRevenue).toFloat(), revenue)
        }.sortedByDescending { it.revenue }
    }

    val topCategories = filteredBills.map { bills ->
        computeCategoryStats(bills)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    data class ChartData(val label: String, val sales: Double, val orders: Int)

    private fun computeHourlyChartData(bills: List<BillWithItems>): List<ChartData> {
        val calendar = Calendar.getInstance()
        val grouped = bills.groupBy {
            calendar.timeInMillis = it.bill.timestamp
            calendar.get(Calendar.HOUR_OF_DAY)
        }
        val buckets = listOf(
            0 to "12AM",
            3 to "3AM",
            6 to "6AM",
            9 to "9AM",
            12 to "12PM",
            15 to "3PM",
            18 to "6PM",
            21 to "9PM"
        )
        return buckets.map { (startHour, label) ->
            val combined = (startHour..(startHour + 2)).flatMap { grouped[it] ?: emptyList() }
            ChartData(
                label = label,
                sales = combined.sumOf { it.bill.totalAmount },
                orders = combined.size
            )
        }
    }

    val salesChartData = combine(filteredBills, _selectedTimeFilter) { bills, filter ->
        val result = mutableListOf<ChartData>()
        val calendar = Calendar.getInstance()

        when (filter) {
            "Today" -> result.addAll(computeHourlyChartData(bills))
            "This Week" -> {
                val grouped = bills.groupBy {
                    calendar.timeInMillis = it.bill.timestamp
                    calendar.get(Calendar.DAY_OF_WEEK)
                }
                val firstDay = calendar.firstDayOfWeek
                for (offset in 0..6) {
                    val dayOfWeek = ((firstDay - 1 + offset) % 7) + 1
                    val label = when (dayOfWeek) {
                        Calendar.SUNDAY -> "Sun"
                        Calendar.MONDAY -> "Mon"
                        Calendar.TUESDAY -> "Tue"
                        Calendar.WEDNESDAY -> "Wed"
                        Calendar.THURSDAY -> "Thu"
                        Calendar.FRIDAY -> "Fri"
                        Calendar.SATURDAY -> "Sat"
                        else -> ""
                    }
                    val dayBills = grouped[dayOfWeek] ?: emptyList()
                    result.add(
                        ChartData(
                            label = label,
                            sales = dayBills.sumOf { it.bill.totalAmount },
                            orders = dayBills.size
                        )
                    )
                }
            }
            "This Month" -> {
                val grouped = bills.groupBy {
                    calendar.timeInMillis = it.bill.timestamp
                    ((calendar.get(Calendar.DAY_OF_MONTH) - 1) / 7) + 1
                }
                for (week in 1..5) {
                    val weekBills = grouped[week] ?: emptyList()
                    result.add(
                        ChartData(
                            label = "W$week",
                            sales = weekBills.sumOf { it.bill.totalAmount },
                            orders = weekBills.size
                        )
                    )
                }
            }
        }
        result
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun cancelBill(
        context: Context,
        billId: Int,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val (ok, msg) = com.example.util.BillEditManager.performCancelBill(context, database, billId)
            onResult(ok, msg)
        }
    }

    fun updateBill(
        context: Context,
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

    fun printBill(context: Context, billWithItems: BillWithItems) {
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

    private val _selectedReportDate = MutableStateFlow(SelectedReportDate.today())
    val selectedReportDate: StateFlow<SelectedReportDate> = _selectedReportDate.asStateFlow()

    fun setSelectedReportDate(date: SelectedReportDate) {
        val today = SelectedReportDate.today()
        _selectedReportDate.value = if (date.isAfter(today)) today else date
    }

    fun selectReportDateFromString(dateString: String) {
        SelectedReportDate.fromDateString(dateString)?.let { setSelectedReportDate(it) }
    }

    fun shiftSelectedReportDate(deltaDays: Int) {
        setSelectedReportDate(_selectedReportDate.value.shiftDays(deltaDays))
    }

    val selectedDateReport: StateFlow<SelectedDateReportState> = _selectedReportDate
        .flatMapLatest { date ->
            val (startMs, endMs) = date.toLocalDayBounds()
            val dateStr = date.toDateString()
            combine(
                billDao.getBillsInRange(startMs, endMs),
                dailyClosureDao.getClosureForDateFlow(dateStr),
                printerPrefRepo.resNameFlow
            ) { allBillsForDay, closure, resName ->
                val activeBills = allBillsForDay.filter { it.bill.state == "ACTIVE" }
                val cancelledCount = allBillsForDay.size - activeBills.size
                val referenceTs = activeBills.maxOfOrNull { it.bill.timestamp } ?: (endMs - 1L)
                val stats = DayClosingManager.buildDayStats(resName, dateStr, activeBills, referenceTs)
                SelectedDateReportState(
                    date = date,
                    dayStats = stats,
                    allBills = allBillsForDay,
                    activeOrdersCount = activeBills.size,
                    cancelledOrdersCount = cancelledCount,
                    hourlyChartData = computeHourlyChartData(activeBills),
                    topCategories = computeCategoryStats(activeBills),
                    closure = closure,
                    isLoading = false
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SelectedDateReportState())

    suspend fun generateDailyReportPdfForDate(
        context: Context,
        outStream: OutputStream,
        date: SelectedReportDate,
        resName: String
    ): Boolean {
        val (startMs, endMs) = date.toLocalDayBounds()
        val activeBills = billDao.getActiveBillsInRangeSync(startMs, endMs)
        if (activeBills.isEmpty()) {
            return false
        }
        val referenceTs = activeBills.maxOf { it.bill.timestamp }
        val stats = DayClosingManager.buildDayStats(resName, date.toDateString(), activeBills, referenceTs)
        return PdfGenerator.generateReportToStream(context, outStream, stats, activeBills)
    }

    suspend fun hasActiveBillsForReportFilter(timeFilter: String): Boolean {
        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        return when (timeFilter) {
            "Today's Report", "Today" -> {
                val lastClosureSync = dailyClosureDao.getLastClosureSync()
                val activeStart = DayClosingManager.getActiveBusinessDayStart(lastClosureSync, now)
                billDao.hasActiveBillsAfterSync(activeStart)
            }
            "Last 7 Days" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.add(Calendar.DAY_OF_YEAR, -6)
                billDao.hasActiveBillsFromSync(calendar.timeInMillis)
            }
            "Last 30 Days" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.add(Calendar.DAY_OF_YEAR, -29)
                billDao.hasActiveBillsFromSync(calendar.timeInMillis)
            }
            else -> billDao.hasAnyActiveBillSync()
        }
    }

    suspend fun generateCustomReport(
        context: Context,
        outStream: OutputStream,
        timeFilter: String,
        resName: String
    ): Boolean {
        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance().apply { timeInMillis = now }

        val targetBills = when (timeFilter) {
            "Today's Report", "Today" -> {
                val lastClosureSync = dailyClosureDao.getLastClosureSync()
                val activeStart = DayClosingManager.getActiveBusinessDayStart(lastClosureSync, now)
                billDao.getActiveBillsBetweenExclusiveStartSync(activeStart, Long.MAX_VALUE)
            }
            "Last 7 Days" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.add(Calendar.DAY_OF_YEAR, -6)
                billDao.getActiveBillsFromSync(calendar.timeInMillis)
            }
            "Last 30 Days" -> {
                calendar.set(Calendar.HOUR_OF_DAY, 0)
                calendar.set(Calendar.MINUTE, 0)
                calendar.set(Calendar.SECOND, 0)
                calendar.set(Calendar.MILLISECOND, 0)
                calendar.add(Calendar.DAY_OF_YEAR, -29)
                billDao.getActiveBillsFromSync(calendar.timeInMillis)
            }
            else -> billDao.getActiveBills().first()
        }

        if (targetBills.isEmpty()) {
            return false
        }

        val stats = DayClosingManager.buildDayStats(resName, timeFilter, targetBills, now)
        return PdfGenerator.generateReportToStream(context, outStream, stats, targetBills)
    }
}

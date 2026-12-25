package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.LocalAtm
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.BillWithItems
import com.example.data.DailyClosure
import com.example.data.PrinterPreferencesRepository
import com.example.ui.components.*
import com.example.ui.theme.AppTheme
import com.example.util.BillEditManager
import com.example.util.CurrencyFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyReportByDateScreen(
    onBackClick: () -> Unit,
    viewModel: ReportsViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedDate by viewModel.selectedReportDate.collectAsState()
    val report by viewModel.selectedDateReport.collectAsState()
    val lastClosure by viewModel.lastClosureState.collectAsState()
    val billingViewModel: BillingViewModel = viewModel()
    val allMenuItems by billingViewModel.allMenuItems.collectAsState()

    val prefRepo = remember { PrinterPreferencesRepository(context) }
    val resName by prefRepo.resNameFlow.collectAsState(initial = "OH POS")

    val today = SelectedReportDate.today()
    val isToday = selectedDate == today

    var showDatePicker by remember { mutableStateOf(false) }
    var selectedArchivedSheetReport by remember { mutableStateOf<DailyClosure?>(null) }
    var currentlyOpenCardId by remember { mutableStateOf<Any?>(null) }
    var selectedInvoiceId by remember { mutableStateOf<Int?>(null) }
    var selectedInvoiceRect by remember { mutableStateOf<Rect?>(null) }
    var editingBill by remember { mutableStateOf<BillWithItems?>(null) }

    val selectedInvoice = report.allBills.find { it.bill.id == selectedInvoiceId }
    val isSelectedInvoiceEditable = selectedInvoice?.let {
        BillEditManager.isBillEditable(it.bill, lastClosure)
    } ?: false

    val exportDailyPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val success = withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { outStream ->
                            viewModel.generateDailyReportPdfForDate(
                                context = context,
                                outStream = outStream,
                                date = selectedDate,
                                resName = resName
                            )
                        } ?: false
                    }
                    if (success) {
                        Toast.makeText(context, "Daily report exported as PDF.", Toast.LENGTH_SHORT).show()
                    } else {
                        withContext(Dispatchers.IO) {
                            try {
                                DocumentFile.fromSingleUri(context, uri)?.delete()
                            } catch (_: Exception) {
                            }
                        }
                        Toast.makeText(context, "No active bills to export for this date.", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "Export failed.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val dynamicTopPadding = 68.dp + (screenHeight * 0.02f)
    val categoryColors = listOf(
        AppTheme.colors.accent,
        Color(0xFF81C784),
        Color(0xFF64B5F6),
        Color(0xFFFFB74D),
        Color(0xFFE57373)
    )

    Box(modifier = Modifier.fillMaxSize()) {
        InvoicePreviewOverlay(
            isVisible = selectedInvoiceId != null,
            billWithItems = selectedInvoice,
            sourceRect = selectedInvoiceRect,
            onDismissRequest = { selectedInvoiceId = null },
            isEditable = isSelectedInvoiceEditable,
            onEditBill = {
                val target = selectedInvoice
                selectedInvoiceId = null
                if (target != null) editingBill = target
            },
            onCancelBill = {
                val targetId = selectedInvoice?.bill?.id ?: return@InvoicePreviewOverlay
                selectedInvoiceId = null
                viewModel.cancelBill(context, targetId) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        ) {
            AppScaffold(
                topBar = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AppTheme.colors.background)
                    ) {
                        AppTopBar(
                            title = "Daily Report",
                            onBackClick = onBackClick,
                            trailingIcon = Icons.Rounded.CalendarMonth,
                            onTrailingClick = { showDatePicker = true },
                            trailingContentDescription = "Choose Date",
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.statusBars)
                                .padding(horizontal = AppTheme.spacing.lg)
                        )
                    }
                },
                bottomBar = {}
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = AppTheme.spacing.lg),
                    contentPadding = PaddingValues(
                        top = dynamicTopPadding + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                        bottom = 48.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    ),
                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.lg)
                ) {
                    item(key = "date_navigator") {
                        DateNavigatorBar(
                            selectedDate = selectedDate,
                            isToday = isToday,
                            isClosed = report.closure != null,
                            onPrevDay = { viewModel.shiftSelectedReportDate(-1) },
                            onNextDay = { viewModel.shiftSelectedReportDate(1) },
                            onPickDate = { showDatePicker = true }
                        )
                    }

                    if (report.isLoading) {
                        item(key = "loading_state") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = AppTheme.spacing.xxl),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = AppTheme.colors.accent)
                            }
                        }
                    } else if (report.allBills.isEmpty()) {
                        item(key = "empty_day") {
                            EmptyState(
                                icon = Icons.Rounded.EventAvailable,
                                title = "No sales on ${selectedDate.toDisplayDate()}",
                                subtitle = "Use the calendar or arrows above to inspect another date."
                            )
                        }
                    } else {
                        item(key = "stats_cards") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
                            ) {
                                StatisticsCard(
                                    title = "Gross Sales",
                                    value = CurrencyFormatter.formatNoDecimals(report.dayStats.grossSales),
                                    subtitle = selectedDate.toDisplayDate(),
                                    icon = Icons.Rounded.LocalAtm,
                                    modifier = Modifier.weight(1f)
                                )
                                StatisticsCard(
                                    title = "Orders",
                                    value = report.activeOrdersCount.toString(),
                                    subtitle = if (report.cancelledOrdersCount > 0) {
                                        "${report.cancelledOrdersCount} cancelled"
                                    } else {
                                        selectedDate.toDisplayDate()
                                    },
                                    icon = Icons.Rounded.RestaurantMenu,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        item(key = "pdf_actions") {
                            val onAccent = if (AppTheme.colors.accent.luminance() > 0.5f) Color.Black else Color.White
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(AppTheme.radius.md)
                                        .background(AppTheme.colors.accent)
                                        .bouncyClickable {
                                            if (report.activeOrdersCount == 0) {
                                                Toast.makeText(
                                                    context,
                                                    "No active bills to export for this date.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                exportDailyPdfLauncher.launch("Daily_Report_${selectedDate.toDateString()}.pdf")
                                            }
                                        }
                                        .padding(vertical = 14.dp, horizontal = AppTheme.spacing.md),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FileDownload,
                                        contentDescription = null,
                                        tint = onAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Export PDF",
                                        style = AppTheme.typography.titleMedium,
                                        color = onAccent
                                    )
                                }

                                val archivedClosure = report.closure
                                if (archivedClosure != null && !archivedClosure.pdfFilePath.isNullOrBlank()) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(AppTheme.radius.md)
                                            .background(AppTheme.colors.surface)
                                            .border(1.dp, AppTheme.colors.borderLight, AppTheme.radius.md)
                                            .bouncyClickable { selectedArchivedSheetReport = archivedClosure }
                                            .padding(vertical = 14.dp, horizontal = AppTheme.spacing.md),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = AppTheme.colors.textPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Archived PDF",
                                            style = AppTheme.typography.titleMedium,
                                            color = AppTheme.colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }

                        if (report.activeOrdersCount > 0) {
                            item(key = "daily_summary_header") {
                                SectionHeader(title = "Daily Summary")
                            }

                            item(key = "daily_summary_card") {
                                val stats = report.dayStats
                                val summaryRows = listOf(
                                    "GST Collected" to CurrencyFormatter.format(stats.gstCollected),
                                    "Discounts" to CurrencyFormatter.format(stats.discounts),
                                    "Cash" to CurrencyFormatter.format(stats.cash),
                                    "UPI" to CurrencyFormatter.format(stats.upi),
                                    "Card" to CurrencyFormatter.format(stats.card),
                                    "Average Bill" to CurrencyFormatter.format(stats.averageBill),
                                    "Highest Bill" to CurrencyFormatter.format(stats.highestBill),
                                    "Lowest Bill" to CurrencyFormatter.format(stats.lowestBill),
                                    "Items Sold" to stats.itemsSold.toString(),
                                    "Top Selling Item" to stats.topSellingItem,
                                    "Top Selling Category" to stats.topSellingCategory,
                                    "First Bill Time" to stats.openingTime,
                                    "Last Bill Time" to stats.currentTime
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(AppTheme.radius.lg)
                                        .background(AppTheme.colors.surface)
                                        .border(1.dp, AppTheme.colors.borderLight, AppTheme.radius.lg)
                                        .padding(AppTheme.spacing.md),
                                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)
                                ) {
                                    summaryRows.forEachIndexed { idx, (label, value) ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = label,
                                                style = AppTheme.typography.bodyMedium,
                                                color = AppTheme.colors.textSecondary
                                            )
                                            Text(
                                                text = value,
                                                style = AppTheme.typography.titleMedium,
                                                color = AppTheme.colors.textPrimary
                                            )
                                        }
                                        if (idx < summaryRows.lastIndex) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(1.dp)
                                                    .background(AppTheme.colors.divider)
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "hourly_chart_header") {
                                SectionHeader(title = "Hourly Sales")
                            }

                            item(key = "hourly_chart") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(260.dp)
                                        .clip(AppTheme.radius.lg)
                                        .background(AppTheme.colors.surface)
                                        .padding(AppTheme.spacing.md)
                                ) {
                                    BarChart(
                                        data = report.hourlyChartData.map {
                                            BarChartData(it.label, it.sales, it.orders)
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            if (report.topCategories.isNotEmpty()) {
                                item(key = "top_categories_header") {
                                    SectionHeader(title = "Top Categories")
                                }

                                item(key = "top_categories_donut") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(200.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        DonutChart(
                                            percentages = report.topCategories.map { it.percentage },
                                            colors = categoryColors,
                                            modifier = Modifier.size(160.dp)
                                        )
                                    }
                                }

                                items(
                                    count = report.topCategories.size,
                                    key = { index -> "cat_${report.topCategories[index].name}" }
                                ) { index ->
                                    val stat = report.topCategories[index]
                                    val dotColor = categoryColors.getOrElse(index) { categoryColors.last() }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(AppTheme.radius.md)
                                            .background(AppTheme.colors.surface)
                                            .padding(AppTheme.spacing.md),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(12.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(dotColor)
                                            )
                                            Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                                            Text(
                                                text = stat.name,
                                                style = AppTheme.typography.bodyMedium,
                                                color = AppTheme.colors.textPrimary
                                            )
                                            Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                                            Text(
                                                text = "${kotlin.math.round(stat.percentage * 100).toInt()}%",
                                                style = AppTheme.typography.labelMedium,
                                                color = AppTheme.colors.textSecondary
                                            )
                                        }
                                        Text(
                                            text = CurrencyFormatter.formatNoDecimals(stat.revenue),
                                            style = AppTheme.typography.titleMedium,
                                            color = AppTheme.colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "orders_header") {
                            SectionHeader(title = "Orders on ${selectedDate.toDisplayDate()}")
                        }

                        items(
                            count = report.allBills.size,
                            key = { index -> "bill_${report.allBills[index].bill.id}" }
                        ) { index ->
                            val billWithItems = report.allBills[index]
                            val canEditBill = BillEditManager.isBillEditable(billWithItems.bill, lastClosure)
                            RecentOrderItem(
                                billWithItems = billWithItems,
                                selectedInvoiceId = selectedInvoiceId,
                                onClick = { rect ->
                                    selectedInvoiceId = billWithItems.bill.id
                                    selectedInvoiceRect = rect
                                },
                                showBadge = true,
                                currentlyOpenCardId = currentlyOpenCardId,
                                onCardOpen = { currentlyOpenCardId = it },
                                isEditable = canEditBill,
                                onEdit = { editingBill = billWithItems },
                                onPrint = { viewModel.printBill(context, billWithItems) }
                            )
                        }
                    }
                }
            }
        }

        if (showDatePicker) {
            DailyReportDatePickerDialog(
                initialDate = selectedDate,
                today = today,
                onDismiss = { showDatePicker = false },
                onDateSelected = { picked ->
                    viewModel.setSelectedReportDate(picked)
                    showDatePicker = false
                }
            )
        }

        val activeArchived = selectedArchivedSheetReport
        if (activeArchived != null) {
            ArchivedReportActionSheet(
                report = activeArchived,
                onDismiss = { selectedArchivedSheetReport = null }
            )
        }

        EditBillOverlay(
            billWithItems = editingBill,
            menuItems = allMenuItems,
            onDismissRequest = { editingBill = null },
            onSaveChanges = { updatedItems, reprintCustomer, printAddOnKot ->
                val target = editingBill ?: return@EditBillOverlay
                viewModel.updateBill(
                    context = context,
                    original = target,
                    updatedItems = updatedItems,
                    reprintCustomerCopy = reprintCustomer,
                    printAddOnKot = printAddOnKot
                ) { _, msg ->
                    editingBill = null
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun DateNavigatorBar(
    selectedDate: SelectedReportDate,
    isToday: Boolean,
    isClosed: Boolean,
    onPrevDay: () -> Unit,
    onNextDay: () -> Unit,
    onPickDate: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppTheme.radius.lg)
            .background(AppTheme.colors.surface)
            .border(1.dp, AppTheme.colors.borderLight, AppTheme.radius.lg)
            .padding(AppTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AppTheme.colors.surfaceLighter)
                .bouncyClickable(onClick = onPrevDay),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = "Previous Day",
                tint = AppTheme.colors.textPrimary
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = AppTheme.spacing.sm)
                .clip(AppTheme.radius.md)
                .bouncyClickable(onClick = onPickDate)
                .padding(vertical = 8.dp, horizontal = AppTheme.spacing.sm),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.CalendarMonth,
                contentDescription = null,
                tint = AppTheme.colors.accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = selectedDate.toDisplayDate(),
                style = AppTheme.typography.titleMedium,
                color = AppTheme.colors.textPrimary
            )
            if (isToday || isClosed) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(AppTheme.radius.full)
                        .background(AppTheme.colors.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (isToday && isClosed) "Today • Closed" else if (isClosed) "Closed" else "Today",
                        style = AppTheme.typography.labelMedium,
                        color = AppTheme.colors.accent
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(AppTheme.colors.surfaceLighter)
                .alpha(if (isToday) 0.35f else 1f)
                .let { mod ->
                    if (isToday) mod else mod.bouncyClickable(onClick = onNextDay)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Next Day",
                tint = if (isToday) AppTheme.colors.textSecondary else AppTheme.colors.textPrimary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DailyReportDatePickerDialog(
    initialDate: SelectedReportDate,
    today: SelectedReportDate,
    onDismiss: () -> Unit,
    onDateSelected: (SelectedReportDate) -> Unit
) {
    val todayUtcMs = remember(today) { today.toUtcMidnightMillis() }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.toUtcMidnightMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                return utcTimeMillis <= todayUtcMs
            }

            override fun isSelectableYear(year: Int): Boolean {
                return year <= today.year
            }
        }
    )
    val onAccent = if (AppTheme.colors.accent.luminance() > 0.5f) Color.Black else Color.White
    val pickerColors = DatePickerDefaults.colors(
        containerColor = AppTheme.colors.surface,
        titleContentColor = AppTheme.colors.textSecondary,
        headlineContentColor = AppTheme.colors.textPrimary,
        weekdayContentColor = AppTheme.colors.textSecondary,
        subheadContentColor = AppTheme.colors.textPrimary,
        navigationContentColor = AppTheme.colors.textPrimary,
        yearContentColor = AppTheme.colors.textPrimary,
        disabledYearContentColor = AppTheme.colors.textSecondary.copy(alpha = 0.4f),
        currentYearContentColor = AppTheme.colors.accent,
        selectedYearContentColor = onAccent,
        selectedYearContainerColor = AppTheme.colors.accent,
        dayContentColor = AppTheme.colors.textPrimary,
        disabledDayContentColor = AppTheme.colors.textSecondary.copy(alpha = 0.35f),
        selectedDayContentColor = onAccent,
        selectedDayContainerColor = AppTheme.colors.accent,
        todayContentColor = AppTheme.colors.accent,
        todayDateBorderColor = AppTheme.colors.accent,
        dividerColor = AppTheme.colors.divider
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = pickerColors,
        confirmButton = {
            TextButton(
                onClick = {
                    val pickedMs = datePickerState.selectedDateMillis
                    if (pickedMs != null) {
                        onDateSelected(SelectedReportDate.fromUtcMidnightMillis(pickedMs))
                    } else {
                        onDismiss()
                    }
                }
            ) {
                Text("Select", color = AppTheme.colors.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = AppTheme.colors.textSecondary)
            }
        }
    ) {
        DatePicker(
            state = datePickerState,
            colors = pickerColors
        )
    }
}

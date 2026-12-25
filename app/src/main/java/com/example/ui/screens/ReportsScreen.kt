package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.LocalAtm
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.*
import com.example.ui.theme.AppTheme
import com.example.util.CurrencyFormatter

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun ReportsScreen(
    selectedTab: NavItem,
    onTabSelected: (NavItem) -> Unit,
    onMenuClick: () -> Unit = {},
    onReportsLongClick: (() -> Unit)? = null,
    showReportsDot: Boolean = false,
    onDayClosingClick: () -> Unit = {},
    viewModel: ReportsViewModel = viewModel()
) {
    val selectedTimeFilter by viewModel.selectedTimeFilter.collectAsState()
    val totalSales by viewModel.totalSales.collectAsState()
    val totalOrders by viewModel.totalOrders.collectAsState()
    val topCategories by viewModel.topCategories.collectAsState()
    val salesChartData by viewModel.salesChartData.collectAsState()
    val recentTransactions by viewModel.recentTransactions.collectAsState()
    val archivedReports by viewModel.archivedReports.collectAsState()
    val archivedReportsCount by viewModel.archivedReportsCount.collectAsState()
    val lastClosure by viewModel.lastClosureState.collectAsState()
    val billingViewModel: BillingViewModel = viewModel()
    val allMenuItems by billingViewModel.allMenuItems.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var selectedReport by remember { mutableStateOf<com.example.data.DailyClosure?>(null) }
    var currentlyOpenCardId by remember { mutableStateOf<Any?>(null) }
    var editingBill by remember { mutableStateOf<com.example.data.BillWithItems?>(null) }
    
    var showTransactionHistory by remember { mutableStateOf(false) }
    var showAllArchivedReports by remember { mutableStateOf(false) }
    var showDailyReportByDate by remember { mutableStateOf(false) }

    androidx.activity.compose.BackHandler(enabled = showTransactionHistory && !showDailyReportByDate && selectedTab == NavItem.Reports) {
        showTransactionHistory = false
    }
    androidx.activity.compose.BackHandler(enabled = showAllArchivedReports && !showDailyReportByDate && selectedTab == NavItem.Reports) {
        showAllArchivedReports = false
    }
    androidx.activity.compose.BackHandler(enabled = showDailyReportByDate && selectedTab == NavItem.Reports) {
        showDailyReportByDate = false
    }
    
    var selectedInvoiceId by remember { mutableStateOf<Int?>(null) }
    
    var selectedInvoiceRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val selectedInvoice = recentTransactions.find { it.bill.id == selectedInvoiceId }
    val isSelectedInvoiceEditable = selectedInvoice?.let {
        com.example.util.BillEditManager.isBillEditable(it.bill, lastClosure)
    } ?: false

    if (showDailyReportByDate) {
        DailyReportByDateScreen(
            onBackClick = { showDailyReportByDate = false },
            viewModel = viewModel
        )
        return
    }

    if (showTransactionHistory) {
        TransactionHistoryScreen(
            onBackClick = { showTransactionHistory = false },
            viewModel = viewModel
        )
        return
    }

    if (showAllArchivedReports) {
        ArchivedReportsHistoryScreen(
            onBackClick = { showAllArchivedReports = false },
            onOpenDailyReportByDate = { dateStr ->
                if (dateStr != null) {
                    viewModel.selectReportDateFromString(dateStr)
                }
                showDailyReportByDate = true
            },
            viewModel = viewModel
        )
        return
    }

    val timeFilters = listOf("Today", "This Week", "This Month")
    val selectedFilterIndex = timeFilters.indexOf(selectedTimeFilter).takeIf { it >= 0 } ?: 0

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val dynamicTopPadding = 68.dp + (screenHeight * 0.02f)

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
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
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
                    title = "Reports",
                    onMenuClick = onMenuClick,
                    trailingIcon = Icons.Rounded.CalendarMonth,
                    onTrailingClick = { showDailyReportByDate = true },
                    trailingContentDescription = "Daily Report by Date",
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = AppTheme.spacing.lg)
                )
            }
        },
        bottomBar = {
        }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = AppTheme.spacing.lg),
            contentPadding = PaddingValues(
                top = dynamicTopPadding + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = 110.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.lg)
        ) {
            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                SegmentedControl(
                    items = timeFilters,
                    selectedIndex = selectedFilterIndex,
                    onItemSelected = { index ->
                        viewModel.setTimeFilter(timeFilters[index])
                    }
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppTheme.radius.md)
                        .background(AppTheme.colors.surface)
                        .bouncyClickable { showDailyReportByDate = true }
                        .padding(AppTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(50))
                                .background(AppTheme.colors.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = null,
                                tint = AppTheme.colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                        Column {
                            Text(
                                text = "Daily Report by Date",
                                style = AppTheme.typography.titleMedium,
                                color = AppTheme.colors.textPrimary
                            )
                            Text(
                                text = "Pick any date to view & export",
                                style = AppTheme.typography.labelMedium,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = AppTheme.colors.textSecondary
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
                ) {


                    StatisticsCard(
                        title = "Total Sales",
                        value = CurrencyFormatter.formatNoDecimals(totalSales),
                        subtitle = selectedTimeFilter,
                        icon = Icons.Rounded.LocalAtm,
                        modifier = Modifier.weight(1f)
                    )

                    StatisticsCard(
                        title = "Total Orders",
                        value = totalOrders.toString(),
                        subtitle = selectedTimeFilter,
                        icon = Icons.Rounded.RestaurantMenu,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            
            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                SectionHeader(
                    title = "Recent Transactions",
                    actionText = "View all",
                    onActionClick = { showTransactionHistory = true }
                )
            }

            if (recentTransactions.isEmpty()) {
                item {
                    EmptyState(
                        title = "No recent transactions",
                        subtitle = "Your completed bills will appear here",
                        icon = Icons.Rounded.BarChart
                    )
                }
            } else {
                items(count = recentTransactions.size, key = { index -> recentTransactions[index].bill.id }) { index ->
                    val billWithItems = recentTransactions[index]
                    val canEditBill = com.example.util.BillEditManager.isBillEditable(billWithItems.bill, lastClosure)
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

            if (totalOrders == 0) {
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                    EmptyState(
                        icon = Icons.Rounded.BarChart,
                        title = "No sales yet",
                        subtitle = "Complete your first bill to see reports."
                    )
                }
            } else {
                item {
                    SectionHeader(title = "Sales Overview")
                }
                
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .clip(AppTheme.radius.lg)
                            .background(AppTheme.colors.surface)
                            .padding(AppTheme.spacing.md)
                    ) {
                        BarChart(
                            data = salesChartData.map { 
                                BarChartData(it.label, it.sales, it.orders) 
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    SectionHeader(title = "Top Categories")
                }
                
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val colors = listOf(
                            AppTheme.colors.accent,
                            Color(0xFF81C784),
                            Color(0xFF64B5F6),
                            Color(0xFFFFB74D),
                            Color(0xFFE57373)
                        )
                        DonutChart(
                            percentages = topCategories.map { it.percentage },
                            colors = colors,
                            modifier = Modifier.size(160.dp)
                        )
                    }
                }
                
                items(count = topCategories.size, key = { index -> topCategories[index].name }) { index ->
                    val stat = topCategories[index]
                    val colors = listOf(
                        AppTheme.colors.accent,
                        Color(0xFF81C784),
                        Color(0xFF64B5F6),
                        Color(0xFFFFB74D),
                        Color(0xFFE57373)
                    )
                    val dotColor = colors.getOrElse(index) { colors.last() }
                    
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

            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                SectionHeader(
                    title = "Archived Daily Reports",
                    actionText = if (archivedReportsCount > 5) "View all" else null,
                    onActionClick = if (archivedReportsCount > 5) ({ showAllArchivedReports = true }) else null
                )
            }

            if (archivedReports.isEmpty()) {
                item {
                    EmptyState(
                        title = "No archived reports",
                        subtitle = "Close a business day to generate a report",
                        icon = Icons.Rounded.EventAvailable
                    )
                }
            } else {
                items(count = archivedReports.size, key = { index -> archivedReports[index].id }) { index ->
                    val report = archivedReports[index]
                    ArchivedReportRow(
                        report = report,
                        onClick = { selectedReport = report }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.md))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppTheme.radius.md)
                        .background(AppTheme.colors.surface)
                        .bouncyClickable { onDayClosingClick() }
                        .padding(AppTheme.spacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(50))
                                .background(AppTheme.colors.accent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EventAvailable,
                                contentDescription = null,
                                tint = AppTheme.colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                        Column {
                            Text(
                                text = "Day Closing",
                                style = AppTheme.typography.titleMedium,
                                color = AppTheme.colors.textPrimary
                            )
                            Text(
                                text = "Close business day & export summary",
                                style = AppTheme.typography.labelMedium,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = AppTheme.colors.textSecondary
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.xxl))
            }
        }

    val activeReport = selectedReport
    if (activeReport != null) {
        ArchivedReportActionSheet(
            report = activeReport,
            onViewDailyReport = {
                viewModel.selectReportDateFromString(activeReport.dateString)
                showDailyReportByDate = true
            },
            onDismiss = { selectedReport = null }
        )
    }
}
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
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun ArchivedReportRow(
    report: com.example.data.DailyClosure,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppTheme.radius.md)
            .background(AppTheme.colors.surface)
            .bouncyClickable(onClick = onClick)
            .padding(AppTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = report.dateString,
                style = AppTheme.typography.titleMedium,
                color = AppTheme.colors.textPrimary
            )
            Text(
                text = "${report.totalOrders} Orders • ${CurrencyFormatter.formatNoDecimals(report.totalSales)}",
                style = AppTheme.typography.labelMedium,
                color = AppTheme.colors.textSecondary
            )
        }
        if (!report.pdfFilePath.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "View PDF",
                tint = AppTheme.colors.textSecondary
            )
        }
    }
}

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
internal fun ArchivedReportActionSheet(
    report: com.example.data.DailyClosure,
    onViewDailyReport: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AppTheme.colors.background,
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(color = AppTheme.colors.borderLight) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppTheme.spacing.lg)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = "Report: ${report.dateString}",
                style = AppTheme.typography.titleLarge,
                color = AppTheme.colors.textPrimary,
                modifier = Modifier.padding(bottom = AppTheme.spacing.md)
            )

            val pdfPath = report.pdfFilePath
            val items = buildList {
                if (onViewDailyReport != null) {
                    add("View Full Daily Report" to onViewDailyReport)
                }
                if (!pdfPath.isNullOrBlank()) {
                    add("View PDF" to {
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                setDataAndType(android.net.Uri.parse(pdfPath), "application/pdf")
                                flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            }
                            context.startActivity(intent)
                        } catch (e: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(context, "No PDF viewer app installed.", android.widget.Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            e.printStackTrace()
                            android.widget.Toast.makeText(context, "Unable to open PDF.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    })
                    add("Share PDF" to {
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse(pdfPath))
                                flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            }
                            context.startActivity(android.content.Intent.createChooser(intent, "Share Report"))
                        } catch (e: Exception) {
                            e.printStackTrace()
                            android.widget.Toast.makeText(context, "Unable to share PDF.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    })
                }
                add("Cancel" to onDismiss)
            }

            items.forEach { (title, onClick) ->
                Text(
                    text = title,
                    style = AppTheme.typography.bodyLarge,
                    color = if (title == "Cancel") AppTheme.colors.textSecondary else AppTheme.colors.textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppTheme.radius.md)
                        .bouncyClickable {
                            onClick()
                            if (title != "Cancel") onDismiss()
                        }
                        .padding(AppTheme.spacing.md)
                )
            }
        }
    }
}

@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun ArchivedReportsHistoryScreen(
    onBackClick: () -> Unit,
    onOpenDailyReportByDate: (String?) -> Unit = {},
    viewModel: ReportsViewModel
) {
    val allReports by viewModel.allArchivedReports.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var selectedReport by remember { mutableStateOf<com.example.data.DailyClosure?>(null) }

    val filteredReports = remember(allReports, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isBlank()) {
            allReports
        } else {
            allReports.filter { it.dateString.contains(trimmed, ignoreCase = true) }
        }
    }

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val dynamicTopPadding = 68.dp + (screenHeight * 0.02f)

    AppScaffold(
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppTheme.colors.background)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .bouncyClickable { onBackClick() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = AppTheme.colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                    Text(
                        text = "Archived Daily Reports",
                        style = AppTheme.typography.titleLarge,
                        color = AppTheme.colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(AppTheme.colors.surface)
                            .bouncyClickable { onOpenDailyReportByDate(null) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = "Pick Date",
                            tint = AppTheme.colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = AppTheme.spacing.lg),
            contentPadding = PaddingValues(
                top = dynamicTopPadding + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = 40.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
        ) {
            item {
                AppSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search by date (e.g. 2026-12)"
                )
            }

            if (filteredReports.isEmpty()) {
                item {
                    EmptyState(
                        title = "No archived reports found",
                        subtitle = if (searchQuery.isNotBlank()) "Try a different date filter" else "Close a business day to generate a report",
                        icon = Icons.Rounded.EventAvailable
                    )
                }
            } else {
                items(count = filteredReports.size, key = { index -> filteredReports[index].id }) { index ->
                    val report = filteredReports[index]
                    ArchivedReportRow(
                        report = report,
                        onClick = { selectedReport = report }
                    )
                }
            }
        }
    }

    val activeReport = selectedReport
    if (activeReport != null) {
        ArchivedReportActionSheet(
            report = activeReport,
            onViewDailyReport = { onOpenDailyReportByDate(activeReport.dateString) },
            onDismiss = { selectedReport = null }
        )
    }
}

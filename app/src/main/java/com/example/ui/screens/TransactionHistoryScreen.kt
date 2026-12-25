package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.*
import com.example.ui.theme.AppTheme
import kotlinx.coroutines.launch

@Composable
fun TransactionHistoryScreen(
    onBackClick: () -> Unit,
    viewModel: ReportsViewModel
) {
    val searchQuery by viewModel.historySearchQuery.collectAsState()
    val selectedTimeFilter by viewModel.historyTimeFilter.collectAsState()
    val historyBills by viewModel.filteredHistoryBills.collectAsState()
    val allTimeLimit by viewModel.allTimeLimit.collectAsState()
    val lastClosure by viewModel.lastClosureState.collectAsState()
    val billingViewModel: BillingViewModel = viewModel()
    val allMenuItems by billingViewModel.allMenuItems.collectAsState()

    val timeFilters = listOf("All Time", "Today", "Yesterday", "This Week", "This Month")

    var currentlyOpenCardId by remember { mutableStateOf<Any?>(null) }
    var selectedInvoice by remember { mutableStateOf<com.example.data.BillWithItems?>(null) }
    var editingBill by remember { mutableStateOf<com.example.data.BillWithItems?>(null) }
    val scope = rememberCoroutineScope()

    var selectedInvoiceRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val isSelectedInvoiceEditable = selectedInvoice?.let {
        com.example.util.BillEditManager.isBillEditable(it.bill, lastClosure)
    } ?: false
    val context = androidx.compose.ui.platform.LocalContext.current

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val dynamicTopPadding = 68.dp + (screenHeight * 0.02f)

    Box(modifier = Modifier.fillMaxSize()) {
        InvoicePreviewOverlay(
            isVisible = selectedInvoice != null,
            billWithItems = selectedInvoice,
            sourceRect = selectedInvoiceRect,
            onDismissRequest = { selectedInvoice = null },
            isEditable = isSelectedInvoiceEditable,
            onEditBill = {
                val target = selectedInvoice
                selectedInvoice = null
                if (target != null) editingBill = target
            },
            onCancelBill = {
                val targetId = selectedInvoice?.bill?.id ?: return@InvoicePreviewOverlay
                selectedInvoice = null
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
                        text = "Transaction History",
                        style = AppTheme.typography.titleLarge,
                        color = AppTheme.colors.textPrimary
                    )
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
                    onQueryChange = { viewModel.setHistorySearchQuery(it) },
                    placeholder = "Search by order number"
                )
            }

            item {
                CategoryChips(
                    categories = timeFilters,
                    selectedCategory = selectedTimeFilter,
                    onCategorySelected = { viewModel.setHistoryTimeFilter(it) }
                )
            }
            
            item {
                Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
            }

            if (historyBills.isEmpty()) {
                item {
                    EmptyState(
                        title = "No transactions found",
                        subtitle = "Try adjusting your filters",
                        icon = Icons.Rounded.BarChart
                    )
                }
            } else {
                items(
                    count = historyBills.size,
                    key = { historyBills[it].id }
                ) { index ->
                    val bill = historyBills[index]
                    val canEditBill = com.example.util.BillEditManager.isBillEditable(bill, lastClosure)
                    RecentOrderItem(
                        bill = bill,
                        selectedInvoiceId = selectedInvoice?.bill?.id,
                        onClick = { rect ->
                            scope.launch {
                                val loaded = viewModel.getBillWithItems(bill.id)
                                if (loaded != null) {
                                    selectedInvoiceRect = rect
                                    selectedInvoice = loaded
                                }
                            }
                        },
                        showBadge = true,
                        currentlyOpenCardId = currentlyOpenCardId,
                        onCardOpen = { currentlyOpenCardId = it },
                        isEditable = canEditBill,
                        onEdit = {
                            scope.launch {
                                editingBill = viewModel.getBillWithItems(bill.id)
                            }
                        },
                        onPrint = {
                            viewModel.printBillById(context, bill.id)
                        }
                    )
                }

                if (selectedTimeFilter == "All Time" && searchQuery.isBlank() && historyBills.size >= allTimeLimit) {
                    item(key = "load_more_history") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppTheme.radius.md)
                                .background(AppTheme.colors.surface)
                                .border(1.dp, AppTheme.colors.borderLight, AppTheme.radius.md)
                                .bouncyClickable { viewModel.loadMoreHistory() }
                                .padding(vertical = AppTheme.spacing.md),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Load Older Orders",
                                style = AppTheme.typography.labelMedium,
                                color = AppTheme.colors.accent
                            )
                        }
                    }
                }
            }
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

package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BillItem
import com.example.data.BillWithItems
import com.example.data.MenuItem
import com.example.util.BillEditManager
import com.example.util.CurrencyFormatter
import com.example.util.GstCalculator
import com.example.ui.theme.AppTheme
import kotlin.math.abs

@Composable
fun EditBillOverlay(
    billWithItems: BillWithItems?,
    menuItems: List<MenuItem>,
    onDismissRequest: () -> Unit,
    onSaveChanges: (updatedItems: List<BillItem>, reprintCustomerCopy: Boolean, printAddOnKot: Boolean) -> Unit
) {
    val host = LocalFullScreenOverlayHost.current
    val overlayKey = remember { Any() }
    val currentBill by rememberUpdatedState(billWithItems)
    val currentMenu by rememberUpdatedState(menuItems)
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    val currentSave by rememberUpdatedState(onSaveChanges)

    if (host != null) {
        DisposableEffect(billWithItems != null, host) {
            if (billWithItems != null) {
                host.setOverlay(overlayKey) {
                    val activeBill = currentBill
                    if (activeBill != null) {
                        EditBillHostedWrapper(
                            billWithItems = activeBill,
                            menuItems = currentMenu,
                            onDismissRequest = currentDismiss,
                            onSaveChanges = currentSave
                        )
                    }
                }
            } else {
                host.setOverlay(overlayKey, null)
            }
            onDispose {
                host.setOverlay(overlayKey, null)
            }
        }
        return
    }

    if (billWithItems != null) {
        EditBillHostedWrapper(
            billWithItems = billWithItems,
            menuItems = menuItems,
            onDismissRequest = onDismissRequest,
            onSaveChanges = onSaveChanges
        )
    }
}

@Composable
private fun EditBillHostedWrapper(
    billWithItems: BillWithItems,
    menuItems: List<MenuItem>,
    onDismissRequest: () -> Unit,
    onSaveChanges: (updatedItems: List<BillItem>, reprintCustomerCopy: Boolean, printAddOnKot: Boolean) -> Unit
) {
    BackHandler {
        onDismissRequest()
    }

    var entered by remember(billWithItems.bill.id) { mutableStateOf(false) }
    LaunchedEffect(billWithItems.bill.id) {
        entered = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {}
    ) {
        AnimatedVisibility(
            visible = entered,
            enter = fadeIn(animationSpec = PremiumMotion.defaultSpring()) + slideInVertically(
                initialOffsetY = { it / 3 },
                animationSpec = PremiumMotion.defaultSpring()
            ),
            exit = fadeOut(animationSpec = PremiumMotion.defaultSpring()) + slideOutVertically(
                targetOffsetY = { it / 3 },
                animationSpec = PremiumMotion.defaultSpring()
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            EditBillOverlayContent(
                billWithItems = billWithItems,
                menuItems = menuItems,
                onDismissRequest = onDismissRequest,
                onSaveChanges = onSaveChanges
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditBillOverlayContent(
    billWithItems: BillWithItems,
    menuItems: List<MenuItem>,
    onDismissRequest: () -> Unit,
    onSaveChanges: (updatedItems: List<BillItem>, reprintCustomerCopy: Boolean, printAddOnKot: Boolean) -> Unit
) {
    val bill = billWithItems.bill
    var editedItems by remember(bill.id) { mutableStateOf(billWithItems.items) }
    var searchQuery by remember(bill.id) { mutableStateOf("") }
    var selectedCategory by remember(bill.id) { mutableStateOf("All") }
    var reprintCustomerCopy by remember(bill.id) { mutableStateOf(true) }
    var printAddOnKot by remember(bill.id) { mutableStateOf(true) }
    var isSaving by remember(bill.id) { mutableStateOf(false) }

    val isDeliveryMode = bill.orderMode.equals("Delivery", ignoreCase = true)

    val categories = remember(menuItems) {
        listOf("All") + menuItems.filter { it.isActive }.map { it.category }.distinct().filter { it.isNotBlank() }
    }

    val filteredMenu = remember(menuItems, searchQuery, selectedCategory, isDeliveryMode) {
        menuItems.filter { item ->
            item.isActive &&
                (!isDeliveryMode || item.deliveryPrice != null) &&
                (selectedCategory == "All" || item.category == selectedCategory) &&
                (searchQuery.isBlank() || item.name.contains(searchQuery.trim(), ignoreCase = true))
        }
    }

    val subtotal = remember(editedItems) { editedItems.sumOf { it.price * it.quantity } }
    val clampedDiscount = bill.discountAmount.coerceIn(0.0, subtotal.coerceAtLeast(0.0))
    val taxBreakdown = remember(subtotal, bill.gstRatePercent, bill.isGstInclusive, clampedDiscount) {
        GstCalculator.calculate(
            subtotal = subtotal,
            gstRatePercent = bill.gstRatePercent,
            isGstEnabled = bill.gstRatePercent > 0.0,
            isInclusive = bill.isGstInclusive,
            discountAmount = clampedDiscount
        )
    }

    val addOnKotItems = remember(billWithItems.items, editedItems) {
        BillEditManager.computeAddOnKotItems(billWithItems.items, editedItems)
    }
    val addOnCount = remember(addOnKotItems) { addOnKotItems.sumOf { it.quantity } }
    val totalDelta = taxBreakdown.grandTotal - bill.totalAmount

    fun updateItemQty(index: Int, delta: Int) {
        editedItems = editedItems.mapIndexedNotNull { i, item ->
            if (i != index) {
                item
            } else {
                val nextQty = item.quantity + delta
                if (nextQty > 0) item.copy(quantity = nextQty) else null
            }
        }
    }

    fun addMenuItemToBill(menuItem: MenuItem) {
        val unitPrice = if (isDeliveryMode && menuItem.deliveryPrice != null) {
            menuItem.deliveryPrice
        } else {
            menuItem.price
        }
        val existingIdx = editedItems.indexOfFirst {
            (it.menuItemId > 0 && it.menuItemId == menuItem.id && it.price == unitPrice) ||
                (it.menuItemName.equals(menuItem.name, ignoreCase = true) && it.price == unitPrice)
        }
        editedItems = if (existingIdx >= 0) {
            editedItems.mapIndexed { idx, item ->
                if (idx == existingIdx) item.copy(quantity = item.quantity + 1) else item
            }
        } else {
            editedItems + BillItem(
                billId = bill.id,
                menuItemId = menuItem.id,
                menuItemName = menuItem.name,
                menuItemCategory = menuItem.category,
                quantity = 1,
                price = unitPrice
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(AppTheme.radius.md)
                        .background(AppTheme.colors.accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = AppTheme.colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column {
                    Text(
                        text = "Edit Bill #${bill.displayInvoiceNumber()}",
                        style = AppTheme.typography.titleLarge,
                        color = AppTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${bill.orderMode} • ${editedItems.sumOf { it.quantity }} items",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(AppTheme.radius.md)
                    .background(AppTheme.colors.surface)
                    .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.md)
                    .bouncyClickable { onDismissRequest() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = AppTheme.colors.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Scrollable Items + Menu Picker
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = AppTheme.spacing.lg,
                vertical = AppTheme.spacing.sm
            ),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
        ) {
            item {
                SectionHeader(title = "Current Bill Items")
                if (editedItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppTheme.radius.lg)
                            .background(AppTheme.colors.surface)
                            .border(AppTheme.dimensions.borderThickness, Color(0xFFE53935).copy(alpha = 0.3f), AppTheme.radius.lg)
                            .padding(AppTheme.spacing.md)
                    ) {
                        Text(
                            text = "No items left on this bill. Add an item below or use Void Bill instead.",
                            style = AppTheme.typography.bodyMedium,
                            color = Color(0xFFE57373)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(AppTheme.elevations.sm, AppTheme.radius.lg)
                            .clip(AppTheme.radius.lg)
                            .background(AppTheme.colors.surface)
                            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.lg)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            editedItems.forEachIndexed { index, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.menuItemName,
                                            style = AppTheme.typography.bodyLarge,
                                            color = AppTheme.colors.textPrimary
                                        )
                                        Text(
                                            text = "${CurrencyFormatter.format(item.price)} each",
                                            style = AppTheme.typography.bodyMedium,
                                            color = AppTheme.colors.textSecondary
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(AppTheme.radius.sm)
                                                .background(AppTheme.colors.surfaceLighter)
                                                .bouncyClickable { updateItemQty(index, -1) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Remove,
                                                contentDescription = "Decrease",
                                                tint = AppTheme.colors.textPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Text(
                                            text = item.quantity.toString(),
                                            style = AppTheme.typography.titleMedium,
                                            color = AppTheme.colors.textPrimary
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(AppTheme.radius.sm)
                                                .background(AppTheme.colors.accent.copy(alpha = 0.18f))
                                                .bouncyClickable { updateItemQty(index, 1) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Add,
                                                contentDescription = "Increase",
                                                tint = AppTheme.colors.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = CurrencyFormatter.formatNoDecimals(item.price * item.quantity),
                                        style = AppTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                        color = AppTheme.colors.textPrimary
                                    )
                                }
                                if (index < editedItems.size - 1) {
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
                }
            }

            item {
                SectionHeader(title = "Add More Items")
                AppSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search menu items to add..."
                )
                if (categories.size > 1) {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                    CategoryChips(
                        categories = categories,
                        selectedCategory = selectedCategory,
                        onCategorySelected = { selectedCategory = it }
                    )
                }
            }

            if (filteredMenu.isEmpty()) {
                item {
                    Text(
                        text = "No matching items available.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
            } else {
                items(
                    items = filteredMenu,
                    key = { it.id }
                ) { menuItem ->
                    val effectivePrice = if (isDeliveryMode && menuItem.deliveryPrice != null) {
                        menuItem.deliveryPrice
                    } else {
                        menuItem.price
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppTheme.radius.lg)
                            .background(AppTheme.colors.surface)
                            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.lg)
                            .liftClickable { addMenuItemToBill(menuItem) }
                            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = menuItem.name,
                                    style = AppTheme.typography.bodyLarge,
                                    color = AppTheme.colors.textPrimary
                                )
                                Text(
                                    text = "${menuItem.category} • ${CurrencyFormatter.format(effectivePrice)}",
                                    style = AppTheme.typography.bodyMedium,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(AppTheme.radius.sm)
                                    .background(AppTheme.colors.accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "+ Add",
                                    style = AppTheme.typography.labelMedium,
                                    color = AppTheme.colors.accent
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Summary & Print Controls Dock
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppTheme.colors.surface)
                .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.08f))
                .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Updated Total",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textSecondary
                        )
                        val deltaText = when {
                            abs(totalDelta) < 0.005 -> "No total change"
                            totalDelta > 0 -> "+${CurrencyFormatter.format(totalDelta)} vs original"
                            else -> "-${CurrencyFormatter.format(abs(totalDelta))} vs original"
                        }
                        Text(
                            text = deltaText,
                            style = AppTheme.typography.labelMedium,
                            color = if (totalDelta > 0.005) AppTheme.colors.accent else AppTheme.colors.textSecondary
                        )
                    }
                    AnimatedContent(
                        targetState = CurrencyFormatter.format(taxBreakdown.grandTotal),
                        transitionSpec = {
                            fadeIn(animationSpec = PremiumMotion.defaultSpring()) togetherWith
                                fadeOut(animationSpec = PremiumMotion.defaultSpring())
                        },
                        label = "editBillGrandTotal"
                    ) { formattedTotal ->
                        Text(
                            text = formattedTotal,
                            style = AppTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = AppTheme.colors.accent
                        )
                    }
                }

                Spacer(modifier = Modifier.height(AppTheme.spacing.xs))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Switch(
                            checked = printAddOnKot && addOnCount > 0,
                            onCheckedChange = { printAddOnKot = it },
                            enabled = addOnCount > 0,
                            modifier = Modifier.scale(0.8f),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AppTheme.colors.background,
                                checkedTrackColor = AppTheme.colors.accent,
                                uncheckedThumbColor = AppTheme.colors.textSecondary,
                                uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                                uncheckedBorderColor = Color.Transparent
                            )
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (addOnCount > 0) "Add-On KOT (+$addOnCount)" else "Add-On KOT",
                            style = AppTheme.typography.labelMedium,
                            color = if (addOnCount > 0) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Switch(
                            checked = reprintCustomerCopy,
                            onCheckedChange = { reprintCustomerCopy = it },
                            modifier = Modifier.scale(0.8f),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = AppTheme.colors.background,
                                checkedTrackColor = AppTheme.colors.accent,
                                uncheckedThumbColor = AppTheme.colors.textSecondary,
                                uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                                uncheckedBorderColor = Color.Transparent
                            )
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Reprint Bill",
                            style = AppTheme.typography.labelMedium,
                            color = AppTheme.colors.textPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(modifier = Modifier.height(AppTheme.spacing.sm))

                PrimaryButton(
                    text = if (isSaving) "Saving..." else "Save Changes",
                    enabled = editedItems.isNotEmpty() && !isSaving,
                    onClick = {
                        isSaving = true
                        onSaveChanges(
                            editedItems,
                            reprintCustomerCopy,
                            printAddOnKot && addOnCount > 0
                        )
                    }
                )
            }
        }
    }
}

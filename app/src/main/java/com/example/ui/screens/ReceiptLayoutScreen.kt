package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDatabase
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.GstPreferencesRepository
import com.example.data.InvoiceNumberConfig
import com.example.data.InvoiceNumberPreferencesRepository
import com.example.data.PrinterPreferencesRepository
import com.example.data.RestaurantProfile
import com.example.ui.components.AppTopBar
import com.example.ui.components.PremiumMotion
import com.example.ui.components.PremiumTextField
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedControl
import com.example.ui.components.liftClickable
import com.example.ui.theme.AppTheme
import com.example.util.GstCalculator
import com.example.util.InvoiceNumberGenerator
import com.example.util.ReceiptFormatter
import com.example.util.ReceiptSettingsSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val receiptLayoutPersistScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

@Composable
fun ReceiptLayoutScreen(
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val db = remember { AppDatabase.getDatabase(context) }
    val prefRepo = remember { PrinterPreferencesRepository(context) }
    val gstRepo = remember { GstPreferencesRepository(context) }
    val invoiceRepo = remember { InvoiceNumberPreferencesRepository(context) }
    val profileDao = remember { db.restaurantProfileDao() }
    val scope = rememberCoroutineScope()

    val resName by prefRepo.resNameFlow.collectAsState(initial = "")
    val resAddress by prefRepo.resAddressFlow.collectAsState(initial = "")
    val resPhone by prefRepo.resPhoneFlow.collectAsState(initial = "")
    val resGst by prefRepo.resGstFlow.collectAsState(initial = "")
    val resFssai by prefRepo.resFssaiFlow.collectAsState(initial = "")
    val cashierName by prefRepo.cashierNameFlow.collectAsState(initial = "Manager")
    val invoiceFooter by prefRepo.invoiceFooterFlow.collectAsState(initial = "")
    val thankYouMsg by prefRepo.thankYouMsgFlow.collectAsState(initial = "Thank you for visiting!")
    val qrCodeContent by prefRepo.qrCodeContentFlow.collectAsState(initial = "")
    val paperSize by prefRepo.paperSizeFlow.collectAsState(initial = 58)

    val printDate by prefRepo.printDateFlow.collectAsState(initial = true)
    val printTime by prefRepo.printTimeFlow.collectAsState(initial = true)
    val printCashier by prefRepo.printCashierFlow.collectAsState(initial = true)
    val printPaymentMethod by prefRepo.printPaymentMethodFlow.collectAsState(initial = true)
    val printQr by prefRepo.printQrFlow.collectAsState(initial = true)
    val printOrderType by prefRepo.printOrderTypeFlow.collectAsState(initial = true)
    val printGstBreakdown by prefRepo.printGstBreakdownFlow.collectAsState(initial = true)
    val printDiscount by prefRepo.printDiscountFlow.collectAsState(initial = true)

    val restaurantGstRate by gstRepo.restaurantGstPercent.collectAsState(initial = 5.0)
    val restaurantGstInclusive by gstRepo.restaurantGstInclusive.collectAsState(initial = false)
    val invoiceConfig by invoiceRepo.configFlow.collectAsState(initial = InvoiceNumberConfig())

    var draftName by remember { mutableStateOf("") }
    var draftAddress by remember { mutableStateOf("") }
    var draftPhone by remember { mutableStateOf("") }
    var draftGst by remember { mutableStateOf("") }
    var draftFssai by remember { mutableStateOf("") }
    var draftCashierName by remember { mutableStateOf("Manager") }
    var draftFooter by remember { mutableStateOf("") }
    var draftThankYou by remember { mutableStateOf("Thank you for visiting!") }
    var draftQrContent by remember { mutableStateOf("") }

    // Sync any blank header fields from RestaurantProfile automatically on open
    LaunchedEffect(Unit) {
        val profile = withContext(Dispatchers.IO) { profileDao.getProfileSync() }
        if (profile != null) {
            if (resName.isBlank() && profile.name.isNotBlank()) prefRepo.setResName(profile.name)
            if (resAddress.isBlank() && profile.address.isNotBlank()) prefRepo.setResAddress(profile.address)
            if (resPhone.isBlank() && profile.phone.isNotBlank()) prefRepo.setResPhone(profile.phone)
            if (resGst.isBlank() && profile.gstNumber.isNotBlank()) prefRepo.setResGst(profile.gstNumber)
        }
    }

    LaunchedEffect(resName) { if (draftName != resName) draftName = resName }
    LaunchedEffect(resAddress) { if (draftAddress != resAddress) draftAddress = resAddress }
    LaunchedEffect(resPhone) { if (draftPhone != resPhone) draftPhone = resPhone }
    LaunchedEffect(resGst) { if (draftGst != resGst) draftGst = resGst }
    LaunchedEffect(resFssai) { if (draftFssai != resFssai) draftFssai = resFssai }
    LaunchedEffect(cashierName) { if (draftCashierName != cashierName) draftCashierName = cashierName }
    LaunchedEffect(invoiceFooter) { if (draftFooter != invoiceFooter) draftFooter = invoiceFooter }
    LaunchedEffect(thankYouMsg) { if (draftThankYou != thankYouMsg) draftThankYou = thankYouMsg }
    LaunchedEffect(qrCodeContent) { if (draftQrContent != qrCodeContent) draftQrContent = qrCodeContent }

    fun syncProfileField(update: (RestaurantProfile) -> RestaurantProfile) {
        receiptLayoutPersistScope.launch {
            val current = profileDao.getProfileSync() ?: RestaurantProfile(id = 1)
            profileDao.insertProfile(update(current.copy(id = 1)))
        }
    }

    // Build realistic sample bill synced with user's active Invoice Format + GST settings
    val sampleSnapshot = remember(
        draftName, draftAddress, draftPhone, draftGst, draftFssai, draftCashierName,
        draftFooter, draftThankYou, draftQrContent, paperSize,
        printDate, printTime, printCashier, printPaymentMethod,
        printQr, printOrderType, printGstBreakdown, printDiscount
    ) {
        ReceiptSettingsSnapshot(
            resName = draftName.ifBlank { "YOUR STORE NAME" },
            resAddress = draftAddress,
            resPhone = draftPhone,
            resGst = draftGst,
            resFssai = draftFssai,
            cashierName = draftCashierName.ifBlank { "Manager" },
            paperWidthMm = paperSize,
            invoiceFooter = draftFooter,
            thankYouMsg = draftThankYou,
            qrCodeContent = draftQrContent,
            printDate = printDate,
            printTime = printTime,
            printCashier = printCashier,
            printPaymentMethod = printPaymentMethod,
            printQr = printQr,
            printOrderType = printOrderType,
            printGstBreakdown = printGstBreakdown,
            printDiscount = printDiscount
        )
    }

    val previewLines = remember(sampleSnapshot, restaurantGstRate, restaurantGstInclusive, invoiceConfig) {
        val now = System.currentTimeMillis()
        val sampleInvNum = InvoiceNumberGenerator.formatNumber(
            format = invoiceConfig.activeFormat,
            sequence = (invoiceConfig.lastSequence + 1).coerceAtLeast(1),
            timestampMs = now,
            prefix = invoiceConfig.customPrefix
        )
        val sampleItems = listOf(
            BillItem(billId = 1, menuItemId = 1, menuItemName = "Masala Dosa", menuItemCategory = "Main", quantity = 2, price = 90.0),
            BillItem(billId = 1, menuItemId = 2, menuItemName = "Filter Coffee", menuItemCategory = "Drinks", quantity = 2, price = 45.0),
            BillItem(billId = 1, menuItemId = 3, menuItemName = "Appam & Stew", menuItemCategory = "Main", quantity = 1, price = 160.0)
        )
        val breakdown = GstCalculator.calculate(
            subtotal = 430.0,
            gstRatePercent = restaurantGstRate,
            isGstEnabled = restaurantGstRate > 0.0,
            isInclusive = restaurantGstInclusive,
            discountAmount = 0.0
        )
        val sampleBill = Bill(
            id = 1,
            timestamp = now,
            totalAmount = breakdown.grandTotal,
            totalItems = 5,
            orderMode = "Restaurant",
            paymentMethod = "UPI",
            gstAmount = breakdown.totalGst,
            gstRatePercent = breakdown.gstRatePercent,
            isGstInclusive = breakdown.isInclusive,
            invoiceNumber = sampleInvNum
        )
        ReceiptFormatter.buildThermalPreviewLines(sampleBill, sampleItems, sampleSnapshot)
    }

    val springExpandEnter = remember {
        fadeIn(animationSpec = PremiumMotion.defaultSpring()) +
            expandVertically(animationSpec = PremiumMotion.defaultSpring())
    }
    val springShrinkExit = remember {
        fadeOut(animationSpec = PremiumMotion.defaultSpring()) +
            shrinkVertically(animationSpec = PremiumMotion.defaultSpring())
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            AppTopBar(
                title = "Receipt Layout",
                onBackClick = onBackClick,
                modifier = Modifier.padding(horizontal = AppTheme.spacing.lg)
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = AppTheme.spacing.lg,
                    end = AppTheme.spacing.lg,
                    bottom = 120.dp,
                    top = AppTheme.spacing.sm
                )
            ) {
                // Live Thermal Preview Card
                item {
                    SectionHeader(title = "Live Receipt Preview")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Synced with Profile, GST & Invoice Numbering",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textSecondary
                        )
                        Box(
                            modifier = Modifier
                                .clip(AppTheme.radius.sm)
                                .background(AppTheme.colors.surfaceLighter)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "$paperSize mm • ${sampleSnapshot.charsPerLine} cols",
                                style = AppTheme.typography.labelMedium,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                    SegmentedControl(
                        items = listOf("58 mm", "80 mm"),
                        selectedIndex = if (paperSize == 80) 1 else 0,
                        onItemSelected = { idx ->
                            scope.launch { prefRepo.setPaperSize(if (idx == 1) 80 else 58) }
                        }
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))

                    // Paper Slip Card
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(AppTheme.elevations.md, AppTheme.radius.lg)
                            .clip(AppTheme.radius.lg)
                            .background(Color(0xFFFAFAFA))
                            .border(1.dp, Color(0xFFE0E0E0), AppTheme.radius.lg)
                            .animateContentSize(animationSpec = PremiumMotion.defaultSpring())
                            .padding(horizontal = 14.dp, vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = previewLines.joinToString("\n"),
                                fontFamily = FontFamily.Monospace,
                                fontSize = if (paperSize == 80) 10.sp else 11.5.sp,
                                lineHeight = if (paperSize == 80) 14.sp else 16.sp,
                                color = Color(0xFF1A1A1A),
                                softWrap = false
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                }

                // Header Settings
                item {
                    SectionHeader(title = "Header Settings")

                    StatefulTextField(
                        value = resName,
                        onValueChange = { newVal ->
                            draftName = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setResName(newVal) }
                            syncProfileField { it.copy(name = newVal.trim()) }
                        },
                        onDraftChange = { draftName = it },
                        label = "Restaurant Name",
                        icon = Icons.Rounded.Storefront
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    StatefulTextField(
                        value = resAddress,
                        onValueChange = { newVal ->
                            draftAddress = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setResAddress(newVal) }
                            syncProfileField { it.copy(address = newVal.trim()) }
                        },
                        onDraftChange = { draftAddress = it },
                        label = "Address",
                        icon = Icons.Rounded.Place,
                        singleLine = false,
                        maxLines = 3
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    StatefulTextField(
                        value = resPhone,
                        onValueChange = { newVal ->
                            draftPhone = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setResPhone(newVal) }
                            syncProfileField { it.copy(phone = newVal.trim()) }
                        },
                        onDraftChange = { draftPhone = it },
                        label = "Phone Number",
                        icon = Icons.Rounded.Phone,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    StatefulTextField(
                        value = resGst,
                        onValueChange = { newVal ->
                            draftGst = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setResGst(newVal) }
                            syncProfileField { it.copy(gstNumber = newVal.trim()) }
                        },
                        onDraftChange = { draftGst = it },
                        label = "GSTIN",
                        icon = Icons.Rounded.AccountBalance
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    StatefulTextField(
                        value = resFssai,
                        onValueChange = { newVal ->
                            draftFssai = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setResFssai(newVal) }
                        },
                        onDraftChange = { draftFssai = it },
                        label = "FSSAI Number (Optional)",
                        placeholder = "e.g. 11324001000456",
                        icon = Icons.Rounded.VerifiedUser,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                }

                // Visibility Toggles (Unified grouped card)
                item {
                    SectionHeader(title = "Visibility Toggles")
                    val toggles = listOf(
                        Triple("Print Date", printDate) { v: Boolean -> scope.launch { prefRepo.setPrintDate(v) } },
                        Triple("Print Time", printTime) { v: Boolean -> scope.launch { prefRepo.setPrintTime(v) } },
                        Triple("Print Order Type", printOrderType) { v: Boolean -> scope.launch { prefRepo.setPrintOrderType(v) } },
                        Triple("Print Cashier", printCashier) { v: Boolean -> scope.launch { prefRepo.setPrintCashier(v) } },
                        Triple("Print GST Breakdown", printGstBreakdown) { v: Boolean -> scope.launch { prefRepo.setPrintGstBreakdown(v) } },
                        Triple("Print Discount", printDiscount) { v: Boolean -> scope.launch { prefRepo.setPrintDiscount(v) } },
                        Triple("Print Payment Method", printPaymentMethod) { v: Boolean -> scope.launch { prefRepo.setPrintPaymentMethod(v) } },
                        Triple("Print QR Code", printQr) { v: Boolean -> scope.launch { prefRepo.setPrintQr(v) } }
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(AppTheme.elevations.sm, AppTheme.radius.lg)
                            .clip(AppTheme.radius.lg)
                            .background(AppTheme.colors.surface)
                            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.lg)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            toggles.forEachIndexed { index, (title, checked, onChanged) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liftClickable { onChanged(!checked) }
                                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = title,
                                        style = AppTheme.typography.bodyLarge,
                                        color = AppTheme.colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Switch(
                                        checked = checked,
                                        onCheckedChange = { onChanged(it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = AppTheme.colors.background,
                                            checkedTrackColor = AppTheme.colors.accent,
                                            uncheckedThumbColor = AppTheme.colors.textSecondary,
                                            uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                                            uncheckedBorderColor = Color.Transparent
                                        )
                                    )
                                }
                                if (index < toggles.size - 1) {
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

                    AnimatedVisibility(
                        visible = printCashier,
                        enter = springExpandEnter,
                        exit = springShrinkExit
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                            StatefulTextField(
                                value = cashierName,
                                onValueChange = { newVal ->
                                    draftCashierName = newVal
                                    receiptLayoutPersistScope.launch { prefRepo.setCashierName(newVal) }
                                },
                                onDraftChange = { draftCashierName = it },
                                label = "Cashier Name",
                                placeholder = "Manager",
                                icon = Icons.Rounded.Person
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                }

                // Footer Settings
                item {
                    SectionHeader(title = "Footer Settings")

                    StatefulTextField(
                        value = invoiceFooter,
                        onValueChange = { newVal ->
                            draftFooter = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setInvoiceFooter(newVal) }
                        },
                        onDraftChange = { draftFooter = it },
                        label = "Invoice Footer Note",
                        placeholder = "e.g. Subject to local jurisdiction",
                        icon = Icons.AutoMirrored.Rounded.Notes
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                    StatefulTextField(
                        value = thankYouMsg,
                        onValueChange = { newVal ->
                            draftThankYou = newVal
                            receiptLayoutPersistScope.launch { prefRepo.setThankYouMsg(newVal) }
                        },
                        onDraftChange = { draftThankYou = it },
                        label = "Thank You Message",
                        placeholder = "Thank you for visiting!",
                        icon = Icons.Rounded.Favorite
                    )

                    AnimatedVisibility(
                        visible = printQr,
                        enter = springExpandEnter,
                        exit = springShrinkExit
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                            StatefulTextField(
                                value = qrCodeContent,
                                onValueChange = { newVal ->
                                    draftQrContent = newVal
                                    receiptLayoutPersistScope.launch { prefRepo.setQrCodeContent(newVal) }
                                },
                                onDraftChange = { draftQrContent = it },
                                label = "QR Code Content",
                                placeholder = "Enter UPI ID, website, or Google Maps link",
                                icon = Icons.Rounded.QrCode
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatefulTextField(
    value: String,
    onValueChange: (String) -> Unit,
    onDraftChange: (String) -> Unit = {},
    label: String,
    icon: ImageVector,
    placeholder: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = true,
    maxLines: Int = 1
) {
    var localValue by remember { mutableStateOf(value) }
    var isFocused by remember { mutableStateOf(false) }
    var hasUserEdited by remember { mutableStateOf(false) }

    val currentValue by rememberUpdatedState(value)
    val currentLocalValue by rememberUpdatedState(localValue)
    val currentIsFocused by rememberUpdatedState(isFocused)
    val currentHasUserEdited by rememberUpdatedState(hasUserEdited)
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (!isFocused && !hasUserEdited) {
            localValue = value
            onDraftChange(value)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if ((currentIsFocused || currentHasUserEdited) && currentLocalValue != currentValue) {
                currentOnValueChange(currentLocalValue)
            }
        }
    }

    PremiumTextField(
        value = localValue,
        onValueChange = {
            localValue = it
            hasUserEdited = true
            onDraftChange(it)
        },
        label = label,
        placeholder = placeholder,
        icon = icon,
        keyboardOptions = keyboardOptions,
        singleLine = singleLine,
        maxLines = maxLines,
        modifier = Modifier.onFocusChanged { state ->
            if (isFocused && !state.isFocused && localValue != currentValue) {
                onValueChange(localValue)
                hasUserEdited = false
            }
            isFocused = state.isFocused
        }
    )
}

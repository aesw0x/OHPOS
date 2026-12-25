package com.example.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AppDatabase
import com.example.data.DailyClosingPreferencesRepository
import com.example.data.GstPreferencesRepository
import com.example.data.InvoiceNumberConfig
import com.example.data.InvoiceNumberFormat
import com.example.data.InvoiceNumberPreferencesRepository
import com.example.data.MenuItem
import com.example.data.OnboardingPreferencesRepository
import com.example.data.PrinterPreferencesRepository
import com.example.data.RestaurantProfile
import com.example.ui.components.ImportActionType
import com.example.ui.components.PdfImportReviewOverlay
import com.example.ui.components.PremiumMotion
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedControl
import com.example.ui.components.bouncyClickable
import com.example.ui.components.liftClickable
import com.example.ui.theme.AppTheme
import com.example.util.BackupManifest
import com.example.util.BackupRestoreManager
import com.example.util.CurrencyFormatter
import com.example.util.DayClosingManager
import com.example.util.GstCalculator
import com.example.util.InvoiceNumberGenerator
import com.example.util.NextInvoicePlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class OnboardingStep(
    val title: String,
    val subtitle: String
) {
    WELCOME_OR_RESTORE(
        title = "Welcome to OH POS",
        subtitle = "Start fresh or restore an existing shop backup."
    ),
    RESTAURANT_PROFILE(
        title = "Outlet Profile",
        subtitle = "Shown on printed thermal receipts and PDF invoices."
    ),
    GST_SETUP(
        title = "GST & Tax Setup",
        subtitle = "Configure tax rates for Dine-In / Takeaway and Delivery."
    ),
    INVOICE_NUMBERING(
        title = "Bill Numbering",
        subtitle = "Pick your bill format, starting number, and FY schedule."
    ),
    MENU_QUICK_START(
        title = "Menu Quick-Start",
        subtitle = "Import a menu PDF/photo or add your first items."
    ),
    PRINTER_SETUP(
        title = "Receipt Printing",
        subtitle = "Choose paper width and default ticket copies."
    ),
    SECURITY_AND_READY(
        title = "Automation & Ready",
        subtitle = "Optionally automate daily closing and review your setup."
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    isReplayMode: Boolean = false,
    onCompleted: (openPrinterSettings: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getDatabase(context) }

    val onboardingRepo = remember { OnboardingPreferencesRepository(context) }
    val printerPrefRepo = remember { PrinterPreferencesRepository(context) }
    val gstPrefRepo = remember { GstPreferencesRepository(context) }
    val invoicePrefRepo = remember { InvoiceNumberPreferencesRepository(context) }
    val dailyClosingPrefRepo = remember { DailyClosingPreferencesRepository(context) }

    val billingViewModel: BillingViewModel = viewModel()
    val menuItems by billingViewModel.allMenuItems.collectAsState()
    val pdfParsedItems by billingViewModel.pdfParsedItems.collectAsState()
    val isImportingPdf by billingViewModel.isImportingPdf.collectAsState()
    val importError by billingViewModel.importError.collectAsState()

    LaunchedEffect(importError) {
        importError?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            billingViewModel.clearImportError()
        }
    }

    var currentStep by remember { mutableStateOf(OnboardingStep.WELCOME_OR_RESTORE) }
    var isInitialized by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    // Step 1: Backup restore state
    var restoreManifest by remember { mutableStateOf<BackupManifest?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var restoreError by remember { mutableStateOf<String?>(null) }

    // Step 2: Profile state
    var resName by remember { mutableStateOf("") }
    var businessType by remember { mutableStateOf("") }
    var resPhone by remember { mutableStateOf("") }
    var resAddress by remember { mutableStateOf("") }
    var resGst by remember { mutableStateOf("") }

    // Step 3: GST state
    var restaurantGstStr by remember { mutableStateOf("5.0") }
    var deliveryGstStr by remember { mutableStateOf("18.0") }
    var restaurantGstInclusive by remember { mutableStateOf(false) }
    var deliveryGstInclusive by remember { mutableStateOf(false) }

    // Step 4: Invoice numbering state
    val nowMs = remember { System.currentTimeMillis() }
    val currentFyStartYear = remember(nowMs) { InvoiceNumberGenerator.getFinancialYearStartYear(nowMs) }
    val nextFyStartYear = currentFyStartYear + 1
    val nextFyLabel = remember(nextFyStartYear) { InvoiceNumberGenerator.formatFinancialYearLabel(nextFyStartYear) }
    val nextFyFirstDayMs = remember(nextFyStartYear) { InvoiceNumberGenerator.firstDayOfFinancialYearMillis(nextFyStartYear) }

    var loadedInvConfig by remember { mutableStateOf(InvoiceNumberConfig()) }
    var existingFyNumbers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var maxExistingBillId by remember { mutableStateOf(0) }

    var selectedFormat by remember { mutableStateOf(InvoiceNumberFormat.SIMPLE) }
    var prefixInput by remember { mutableStateOf(InvoiceNumberGenerator.DEFAULT_PREFIX) }
    var startNumberInput by remember { mutableStateOf("") }
    var nextFySwitchEnabled by remember { mutableStateOf(false) }
    var nextFyFormat by remember { mutableStateOf(InvoiceNumberFormat.FY_SERIAL) }
    var nextFyPrefixInput by remember { mutableStateOf(InvoiceNumberGenerator.DEFAULT_PREFIX) }

    // Step 5: Quick-add menu item state
    var quickItemName by remember { mutableStateOf("") }
    var quickItemPrice by remember { mutableStateOf("") }
    var quickItemCategory by remember { mutableStateOf("Main") }

    // Step 6: Printer & paper state
    var paperSize by remember { mutableStateOf(58) }
    var printCustomerCopy by remember { mutableStateOf(true) }
    var printKitchenCopy by remember { mutableStateOf(false) }
    var openPrinterAfterSetup by remember { mutableStateOf(false) }

    // Step 7: Automation & summary state
    var autoCloseEnabled by remember { mutableStateOf(false) }

    // Hydrate defaults from existing repos (important when replaying setup wizard)
    LaunchedEffect(Unit) {
        val profile = withContext(Dispatchers.IO) { db.restaurantProfileDao().getProfileSync() }
        resName = profile?.name ?: printerPrefRepo.resNameFlow.first()
        businessType = profile?.businessType ?: ""
        resPhone = profile?.phone ?: printerPrefRepo.resPhoneFlow.first()
        resAddress = profile?.address ?: printerPrefRepo.resAddressFlow.first()
        resGst = profile?.gstNumber ?: printerPrefRepo.resGstFlow.first()

        restaurantGstStr = gstPrefRepo.restaurantGstPercent.first().toString()
        deliveryGstStr = gstPrefRepo.deliveryGstPercent.first().toString()
        restaurantGstInclusive = gstPrefRepo.restaurantGstInclusive.first()
        deliveryGstInclusive = gstPrefRepo.deliveryGstInclusive.first()

        val resolved = InvoiceNumberGenerator.applyScheduledRolloverIfDue(invoicePrefRepo, nowMs)
        val (fyStartMs, fyEndMs) = InvoiceNumberGenerator.getFinancialYearBounds(currentFyStartYear)
        val (nums, maxId) = withContext(Dispatchers.IO) {
            val n = db.billDao().getInvoiceNumbersInRangeSync(fyStartMs, fyEndMs).toHashSet()
            val m = db.billDao().getMaxBillIdSync()
            n to m
        }
        existingFyNumbers = nums
        maxExistingBillId = maxId
        loadedInvConfig = resolved
        selectedFormat = resolved.activeFormat
        prefixInput = resolved.customPrefix.ifBlank { InvoiceNumberGenerator.DEFAULT_PREFIX }
        val activePeriodKey = InvoiceNumberGenerator.buildPeriodKey(resolved.activeFormat, resolved.customPrefix, nowMs)
        startNumberInput = if (resolved.pendingStartSequence >= 1 && resolved.pendingStartPeriodKey == activePeriodKey) {
            resolved.pendingStartSequence.toString()
        } else {
            ""
        }
        nextFySwitchEnabled = resolved.scheduledNextFyEnabled
        nextFyFormat = resolved.scheduledNextFyFormat
        nextFyPrefixInput = resolved.scheduledNextFyPrefix.ifBlank { InvoiceNumberGenerator.DEFAULT_PREFIX }

        paperSize = printerPrefRepo.paperSizeFlow.first()
        printCustomerCopy = printerPrefRepo.printCustomerCopyFlow.first()
        printKitchenCopy = printerPrefRepo.printKitchenCopyFlow.first()
        autoCloseEnabled = dailyClosingPrefRepo.isAutoCloseEnabled.first()
        isInitialized = true
    }

    // Derived numbering previews
    val effectivePrefix = InvoiceNumberGenerator.sanitizePrefix(prefixInput)
    val effectiveNextFyPrefix = InvoiceNumberGenerator.sanitizePrefix(nextFyPrefixInput)
    val parsedStartSeq = startNumberInput.toIntOrNull()?.takeIf { it >= 1 }
    val draftPeriodKey = InvoiceNumberGenerator.buildPeriodKey(selectedFormat, effectivePrefix, nowMs)

    val draftConfig = loadedInvConfig.copy(
        activeFormat = selectedFormat,
        customPrefix = effectivePrefix,
        pendingStartSequence = parsedStartSeq ?: 0,
        pendingStartPeriodKey = if (parsedStartSeq != null) draftPeriodKey else "",
        scheduledNextFyEnabled = false,
        scheduledEffectiveFyStartYear = 0
    )

    val nextBillPlan = remember(draftConfig, existingFyNumbers, maxExistingBillId, isInitialized) {
        InvoiceNumberGenerator.computeNextPlan(
            config = draftConfig,
            nowMs = nowMs,
            existingFyInvoiceNumbers = existingFyNumbers,
            maxExistingBillId = maxExistingBillId
        )
    }

    val autoBaselinePlan = remember(selectedFormat, effectivePrefix, loadedInvConfig, existingFyNumbers, maxExistingBillId, isInitialized) {
        InvoiceNumberGenerator.computeNextPlan(
            config = loadedInvConfig.copy(
                activeFormat = selectedFormat,
                customPrefix = effectivePrefix,
                pendingStartSequence = 0,
                pendingStartPeriodKey = "",
                scheduledNextFyEnabled = false,
                scheduledEffectiveFyStartYear = 0
            ),
            nowMs = nowMs,
            existingFyInvoiceNumbers = existingFyNumbers,
            maxExistingBillId = maxExistingBillId
        )
    }

    val explicitCollisionNumber = remember(parsedStartSeq, selectedFormat, effectivePrefix, existingFyNumbers) {
        if (parsedStartSeq != null) {
            val candidate = InvoiceNumberGenerator.formatNumber(selectedFormat, parsedStartSeq, nowMs, effectivePrefix)
            if (candidate in existingFyNumbers) candidate else null
        } else {
            null
        }
    }

    val nextFyPreviewNumber = remember(nextFyFormat, effectiveNextFyPrefix, nextFyFirstDayMs) {
        InvoiceNumberGenerator.formatNumber(
            format = nextFyFormat,
            sequence = 1,
            timestampMs = nextFyFirstDayMs,
            prefix = effectiveNextFyPrefix
        )
    }

    val exceedsGstLength = nextBillPlan.invoiceNumber.length > InvoiceNumberGenerator.GST_MAX_INVOICE_LENGTH ||
        (nextFySwitchEnabled && nextFyPreviewNumber.length > InvoiceNumberGenerator.GST_MAX_INVOICE_LENGTH)

    // Launchers
    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                restoreError = null
                val result = BackupRestoreManager.inspectBackup(context, uri)
                isBusy = false
                if (result.isSuccess) {
                    restoreManifest = result.getOrNull()
                    restoreUri = uri
                } else {
                    restoreManifest = null
                    restoreUri = null
                    restoreError = result.exceptionOrNull()?.message ?: "Invalid or corrupted backup file."
                }
            }
        }
    }

    val importPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { billingViewModel.importFromPdf(context, it) }
    }

    val importImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            billingViewModel.importFromImages(context, uris)
        }
    }

    suspend fun persistQuickMenuItem(showValidationError: Boolean = true): Boolean {
        val cleanName = quickItemName.trim()
        val parsedPrice = quickItemPrice.trim().toDoubleOrNull()
        val cleanCat = quickItemCategory.trim().ifBlank { "Main" }
        if (cleanName.isBlank() || parsedPrice == null || parsedPrice < 0.0) {
            if (showValidationError) {
                Toast.makeText(context, "Enter a valid item name and price.", Toast.LENGTH_SHORT).show()
            }
            return false
        }
        withContext(Dispatchers.IO) {
            db.menuDao().insertAll(
                listOf(
                    MenuItem(
                        name = cleanName,
                        description = "",
                        price = parsedPrice,
                        category = cleanCat,
                        isActive = true
                    )
                )
            )
        }
        quickItemName = ""
        quickItemPrice = ""
        Toast.makeText(context, "Added \"$cleanName\" to menu", Toast.LENGTH_SHORT).show()
        return true
    }

    fun stepBack() {
        val prevOrdinal = currentStep.ordinal - 1
        if (prevOrdinal >= 0) {
            currentStep = OnboardingStep.entries[prevOrdinal]
        } else if (isReplayMode) {
            onCompleted(false)
        }
    }

    fun skipOnboarding() {
        scope.launch {
            onboardingRepo.setCompleted(true)
            onCompleted(false)
        }
    }

    BackHandler(enabled = currentStep.ordinal > 0 || isReplayMode) {
        stepBack()
    }

    val progressFraction by animateFloatAsState(
        targetValue = (currentStep.ordinal + 1).toFloat() / OnboardingStep.entries.size.toFloat(),
        animationSpec = PremiumMotion.defaultSpring(),
        label = "onboardingProgress"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
        ) {
            // Top Bar (Back + Step counter + Skip)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (currentStep.ordinal > 0 || isReplayMode) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(AppTheme.radius.md)
                            .background(AppTheme.colors.surface)
                            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.md)
                            .bouncyClickable { stepBack() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = AppTheme.colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(44.dp))
                }

                Text(
                    text = "Step ${currentStep.ordinal + 1} of ${OnboardingStep.entries.size}",
                    style = AppTheme.typography.labelMedium,
                    color = AppTheme.colors.textSecondary
                )

                Box(
                    modifier = Modifier
                        .clip(AppTheme.radius.sm)
                        .background(AppTheme.colors.surface)
                        .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.sm)
                        .bouncyClickable(enabled = !isBusy) { skipOnboarding() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isReplayMode) "Close" else "Skip",
                        style = AppTheme.typography.labelMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }

            // Smooth spring progress indicator
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.spacing.lg)
                    .height(4.dp)
                    .clip(AppTheme.radius.full)
                    .background(AppTheme.colors.surfaceLighter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressFraction.coerceIn(0f, 1f))
                        .clip(AppTheme.radius.full)
                        .background(AppTheme.colors.accent)
                )
            }

            Spacer(modifier = Modifier.height(AppTheme.spacing.md))

            // Directional Animated Step Content
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    (fadeIn(animationSpec = PremiumMotion.defaultSpring()) +
                        slideInHorizontally(
                            initialOffsetX = { if (forward) it / 3 else -it / 3 },
                            animationSpec = PremiumMotion.defaultSpring()
                        )) togetherWith
                        (fadeOut(animationSpec = PremiumMotion.defaultSpring()) +
                            slideOutHorizontally(
                                targetOffsetX = { if (forward) -it / 3 else it / 3 },
                                animationSpec = PremiumMotion.defaultSpring()
                            ))
                },
                modifier = Modifier.weight(1f),
                label = "onboardingStepContent"
            ) { step ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = AppTheme.spacing.lg,
                        end = AppTheme.spacing.lg,
                        bottom = AppTheme.spacing.xl
                    )
                ) {
                    item {
                        Text(
                            text = step.title,
                            style = AppTheme.typography.titleLarge,
                            color = AppTheme.colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = step.subtitle,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(AppTheme.spacing.lg))
                    }

                    when (step) {
                        OnboardingStep.WELCOME_OR_RESTORE -> {
                            item {
                                WelcomeOrRestoreStep(
                                    restoreManifest = restoreManifest,
                                    restoreError = restoreError,
                                    isBusy = isBusy,
                                    onStartFresh = { currentStep = OnboardingStep.RESTAURANT_PROFILE },
                                    onPickBackup = {
                                        restoreBackupLauncher.launch(
                                            arrayOf(
                                                "application/zip",
                                                "application/x-zip-compressed",
                                                "application/octet-stream"
                                            )
                                        )
                                    },
                                    onConfirmRestore = {
                                        val uri = restoreUri ?: return@WelcomeOrRestoreStep
                                        scope.launch {
                                            isBusy = true
                                            val result = BackupRestoreManager.executeRestore(context, uri)
                                            isBusy = false
                                            if (result.isSuccess) {
                                                onboardingRepo.setCompleted(true)
                                                Toast.makeText(context, "Backup restored successfully!", Toast.LENGTH_LONG).show()
                                                onCompleted(false)
                                            } else {
                                                restoreError = result.exceptionOrNull()?.message ?: "Failed to restore backup."
                                            }
                                        }
                                    },
                                    onClearBackup = {
                                        restoreManifest = null
                                        restoreUri = null
                                        restoreError = null
                                    }
                                )
                            }
                        }

                        OnboardingStep.RESTAURANT_PROFILE -> {
                            item {
                                RestaurantProfileStep(
                                    resName = resName,
                                    onResNameChange = { resName = it },
                                    businessType = businessType,
                                    onBusinessTypeChange = { businessType = it },
                                    resPhone = resPhone,
                                    onResPhoneChange = { resPhone = it },
                                    resAddress = resAddress,
                                    onResAddressChange = { resAddress = it },
                                    resGst = resGst,
                                    onResGstChange = { resGst = it }
                                )
                            }
                        }

                        OnboardingStep.GST_SETUP -> {
                            item {
                                GstSetupStep(
                                    restaurantGstStr = restaurantGstStr,
                                    onRestaurantGstChange = { restaurantGstStr = it },
                                    restaurantGstInclusive = restaurantGstInclusive,
                                    onRestaurantInclusiveChange = { restaurantGstInclusive = it },
                                    deliveryGstStr = deliveryGstStr,
                                    onDeliveryGstChange = { deliveryGstStr = it },
                                    deliveryGstInclusive = deliveryGstInclusive,
                                    onDeliveryInclusiveChange = { deliveryGstInclusive = it }
                                )
                            }
                        }

                        OnboardingStep.INVOICE_NUMBERING -> {
                            item {
                                InvoiceNumberingStep(
                                    nowMs = nowMs,
                                    currentFyStartYear = currentFyStartYear,
                                    nextFyStartYear = nextFyStartYear,
                                    nextFyLabel = nextFyLabel,
                                    nextFyFirstDayMs = nextFyFirstDayMs,
                                    selectedFormat = selectedFormat,
                                    onFormatSelected = { selectedFormat = it },
                                    prefixInput = prefixInput,
                                    onPrefixChange = { prefixInput = it },
                                    startNumberInput = startNumberInput,
                                    onStartNumberChange = { startNumberInput = it },
                                    nextFySwitchEnabled = nextFySwitchEnabled,
                                    onNextFySwitchChange = { nextFySwitchEnabled = it },
                                    nextFyFormat = nextFyFormat,
                                    onNextFyFormatSelected = { nextFyFormat = it },
                                    nextFyPrefixInput = nextFyPrefixInput,
                                    onNextFyPrefixChange = { nextFyPrefixInput = it },
                                    nextBillPlan = nextBillPlan,
                                    autoBaselinePlan = autoBaselinePlan,
                                    explicitCollisionNumber = explicitCollisionNumber,
                                    nextFyPreviewNumber = nextFyPreviewNumber
                                )
                            }
                        }

                        OnboardingStep.MENU_QUICK_START -> {
                            item {
                                MenuQuickStartStep(
                                    menuCount = menuItems.size,
                                    recentMenuItems = menuItems.takeLast(5).reversed(),
                                    quickItemName = quickItemName,
                                    onQuickItemNameChange = { quickItemName = it },
                                    quickItemPrice = quickItemPrice,
                                    onQuickItemPriceChange = { quickItemPrice = it },
                                    quickItemCategory = quickItemCategory,
                                    onQuickItemCategoryChange = { quickItemCategory = it },
                                    onImportPdf = { importPdfLauncher.launch("application/pdf") },
                                    onImportImages = { importImagesLauncher.launch(arrayOf("image/*")) },
                                    onQuickAddItem = {
                                        scope.launch {
                                            persistQuickMenuItem(showValidationError = true)
                                        }
                                    }
                                )
                            }
                        }

                        OnboardingStep.PRINTER_SETUP -> {
                            item {
                                PrinterSetupStep(
                                    paperSize = paperSize,
                                    onPaperSizeChange = { paperSize = it },
                                    printCustomerCopy = printCustomerCopy,
                                    onPrintCustomerCopyChange = { printCustomerCopy = it },
                                    printKitchenCopy = printKitchenCopy,
                                    onPrintKitchenCopyChange = { printKitchenCopy = it },
                                    openPrinterAfterSetup = openPrinterAfterSetup,
                                    onOpenPrinterAfterSetupChange = { openPrinterAfterSetup = it }
                                )
                            }
                        }

                        OnboardingStep.SECURITY_AND_READY -> {
                            item {
                                SecurityAndReadyStep(
                                    autoCloseEnabled = autoCloseEnabled,
                                    onAutoCloseChange = { autoCloseEnabled = it },
                                    resName = resName.trim().ifBlank { "My Store" },
                                    nextInvoiceNumber = nextBillPlan.invoiceNumber,
                                    menuCount = menuItems.size,
                                    paperSize = paperSize,
                                    restaurantGst = restaurantGstStr.trim().toDoubleOrNull() ?: 5.0
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Primary Action Bar (hidden on Welcome step unless restoring, shown cleanly for steps 2..7)
            if (currentStep != OnboardingStep.WELCOME_OR_RESTORE) {
                val primaryLabel = when {
                    isBusy -> "Saving..."
                    currentStep == OnboardingStep.SECURITY_AND_READY && openPrinterAfterSetup -> "Finish & Connect Printer"
                    currentStep == OnboardingStep.SECURITY_AND_READY -> "Start Billing"
                    else -> "Save & Continue"
                }

                val canProceed = when (currentStep) {
                    OnboardingStep.INVOICE_NUMBERING ->
                        isInitialized && !isBusy && explicitCollisionNumber == null && !exceedsGstLength
                    else -> !isBusy
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AppTheme.colors.background)
                        .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md)
                ) {
                    PrimaryButton(
                        text = primaryLabel,
                        enabled = canProceed,
                        onClick = {
                            scope.launch {
                                when (currentStep) {
                                    OnboardingStep.RESTAURANT_PROFILE -> {
                                        isBusy = true
                                        withContext(Dispatchers.IO) {
                                            val existing = db.restaurantProfileDao().getProfileSync() ?: RestaurantProfile(id = 1)
                                            val updated = existing.copy(
                                                id = 1,
                                                name = resName.trim(),
                                                businessType = businessType.trim(),
                                                phone = resPhone.trim(),
                                                address = resAddress.trim(),
                                                gstNumber = resGst.trim()
                                            )
                                            db.restaurantProfileDao().insertProfile(updated)
                                            printerPrefRepo.setResName(updated.name)
                                            printerPrefRepo.setResAddress(updated.address)
                                            printerPrefRepo.setResPhone(updated.phone)
                                            printerPrefRepo.setResGst(updated.gstNumber)
                                        }
                                        isBusy = false
                                        currentStep = OnboardingStep.GST_SETUP
                                    }

                                    OnboardingStep.GST_SETUP -> {
                                        val restGst = restaurantGstStr.trim().toDoubleOrNull()
                                        val delGst = deliveryGstStr.trim().toDoubleOrNull()
                                        if (restGst == null || restGst !in 0.0..100.0 || delGst == null || delGst !in 0.0..100.0) {
                                            Toast.makeText(context, "Enter valid GST rates between 0 and 100.", Toast.LENGTH_SHORT).show()
                                            return@launch
                                        }
                                        isBusy = true
                                        gstPrefRepo.setRestaurantGstPercent(restGst)
                                        gstPrefRepo.setDeliveryGstPercent(delGst)
                                        gstPrefRepo.setRestaurantGstInclusive(restaurantGstInclusive)
                                        gstPrefRepo.setDeliveryGstInclusive(deliveryGstInclusive)
                                        isBusy = false
                                        currentStep = OnboardingStep.INVOICE_NUMBERING
                                    }

                                    OnboardingStep.INVOICE_NUMBERING -> {
                                        if (selectedFormat.usesPrefix && prefixInput.isBlank()) {
                                            Toast.makeText(context, "Enter a prefix for the selected format.", Toast.LENGTH_SHORT).show()
                                            return@launch
                                        }
                                        if (nextFySwitchEnabled && nextFyFormat.usesPrefix && nextFyPrefixInput.isBlank()) {
                                            Toast.makeText(context, "Enter a prefix for next Financial Year.", Toast.LENGTH_SHORT).show()
                                            return@launch
                                        }
                                        isBusy = true
                                        val finalPrefix = InvoiceNumberGenerator.sanitizePrefix(prefixInput)
                                        val finalNextFyPrefix = InvoiceNumberGenerator.sanitizePrefix(nextFyPrefixInput)
                                        val periodKey = InvoiceNumberGenerator.buildPeriodKey(selectedFormat, finalPrefix, nowMs)
                                        invoicePrefRepo.saveSettings(
                                            activeFormat = selectedFormat,
                                            customPrefix = finalPrefix,
                                            pendingStartSequence = parsedStartSeq ?: 0,
                                            pendingStartPeriodKey = if (parsedStartSeq != null) periodKey else "",
                                            scheduledNextFyEnabled = nextFySwitchEnabled,
                                            scheduledNextFyFormat = nextFyFormat,
                                            scheduledNextFyPrefix = finalNextFyPrefix,
                                            scheduledEffectiveFyStartYear = if (nextFySwitchEnabled) nextFyStartYear else 0,
                                            markInitialized = true
                                        )
                                        isBusy = false
                                        currentStep = OnboardingStep.MENU_QUICK_START
                                    }

                                    OnboardingStep.MENU_QUICK_START -> {
                                        if (quickItemName.isNotBlank() || quickItemPrice.isNotBlank()) {
                                            isBusy = true
                                            val saved = persistQuickMenuItem(showValidationError = false)
                                            isBusy = false
                                            if (!saved) {
                                                Toast.makeText(
                                                    context,
                                                    "Enter both item name and valid price, or clear them to continue.",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                return@launch
                                            }
                                        }
                                        currentStep = OnboardingStep.PRINTER_SETUP
                                    }

                                    OnboardingStep.PRINTER_SETUP -> {
                                        isBusy = true
                                        printerPrefRepo.setPaperSize(paperSize)
                                        printerPrefRepo.setPrintCustomerCopy(printCustomerCopy)
                                        printerPrefRepo.setPrintKitchenCopy(printKitchenCopy)
                                        isBusy = false
                                        currentStep = OnboardingStep.SECURITY_AND_READY
                                    }

                                    OnboardingStep.SECURITY_AND_READY -> {
                                        isBusy = true
                                        dailyClosingPrefRepo.setAutoCloseEnabled(autoCloseEnabled)
                                        if (autoCloseEnabled) {
                                            DayClosingManager.scheduleAutoClose(context)
                                        } else {
                                            DayClosingManager.cancelAutoClose(context)
                                        }
                                        onboardingRepo.setCompleted(true)
                                        isBusy = false
                                        onCompleted(openPrinterAfterSetup)
                                    }

                                    OnboardingStep.WELCOME_OR_RESTORE -> Unit
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // PDF / Image extraction overlay
        if (isImportingPdf) {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .padding(16.dp)
                        .clip(AppTheme.radius.lg)
                        .background(AppTheme.colors.surface)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = AppTheme.colors.accent)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Extracting menu items...",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textPrimary
                        )
                    }
                }
            }
        }

        if (pdfParsedItems.isNotEmpty()) {
            PdfImportReviewOverlay(
                isVisible = true,
                parsedItems = pdfParsedItems,
                existingItems = menuItems,
                onDismissRequest = { billingViewModel.clearPdfParsedItems() },
                onItemChange = { index, item -> billingViewModel.updateParsedItem(index, item) },
                onImportConfirmed = { actions ->
                    var imported = 0
                    var skipped = 0
                    var replaced = 0
                    scope.launch {
                        actions.forEach { action ->
                            when (action.type) {
                                ImportActionType.SKIP -> skipped++
                                ImportActionType.REPLACE -> {
                                    billingViewModel.saveMenuItem(action.item.copy(id = action.existingId))
                                    replaced++
                                }
                                ImportActionType.IMPORT -> {
                                    billingViewModel.saveMenuItem(action.item.copy(id = 0))
                                    imported++
                                }
                            }
                        }
                        billingViewModel.clearPdfParsedItems()
                        Toast.makeText(
                            context,
                            "Imported ${imported + replaced} items (skipped $skipped duplicates)",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
        }
    }
}

@Composable
private fun OnboardingSurfaceCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = AppTheme.elevations.sm,
                shape = AppTheme.radius.lg,
                spotColor = Color.Black,
                ambientColor = Color.Black
            )
            .clip(AppTheme.radius.lg)
            .background(AppTheme.colors.surface)
            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.lg)
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun OnboardingIconBadge(
    icon: ImageVector,
    tint: Color = AppTheme.colors.textSecondary
) {
    Box(
        modifier = Modifier
            .size(AppTheme.dimensions.listItemIconSize)
            .clip(AppTheme.radius.md)
            .background(AppTheme.colors.surfaceLighter)
            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.md),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(AppTheme.dimensions.iconSizeMd)
        )
    }
}

@Composable
private fun WelcomeOrRestoreStep(
    restoreManifest: BackupManifest?,
    restoreError: String?,
    isBusy: Boolean,
    onStartFresh: () -> Unit,
    onPickBackup: () -> Unit,
    onConfirmRestore: () -> Unit,
    onClearBackup: () -> Unit
) {
    val springExpandEnter = remember {
        fadeIn(animationSpec = PremiumMotion.defaultSpring()) +
            expandVertically(animationSpec = PremiumMotion.defaultSpring())
    }
    val springShrinkExit = remember {
        fadeOut(animationSpec = PremiumMotion.defaultSpring()) +
            shrinkVertically(animationSpec = PremiumMotion.defaultSpring())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = PremiumMotion.defaultSpring()),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)
    ) {
        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.ReceiptLong, tint = AppTheme.colors.accent)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fast, Offline POS Billing",
                        style = AppTheme.typography.titleMedium,
                        color = AppTheme.colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Set up your store details, GST, bill numbering format, printer, or restore everything from a backup.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }
        }

        SectionHeader(title = "Choose How to Begin")

        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable(enabled = !isBusy, onClick = onStartFresh)
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.Storefront, tint = AppTheme.colors.accent)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Start Fresh Setup",
                        style = AppTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = "Configure profile, GST, bill format, starting number & menu.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = AppTheme.colors.textSecondary
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AppTheme.colors.divider)
                    .padding(start = 56.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable(enabled = !isBusy, onClick = onPickBackup)
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.SettingsBackupRestore)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Restore Old Backup (.zip)",
                        style = AppTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = "Import menu, orders, bill format, GST & settings from another device.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = AppTheme.colors.textSecondary
                )
            }
        }

        AnimatedVisibility(
            visible = restoreError != null,
            enter = springExpandEnter,
            exit = springShrinkExit
        ) {
            restoreError?.let { err ->
                OnboardingSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AppTheme.spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = Color(0xFFE53935)
                        )
                        Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                        Text(
                            text = err,
                            style = AppTheme.typography.bodyMedium,
                            color = Color(0xFFE53935)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = restoreManifest != null,
            enter = springExpandEnter,
            exit = springShrinkExit
        ) {
            restoreManifest?.let { m ->
                OnboardingSurfaceCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AppTheme.spacing.md)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Backup Ready to Restore",
                                style = AppTheme.typography.titleMedium,
                                color = AppTheme.colors.textPrimary
                            )
                            Box(
                                modifier = Modifier
                                    .clip(AppTheme.radius.sm)
                                    .background(AppTheme.colors.surfaceLighter)
                                    .bouncyClickable(enabled = !isBusy, onClick = onClearBackup)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Clear",
                                    style = AppTheme.typography.labelMedium,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                        Text("• Restaurant: ${m.restaurantName}", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                        Text("• Created: ${m.created}", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                        Text("• Menu Items: ${m.menuItems}  •  Orders: ${m.orders}", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                        Text("• App Version: ${m.appVersion} (Backup v${m.backupVersion})", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                        Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                        PrimaryButton(
                            text = if (isBusy) "Restoring..." else "Restore Backup & Enter App",
                            enabled = !isBusy,
                            onClick = onConfirmRestore
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RestaurantProfileStep(
    resName: String,
    onResNameChange: (String) -> Unit,
    businessType: String,
    onBusinessTypeChange: (String) -> Unit,
    resPhone: String,
    onResPhoneChange: (String) -> Unit,
    resAddress: String,
    onResAddressChange: (String) -> Unit,
    resGst: String,
    onResGstChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        PremiumTextField(
            value = resName,
            onValueChange = onResNameChange,
            label = "Outlet / Restaurant Name",
            placeholder = "e.g. OH Cafe & Kitchen",
            icon = Icons.Rounded.Storefront
        )
        PremiumTextField(
            value = businessType,
            onValueChange = onBusinessTypeChange,
            label = "Business Type (optional)",
            placeholder = "e.g. Cafe, Restaurant, Bakery",
            icon = Icons.Rounded.Category
        )
        PremiumTextField(
            value = resPhone,
            onValueChange = onResPhoneChange,
            label = "Phone Number",
            placeholder = "e.g. +91 98765 43210",
            icon = Icons.Rounded.Phone,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
        )
        PremiumTextField(
            value = resAddress,
            onValueChange = onResAddressChange,
            label = "Address",
            placeholder = "Street, City, Pincode",
            icon = Icons.Rounded.Place,
            singleLine = false,
            maxLines = 3
        )
        PremiumTextField(
            value = resGst,
            onValueChange = { raw ->
                onResGstChange(raw.uppercase().filter { it.isLetterOrDigit() }.take(15))
            },
            label = "GSTIN (optional)",
            placeholder = "15-digit GSTIN",
            icon = Icons.Rounded.AccountBalance,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters)
        )

        SectionHeader(title = "Receipt Header Preview")
        OnboardingSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AppTheme.spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = resName.trim().ifBlank { "YOUR OUTLET NAME" }.uppercase(),
                    style = AppTheme.typography.titleMedium,
                    color = AppTheme.colors.textPrimary
                )
                if (resAddress.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = resAddress.trim(),
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                if (resPhone.isNotBlank()) {
                    Text(
                        text = "Phone: ${resPhone.trim()}",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                if (resGst.isNotBlank()) {
                    Text(
                        text = "GSTIN: ${resGst.trim()}",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun GstSetupStep(
    restaurantGstStr: String,
    onRestaurantGstChange: (String) -> Unit,
    restaurantGstInclusive: Boolean,
    onRestaurantInclusiveChange: (Boolean) -> Unit,
    deliveryGstStr: String,
    onDeliveryGstChange: (String) -> Unit,
    deliveryGstInclusive: Boolean,
    onDeliveryInclusiveChange: (Boolean) -> Unit
) {
    val parsedRestRate = restaurantGstStr.trim().toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0
    val sampleBreakdown = remember(parsedRestRate, restaurantGstInclusive) {
        GstCalculator.calculate(
            subtotal = 100.0,
            gstRatePercent = parsedRestRate,
            isGstEnabled = true,
            isInclusive = restaurantGstInclusive
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        PremiumTextField(
            value = restaurantGstStr,
            onValueChange = onRestaurantGstChange,
            label = "Restaurant / Dine-In GST (%)",
            placeholder = "5.0",
            icon = Icons.Rounded.Receipt,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )

        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onRestaurantInclusiveChange(!restaurantGstInclusive) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Menu prices include GST (Restaurant)",
                        style = AppTheme.typography.bodyLarge,
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = if (restaurantGstInclusive) "Tax is extracted from item prices." else "Tax is added on top of subtotal.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                Switch(
                    checked = restaurantGstInclusive,
                    onCheckedChange = onRestaurantInclusiveChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        }

        PremiumTextField(
            value = deliveryGstStr,
            onValueChange = onDeliveryGstChange,
            label = "Delivery GST (%)",
            placeholder = "18.0",
            icon = Icons.Rounded.ShoppingBag,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )

        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onDeliveryInclusiveChange(!deliveryGstInclusive) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Menu prices include GST (Delivery)",
                        style = AppTheme.typography.bodyLarge,
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = if (deliveryGstInclusive) "Tax is extracted from delivery prices." else "Tax is added on top of delivery subtotal.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                Switch(
                    checked = deliveryGstInclusive,
                    onCheckedChange = onDeliveryInclusiveChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        }

        SectionHeader(title = "Sample ₹100 Bill Calculation")
        OnboardingSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AppTheme.spacing.md),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Taxable Value: ${CurrencyFormatter.format(sampleBreakdown.taxableAmount)}",
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.textSecondary
                )
                Text(
                    text = "Total GST (${parsedRestRate}%): ${CurrencyFormatter.format(sampleBreakdown.totalGst)}",
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.textSecondary
                )
                Text(
                    text = "Rounded Grand Total: ${CurrencyFormatter.format(sampleBreakdown.grandTotal)}",
                    style = AppTheme.typography.titleMedium,
                    color = AppTheme.colors.accent
                )
            }
        }
    }
}

@Composable
private fun InvoiceNumberingStep(
    nowMs: Long,
    currentFyStartYear: Int,
    nextFyStartYear: Int,
    nextFyLabel: String,
    nextFyFirstDayMs: Long,
    selectedFormat: InvoiceNumberFormat,
    onFormatSelected: (InvoiceNumberFormat) -> Unit,
    prefixInput: String,
    onPrefixChange: (String) -> Unit,
    startNumberInput: String,
    onStartNumberChange: (String) -> Unit,
    nextFySwitchEnabled: Boolean,
    onNextFySwitchChange: (Boolean) -> Unit,
    nextFyFormat: InvoiceNumberFormat,
    onNextFyFormatSelected: (InvoiceNumberFormat) -> Unit,
    nextFyPrefixInput: String,
    onNextFyPrefixChange: (String) -> Unit,
    nextBillPlan: NextInvoicePlan,
    autoBaselinePlan: NextInvoicePlan,
    explicitCollisionNumber: String?,
    nextFyPreviewNumber: String
) {
    val effectivePrefix = InvoiceNumberGenerator.sanitizePrefix(prefixInput)
    val effectiveNextFyPrefix = InvoiceNumberGenerator.sanitizePrefix(nextFyPrefixInput)
    val parsedStartSeq = startNumberInput.toIntOrNull()?.takeIf { it >= 1 }

    val springExpandEnter = remember {
        fadeIn(animationSpec = PremiumMotion.defaultSpring()) +
            expandVertically(animationSpec = PremiumMotion.defaultSpring())
    }
    val springShrinkExit = remember {
        fadeOut(animationSpec = PremiumMotion.defaultSpring()) +
            shrinkVertically(animationSpec = PremiumMotion.defaultSpring())
    }

    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        // Animated Live Preview
        OnboardingSurfaceCard(
            modifier = Modifier.animateContentSize(animationSpec = PremiumMotion.defaultSpring())
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AppTheme.spacing.md)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OnboardingIconBadge(icon = Icons.Rounded.Tag)
                        Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                        Text(
                            text = "First / Next Bill Preview",
                            style = AppTheme.typography.bodyLarge,
                            color = AppTheme.colors.textPrimary
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(AppTheme.radius.sm)
                            .background(AppTheme.colors.surfaceLighter)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = selectedFormat.resetCycleLabel,
                            style = AppTheme.typography.labelMedium,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                AnimatedContent(
                    targetState = nextBillPlan.invoiceNumber,
                    transitionSpec = {
                        (fadeIn(animationSpec = PremiumMotion.defaultSpring()) +
                            slideInVertically(
                                initialOffsetY = { it / 3 },
                                animationSpec = PremiumMotion.defaultSpring()
                            )) togetherWith
                            (fadeOut(animationSpec = PremiumMotion.defaultSpring()) +
                                slideOutVertically(
                                    targetOffsetY = { -it / 3 },
                                    animationSpec = PremiumMotion.defaultSpring()
                                ))
                    },
                    label = "onboardingNextBillPreview"
                ) { invNum ->
                    Text(
                        text = "#$invNum",
                        style = AppTheme.typography.numberLarge.copy(fontWeight = FontWeight.Bold),
                        color = AppTheme.colors.accent
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                val gstOk = nextBillPlan.invoiceNumber.length <= InvoiceNumberGenerator.GST_MAX_INVOICE_LENGTH
                Text(
                    text = if (gstOk) {
                        "${nextBillPlan.invoiceNumber.length}/16 chars • GST Rule 46 compliant"
                    } else {
                        "${nextBillPlan.invoiceNumber.length}/16 chars • Exceeds 16-char GST limit"
                    },
                    style = AppTheme.typography.bodyMedium,
                    color = if (gstOk) AppTheme.colors.textSecondary else Color(0xFFE53935)
                )

                AnimatedVisibility(
                    visible = nextFySwitchEnabled,
                    enter = springExpandEnter,
                    exit = springShrinkExit
                ) {
                    Column {
                        Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AppTheme.radius.md)
                                .background(AppTheme.colors.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Apr 1, $nextFyStartYear ($nextFyLabel): switches to #$nextFyPreviewNumber",
                                style = AppTheme.typography.bodyMedium,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                    }
                }
            }
        }

        SectionHeader(title = "Choose Format")
        OnboardingSurfaceCard {
            InvoiceNumberFormat.entries.forEachIndexed { index, format ->
                val isSelected = selectedFormat == format
                val sampleSeq = parsedStartSeq ?: autoBaselinePlan.sequence
                val sampleFormatted = InvoiceNumberGenerator.formatNumber(
                    format = format,
                    sequence = sampleSeq,
                    timestampMs = nowMs,
                    prefix = effectivePrefix
                )
                val rowTint by animateColorAsState(
                    targetValue = if (isSelected) AppTheme.colors.accent.copy(alpha = 0.07f) else Color.Transparent,
                    animationSpec = PremiumMotion.defaultSpring(),
                    label = "onboardingFormatTint"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowTint)
                        .liftClickable { onFormatSelected(format) }
                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onFormatSelected(format) },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = AppTheme.colors.accent,
                            unselectedColor = AppTheme.colors.textSecondary
                        )
                    )
                    Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = format.displayName,
                            style = AppTheme.typography.bodyLarge,
                            color = AppTheme.colors.textPrimary
                        )
                        Text(
                            text = "#$sampleFormatted  •  ${format.resetCycleLabel}",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
                if (index < InvoiceNumberFormat.entries.size - 1) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(AppTheme.colors.divider)
                            .padding(start = 56.dp)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = selectedFormat.usesPrefix,
            enter = springExpandEnter,
            exit = springShrinkExit
        ) {
            PremiumTextField(
                value = prefixInput,
                onValueChange = { raw -> onPrefixChange(InvoiceNumberGenerator.sanitizePrefixOrEmpty(raw)) },
                label = "Custom Prefix (1–4 chars, e.g. INV, OH, BILL)",
                placeholder = "INV",
                icon = Icons.AutoMirrored.Rounded.Label,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii
                )
            )
        }

        SectionHeader(title = "Starting Bill Number (Migration)")
        PremiumTextField(
            value = startNumberInput,
            onValueChange = { raw ->
                onStartNumberChange(raw.filter { it.isDigit() }.take(6).trimStart('0'))
            },
            label = "Start From Number (optional, Auto: ${autoBaselinePlan.sequence})",
            placeholder = "e.g. 450 (blank = Auto)",
            icon = Icons.Rounded.ConfirmationNumber,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingIcon = if (startNumberInput.isNotEmpty()) {
                {
                    Box(
                        modifier = Modifier
                            .clip(AppTheme.radius.sm)
                            .background(AppTheme.colors.surfaceLighter)
                            .bouncyClickable { onStartNumberChange("") }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Auto",
                            style = AppTheme.typography.labelMedium,
                            color = AppTheme.colors.textPrimary
                        )
                    }
                }
            } else null
        )

        val startCaption = when {
            explicitCollisionNumber != null -> {
                val fyLabel = InvoiceNumberGenerator.formatFinancialYearLabel(currentFyStartYear)
                "Invoice #$explicitCollisionNumber already exists in $fyLabel. Pick a higher number."
            }
            parsedStartSeq != null -> "Adapted preview: first bill will be #${nextBillPlan.invoiceNumber}."
            else -> "Coming from another app? Enter where your last bill series left off."
        }
        val startCaptionColor by animateColorAsState(
            targetValue = when {
                explicitCollisionNumber != null -> Color(0xFFE53935)
                parsedStartSeq != null -> AppTheme.colors.accent
                else -> AppTheme.colors.textSecondary
            },
            animationSpec = PremiumMotion.defaultSpring(),
            label = "onboardingStartCaption"
        )
        Text(
            text = startCaption,
            style = AppTheme.typography.bodyMedium,
            color = startCaptionColor,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.md)
        )

        SectionHeader(title = "Next Financial Year Schedule")
        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onNextFySwitchChange(!nextFySwitchEnabled) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.CalendarMonth)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Switch format next Financial Year",
                        style = AppTheme.typography.bodyLarge,
                        color = AppTheme.colors.textPrimary
                    )
                    Text(
                        text = "Auto-switches Apr 1, $nextFyStartYear ($nextFyLabel) and resets counter to 1.",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.textSecondary
                    )
                }
                Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                Switch(
                    checked = nextFySwitchEnabled,
                    onCheckedChange = onNextFySwitchChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        }

        AnimatedVisibility(
            visible = nextFySwitchEnabled,
            enter = springExpandEnter,
            exit = springShrinkExit
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                OnboardingSurfaceCard {
                    InvoiceNumberFormat.entries.forEachIndexed { index, format ->
                        val isNextSelected = nextFyFormat == format
                        val firstFyBill = InvoiceNumberGenerator.formatNumber(
                            format = format,
                            sequence = 1,
                            timestampMs = nextFyFirstDayMs,
                            prefix = effectiveNextFyPrefix
                        )
                        val rowTint by animateColorAsState(
                            targetValue = if (isNextSelected) AppTheme.colors.accent.copy(alpha = 0.07f) else Color.Transparent,
                            animationSpec = PremiumMotion.defaultSpring(),
                            label = "onboardingNextFyTint"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(rowTint)
                                .liftClickable { onNextFyFormatSelected(format) }
                                .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isNextSelected,
                                onClick = { onNextFyFormatSelected(format) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = AppTheme.colors.accent,
                                    unselectedColor = AppTheme.colors.textSecondary
                                )
                            )
                            Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = format.displayName,
                                    style = AppTheme.typography.bodyLarge,
                                    color = AppTheme.colors.textPrimary
                                )
                                Text(
                                    text = "First bill of $nextFyLabel: #$firstFyBill",
                                    style = AppTheme.typography.bodyMedium,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                        if (index < InvoiceNumberFormat.entries.size - 1) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(AppTheme.colors.divider)
                                    .padding(start = 56.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = nextFyFormat.usesPrefix,
                    enter = springExpandEnter,
                    exit = springShrinkExit
                ) {
                    PremiumTextField(
                        value = nextFyPrefixInput,
                        onValueChange = { raw -> onNextFyPrefixChange(InvoiceNumberGenerator.sanitizePrefixOrEmpty(raw)) },
                        label = "Next FY Prefix (1–4 chars)",
                        placeholder = "INV",
                        icon = Icons.AutoMirrored.Rounded.Label,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            keyboardType = KeyboardType.Ascii
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuQuickStartStep(
    menuCount: Int,
    recentMenuItems: List<MenuItem>,
    quickItemName: String,
    onQuickItemNameChange: (String) -> Unit,
    quickItemPrice: String,
    onQuickItemPriceChange: (String) -> Unit,
    quickItemCategory: String,
    onQuickItemCategoryChange: (String) -> Unit,
    onImportPdf: () -> Unit,
    onImportImages: () -> Unit,
    onQuickAddItem: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        OnboardingSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = PremiumMotion.defaultSpring())
                    .padding(AppTheme.spacing.md)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OnboardingIconBadge(
                        icon = Icons.Rounded.RestaurantMenu,
                        tint = if (menuCount > 0) AppTheme.colors.accent else AppTheme.colors.textSecondary
                    )
                    Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$menuCount Menu Items Ready",
                            style = AppTheme.typography.titleMedium,
                            color = AppTheme.colors.textPrimary
                        )
                        Text(
                            text = if (menuCount > 0) "You can import more or edit items anytime in the Menu tab." else "Import a menu PDF/photo or add an item below.",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
                if (recentMenuItems.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(AppTheme.colors.divider)
                    )
                    Spacer(modifier = Modifier.height(AppTheme.spacing.sm))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        recentMenuItems.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${item.name} (${item.category})",
                                    style = AppTheme.typography.bodyMedium,
                                    color = AppTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = CurrencyFormatter.format(item.price),
                                    style = AppTheme.typography.labelMedium,
                                    color = AppTheme.colors.accent
                                )
                            }
                        }
                    }
                }
            }
        }

        SectionHeader(title = "Bulk Import")
        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable(onClick = onImportPdf)
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.PictureAsPdf)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Import Menu from PDF", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Automatically extract dish names, prices & categories.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Icon(imageVector = Icons.Rounded.ChevronRight, contentDescription = null, tint = AppTheme.colors.textSecondary)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AppTheme.colors.divider)
                    .padding(start = 56.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable(onClick = onImportImages)
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.PhotoLibrary)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Import Menu from Photos", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Select one or more menu card images.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Icon(imageVector = Icons.Rounded.ChevronRight, contentDescription = null, tint = AppTheme.colors.textSecondary)
            }
        }

        SectionHeader(title = "Quick Add Item")
        PremiumTextField(
            value = quickItemName,
            onValueChange = onQuickItemNameChange,
            label = "Item Name",
            placeholder = "e.g. Masala Chai",
            icon = Icons.Rounded.Fastfood
        )
        PremiumTextField(
            value = quickItemPrice,
            onValueChange = onQuickItemPriceChange,
            label = "Price",
            placeholder = "e.g. 25",
            icon = Icons.Rounded.CurrencyRupee,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        )
        PremiumTextField(
            value = quickItemCategory,
            onValueChange = onQuickItemCategoryChange,
            label = "Category",
            placeholder = "e.g. Beverages",
            icon = Icons.Rounded.Category
        )
        PrimaryButton(
            text = "Add Item to Menu",
            onClick = onQuickAddItem,
            containerColor = AppTheme.colors.surfaceLighter,
            contentColor = AppTheme.colors.textPrimary
        )
    }
}

@Composable
private fun PrinterSetupStep(
    paperSize: Int,
    onPaperSizeChange: (Int) -> Unit,
    printCustomerCopy: Boolean,
    onPrintCustomerCopyChange: (Boolean) -> Unit,
    printKitchenCopy: Boolean,
    onPrintKitchenCopyChange: (Boolean) -> Unit,
    openPrinterAfterSetup: Boolean,
    onOpenPrinterAfterSetupChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        SectionHeader(title = "Thermal Paper Width")
        SegmentedControl(
            items = listOf("58 mm", "80 mm"),
            selectedIndex = if (paperSize == 80) 1 else 0,
            onItemSelected = { idx -> onPaperSizeChange(if (idx == 1) 80 else 58) }
        )

        SectionHeader(title = "Default Print Copies")
        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onPrintCustomerCopyChange(!printCustomerCopy) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Print Customer Receipt", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Automatically print bill on checkout when printer is connected.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Switch(
                    checked = printCustomerCopy,
                    onCheckedChange = onPrintCustomerCopyChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AppTheme.colors.divider)
                    .padding(start = 16.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onPrintKitchenCopyChange(!printKitchenCopy) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Print Kitchen Ticket (KOT)", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Also print a kitchen preparation ticket per order.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Switch(
                    checked = printKitchenCopy,
                    onCheckedChange = onPrintKitchenCopyChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AppTheme.colors.divider)
                    .padding(start = 16.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onOpenPrinterAfterSetupChange(!openPrinterAfterSetup) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pair Printer Right After Setup", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Opens Bluetooth / Wi-Fi / USB printer discovery once setup completes.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Switch(
                    checked = openPrinterAfterSetup,
                    onCheckedChange = onOpenPrinterAfterSetupChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        }
    }
}

@Composable
private fun SecurityAndReadyStep(
    autoCloseEnabled: Boolean,
    onAutoCloseChange: (Boolean) -> Unit,
    resName: String,
    nextInvoiceNumber: String,
    menuCount: Int,
    paperSize: Int,
    restaurantGst: Double
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        SectionHeader(title = "Daily Closing")
        OnboardingSurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liftClickable { onAutoCloseChange(!autoCloseEnabled) }
                    .padding(AppTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingIconBadge(icon = Icons.Rounded.EventAvailable)
                Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Automatically close each day", style = AppTheme.typography.bodyLarge, color = AppTheme.colors.textPrimary)
                    Text("Runs daily summary & PDF export at 23:59.", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
                Switch(
                    checked = autoCloseEnabled,
                    onCheckedChange = onAutoCloseChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AppTheme.colors.background,
                        checkedTrackColor = AppTheme.colors.accent,
                        uncheckedThumbColor = AppTheme.colors.textSecondary,
                        uncheckedTrackColor = AppTheme.colors.surfaceLighter,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        }

        SectionHeader(title = "Setup Summary")
        OnboardingSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AppTheme.spacing.md),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("• Outlet: $resName", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                Text("• Restaurant GST: $restaurantGst%", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                Text("• Next Bill Number: #$nextInvoiceNumber", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                Text("• Menu Items: $menuCount", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                Text("• Paper Width: $paperSize mm", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
            }
        }
    }
}

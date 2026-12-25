package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.Tag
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AppDatabase
import com.example.data.InvoiceNumberConfig
import com.example.data.InvoiceNumberFormat
import com.example.data.InvoiceNumberPreferencesRepository
import com.example.ui.components.AppTopBar
import com.example.ui.components.PremiumMotion
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.bouncyClickable
import com.example.ui.components.liftClickable
import com.example.ui.theme.AppTheme
import com.example.util.InvoiceNumberGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun InvoiceNumberSettingsScreen(
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsRepo = remember { InvoiceNumberPreferencesRepository(context) }
    val billDao = remember { AppDatabase.getDatabase(context).billDao() }

    val nowMs = remember { System.currentTimeMillis() }
    val currentFyStartYear = remember(nowMs) { InvoiceNumberGenerator.getFinancialYearStartYear(nowMs) }
    val nextFyStartYear = currentFyStartYear + 1
    val nextFyLabel = remember(nextFyStartYear) { InvoiceNumberGenerator.formatFinancialYearLabel(nextFyStartYear) }
    val nextFyFirstDayMs = remember(nextFyStartYear) { InvoiceNumberGenerator.firstDayOfFinancialYearMillis(nextFyStartYear) }

    var loadedConfig by remember { mutableStateOf(InvoiceNumberConfig()) }
    var existingFyNumbers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var maxExistingBillId by remember { mutableStateOf(0) }
    var isLoaded by remember { mutableStateOf(false) }

    var selectedFormat by remember { mutableStateOf(InvoiceNumberFormat.SIMPLE) }
    var prefixInput by remember { mutableStateOf(InvoiceNumberGenerator.DEFAULT_PREFIX) }
    var startNumberInput by remember { mutableStateOf("") }

    var nextFySwitchEnabled by remember { mutableStateOf(false) }
    var nextFyFormat by remember { mutableStateOf(InvoiceNumberFormat.FY_SERIAL) }
    var nextFyPrefixInput by remember { mutableStateOf(InvoiceNumberGenerator.DEFAULT_PREFIX) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val resolved = InvoiceNumberGenerator.applyScheduledRolloverIfDue(prefsRepo, nowMs)
        val (fyStartMs, fyEndMs) = InvoiceNumberGenerator.getFinancialYearBounds(currentFyStartYear)
        val (nums, maxId) = withContext(Dispatchers.IO) {
            val n = billDao.getInvoiceNumbersInRangeSync(fyStartMs, fyEndMs).toHashSet()
            val m = billDao.getMaxBillIdSync()
            n to m
        }
        existingFyNumbers = nums
        maxExistingBillId = maxId
        loadedConfig = resolved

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
        isLoaded = true
    }

    val effectivePrefix = InvoiceNumberGenerator.sanitizePrefix(prefixInput)
    val effectiveNextFyPrefix = InvoiceNumberGenerator.sanitizePrefix(nextFyPrefixInput)
    val parsedStartSeq = startNumberInput.toIntOrNull()?.takeIf { it >= 1 }
    val draftPeriodKey = InvoiceNumberGenerator.buildPeriodKey(selectedFormat, effectivePrefix, nowMs)

    val draftConfig = loadedConfig.copy(
        activeFormat = selectedFormat,
        customPrefix = effectivePrefix,
        pendingStartSequence = parsedStartSeq ?: 0,
        pendingStartPeriodKey = if (parsedStartSeq != null) draftPeriodKey else "",
        scheduledNextFyEnabled = false,
        scheduledEffectiveFyStartYear = 0
    )

    val nextBillPlan = remember(draftConfig, existingFyNumbers, maxExistingBillId, isLoaded) {
        InvoiceNumberGenerator.computeNextPlan(
            config = draftConfig,
            nowMs = nowMs,
            existingFyInvoiceNumbers = existingFyNumbers,
            maxExistingBillId = maxExistingBillId
        )
    }

    val autoBaselinePlan = remember(selectedFormat, effectivePrefix, loadedConfig, existingFyNumbers, maxExistingBillId, isLoaded) {
        InvoiceNumberGenerator.computeNextPlan(
            config = loadedConfig.copy(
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
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
        ) {
            AppTopBar(
                title = "Invoice Numbering",
                onBackClick = onBackClick,
                modifier = Modifier.padding(horizontal = AppTheme.spacing.lg)
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = AppTheme.spacing.lg,
                    end = AppTheme.spacing.lg,
                    bottom = 120.dp
                )
            ) {
                // Live Next Bill Preview Card
                item {
                    SectionHeader(title = "Live Preview")
                    Box(
                        modifier = Modifier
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
                            .animateContentSize(animationSpec = PremiumMotion.defaultSpring())
                            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.md)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(AppTheme.dimensions.listItemIconSize)
                                            .clip(AppTheme.radius.md)
                                            .background(AppTheme.colors.surfaceLighter)
                                            .border(AppTheme.dimensions.borderThickness, Color.White.copy(alpha = 0.06f), AppTheme.radius.md),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Tag,
                                            contentDescription = null,
                                            tint = AppTheme.colors.textSecondary,
                                            modifier = Modifier.size(AppTheme.dimensions.iconSizeMd)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                                    Text(
                                        text = "Next Bill Number",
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
                                label = "nextInvoicePreview"
                            ) { invoiceNum ->
                                Text(
                                    text = "#$invoiceNum",
                                    style = AppTheme.typography.numberLarge.copy(fontWeight = FontWeight.Bold),
                                    color = AppTheme.colors.accent
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            val gstOk = nextBillPlan.invoiceNumber.length <= InvoiceNumberGenerator.GST_MAX_INVOICE_LENGTH
                            Text(
                                text = if (gstOk) {
                                    "${nextBillPlan.invoiceNumber.length}/16 chars • GST Rule 46 compliant"
                                } else {
                                    "${nextBillPlan.invoiceNumber.length}/16 chars • Exceeds 16-char GST invoice limit"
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
                }

                // Bill Number Format Picker (Unified grouped card matching SettingsScreen & AutoBackupSettingsScreen)
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                    SectionHeader(title = "Bill Number Arrangement")
                    Box(
                        modifier = Modifier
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
                        Column(modifier = Modifier.fillMaxWidth()) {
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
                                    label = "formatRowTint"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(rowTint)
                                        .liftClickable { selectedFormat = format }
                                        .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { selectedFormat = format },
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = AppTheme.colors.accent,
                                            unselectedColor = AppTheme.colors.textSecondary
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = format.displayName,
                                                style = AppTheme.typography.bodyLarge,
                                                color = AppTheme.colors.textPrimary
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(AppTheme.radius.sm)
                                                    .background(AppTheme.colors.surfaceLighter)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = format.resetCycleLabel,
                                                    style = AppTheme.typography.labelMedium,
                                                    color = AppTheme.colors.textSecondary
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "#$sampleFormatted  •  ${format.description}",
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
                    }
                }

                // Prefix Configuration (when format uses prefix)
                item {
                    AnimatedVisibility(
                        visible = selectedFormat.usesPrefix,
                        enter = springExpandEnter,
                        exit = springShrinkExit
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                            SectionHeader(title = "Custom Prefix")
                            PremiumTextField(
                                value = prefixInput,
                                onValueChange = { raw ->
                                    prefixInput = InvoiceNumberGenerator.sanitizePrefixOrEmpty(raw)
                                },
                                label = "Prefix (1–4 letters/digits, e.g. INV, OH, BILL)",
                                placeholder = "INV",
                                icon = Icons.AutoMirrored.Rounded.Label,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    keyboardType = KeyboardType.Ascii
                                )
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Kept to 4 characters max so invoices always fit GST's 16-character rule.",
                                style = AppTheme.typography.bodyMedium,
                                color = AppTheme.colors.textSecondary,
                                modifier = Modifier.padding(horizontal = AppTheme.spacing.md)
                            )
                        }
                    }
                }

                // Starting Bill Number (Migration)
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                    SectionHeader(title = "Starting Bill Number")
                    PremiumTextField(
                        value = startNumberInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(6)
                            startNumberInput = digits.trimStart('0')
                        },
                        label = "Next Sequence Number (Auto: ${autoBaselinePlan.sequence})",
                        placeholder = "Auto (${autoBaselinePlan.sequence})",
                        icon = Icons.Rounded.ConfirmationNumber,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        trailingIcon = if (startNumberInput.isNotEmpty()) {
                            {
                                Box(
                                    modifier = Modifier
                                        .clip(AppTheme.radius.sm)
                                        .background(AppTheme.colors.surfaceLighter)
                                        .bouncyClickable { startNumberInput = "" }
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
                    Spacer(modifier = Modifier.height(8.dp))
                    val captionText = when {
                        explicitCollisionNumber != null -> {
                            val fyLabel = InvoiceNumberGenerator.formatFinancialYearLabel(currentFyStartYear)
                            "Invoice #$explicitCollisionNumber already exists in $fyLabel. Choose an unused number."
                        }
                        parsedStartSeq != null -> {
                            "Next bill will be #${nextBillPlan.invoiceNumber}, then increments from there."
                        }
                        else -> {
                            "Migrating from another POS app? Set the number to continue from; it adapts to your chosen format."
                        }
                    }
                    val captionColor by animateColorAsState(
                        targetValue = when {
                            explicitCollisionNumber != null -> Color(0xFFE53935)
                            parsedStartSeq != null -> AppTheme.colors.accent
                            else -> AppTheme.colors.textSecondary
                        },
                        animationSpec = PremiumMotion.defaultSpring(),
                        label = "startCaptionColor"
                    )
                    Text(
                        text = captionText,
                        style = AppTheme.typography.bodyMedium,
                        color = captionColor,
                        modifier = Modifier.padding(horizontal = AppTheme.spacing.md)
                    )
                }

                // Auto-switch from Next Financial Year
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                    SectionHeader(title = "Financial Year Schedule")
                    Box(
                        modifier = Modifier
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
                            .liftClickable { nextFySwitchEnabled = !nextFySwitchEnabled }
                            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.md)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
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
                                    imageVector = Icons.Rounded.CalendarMonth,
                                    contentDescription = null,
                                    tint = AppTheme.colors.textSecondary,
                                    modifier = Modifier.size(AppTheme.dimensions.iconSizeMd)
                                )
                            }
                            Spacer(modifier = Modifier.width(AppTheme.spacing.md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Switch format next Financial Year",
                                    style = AppTheme.typography.bodyLarge,
                                    color = AppTheme.colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Activates Apr 1, $nextFyStartYear ($nextFyLabel) and resets counter to 1.",
                                    style = AppTheme.typography.bodyMedium,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(AppTheme.spacing.sm))
                            Switch(
                                checked = nextFySwitchEnabled,
                                onCheckedChange = { nextFySwitchEnabled = it },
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
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = AppTheme.spacing.md)
                        ) {
                            Text(
                                text = "Format starting Apr 1, $nextFyStartYear ($nextFyLabel)",
                                style = AppTheme.typography.labelMedium,
                                color = AppTheme.colors.textSecondary,
                                modifier = Modifier.padding(horizontal = AppTheme.spacing.md)
                            )
                            Spacer(modifier = Modifier.height(AppTheme.spacing.xs))
                            Box(
                                modifier = Modifier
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
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    InvoiceNumberFormat.entries.forEachIndexed { index, format ->
                                        val isNextSelected = nextFyFormat == format
                                        val firstFyBill = InvoiceNumberGenerator.formatNumber(
                                            format = format,
                                            sequence = 1,
                                            timestampMs = nextFyFirstDayMs,
                                            prefix = effectiveNextFyPrefix
                                        )
                                        val nextRowTint by animateColorAsState(
                                            targetValue = if (isNextSelected) AppTheme.colors.accent.copy(alpha = 0.07f) else Color.Transparent,
                                            animationSpec = PremiumMotion.defaultSpring(),
                                            label = "nextFyRowTint"
                                        )
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(nextRowTint)
                                                .liftClickable { nextFyFormat = format }
                                                .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = isNextSelected,
                                                onClick = { nextFyFormat = format },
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
                            }

                            AnimatedVisibility(
                                visible = nextFyFormat.usesPrefix,
                                enter = springExpandEnter,
                                exit = springShrinkExit
                            ) {
                                Column {
                                    Spacer(modifier = Modifier.height(AppTheme.spacing.md))
                                    PremiumTextField(
                                        value = nextFyPrefixInput,
                                        onValueChange = { raw ->
                                            nextFyPrefixInput = InvoiceNumberGenerator.sanitizePrefixOrEmpty(raw)
                                        },
                                        label = "Next FY Prefix (1–4 letters/digits)",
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

                // Save Button
                item {
                    Spacer(modifier = Modifier.height(AppTheme.spacing.xl))
                    PrimaryButton(
                        text = if (isSaving) "Saving..." else "Save Numbering Settings",
                        enabled = isLoaded && !isSaving && explicitCollisionNumber == null && !exceedsGstLength,
                        onClick = {
                            if (selectedFormat.usesPrefix && prefixInput.isBlank()) {
                                Toast.makeText(context, "Enter a prefix for the selected format.", Toast.LENGTH_SHORT).show()
                                return@PrimaryButton
                            }
                            if (nextFySwitchEnabled && nextFyFormat.usesPrefix && nextFyPrefixInput.isBlank()) {
                                Toast.makeText(context, "Enter a prefix for the next Financial Year format.", Toast.LENGTH_SHORT).show()
                                return@PrimaryButton
                            }
                            isSaving = true
                            scope.launch {
                                val finalPrefix = InvoiceNumberGenerator.sanitizePrefix(prefixInput)
                                val finalNextFyPrefix = InvoiceNumberGenerator.sanitizePrefix(nextFyPrefixInput)
                                val periodKey = InvoiceNumberGenerator.buildPeriodKey(selectedFormat, finalPrefix, nowMs)
                                prefsRepo.saveSettings(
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
                                isSaving = false
                                Toast.makeText(
                                    context,
                                    "Saved! Next bill: #${nextBillPlan.invoiceNumber}",
                                    Toast.LENGTH_SHORT
                                ).show()
                                onBackClick()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
